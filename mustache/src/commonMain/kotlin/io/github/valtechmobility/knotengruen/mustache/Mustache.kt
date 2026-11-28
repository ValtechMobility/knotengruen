package io.github.valtechmobility.knotengruen.mustache

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.isTruthy
import io.github.valtechmobility.knotengruen.core.model.toJsString

/** A template syntax error; messages match mustache.js 4.2.0 (e.g. "Unclosed tag at 9"). */
public class MustacheException(message: String) : Exception(message)

/** Resolves a partial by name; `null` renders nothing (mustache.js `partials` object or function). */
public typealias MustachePartials = (name: String) -> String?

/**
 * Pure-Kotlin port of mustache.js 4.2.0 (the version bundled with Node-RED 5.0.8), rendering against
 * [KgValue] views. Lambdas (function values) are not supported since the value model has no functions.
 */
public object Mustache {
    /** Parses [template] (mustache.js `Mustache.parse`); throws [MustacheException] on syntax errors. */
    public fun parse(template: String): MustacheTemplate = MustacheTemplate(template, parseTemplate(template))

    /** mustache.js `Mustache.render(template, view, partials)`. */
    public fun render(template: String, view: KgValue, partials: MustachePartials? = null): String =
        parse(template).render(view, partials)

    /** Renders with a custom context, e.g. the template node's lookup hook. */
    public fun render(template: String, context: MustacheContext, partials: MustachePartials? = null): String =
        parse(template).render(context, partials)

    /** mustache.js `escapeHtml`. */
    public fun escapeHtml(string: String): String {
        val out = StringBuilder(string.length)
        for (c in string) {
            when (c) {
                '&' -> out.append("&amp;")
                '<' -> out.append("&lt;")
                '>' -> out.append("&gt;")
                '"' -> out.append("&quot;")
                '\'' -> out.append("&#39;")
                '/' -> out.append("&#x2F;")
                '`' -> out.append("&#x60;")
                '=' -> out.append("&#x3D;")
                else -> out.append(c)
            }
        }
        return out.toString()
    }
}

/** A parsed template; rendering it repeatedly avoids re-parsing (mustache.js caches parsed templates). */
public class MustacheTemplate internal constructor(public val source: String, public val tokens: List<MustacheToken>) {
    /**
     * The values of all non-text tokens, recursing into sections, in first-seen order — like
     * `extractTokens` in `80-template.js`. Note: that function also recurses into a partial token's
     * 5th element (its indentation string) and therefore throws in Node-RED for templates containing
     * partials; reproducing that is up to the template node.
     */
    public fun tagNames(): Set<String> = LinkedHashSet<String>().also { collectNames(tokens, it) }

    private fun collectNames(tokens: List<MustacheToken>, into: MutableSet<String>) {
        for (token in tokens) {
            if (token.kind == MustacheToken.Kind.TEXT) continue
            into.add(token.value)
            collectNames(token.children, into)
        }
    }

    public fun render(view: KgValue, partials: MustachePartials? = null): String = render(ViewContext(view), partials)

    public fun render(context: MustacheContext, partials: MustachePartials? = null): String =
        Renderer(partials).renderTokens(tokens, context)
}

private class Renderer(private val partials: MustachePartials?) {
    fun renderTokens(tokens: List<MustacheToken>, context: MustacheContext): String {
        val buffer = StringBuilder()
        for (token in tokens) {
            val value = when (token.kind) {
                MustacheToken.Kind.SECTION -> renderSection(token, context)

                MustacheToken.Kind.INVERTED -> renderInverted(token, context)

                MustacheToken.Kind.PARTIAL -> renderPartial(token, context)

                MustacheToken.Kind.UNESCAPED -> context.lookup(token.value).takeUnless { it.isNullish() }?.toJsString()

                MustacheToken.Kind.NAME ->
                    context.lookup(token.value).takeUnless {
                        it.isNullish()
                    }?.let { Mustache.escapeHtml(it.toJsString()) }

                MustacheToken.Kind.TEXT -> token.value

                else -> null
            }
            if (value != null) buffer.append(value)
        }
        return buffer.toString()
    }

    private fun renderSection(token: MustacheToken, context: MustacheContext): String? {
        val value = context.lookup(token.value)
        if (!value.isTruthy()) return null
        return when (value) {
            is KgArray -> buildString {
                // iterate by index like JS, so the length is read once but items are read live
                val length = value.size
                for (j in 0 until length) append(renderTokens(token.children, context.push(value[j])))
            }

            is KgBool -> renderTokens(token.children, context)

            else -> renderTokens(token.children, context.push(value))
        }
    }

    private fun renderInverted(token: MustacheToken, context: MustacheContext): String? {
        val value = context.lookup(token.value)
        return if (!value.isTruthy() || (value is KgArray && value.size == 0)) {
            renderTokens(token.children, context)
        } else {
            null
        }
    }

    private fun renderPartial(token: MustacheToken, context: MustacheContext): String? {
        val partial = partials?.invoke(token.value) ?: return null
        val indented = if (token.tagIndex == 0 && token.indentation.isNotEmpty()) {
            indentPartial(partial, token.indentation, token.lineHasNonSpace)
        } else {
            partial
        }
        return renderTokens(parseTemplate(indented), context)
    }

    private fun indentPartial(partial: String, indentation: String, lineHasNonSpace: Boolean): String {
        val filtered = indentation.filter { it == ' ' || it == '\t' }
        return partial.split('\n').mapIndexed { i, line ->
            if (line.isNotEmpty() && (i > 0 || !lineHasNonSpace)) filtered + line else line
        }.joinToString("\n")
    }
}

private fun KgValue.isNullish() = this == KgNull || this == KgUndefined
