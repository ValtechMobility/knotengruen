// detekt: port of ECMAScript Number::toString (fixed exponent ranges);
// numbers and control flow mirror the upstream code
@file:Suppress("MagicNumber")

package io.github.valtechmobility.knotengruen.core.model

/**
 * Formats a double exactly like JavaScript's `Number.prototype.toString()` (ECMA-262 Number::toString).
 *
 * The shortest round-trip digits come from the platform-independent [shortestDigits] (Android ART's
 * `Double.toString` is not shortest), then they are laid out according to the ECMAScript rules.
 */
public fun formatJsNumber(d: Double): String {
    if (d.isNaN()) return "NaN"
    if (d == 0.0) return "0"
    if (d.isInfinite()) return if (d > 0) "Infinity" else "-Infinity"
    val sign = if (d < 0) "-" else ""
    val (digits, n) = shortestDigits(kotlin.math.abs(d))
    val k = digits.length
    val body = when {
        n in k..21 -> digits + "0".repeat(n - k)

        n in 1..21 -> digits.substring(0, n) + "." + digits.substring(n)

        n in -5..0 -> "0." + "0".repeat(-n) + digits

        else -> {
            val e = n - 1
            val exp = if (e >= 0) "e+$e" else "e$e"
            if (k == 1) digits + exp else digits[0] + "." + digits.substring(1) + exp
        }
    }
    return sign + body
}
