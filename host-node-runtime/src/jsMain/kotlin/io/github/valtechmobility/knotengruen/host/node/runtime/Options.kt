package io.github.valtechmobility.knotengruen.host.node.runtime

import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KnotengruenClock
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.runtime.EnvSource
import io.github.valtechmobility.knotengruen.nodes.common.CommonNodes
import io.github.valtechmobility.knotengruen.nodes.contrib.ContribNodes
import io.github.valtechmobility.knotengruen.nodes.extra.ExtraNodes
import io.github.valtechmobility.knotengruen.nodes.extra.Location
import io.github.valtechmobility.knotengruen.nodes.extra.LocationProvider
import io.github.valtechmobility.knotengruen.nodes.function.FunctionNodes
import io.github.valtechmobility.knotengruen.nodes.host.HostNodes
import io.github.valtechmobility.knotengruen.nodes.network.HttpUrlExpander
import io.github.valtechmobility.knotengruen.nodes.network.NetworkNodes
import io.github.valtechmobility.knotengruen.nodes.sequence.SequenceNodes
import io.github.valtechmobility.knotengruen.runtime.embed.Knotengruen
import io.github.valtechmobility.knotengruen.runtime.embed.LogEvent
import io.github.valtechmobility.knotengruen.runtime.embed.storage.FileFlowStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.await
import kotlin.js.Promise

/**
 * Builds a [Knotengruen] from the JS `createRuntime(options)` object: Node-RED `settings.js` entries plus the
 * facade-only keys in [FACADE_KEYS] (see `RuntimeOptions` in the package's `.d.ts`).
 */
internal object Options {
    /** Keys consumed by the facade; they are not passed on as runtime settings. */
    val FACADE_KEYS = setOf(
        "fileStorage",
        "env",
        "logLevel",
        "hostChannelBuffer",
        "locationProvider",
        "httpUrlExpander",
        "filterStateInContext",
        "counterStateInContext",
        "clock"
    )

    private val LEVELS = LogLevel.entries.associateBy { it.name.lowercase() }

    fun build(options: dynamic, onLog: (LogEvent) -> Unit): Knotengruen {
        val raw = if (options == null) KgObject() else JsValues.fromJs(options)
        require(raw is KgObject) { "options must be a plain object" }
        val runtimeSettings = KgObject().also { s ->
            raw.entries().filter { it.first !in FACADE_KEYS }.forEach { (k, v) ->
                s[k] =
                    v
            }
        }
        val o: dynamic = options ?: js("({})")
        val logLevel = logLevel(o.logLevel)
        val env = envSource(o.env)
        val hostNodes = hostNodes(o.hostChannelBuffer)
        val locationProvider = locationProvider(o.locationProvider)
        val httpUrlExpander = httpUrlExpander(o.httpUrlExpander)
        val fileStorage = o.fileStorage == true
        val filterStateInContext = flag(o.filterStateInContext, "filterStateInContext")
        val counterStateInContext = flag(o.counterStateInContext, "counterStateInContext")
        val clock = clock(o.clock)
        val userDir = o.userDir as? String
        require(!fileStorage || userDir != null) { "fileStorage needs userDir" }
        return Knotengruen {
            nodes(
                CommonNodes,
                FunctionNodes(filterStateInContext = filterStateInContext),
                SequenceNodes,
                if (httpUrlExpander == null) NetworkNodes else NetworkNodes(urlExpander = httpUrlExpander),
                hostNodes,
                ExtraNodes(locationProvider = locationProvider),
                ContribNodes(counterStateInContext = counterStateInContext)
            )
            runtimeSettings.entries().forEach { (k, v) -> settings[k] = v }
            this.env = env
            if (clock != null) this.clock = clock
            if (fileStorage) {
                // indentation follows the `flowFilePretty` setting (D23)
                storage = FileFlowStorage(directory = userDir!!, flowFile = (o.flowFile as? String) ?: "flows.json")
            }
            logger(logLevel, onLog)
        }
    }

    /** A boolean option (R-NODEJS-17): undefined/null → false. */
    private fun flag(value: dynamic, name: String): Boolean {
        if (value == null) return false
        require(jsTypeOf(value) == "boolean") { "$name must be a boolean" }
        return value.unsafeCast<Boolean>()
    }

    private fun logLevel(value: dynamic): LogLevel {
        if (value == null) return LogLevel.INFO
        return LEVELS[value as? String]
            ?: throw IllegalArgumentException("logLevel must be one of ${LEVELS.keys.joinToString()}")
    }

    /** `process.env` (read live) unless `env` is `false`/`null` (no variables) or an object of variables. */
    private fun envSource(value: dynamic): EnvSource {
        if (value === undefined) return EnvSource { name -> processEnv(name) }
        if (value == null || value == false) return EnvSource.Empty
        require(jsTypeOf(value) == "object") { "env must be an object, false or null" }
        val vars = value
        return EnvSource { name ->
            val v = vars[name]
            if (v == null) null else js("String(v)").unsafeCast<String>()
        }
    }

    @Suppress("UnusedParameter") // read by the js() code below
    private fun processEnv(name: String): String? {
        val v = js("process.env[name]")
        return if (v == null) null else v.unsafeCast<String>()
    }

    /**
     * The `locationProvider` option (R-EXTRA-13): a function returning `{lat, lng}`, null/undefined (no fix) or a
     * Promise of these. A throw or rejection becomes an exception with the reason's message (for catch nodes); a
     * non-numeric coordinate becomes NaN, which the node treats like a missing fix.
     */
    private fun locationProvider(value: dynamic): LocationProvider? {
        if (value == null) return null
        require(jsTypeOf(value) == "function") { "locationProvider must be a function" }
        // any thrown/rejected JS value becomes an Error, so Kotlin's catch sees a Throwable
        val call: (dynamic) -> Promise<dynamic> = js(
            """(function(f) {
                var fail = function(e) { return Promise.reject(e instanceof Error ? e : new Error(String(e))); };
                try { return Promise.resolve(f()).then(null, fail); } catch (e) { return fail(e); }
            })"""
        )
        return LocationProvider {
            val result: dynamic = try {
                call(value).await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                throw IllegalStateException(e.message ?: e.toString(), e)
            }
            if (result == null) null else Location(coordinate(result.lat), coordinate(result.lng))
        }
    }

    /**
     * The `httpUrlExpander` option (R-NODEJS-18): `(url, msg) => string | Promise<string>`, called with the http
     * request node's configured URL and a plain-object copy of the message. A throw, a rejection or a non-string
     * result becomes an exception with the reason's message (a node error, R-NETWORK-15).
     */
    private fun httpUrlExpander(value: dynamic): HttpUrlExpander? {
        if (value == null) return null
        require(jsTypeOf(value) == "function") { "httpUrlExpander must be a function" }
        val call: (dynamic, String, Any?) -> Promise<dynamic> = js(
            """(function(f, url, msg) {
                var fail = function(e) { return Promise.reject(e instanceof Error ? e : new Error(String(e))); };
                try { return Promise.resolve(f(url, msg)).then(null, fail); } catch (e) { return fail(e); }
            })"""
        )
        return HttpUrlExpander { url, msg ->
            val result: dynamic = try {
                call(value, url, JsValues.toJs(msg)).await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                throw IllegalStateException(e.message ?: e.toString(), e)
            }
            check(jsTypeOf(result) == "string") { "httpUrlExpander must return a string, got ${jsTypeOf(result)}" }
            result.unsafeCast<String>()
        }
    }

    /**
     * The `clock` option: `() => number`, the runtime's `Date.now()` in milliseconds since the epoch (e.g.
     * a fake clock in tests). A throw propagates to the reading node; a non-finite result is an error.
     */
    private fun clock(value: dynamic): KnotengruenClock? {
        if (value == null) return null
        require(jsTypeOf(value) == "function") { "clock must be a function" }
        val f = value
        return KnotengruenClock {
            val now: dynamic = f()
            check(jsTypeOf(now) == "number" && now.unsafeCast<Double>().isFinite()) {
                "clock must return a finite number, got ${jsTypeOf(now)}"
            }
            now.unsafeCast<Double>().toLong()
        }
    }

    private fun coordinate(value: dynamic): Double =
        if (jsTypeOf(value) == "number") value.unsafeCast<Double>() else Double.NaN

    private fun hostNodes(value: dynamic): HostNodes {
        if (value == null) return HostNodes()
        require(jsTypeOf(value) == "number" && value >= 1) { "hostChannelBuffer must be a number >= 1" }
        return HostNodes(bufferCapacity = value.unsafeCast<Double>().toInt())
    }
}
