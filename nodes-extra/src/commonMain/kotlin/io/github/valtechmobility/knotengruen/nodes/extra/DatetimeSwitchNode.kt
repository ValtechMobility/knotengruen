package io.github.valtechmobility.knotengruen.nodes.extra

import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.KnotengruenTimeZone
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeStatus
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.invoke
import io.github.valtechmobility.knotengruen.core.model.jsDateFields
import io.github.valtechmobility.knotengruen.core.model.toJsString

/**
 * `datetime_switch` (R-EXTRA-6..11): routes each message by the current local time of [timeZone] (null: the system time
 * zone at each message, so a device time-zone change takes effect at once) read from the runtime's clock (`Red.clock`)
 * — not by a message property. Rules (`{t, v, v2}`) are evaluated in order; the first matching one gets the unchanged
 * message on its output, no match sends nothing. `btwn` rules match between two partial ISO values ([DateTimeRange]),
 * `else` always matches, any other type never matches (warned at start). Invalid values are reported at start (error
 * per value, red status) and make their rule never match. Rule value types (`vt`, `v2t`, legacy `vt2`) and the
 * switch-node leftovers `property`, `propertyType`, `checkall`, `repair` are ignored.
 */
public class DatetimeSwitchNode internal constructor(
    env: NodeEnv,
    private val timeZone: KnotengruenTimeZone?,
) : KgNode(env) {
    private val rules: List<Rule> = parseRules()

    private sealed interface Rule {
        data class Between(val start: PartialDateTime?, val end: PartialDateTime?) : Rule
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
                KgString(BETWEEN) -> {
                    val bounds = listOf(rule["v"], rule["v2"]).map { value ->
                        runCatching { DateTimeRange.parse(text(value)) }.onFailure {
                            invalid = true
                            error(
                                red.t(
                                    "$NS:datetime_switch.errors.invalid-datetime",
                                    ruleOf(
                                        number,
                                        "value" to text(value)
                                    )
                                )
                            )
                        }
                    }
                    if (bounds.any { it.isFailure }) {
                        Rule.Never
                    } else {
                        Rule.Between(bounds[0].getOrNull(), bounds[1].getOrNull()).also {
                            if (DateTimeRange.startAfterEnd(it.start, it.end)) {
                                warn(red.t("$NS:datetime_switch.errors.start-after-end", ruleOf(number)))
                            }
                        }
                    }
                }

                KgString(OTHERWISE) -> Rule.Otherwise

                else -> {
                    warn(
                        red.t("$NS:datetime_switch.errors.unknown-rule-type", ruleOf(number, "type" to t.toJsString()))
                    )
                    Rule.Never
                }
            }
        }
        if (invalid) {
            status(
                NodeStatus(fill = "red", shape = "ring", text = red.t("$NS:datetime_switch.status.invalid-rules"))
            )
        }
        return rules
    }

    /** A bound's text: missing/null is an open bound, anything else is parsed as its JS string. */
    private fun text(value: KgValue): String = when (value) {
        KgUndefined, KgNull -> ""
        else -> value.toJsString()
    }

    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        val now = jsDateFields(red.clock.nowMillis().toDouble(), timeZone ?: KnotengruenTimeZone.systemDefault())
        val index = rules.indexOfFirst { rule ->
            when (rule) {
                is Rule.Between -> DateTimeRange.matches(now, rule.start, rule.end)
                Rule.Otherwise -> true
                Rule.Never -> false
            }
        }
        sendOnOutput(rules.size, index, msg, send)
        done()
    }

    public companion object {
        /** Type name. */
        public const val TYPE: String = "datetime_switch"

        private const val BETWEEN = "btwn"
        private const val NS = ExtraNodes.DATETIME_SWITCH_ID
        private const val OTHERWISE = "else"

        /** The node type reading the runtime's clock in [timeZone] (null: the system time zone at each message). */
        internal fun type(timeZone: KnotengruenTimeZone?): NodeType =
            NodeType(TYPE, ExtraNodes.DATETIME_SWITCH_ID) { DatetimeSwitchNode(it, timeZone) }
    }
}
