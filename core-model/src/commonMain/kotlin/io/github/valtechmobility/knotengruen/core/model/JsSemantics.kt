// detekt: JS abstract operations (ToNumber, ToString): char codes and radices from the spec;
// numbers and control flow mirror the upstream code
@file:Suppress("CyclomaticComplexMethod", "MagicNumber")

package io.github.valtechmobility.knotengruen.core.model

/** JS `typeof`. */
public fun KgValue.jsTypeOf(): String = when (this) {
    KgUndefined -> "undefined"
    is KgBool -> "boolean"
    is KgNumber -> "number"
    is KgString -> "string"
    else -> "object"
}

/** JS ToBoolean. */
public fun KgValue.isTruthy(): Boolean = when (this) {
    KgUndefined, KgNull -> false
    is KgBool -> value
    is KgNumber -> !(value == 0.0 || value.isNaN())
    is KgString -> value.isNotEmpty()
    else -> true
}

/** JS `String(value)`. */
public fun KgValue.toJsString(): String = when (this) {
    KgUndefined -> "undefined"
    KgNull -> "null"
    is KgBool -> value.toString()
    is KgNumber -> formatJsNumber(value)
    is KgString -> value
    is KgArray -> items.joinToString(",") { if (it == KgNull || it == KgUndefined) "" else it.toJsString() }
    is KgBuffer -> bytes.decodeToString()
    is KgDate -> formatJsDateString(epochMillis)
    is KgOpaque -> if (value is JsRegExp) value.toString() else "[object Object]"
    is KgObject -> "[object Object]"
}

/** JS `Number(value)`. */
public fun KgValue.toJsNumber(): Double = when (this) {
    KgUndefined -> Double.NaN
    KgNull -> 0.0
    is KgBool -> if (value) 1.0 else 0.0
    is KgNumber -> value
    is KgString -> stringToJsNumber(value)
    is KgDate -> epochMillis
    else -> stringToJsNumber(toJsString())
}

private val decimalLiteral = Regex("""[+-]?(?:\d+\.?\d*|\.\d+)(?:[eE][+-]?\d+)?""")
private val radixLiteral = Regex("""0([xXoObB])([0-9a-fA-F]+)""")

private fun isJsWhitespace(c: Char) = c.isWhitespace() || c == '\uFEFF' || c == '\u00A0'

/** JS StringToNumber. */
public fun stringToJsNumber(s: String): Double {
    val t = s.trim(::isJsWhitespace)
    if (t.isEmpty()) return 0.0
    when (t) {
        "Infinity", "+Infinity" -> return Double.POSITIVE_INFINITY
        "-Infinity" -> return Double.NEGATIVE_INFINITY
    }
    radixLiteral.matchEntire(t)?.let { m ->
        val radix = when (m.groupValues[1].lowercase()) {
            "x" -> 16
            "o" -> 8
            else -> 2
        }
        return m.groupValues[2].fold(0.0) { acc, c ->
            val digit = c.digitToIntOrNull(radix) ?: return Double.NaN
            acc * radix + digit
        }
    }
    return if (decimalLiteral.matches(t)) t.toDouble() else Double.NaN
}

/** JS `===`. */
public fun KgValue.strictEquals(other: KgValue): Boolean = when {
    this is KgNumber && other is KgNumber -> value == other.value
    this is KgString && other is KgString -> value == other.value
    this is KgBool && other is KgBool -> value == other.value
    this is KgDate || other is KgDate -> this === other
    else -> this === other
}

/** JS `==` (IsLooselyEqual). */
public fun KgValue.looseEquals(other: KgValue): Boolean {
    val a = this
    val b = other
    if (a.jsTypeOf() == b.jsTypeOf() && a.isPrimitive() == b.isPrimitive()) return a.strictEquals(b)
    if ((a == KgNull || a == KgUndefined) && (b == KgNull || b == KgUndefined)) return true
    if (a == KgNull || a == KgUndefined || b == KgNull || b == KgUndefined) return false
    if (a is KgNumber && b is KgString) return a.value == b.toJsNumber()
    if (a is KgString && b is KgNumber) return a.toJsNumber() == b.value
    if (a is KgBool) return KgNumber(a.toJsNumber()).looseEquals(b)
    if (b is KgBool) return a.looseEquals(KgNumber(b.toJsNumber()))
    if (!a.isPrimitive() && b.isPrimitive()) return a.toPrimitive().looseEquals(b)
    if (a.isPrimitive() && !b.isPrimitive()) return a.looseEquals(b.toPrimitive())
    return false
}

private fun KgValue.isPrimitive() = when (this) {
    KgUndefined, KgNull, is KgBool, is KgNumber, is KgString -> true
    else -> false
}

private fun KgValue.toPrimitive(): KgValue = KgString(toJsString())

/** JS `Date.prototype.toISOString()` for the given epoch milliseconds. */
public fun formatIsoDate(epochMillis: Double): String {
    val ms = epochMillis.toLong()
    val days = ms.floorDiv(86_400_000L)
    val msOfDay = ms.mod(86_400_000L)
    // civil_from_days (H. Hinnant)
    val z = days + 719468
    val era = z.floorDiv(146097L)
    val doe = z - era * 146097
    val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153
    val day = doy - (153 * mp + 2) / 5 + 1
    val month = if (mp < 10) mp + 3 else mp - 9
    val year = yoe + era * 400 + if (month <= 2) 1 else 0
    fun p(v: Long, w: Int) = v.toString().padStart(w, '0')
    val yearText = if (year in 0..9999) p(year, 4) else (if (year < 0) "-" else "+") + p(kotlin.math.abs(year), 6)
    return "$yearText-${p(month, 2)}-${p(day, 2)}T${p(msOfDay / 3_600_000, 2)}:${p(msOfDay / 60_000 % 60, 2)}:" +
        "${p(msOfDay / 1000 % 60, 2)}.${p(msOfDay % 1000, 3)}Z"
}
