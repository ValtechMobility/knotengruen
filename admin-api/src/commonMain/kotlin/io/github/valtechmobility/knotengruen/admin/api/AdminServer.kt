// detekt: Admin HTTP API port (editor-api): HTTP status codes and Node-RED's route table;
// control flow mirrors the upstream code
@file:Suppress("CyclomaticComplexMethod", "LongMethod")

package io.github.valtechmobility.knotengruen.admin.api

import io.github.valtechmobility.knotengruen.core.model.AdminRequest
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgJsonException
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.deepClone
import io.github.valtechmobility.knotengruen.core.model.isTruthy
import io.github.valtechmobility.knotengruen.core.model.toJsString
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.decodeURLQueryComponent
import io.ktor.http.defaultForFileExtension
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.application.pluginOrNull
import io.ktor.server.cio.CIO
import io.ktor.server.engine.ApplicationEngine
import io.ktor.server.engine.applicationEngineEnvironment
import io.ktor.server.engine.connector
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.contentLength
import io.ktor.server.request.contentType
import io.ktor.server.request.header
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.request.queryString
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondRedirect
import io.ktor.server.response.respondText
import io.ktor.server.routing.IgnoreTrailingSlash
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.util.pipeline.PipelineContext
import io.ktor.utils.io.core.readBytes
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The receiver of Ktor 2 route handlers (Ktor 3's `RoutingContext`). */
private typealias RoutingContext = PipelineContext<Unit, ApplicationCall>

/**
 * The segments of tail-card parameter [name], with a trailing empty segment for a path ending in `/` (what Ktor 3
 * passed; Ktor 2 drops it under IgnoreTrailingSlash).
 */
private fun RoutingContext.tail(name: String): List<String> =
    call.parameters.getAll(name).orEmpty().let { if (call.request.path().endsWith('/')) it + "" else it }

/**
 * Installs the Node-RED Admin HTTP API, the `/comms` websocket and the editor assets into this Ktor application.
 * See [AdminRuntime] for what the runtime has to provide.
 *
 * The `Host`/`Origin` check (D41b) is installed for the whole application, so it also applies to the host's own
 * routes; without a known bind host only loopback names and [AdminConfig.allowedHosts] are accepted in `Host`.
 * Unrouted non-GET requests are left to the host's application ([AdminServer] answers them with Express' 404 page).
 */
public fun Application.adminModule(runtime: AdminRuntime, config: AdminConfig) {
    AdminApi(runtime, config, bindHost = null).install(this)
}

/** A standalone CIO server running [adminModule]. */
public class AdminServer(private val runtime: AdminRuntime, private val config: AdminConfig) {
    private var server: ApplicationEngine? = null

    /**
     * Starts listening on [host] (default loopback only; there is no authentication) and returns the bound port
     * ([port] 0 picks a free one). A non-wildcard [host] is also accepted in the `Host` header
     * ([AdminConfig.allowedHosts]).
     */
    public suspend fun start(port: Int = 1880, host: String = "127.0.0.1"): Int {
        // Ktor 2.1.3: start/stop block the calling thread briefly, hence Dispatchers.IO
        val s = embeddedServer(
            CIO,
            applicationEngineEnvironment {
                log = adminLogger()
                connector {
                    this.port = port
                    this.host = host
                }
                module { AdminApi(runtime, this@AdminServer.config, bindHost = host).also { api = it }.install(this) }
            }
        )
        server = s
        withContext(Dispatchers.IO) { s.start(wait = false) }
        return s.resolvedConnectors().first().port
    }

    public suspend fun stop() {
        server?.let { s -> withContext(Dispatchers.IO) { s.stop(gracePeriodMillis = 100, timeoutMillis = 2000) } }
        server = null
        api = null
    }

    /** The installed API while started (tests). */
    internal var api: AdminApi? = null
        private set
}

internal class AdminApi(private val runtime: AdminRuntime, private val config: AdminConfig, bindHost: String?) {
    private val hostCheck = HostCheck(config.allowedHosts, bindHost)

    /** Started by [AdminServer] (not installed into a host's application by [adminModule]). */
    private val ownsServer = bindHost != null

    private val catalog = NodeCatalog(
        config.nodes,
        config.nodeSets,
        config.version,
        runtime.nodeTypes.groupBy({ it.nodeSet }, { it.type }),
        config.extraNodeSets
    )
    private val locales = Locales(config.editorClient, config.nodes, config.extraNodeSets)
    private val editorPage = EditorPage(config)
    private val editorClient = config.editorClient
    private val nodes = config.nodes
    private val deployLock = Mutex()
    private val credentialDefinitions = runtime.nodeTypes.associate { Credentials.dashed(it.type) to it.credentials }

    /** Icons of the extra node sets by module; the first set declaring an icon name wins (like `icon_paths`). */
    private val moduleIcons: Map<String, Map<String, EditorAsset>> =
        linkedMapOf<String, LinkedHashMap<String, EditorAsset>>().apply {
            config.extraNodeSets.filter { it.icons.isNotEmpty() }.forEach { set ->
                val icons = getOrPut(set.module) { linkedMapOf() }
                set.icons.forEach { (name, asset) -> if (name !in icons) icons[name] = asset }
            }
        }

    /** Static files of the extra node sets by normalized path; the first declaration of a path wins. */
    private val declaredFiles: Map<String, EditorAsset> = linkedMapOf<String, EditorAsset>().apply {
        config.extraNodeSets.forEach { set ->
            set.files.forEach { (path, asset) ->
                val key = EditorNodeSet.filePath(path)!!
                if (key !in this) this[key] = asset
            }
        }
    }

    /**
     * GET routes that are matched before the catch-all of the declared files (relative to the admin root; `*` = one
     * segment, `**` = any number of segments). Must equal the GET routes [routes] registers (`BuiltInRoutesTest`).
     */
    internal fun builtInGetRoutes(): List<String> = listOf(
        "", "comms", "theme", "auth/login", "locales/**", "icons", "icons/*/*", "icons/*/*/*", RESOURCES_ROUTE,
        "plugins", "plugins/messages", "library/*/*", "library/*/*/**", "context/**", "settings", "settings/user",
        "nodes", "nodes/messages", "nodes/*", "nodes/*/*", "nodes/*/*/messages", "flows", "flows/state", "flow/*",
        "credentials/*/*"
    ) + (if ("node-red/debug" in config.nodeSets) listOf("debug/view/view.html", "debug/view/**") else emptyList()) +
        runtime.nodeTypes.flatMap { it.adminRoutes }.filter { it.method.equals("GET", ignoreCase = true) }.map { r ->
            r.path.trim('/').split('/').joinToString("/") {
                when {
                    it.endsWith("...}") -> "**"
                    it.startsWith("{") -> "*"
                    else -> it
                }
            }
        }

    /** One WARN per declared file path that the editor's files or a built-in route serve instead (R-ADMIN-19). */
    private fun warnAboutShadowedFiles() {
        // `resources/**` serves the declared `resources/<module>/…` files themselves: it shadows nothing
        val routes = (builtInGetRoutes() - RESOURCES_ROUTE).map { it.split('/') }
        val seen = mutableSetOf<String>()
        config.extraNodeSets.forEach { set ->
            set.files.keys.forEach { declared ->
                val path = EditorNodeSet.filePath(declared)!!
                val segments = path.split('/')
                val shadowed = editorClient.read("public/$path") != null || routes.any { matchesRoute(it, segments) }
                if (shadowed && seen.add(path)) {
                    runtime.warn(
                        "editor file /$path of node set ${set.id} is never served: the editor or the Admin API " +
                            "serves GET /$path"
                    )
                }
            }
        }
    }

    private fun matchesRoute(pattern: List<String>, segments: List<String>): Boolean = when {
        pattern.isEmpty() -> segments.isEmpty()
        pattern[0] == "**" -> true
        segments.isEmpty() -> false
        pattern[0] == "*" || pattern[0] == segments[0] -> matchesRoute(pattern.drop(1), segments.drop(1))
        else -> false
    }

    fun install(app: Application) {
        warnAboutShadowedFiles()
        val hub = CommsHub(app, config.webSocketKeepAlive, config.commsQueueLimit)
        val subscriptions = hub.listen(runtime.red.events)
        hub.start()
        app.environment.monitor.subscribe(ApplicationStopped) {
            subscriptions.forEach { it.cancel() }
            hub.stop()
        }
        app.intercept(ApplicationCallPipeline.Plugins) {
            val request = context.request
            // Ktor 2.1.3's CIO server answers no further request on a connection whose request offered a protocol
            // upgrade it did not perform (e.g. the JDK HttpClient's `Upgrade: h2c`): tell the client not to reuse it
            // Only the websocket upgrade of /comms is performed and keeps the connection.
            val upgrade = request.header(HttpHeaders.Upgrade)
            val comms = upgrade.equals("websocket", ignoreCase = true) && request.path().trimEnd('/').endsWith("/comms")
            if (upgrade != null && !comms) {
                context.response.header(HttpHeaders.Connection, "close")
            }
            val rejection = hostCheck.reject(request.header(HttpHeaders.Host), request.header(HttpHeaders.Origin))
            if (rejection != null) {
                context.respondText(rejection, ContentType.Text.Plain, HttpStatusCode.Forbidden)
                finish()
            }
        }
        app.install(WebSockets) { maxFrameSize = config.apiMaxLength }
        // Ktor 2.1.3's tail-card routes (`{path...}`) never match a path with a trailing slash; with
        // IgnoreTrailingSlash they do, and [tail] restores the trailing empty segment. Application-wide
        // (also for a host's own routes with adminModule), like Express' non-strict routing.
        if (app.pluginOrNull(IgnoreTrailingSlash) == null) app.install(IgnoreTrailingSlash)
        routingRoot = app.routing {
            val root = config.adminRoot.trimEnd('/')
            if (root.isEmpty()) routes(hub) else route(root) { routes(hub) }
        }
    }

    /** The routing tree after [install] (tests compare it with [builtInGetRoutes]). */
    internal lateinit var routingRoot: Route
        private set

    private fun Route.routes(hub: CommsHub) {
        webSocket("/comms") {
            val connection = hub.connect()
            val pump = launch { connection.pump { send(Frame.Text(it)) } }
            val watchdog = launch {
                // a stalled client: give up the connection instead of buffering without bound (ADMIN-1)
                connection.overflowed.await()
                pump.cancel()
                withTimeoutOrNull(CLOSE_TIMEOUT_MS) {
                    close(CloseReason(CloseReason.Codes.TRY_AGAIN_LATER, "comms queue overflow"))
                }
                incoming.cancel()
            }
            try {
                for (frame in incoming) if (frame is Frame.Text) connection.receive(frame.readText())
            } finally {
                hub.disconnect(connection)
                pump.cancel()
                watchdog.cancel()
            }
        }
        editorRoutes()
        settingsRoutes()
        nodeRoutes()
        flowRoutes()
        nodeAdminRoutes()
        get("/{path...}") { serveStatic(tail("path")) }
        // any other unrouted request: Express' 404 page (Ktor would answer 405 next to a route of another method);
        // only on the admin's own server: in a host's application (adminModule) the host's routes decide
        if (ownsServer) route("/{path...}") { handle { call.respondCannot() } }
    }

    // --- editor ---------------------------------------------------------------------------------------------------

    private fun Route.editorRoutes() {
        get("/") {
            // editor-api `ui.ensureSlash`: the page's relative vendor/ and red/ URLs need the trailing slash. Unlike
            // Node-RED (absolute `originalUrl`) the Location is relative to the last segment, so it stays correct
            // behind a reverse proxy that maps a different public path prefix; "./" keeps a segment with ':' a path
            val path = call.request.path()
            if (!path.endsWith("/")) {
                val query = call.request.queryString().let { if (it.isEmpty()) "" else "?$it" }
                return@get call.respondRedirect("./${path.substringAfterLast('/')}/$query", permanent = true)
            }
            val html = editorPage.index() ?: return@get call.respondText("Not found", status = HttpStatusCode.NotFound)
            call.respondText(html, ContentType.Text.Html)
        }
        get("/theme") { call.respondJson(editorPage.themeContext()) }
        get("/auth/login") { call.respondJson(KgObject()) }
        get("/locales/{namespace...}") {
            val namespace = tail("namespace").joinToString("/").removeSuffix(".json")
            val lang = call.request.queryParameters["lng"] ?: NodeCatalog.DEFAULT_LANG
            call.respondJson(locales.catalog(namespace, lang))
        }
        get("/icons") { call.respondJson(iconList()) }
        get("/icons/{module}/{icon}") { serveIcon(call.parameters["module"]!!, call.parameters["icon"]!!) }
        get("/icons/{scope}/{module}/{icon}") {
            serveIcon(call.parameters["scope"] + "/" + call.parameters["module"], call.parameters["icon"]!!)
        }
        get("/resources/{path...}") {
            val asset =
                AssetPaths.join(tail("path"))?.let { declaredFiles["resources/$it"] }
                    ?: return@get call.respond(HttpStatusCode.NotFound)
            call.respondAsset(asset)
        }
        get("/plugins") {
            if (call.request.header("Accept") ==
                JSON
            ) {
                call.respondJson(KgArray())
            } else {
                call.respondText("", ContentType.Text.Html)
            }
        }
        get("/plugins/messages") { call.respondJson(KgObject()) }
        route("/library/{library}/{type}") {
            get("/{path...}") {
                val path = tail("path").joinToString("/")
                // The local library is always empty: listings are empty arrays, entries do not exist (Node-RED's
                // localfilesystem `getLibraryEntry` error, answered `400 unexpected_error` by the editor API).
                if (path.isEmpty() || path.endsWith("/")) {
                    call.respondJson(KgArray())
                } else {
                    call.respondError(
                        AdminApiException(HTTP_BAD_REQUEST, "unexpected_error", "Library Entry not found $path")
                    )
                }
            }
            get { call.respondJson(KgArray()) }
            post("/{path...}") { call.respondError(unsupported("library")) }
        }
        if ("node-red/debug" in config.nodeSets) debugViewRoutes()
        contextRoutes()
    }

    /**
     * Node-RED's context routes (`editor-api/lib/admin/index.js` + `context.js`):
     * `GET /context/global[/<key>]`, `GET /context/{node|flow}/<id>[/<key>]`, `DELETE` only with a key segment;
     * `?store=<name>`, `?keysOnly`. The key is the decoded rest of the path (Express `req.params[0]`); an empty key
     * (trailing `/`) is no key. Other paths are not routed (`404`).
     */
    private fun Route.contextRoutes() {
        get("/context/{path...}") {
            val request = contextRequest(tail("path"), keyRequired = false)
                ?: return@get call.respondCannot()
            call.handle { call.respondJson(runtime.getContext(request)) }
        }
        delete("/context/{path...}") {
            val request = contextRequest(tail("path"), keyRequired = true)
                ?: return@delete call.respondCannot()
            call.handle {
                runtime.deleteContext(request)
                call.respond(HttpStatusCode.NoContent)
            }
        }
    }

    /**
     * The Express route match: [segments] after `/context/`; with [keyRequired] (the `DELETE` routes) a key segment
     * must be present, possibly empty. Null if no context route matches.
     */
    private fun RoutingContext.contextRequest(segments: List<String>, keyRequired: Boolean): ContextRequest? {
        val scope = segments.firstOrNull() ?: return null
        val keyStart = when {
            scope == "global" -> 1
            (scope == "node" || scope == "flow") && segments.size > 1 && segments[1].isNotEmpty() -> 2
            else -> return null
        }
        if (keyRequired && segments.size <= keyStart) return null
        val query = call.request.queryParameters
        return ContextRequest(
            scope = scope,
            id = if (keyStart == 2) segments[1] else null,
            key = segments.drop(keyStart).joinToString("/").takeIf { it.isNotEmpty() },
            store = query["store"]?.takeIf { it.isNotEmpty() },
            keysOnly = query.contains("keysOnly")
        )
    }

    /**
     * The debug sidebar's pop-out window: editor assets of the debug node set that Node-RED serves from
     * `21-debug.js` (`GET /debug/view/...`). They are files of `@node-red/nodes`, so admin-api serves them.
     */
    private fun Route.debugViewRoutes() {
        val debugDir = "core/common/lib/debug"
        get("/debug/view/view.html") {
            val html = nodes.readText("$debugDir/view.html") ?: return@get call.respond(HttpStatusCode.NotFound)
            call.respondText(html.replace("<!-- INSERT-THEME-CSS -->", ""), ContentType.Text.Html)
        }
        get("/debug/view/{path...}") {
            val segments = tail("path")
            val bytes = AssetPaths.join(segments)?.let { nodes.read("$debugDir/$it") }
                ?: return@get call.respondText("Not Found", ContentType.Text.Plain, HttpStatusCode.NotFound)
            call.respondBytes(bytes, contentTypeOf(segments.last()))
        }
    }

    /**
     * Node-RED `getNodeIcons`: the `node-red` icons, then per module the icons of its sets; like `scanIconDir` only
     * `.png`/`.gif`/`.svg` files, a `.png`/`.gif` hidden by an `.svg` of the same base name.
     */
    private fun iconList() = KgObject().apply {
        this[NodeCatalog.MODULE] = strings(nodes.list("icons"))
        // one icon directory per set: the svg rule applies within a set, the module lists the union
        config.extraNodeSets.filter { it.icons.isNotEmpty() }.groupBy { it.module }.forEach { (module, sets) ->
            this[module] = strings(sets.flatMap { listedIcons(it.icons.keys) }.distinct())
        }
    }

    private fun listedIcons(icons: Collection<String>): List<String> {
        val names = icons.filter { it.substringAfterLast('.', "").lowercase() in ICON_EXTENSIONS }
        val svg = names.filter { it.endsWith(".svg", ignoreCase = true) }.toSet()
        val svgBases = svg.map { it.dropLast(EXTENSION_LENGTH) }.toSet()
        return names.filter { it in svg || it.dropLast(EXTENSION_LENGTH) !in svgBases }
    }

    private suspend fun RoutingContext.serveIcon(module: String, icon: String) {
        val safe = ".." !in icon && module.isNotEmpty()
        // Node-RED getNodeIconPath: the module's icon directories first, then the `node-red` icons
        moduleIcons[module]?.get(icon)?.takeIf { safe }?.let { return call.respondAsset(it) }
        val iconBytes = if (safe) iconFile(icon) else null
        val bytes = iconBytes
            ?: editorClient.read("public/red/images/icons/arrow-in.svg")
            ?: return call.respond(HttpStatusCode.NotFound)
        call.respondBytes(bytes, contentTypeOf(if (iconBytes != null) icon else "arrow-in.svg"))
    }

    /** Node-RED looks in the module's icon paths, then falls back to the `node-red` icons. */
    private fun iconFile(icon: String): ByteArray? = AssetPaths.join(listOf(icon))?.let { nodes.read("icons/$it") }

    /** The editor's `public/` files, then the declared files of the extra node sets (R-ADMIN-19). */
    private suspend fun RoutingContext.serveStatic(segments: List<String>) {
        val path = AssetPaths.join(segments)
        val bytes = path?.let { editorClient.read("public/$it") }
        if (bytes != null) return call.respondBytes(bytes, contentTypeOf(segments.last()))
        val asset = path?.let { declaredFiles[it] }
            ?: return call.respondCannot()
        call.respondAsset(asset)
    }

    private suspend fun ApplicationCall.respondAsset(asset: EditorAsset) =
        respondBytes(asset.bytes(), withExpressCharset(ContentType.parse(asset.contentType)))

    /**
     * Express static files and `res.sendFile` (send 0.19 / mime 1.x `charsets.lookup`): `text` types,
     * `application/javascript` and `application/json` get `; charset=UTF-8` unless a charset is given.
     */
    private fun withExpressCharset(type: ContentType): ContentType {
        val utf8 = type.contentType == "text" ||
            (type.contentType == "application" && type.contentSubtype in setOf("javascript", "json"))
        return if (utf8 && type.parameter("charset") == null) type.withParameter("charset", "UTF-8") else type
    }

    /** Content type of an editor/node file by extension; JS as Express' `mime` 1.x (`application/javascript`). */
    private fun contentTypeOf(name: String): ContentType {
        val extension = name.substringAfterLast('.').lowercase()
        val type = if (extension == "js" || extension == "mjs") {
            ContentType.Application.JavaScript
        } else {
            // without Ktor's own charset choice (it adds one to e.g. svg): only Express' rule below applies
            ContentType.defaultForFileExtension(extension).withoutParameters()
        }
        return withExpressCharset(type)
    }

    // --- settings -------------------------------------------------------------------------------------------------

    private fun Route.settingsRoutes() {
        get("/settings") {
            call.respondJson(RuntimeSettings.build(config, locales.languages, runtime.getTelemetryEnabled()))
        }
        get("/settings/user") { call.respondJson(runtime.getUserSettings()) }
        post("/settings/user") {
            call.handle {
                val body = call.receiveBody() as? KgObject ?: KgObject()
                val current = RuntimeSettings.extend(runtime.getUserSettings().deepClone() as KgObject, body)
                // The update-notification prompt answer is a runtime-wide setting, not a per-user one.
                if (current.containsKey("telemetryEnabled")) {
                    val enabled = current["telemetryEnabled"].isTruthy()
                    current.remove("telemetryEnabled")
                    runtime.setTelemetryEnabled(enabled)
                }
                runtime.saveUserSettings(current)
                call.respond(HttpStatusCode.NoContent)
            }
        }
    }

    // --- nodes ----------------------------------------------------------------------------------------------------

    private fun Route.nodeRoutes() {
        get("/nodes") {
            if (call.request.header("Accept") == JSON) {
                call.respondJson(catalog.nodeList())
            } else {
                call.respondText(catalog.allConfigs(call.language()), ContentType.Text.Html)
            }
        }
        get("/nodes/messages") {
            // Node-RED returns the catalogs of all non-core node sets, keyed by set id (their i18n namespace).
            val lang =
                call.request.queryParameters["lng"]?.takeIf { Locales.isValidLanguage(it) } ?: NodeCatalog.DEFAULT_LANG
            call.respondJson(
                KgObject().apply {
                    locales.nodeSetNamespaces.forEach { this[it] = locales.catalog(it, lang) }
                }
            )
        }
        get("/nodes/{module}") {
            call.handle {
                call.respondJson(catalog.moduleInfo(call.parameters["module"]!!) ?: throw notFound("Module not found"))
            }
        }
        get("/nodes/{module}/{set}") {
            call.handle {
                val set =
                    catalog.find(call.parameters["module"] + "/" + call.parameters["set"])
                        ?: throw notFound("Node not found")
                if (call.request.header("Accept") == JSON) {
                    call.respondJson(catalog.info(set))
                } else {
                    call.respondText(catalog.config(set, call.language()), ContentType.Text.Html)
                }
            }
        }
        get("/nodes/{module}/{set}/messages") {
            val lang =
                call.request.queryParameters["lng"]?.takeIf { Locales.isValidLanguage(it) } ?: NodeCatalog.DEFAULT_LANG
            // the i18n namespace `<module>/<set>`: empty for the core sets, whose texts are in the `node-red` namespace
            call.respondJson(locales.catalog(call.parameters["module"] + "/" + call.parameters["set"], lang))
        }
        val palette = unsupported("palette management")
        post("/nodes") { call.respondError(palette) }
        put("/nodes/{path...}") { call.respondError(palette) }
        delete("/nodes/{path...}") { call.respondError(palette) }
    }

    // --- flows ----------------------------------------------------------------------------------------------------

    private fun Route.flowRoutes() {
        get("/flows") {
            call.handle {
                val version = call.apiVersion()
                val state = runtime.getFlows()
                call.respondJson(if (version == "v1") state.flows else flowsJson(state))
            }
        }
        post("/flows") {
            call.handle {
                val version = call.apiVersion()
                val type = call.request.header("Node-RED-Deployment-Type") ?: "full"
                // read the body before taking the lock, so a slow client cannot block other deploys (ADMIN-4)
                val body = if (type == "reload") null else call.receiveBody()
                val rev = deployLock.withLock {
                    if (body == null) {
                        runtime.reloadFlows()
                    } else {
                        val request = if (version ==
                            "v1"
                        ) {
                            KgObject().apply { this["flows"] = body }
                        } else {
                            body as? KgObject ?: KgObject()
                        }
                        if (request.containsKey("rev") &&
                            runtime.getFlows().rev != (request["rev"] as? KgString)?.value
                        ) {
                            throw AdminApiException(HTTP_CONFLICT, "version_mismatch", "Error")
                        }
                        val flows = request["flows"] as? KgArray ?: throw notAnArray(request["flows"])
                        runtime.setFlows(flows, request["credentials"] as? KgObject, DeploymentType.fromHeader(type))
                    }
                }
                if (version == "v1") call.respond(HttpStatusCode.NoContent) else call.respondJson(revJson(rev))
            }
        }
        // Node-RED: GET always, POST only with runtimeState.enabled (editor-api/lib/admin/index.js)
        get("/flows/state") { call.handle { call.respondJson(runtime.getFlowState()) } }
        post("/flows/state") {
            // not routed in Node-RED unless enabled: 404 (Ktor would answer 405 next to the GET route)
            if (!config.runtimeState.enabled) {
                call.respondCannot()
                return@post
            }
            call.handle {
                val body = call.receiveBody() as? KgObject
                // `req.body.state || ""`
                val state = body?.get("state")?.takeIf { it.isTruthy() }?.toJsString() ?: ""
                call.respondJson(runtime.setFlowState(state))
            }
        }
        get("/flow/{id}") {
            call.handle {
                val flow = FlowOps.getFlow(runtime.getFlows().flows, call.parameters["id"]!!) ?: throw notFound()
                call.respondJson(flow)
            }
        }
        post("/flow") {
            call.handle {
                val body = call.receiveBody() as? KgObject ?: KgObject()
                val id = runtime.red.util.generateId()
                updateFlows { FlowOps.addFlow(it, body, id) }
                call.respondJson(KgObject().apply { this["id"] = KgString(id) })
            }
        }
        put("/flow/{id}") {
            call.handle {
                val id = call.parameters["id"]!!
                val body = call.receiveBody() as? KgObject ?: KgObject()
                updateFlows { FlowOps.updateFlow(it, id, body) ?: throw notFound() }
                call.respondJson(KgObject().apply { this["id"] = KgString(id) })
            }
        }
        delete("/flow/{id}") {
            call.handle {
                val id = call.parameters["id"]!!
                updateFlows { FlowOps.removeFlow(it, id) ?: throw notFound() }
                call.respond(HttpStatusCode.NoContent)
            }
        }
        get("/credentials/{type}/{id}") {
            call.handle {
                val type = call.parameters["type"]!!
                val stored = runtime.getNodeCredentials(call.parameters["id"]!!)
                call.respondJson(Credentials.mask(type, stored, credentialDefinitions))
            }
        }
    }

    private suspend fun updateFlows(change: (KgArray) -> KgArray) {
        deployLock.withLock {
            val updated = change(runtime.getFlows().flows)
            runtime.setFlows(updated, null, DeploymentType.FLOWS)
        }
    }

    private fun flowsJson(state: FlowsState) = KgObject().apply {
        this["flows"] = state.flows
        this["rev"] = KgString(state.rev)
    }

    private fun revJson(rev: String) = KgObject().apply { this["rev"] = KgString(rev) }

    // --- node admin routes ------------------------------------------------------------------------------------------

    private fun Route.nodeAdminRoutes() {
        for (type in runtime.nodeTypes) {
            for (adminRoute in type.adminRoutes) {
                route(adminRoute.path, HttpMethod.parse(adminRoute.method.uppercase())) {
                    handle {
                        call.handle {
                            val params = call.parameters.names().associateWith { call.parameters[it]!! }
                            val request = AdminRequest(params, call.receiveBody())
                            val response = runtime.withRuntime { adminRoute.handler(runtime.red, request) }
                            val status = HttpStatusCode.fromValue(response.status)
                            when (val body = response.body) {
                                KgUndefined -> call.respondText(status.description, ContentType.Text.Plain, status)
                                is KgString -> call.respondText(body.value, ContentType.Text.Html, status)
                                else -> call.respondJson(body, status)
                            }
                        }
                    }
                }
            }
        }
    }

    // --- helpers ----------------------------------------------------------------------------------------------------

    private suspend fun ApplicationCall.apiVersion(): String {
        val version = request.header("Node-RED-API-Version") ?: "v1"
        if (version != "v1" &&
            version != "v2"
        ) {
            throw AdminApiException(HTTP_BAD_REQUEST, "invalid_api_version", "Invalid API Version requested")
        }
        return version
    }

    /** First language of `Accept-Language` by quality, validated like Node-RED; default `en-US`. */
    private fun ApplicationCall.language(): String {
        val header = request.header("Accept-Language") ?: return NodeCatalog.DEFAULT_LANG
        val lang = header.split(',').mapNotNull { part ->
            val pieces = part.trim().split(';')
            val tag = pieces[0].trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val q =
                pieces.drop(1).firstNotNullOfOrNull { p ->
                    p.trim().takeIf { it.startsWith("q=") }?.substring(2)?.toDoubleOrNull()
                }
                    ?: 1.0
            tag to q
        }.filter { it.second > 0 }.maxByOrNull { it.second }?.first ?: NodeCatalog.DEFAULT_LANG
        return if (Locales.isValidLanguage(lang)) lang else NodeCatalog.DEFAULT_LANG
    }

    /**
     * Express `bodyParser.json()` + `urlencoded()`: unparsable or missing bodies become `{}`; bodies larger than
     * [AdminConfig.apiMaxLength] are rejected with `413` before they are read completely.
     */
    private suspend fun ApplicationCall.receiveBody(): KgValue {
        val limit = config.apiMaxLength
        if ((request.contentLength() ?: 0L) > limit) throw tooLarge()
        val bytes = receiveChannel().readRemaining(limit + 1).readBytes()
        if (bytes.size > limit) throw tooLarge()
        val text = bytes.decodeToString()
        if (text.isBlank()) return KgObject()
        val type = request.contentType()
        return when {
            type.match(ContentType.Application.Json) -> try {
                KgJson.parse(text)
            } catch (e: KgJsonException) {
                throw AdminApiException(HTTP_BAD_REQUEST, "unexpected_error", e.message ?: "Invalid JSON", e)
            }

            type.match(ContentType.Application.FormUrlEncoded) -> KgObject().apply {
                text.split('&').filter { it.isNotEmpty() }.forEach { pair ->
                    val key = pair.substringBefore('=').decodeURLQueryComponent(plusIsSpace = true)
                    this[key] = KgString(pair.substringAfter('=', "").decodeURLQueryComponent(plusIsSpace = true))
                }
            }

            else -> KgObject()
        }
    }

    private suspend fun ApplicationCall.handle(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: AdminApiException) {
            respondError(e)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            respondError(
                AdminApiException(
                    HTTP_BAD_REQUEST,
                    "unexpected_error",
                    e.message?.takeIf { it.isNotEmpty() } ?: e.toString()
                )
            )
        }
    }

    private suspend fun ApplicationCall.respondError(e: AdminApiException) {
        respondJson(
            KgObject().apply {
                this["code"] = KgString(e.code)
                this["message"] = KgString(e.message ?: "Error")
            },
            HttpStatusCode.fromValue(e.status)
        )
    }

    /** The TypeError Node-RED's `parseConfig` fails with for flows that are not an array (`config.forEach(...)`). */
    private fun notAnArray(flows: KgValue) = IllegalArgumentException(
        when (flows) {
            KgUndefined -> "Cannot read properties of undefined (reading 'forEach')"
            KgNull -> "Cannot read properties of null (reading 'forEach')"
            else -> "config.forEach is not a function"
        }
    )

    private fun tooLarge() =
        AdminApiException(HTTP_PAYLOAD_TOO_LARGE, "request_entity_too_large", "request entity too large")

    private fun notFound(message: String = "Error") = AdminApiException(HTTP_NOT_FOUND, "not_found", message)

    private fun unsupported(feature: String) = AdminApiException(
        HTTP_BAD_REQUEST,
        "unsupported",
        "unsupported: $feature"
    )

    private fun strings(values: List<String>) = KgArray(values.mapTo(mutableListOf()) { KgString(it) })

    companion object {
        private const val JSON = "application/json"
        private const val RESOURCES_ROUTE = "resources/**"
        private const val HTTP_BAD_REQUEST = 400
        private const val HTTP_NOT_FOUND = 404
        private const val HTTP_CONFLICT = 409
        private const val HTTP_PAYLOAD_TOO_LARGE = 413
        private const val CLOSE_TIMEOUT_MS = 1000L
        private const val EXTENSION_LENGTH = 4 // ".svg", ".png", ".gif"
        private val ICON_EXTENSIONS = setOf("png", "gif", "svg")
    }
}

/** Express `res.json`: `application/json; charset=utf-8`. */
internal suspend fun ApplicationCall.respondJson(value: KgValue, status: HttpStatusCode = HttpStatusCode.OK) {
    respondText(KgJson.stringify(value), JSON_UTF8, status)
}

private val JSON_UTF8 = ContentType.Application.Json.withParameter("charset", "utf-8")

/**
 * Express' final handler for an unrouted request (`finalhandler` 1.x without an error): `404` with its HTML page
 * `Cannot <METHOD> <path>` (raw path without the query, HTML-escaped).
 */
internal suspend fun ApplicationCall.respondCannot() {
    val message = "Cannot ${request.httpMethod.value} ${request.path()}"
    // finalhandler's headers: the page reflects the request path
    response.headers.append("Content-Security-Policy", "default-src 'none'")
    response.headers.append("X-Content-Type-Options", "nosniff")
    respondText(
        expressErrorPage(message),
        ContentType.Text.Html.withParameter("charset", "utf-8"),
        HttpStatusCode.NotFound
    )
}

internal fun expressErrorPage(message: String): String {
    val body = message.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        .replace("'", "&#39;")
    return "<!DOCTYPE html>\n<html lang=\"en\">\n<head>\n<meta charset=\"utf-8\">\n<title>Error</title>\n</head>\n" +
        "<body>\n<pre>$body</pre>\n</body>\n</html>\n"
}
