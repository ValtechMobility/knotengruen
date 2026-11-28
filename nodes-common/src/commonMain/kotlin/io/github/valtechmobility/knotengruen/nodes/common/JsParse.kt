package io.github.valtechmobility.knotengruen.nodes.common

private val floatPrefix = Regex("""^[+-]?(Infinity|(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?)""")

/** JS `parseFloat`: parses the longest numeric prefix after leading whitespace, NaN if there is none. */
internal fun jsParseFloat(s: String): Double {
    val m = floatPrefix.find(s.trimStart()) ?: return Double.NaN
    val t = m.value
    return when {
        t.endsWith("Infinity") -> if (t.startsWith("-")) Double.NEGATIVE_INFINITY else Double.POSITIVE_INFINITY
        else -> t.toDouble()
    }
}
