// detekt: port of Node.js util.inspect: its layout constants and branch structure;
// numbers and control flow mirror the upstream code
@file:Suppress("CyclomaticComplexMethod", "LongMethod", "MagicNumber", "NestedBlockDepth")

package io.github.valtechmobility.knotengruen.core.model

/**
 * Port of the subset of Node.js `util.inspect` (defaults: `breakLength` 80, `compact` 3, no colors) for the value
 * types of [KgValue]: primitives, strings, arrays (incl. grouping of long arrays), objects, Buffers, Dates,
 * circular references, errors (their stack) and the `depth` limit. Used by the debug node (console and status
 * output) and the subflow status node.
 */
public class JsInspect private constructor(private val depth: Int) {
    private var indentationLvl = 0
    private var currentDepth = 0
    private val seen = mutableListOf<KgValue>()
    private val circular = mutableListOf<KgValue>()

    private fun formatValue(value: KgValue, recurseTimes: Int): String = when (value) {
        KgUndefined -> "undefined"

        KgNull -> "null"

        is KgBool -> value.value.toString()

        is KgNumber -> if (value.value == 0.0 && 1.0 / value.value < 0) "-0" else formatJsNumber(value.value)

        is KgString -> formatString(value.value)

        is KgDate -> if (value.epochMillis.isNaN()) "Invalid Date" else formatIsoDate(value.epochMillis)

        is KgOpaque -> when (val o = value.value) {
            is Throwable -> jsErrorStack(o)
            is Function<*> -> "[Function (anonymous)]"
            else -> o.toString()
        }

        is KgBuffer -> formatBuffer(value)

        is KgArray, is KgObject -> formatContainer(value, recurseTimes)
    }

    private fun formatString(s: String): String {
        // long multi-line strings are split into lines joined by " +\n"
        if (s.length > MIN_LINE_WIDTH && s.length > BREAK_LENGTH - indentationLvl - 4) {
            val lines = Regex("(?<=\n)").split(s).filter { it.isNotEmpty() }
            if (lines.size > 1) return lines.joinToString(" +\n${" ".repeat(indentationLvl + 2)}") { quote(it) }
        }
        return quote(s)
    }

    private fun formatBuffer(b: KgBuffer): String {
        val shown = b.bytes.take(MAX_BUFFER_BYTES).joinToString(" ") {
            (it.toInt() and 0xff).toString(16).padStart(2, '0')
        }
        val more = b.bytes.size - MAX_BUFFER_BYTES
        val text = if (more > 0) "$shown ... $more more byte${if (more > 1) "s" else ""}" else shown
        return if (text.isEmpty()) "<Buffer >" else "<Buffer $text>"
    }

    private fun formatContainer(value: KgValue, recurseTimes: Int): String {
        if (seen.any { it === value }) {
            var index = circular.indexOfFirst { it === value }
            if (index < 0) {
                circular += value
                index = circular.size - 1
            }
            return "[Circular *${index + 1}]"
        }
        val isArray = value is KgArray
        if (recurseTimes > depth) return if (isArray) "[Array]" else "[Object]"
        val nextRecurse = recurseTimes + 1
        seen += value
        currentDepth = nextRecurse
        val output = mutableListOf<String>()
        if (value is KgArray) {
            val shown = minOf(value.size, MAX_ARRAY_LENGTH)
            for (i in 0 until shown) {
                indentationLvl += 2
                output += formatValue(value.items[i], nextRecurse)
                indentationLvl -= 2
            }
            if (value.size >
                shown
            ) {
                output += "... ${value.size - shown} more item${if (value.size - shown > 1) "s" else ""}"
            }
        } else if (value is KgObject) {
            value.entries().forEach { (k, v) ->
                indentationLvl += 2
                val str = formatValue(v, nextRecurse)
                indentationLvl -= 2
                output += "${formatKey(k)}: $str"
            }
        }
        seen.removeAt(seen.size - 1)
        val braces = if (isArray) "[" to "]" else "{" to "}"
        if (output.isEmpty()) return braces.first + braces.second
        var result = reduceToSingleString(output, braces, isArray, nextRecurse, value)
        val index = circular.indexOfFirst { it === value }
        if (index >= 0) result = "<ref *${index + 1}> $result"
        return result
    }

    private fun reduceToSingleString(
        input: List<String>,
        braces: Pair<String, String>,
        isArray: Boolean,
        recurseTimes: Int,
        value: KgValue,
    ): String {
        var output = input
        val entries = output.size
        if (isArray && entries > 6) output = groupArrayElements(output, value as KgArray)
        if (currentDepth - recurseTimes < COMPACT && entries == output.size) {
            val start = output.size + indentationLvl + braces.first.length + 10
            if (isBelowBreakLength(output, start)) {
                val joined = output.joinToString(", ")
                if ('\n' !in joined) return "${braces.first} $joined ${braces.second}"
            }
        }
        val indentation = "\n" + " ".repeat(indentationLvl)
        return "${braces.first}$indentation  ${output.joinToString(",$indentation  ")}$indentation${braces.second}"
    }

    private fun isBelowBreakLength(output: List<String>, start: Int): Boolean {
        var total = output.size + start
        if (total + output.size > BREAK_LENGTH) return false
        for (o in output) {
            total += o.length
            if (total > BREAK_LENGTH) return false
        }
        return true
    }

    /** Port of Node's `groupArrayElements`: lays out many short array entries in aligned columns. */
    private fun groupArrayElements(output: List<String>, value: KgArray): List<String> {
        var totalLength = 0
        var maxLength = 0
        var i = 0
        var outputLength = output.size
        if (MAX_ARRAY_LENGTH < output.size) outputLength-- // "... more items" entry
        val separatorSpace = 2
        val dataLen = IntArray(outputLength)
        while (i < outputLength) {
            val len = output[i].length
            dataLen[i] = len
            totalLength += len + separatorSpace
            if (maxLength < len) maxLength = len
            i++
        }
        val actualMax = maxLength + separatorSpace
        if (actualMax * 3 + indentationLvl < BREAK_LENGTH &&
            (totalLength.toDouble() / actualMax > 5 || maxLength <= 6)
        ) {
            val averageBias = kotlin.math.sqrt(actualMax - totalLength.toDouble() / output.size)
            val biasedMax = maxOf(actualMax - 3 - averageBias, 1.0)
            val columns = minOf(
                kotlin.math.round(kotlin.math.sqrt(APPROX_CHARS_HEIGHT * biasedMax * outputLength) / biasedMax).toInt(),
                (BREAK_LENGTH - indentationLvl) / actualMax,
                COMPACT * 4,
                15
            )
            if (columns <= 1) return output
            val tmp = mutableListOf<String>()
            val maxLineLength = IntArray(columns)
            for (c in 0 until columns) {
                var lineLength = 0
                var j = c
                while (j < outputLength) {
                    if (dataLen[j] > lineLength) lineLength = dataLen[j]
                    j += columns
                }
                maxLineLength[c] = lineLength + separatorSpace
            }
            // like Node: only the shown entries (incl. the "more items" slot) decide between padStart and padEnd
            val padStart = value.items.take(output.size).all { it is KgNumber }
            var start = 0
            while (start < outputLength) {
                val max = minOf(start + columns, outputLength)
                val line = StringBuilder()
                var j = start
                while (j < max - 1) {
                    val padding = maxLineLength[j - start] + output[j].length - dataLen[j]
                    val cell = "${output[j]}, "
                    line.append(if (padStart) cell.padStart(padding) else cell.padEnd(padding))
                    j++
                }
                if (padStart) {
                    val padding = maxLineLength[j - start] + output[j].length - dataLen[j] - separatorSpace
                    line.append(output[j].padStart(padding))
                } else {
                    line.append(output[j])
                }
                tmp += line.toString()
                start += columns
            }
            if (outputLength < output.size) tmp += output[outputLength]
            return tmp
        }
        return output
    }

    public companion object {
        private const val BREAK_LENGTH = 80
        private const val COMPACT = 3
        private const val MIN_LINE_WIDTH = 16
        private const val APPROX_CHARS_HEIGHT = 2.5
        private const val MAX_ARRAY_LENGTH = 100
        private const val MAX_BUFFER_BYTES = 50
        private val identifier = Regex("^[a-zA-Z_][a-zA-Z_0-9]*$")

        /** `util.inspect(value, {depth})`. */
        public fun inspect(value: KgValue, depth: Int = 2): String = JsInspect(depth).formatValue(value, 0)

        private fun formatKey(key: String) = if (identifier.matches(key)) key else quote(key)

        /** Node's `strEscape`: single quotes unless the string contains them (then `"` or backticks). */
        private fun quote(s: String): String {
            val q = when {
                '\'' !in s -> '\''
                '"' !in s -> '"'
                '`' !in s && "\${" !in s -> '`'
                else -> '\''
            }
            val b = StringBuilder().append(q)
            for (c in s) {
                when {
                    c == q || c == '\\' -> b.append('\\').append(c)
                    c == '\n' -> b.append("\\n")
                    c == '\t' -> b.append("\\t")
                    c == '\r' -> b.append("\\r")
                    c == '\b' -> b.append("\\b")
                    c == '\u000C' -> b.append("\\f")
                    c == '\u000B' -> b.append("\\v")
                    c < ' ' || c == '\u007F' -> b.append("\\x").append(c.code.toString(16).uppercase().padStart(2, '0'))
                    else -> b.append(c)
                }
            }
            return b.append(q).toString()
        }
    }
}
