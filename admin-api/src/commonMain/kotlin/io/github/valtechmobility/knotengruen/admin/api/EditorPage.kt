// detekt: editor page assembly following editor-api/lib/editor; FNV-1a constants;
// numbers and control flow mirror the upstream code
@file:Suppress("CyclomaticComplexMethod", "LoopWithTooManyJumpStatements", "MagicNumber", "NestedBlockDepth")

package io.github.valtechmobility.knotengruen.admin.api

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.isTruthy
import io.github.valtechmobility.knotengruen.core.model.toJsString

/** The editor page (`GET /`) and theme (`GET /theme`), Node-RED `editor-api/lib/editor/ui.js` + `theme.js` defaults. */
internal class EditorPage(private val config: AdminConfig) {
    /** Node-RED derives this from sha1(version-instanceId); any stable per-instance value serves the same purpose. */
    val cacheBuster: String = fnv1a64("${config.version}-${config.instanceId}").take(12)

    private val template: String? by lazy { config.editorClient.readText("templates/index.mst") }

    /** The theme context (`GET /theme`). */
    fun themeContext(): KgObject = KgObject().apply {
        this["page"] = obj(
            "title" to KgString("Node-RED"),
            "favicon" to KgString("favicon.ico"),
            "tabicon" to obj("icon" to KgString("red/images/node-red-icon-black.svg"), "colour" to KgString("#8f0000"))
        )
        this["header"] = obj("title" to KgString("Node-RED"), "image" to KgString("red/images/node-red-icon.svg"))
        this["asset"] = obj(
            "red" to KgString("red/red.min.js"),
            "main" to KgString("red/main.min.js"),
            "vendorMonaco" to KgString("vendor/monaco/monaco-bootstrap.js"),
            "vendorAce" to KgString("")
        )
        this["themes"] = KgArray()
    }

    /** The rendered `templates/index.mst`, or null if the editor package is missing. */
    fun index(): String? {
        val context = themeContext().apply { this["cacheBuster"] = KgString(cacheBuster) }
        return template?.let { Mustache.render(it, context) }
    }

    private fun obj(vararg entries: Pair<String, KgValue>) = KgObject().apply {
        entries.forEach { (k, v) -> this[k] = v }
    }
}

/** The subset of Mustache used by the editor template: variables, triple mustaches, sections with standalone lines. */
internal object Mustache {
    private val TAG = Regex("\\{\\{(\\{?)\\s*([#/^]?)\\s*([^}]*?)\\s*\\}?\\}\\}")

    fun render(template: String, context: KgValue): String = renderPart(template, listOf(context))

    private fun renderPart(template: String, stack: List<KgValue>): String {
        val out = StringBuilder()
        var pos = 0
        while (true) {
            val match = TAG.find(template, pos) ?: break
            val (triple, kind, name) = match.destructured
            out.append(template, pos, match.range.first)
            when (kind) {
                "#", "^" -> {
                    val open = standalone(template, match.range)
                    val close = findClose(template, name, open.last + 1)
                        ?: throw IllegalArgumentException("unclosed section: $name")
                    val closeRange = standalone(template, close)
                    trimLineStart(out, match.range.first, open.first)
                    val body = template.substring(open.last + 1, closeRange.first)
                    val value = lookup(stack, name)
                    if (kind == "^") {
                        if (!value.isTruthy() ||
                            (value is KgArray && value.size == 0)
                        ) {
                            out.append(renderPart(body, stack))
                        }
                    } else if (value is KgArray) {
                        value.items.forEach { out.append(renderPart(body, stack + it)) }
                    } else if (value.isTruthy()) {
                        out.append(renderPart(body, stack + value))
                    }
                    pos = closeRange.last + 1
                    continue
                }

                else -> {
                    val value = lookup(stack, name)
                    val text = if (value == KgUndefined ||
                        value == io.github.valtechmobility.knotengruen.core.model.KgNull
                    ) {
                        ""
                    } else {
                        value.toJsString()
                    }
                    out.append(if (triple == "{") text else escape(text))
                }
            }
            pos = match.range.last + 1
        }
        out.append(template, pos, template.length)
        return out.toString()
    }

    private fun findClose(template: String, name: String, from: Int): IntRange? {
        var depth = 0
        var pos = from
        while (true) {
            val match = TAG.find(template, pos) ?: return null
            val (_, kind, tagName) = match.destructured
            if (tagName == name && (kind == "#" || kind == "^")) depth++
            if (tagName == name && kind == "/") {
                if (depth == 0) return match.range
                depth--
            }
            pos = match.range.last + 1
        }
    }

    /** Extends a tag range to its whole line if the tag stands alone on that line (Mustache "standalone" rule). */
    private fun standalone(template: String, range: IntRange): IntRange {
        val lineStart = template.lastIndexOf('\n', range.first - 1) + 1
        var lineEnd = template.indexOf('\n', range.last + 1).let { if (it < 0) template.length else it }
        val before = template.substring(lineStart, range.first)
        val after = template.substring(range.last + 1, lineEnd)
        if (before.isNotBlank() || after.isNotBlank()) return range
        if (lineEnd < template.length) lineEnd++ // include the newline
        return lineStart until lineEnd
    }

    /** Removes the already-copied indentation before a standalone opening tag. */
    private fun trimLineStart(out: StringBuilder, tagStart: Int, removedFrom: Int) {
        val indent = tagStart - removedFrom
        if (indent > 0) out.setLength(out.length - indent)
    }

    private fun lookup(stack: List<KgValue>, name: String): KgValue {
        if (name == ".") return stack.last()
        val parts = name.split(".")
        for (scope in stack.asReversed()) {
            var value: KgValue = (scope as? KgObject)?.takeIf { it.containsKey(parts[0]) } ?: continue
            for (part in parts) value = (value as? KgObject)?.get(part) ?: KgUndefined
            return value
        }
        return KgUndefined
    }

    private fun escape(text: String) = buildString {
        for (c in text) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                '/' -> append("&#x2F;")
                '`' -> append("&#x60;")
                '=' -> append("&#x3D;")
                else -> append(c)
            }
        }
    }
}

/** FNV-1a 64-bit over UTF-16 code units, as lowercase hex. */
internal fun fnv1a64(text: String): String {
    var hash = -0x340d631b7bdddcdbL // 0xcbf29ce484222325
    for (c in text) {
        hash = hash xor c.code.toLong()
        hash *= 0x100000001b3L
    }
    return hash.toULong().toString(16).padStart(16, '0')
}
