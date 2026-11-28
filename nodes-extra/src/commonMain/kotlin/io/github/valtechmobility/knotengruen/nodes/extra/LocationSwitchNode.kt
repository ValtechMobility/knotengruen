package io.github.valtechmobility.knotengruen.nodes.extra

import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeStatus
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.invoke
import io.github.valtechmobility.knotengruen.core.model.toJsString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * `location_switch` (R-EXTRA-13..16): routes each message by the current position from [provider] — not by a message
 * property. Rules (`{t, v}`) are evaluated in order; the first matching one gets the unchanged message on its output,
 * no match sends nothing. `inside` rules match inside the polygons of their GeoJSON value ([GeoJsonAreas], parsed once
 * here), `else` always matches, any other type never matches (warned at start). Malformed GeoJSON is reported at start
 * (error per rule, red status) and makes its rule never match; non-polygon geometries are skipped with a warning.
 *
 * Every message runs in its own coroutine (see [KgNode]); a fair [Mutex] makes lookups and sends happen in arrival
 * order even while the provider suspends. The input coroutines run in the node scope, so closing the node cancels a
 * pending lookup and the messages waiting behind it.
 */
public class LocationSwitchNode internal constructor(env: NodeEnv, private val provider: LocationProvider) :
    KgNode(env) {
    private val rules: List<Rule> = parseRules()
    private val order = Mutex()

    private sealed interface Rule {
        class Inside(val areas: GeoJsonAreas) : Rule
        data object Otherwise : Rule
        data object Never : Rule
    }

    private fun parseRules(): List<Rule> {
        val configured = (config["rules"] as? KgArray)?.items.orEmpty()
        var invalid = false
        val rules = configured.mapIndexed { index, item ->
            val rule = item as? KgObject ?: KgObject()
            val number = index + 1
            when (val t = rule["t"]) {
                KgString(INSIDE) -> GeoJsonAreas.parse(rule["v"]).fold(
                    onSuccess = { areas ->
                        if (areas.ignored.isNotEmpty()) {
                            val counts = areas.ignored.groupingBy { it }.eachCount().entries
                            val geometries = counts.joinToString { (type, count) -> "$count $type" }
                            warn(
                                red.t(
                                    "$NS:location_switch.errors.ignored-geometries",
                                    ruleOf(
                                        number,
                                        "geometries" to geometries
                                    )
                                )
                            )
                        }
                        if (areas.outOfRange) {
                            warn(red.t("$NS:location_switch.errors.out-of-range", ruleOf(number)))
                        }
                        Rule.Inside(areas)
                    },
                    onFailure = {
                        invalid = true
                        val detail = (it as? GeoJsonAreas.MalformedGeoJson)
                            ?.let { e -> red.t("$NS:location_switch.geojson.${e.key}", e.params) } ?: it.message
                        error(red.t("$NS:location_switch.errors.invalid-geojson", ruleOf(number, "error" to detail)))
                        Rule.Never
                    }
                )

                KgString(OTHERWISE) -> Rule.Otherwise

                else -> {
                    warn(
                        red.t("$NS:location_switch.errors.unknown-rule-type", ruleOf(number, "type" to t.toJsString()))
                    )
                    Rule.Never
                }
            }
        }
        if (invalid) {
            status(
                NodeStatus(fill = "red", shape = "ring", text = red.t("$NS:location_switch.status.invalid-rules"))
            )
        }
        return rules
    }

    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        order.withLock {
            val location = try {
                provider.getLocation()
            } catch (e: CancellationException) {
                // the node closing cancels the lookup; a provider's own cancellation (e.g. `withTimeout`, a cancelled
                // platform task) is a failure like any other
                currentCoroutineContext().ensureActive()
                done(e)
                return
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) { // any provider failure goes to catch nodes
                done(e)
                return
            }
            if (location == null || !location.isValid()) {
                val position = location?.toString() ?: red.t("$NS:location_switch.debug.no-fix")
                debug(red.t("$NS:location_switch.debug.no-position", mapOf("position" to position)))
            } else {
                val index = rules.indexOfFirst { rule ->
                    when (rule) {
                        is Rule.Inside -> rule.areas.contains(location.lat, location.lng)
                        Rule.Otherwise -> true
                        Rule.Never -> false
                    }
                }
                sendOnOutput(rules.size, index, msg, send)
            }
            done()
        }
    }

    private fun Location.isValid(): Boolean = lat in -MAX_LAT..MAX_LAT && lng in -MAX_LNG..MAX_LNG

    public companion object {
        /** Type name. */
        public const val TYPE: String = "location_switch"

        private const val INSIDE = "inside"
        private const val NS = ExtraNodes.LOCATION_SWITCH_ID
        private const val OTHERWISE = "else"
        private const val MAX_LAT = 90.0
        private const val MAX_LNG = 180.0

        /** The node type reading positions from [provider]; without one the nodes fail to start (R-EXTRA-13). */
        internal fun type(provider: LocationProvider?): NodeType =
            NodeType(TYPE, ExtraNodes.LOCATION_SWITCH_ID) { env ->
                LocationSwitchNode(
                    env,
                    provider ?: throw IllegalStateException(env.red.t("$NS:location_switch.errors.no-provider"))
                )
            }
    }
}
