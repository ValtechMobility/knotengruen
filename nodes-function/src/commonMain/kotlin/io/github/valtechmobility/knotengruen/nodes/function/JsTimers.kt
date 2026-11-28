package io.github.valtechmobility.knotengruen.nodes.function

import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.toJsNumber
import io.github.valtechmobility.knotengruen.core.model.toJsString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.ceil

/** Node.js `TIMEOUT_MAX` (2^31 - 1 ms). */
private const val TIMEOUT_MAX = 2_147_483_647.0

/**
 * The delay Node.js really uses for `setTimeout(fn, ms)`/`setInterval(fn, ms)`: the value is coerced to a number,
 * and anything not in `1..TIMEOUT_MAX` (NaN, 0, negative, too large) becomes 1 ms. Fractions round up to the next
 * millisecond tick.
 */
internal fun jsTimerDelay(ms: Double): Long = if (ms >= 1 && ms <= TIMEOUT_MAX) ceil(ms).toLong() else 1L

internal fun jsTimerDelay(ms: KgValue): Long = jsTimerDelay(ms.toJsNumber())

/** `setTimeout(block, ms)` on [this] scope (cancel the job for `clearTimeout`). */
internal fun CoroutineScope.jsSetTimeout(ms: Double, block: suspend () -> Unit): Job = launch {
    delay(jsTimerDelay(ms))
    block()
}

/** `setInterval(block, ms)` on [this] scope (cancel the job for `clearInterval`). */
internal fun CoroutineScope.jsSetInterval(ms: Double, block: suspend () -> Unit): Job = launch {
    val period = jsTimerDelay(ms)
    while (true) {
        delay(period)
        block()
    }
}

private val parseFloatPrefix = Regex("""^[+-]?(?:Infinity|(?:\d+\.?\d*|\.\d+)(?:[eE][+-]?\d+)?)""")

/** JS `parseFloat(value)`: the longest numeric prefix of `String(value)` after leading whitespace, else NaN. */
internal fun jsParseFloat(value: KgValue): Double {
    if (value is KgNumber) return value.value
    val text = value.toJsString().trimStart { it.isWhitespace() || it == '\uFEFF' }
    val match = parseFloatPrefix.find(text)?.value ?: return Double.NaN
    return when (match.trimStart('+', '-')) {
        "Infinity" -> if (match.startsWith("-")) Double.NEGATIVE_INFINITY else Double.POSITIVE_INFINITY
        else -> match.toDouble()
    }
}
