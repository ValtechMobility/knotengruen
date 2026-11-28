// detekt: port of Node-RED 80-template.js; control flow mirrors the upstream code
@file:Suppress("LoopWithTooManyJumpStatements")

package io.github.valtechmobility.knotengruen.nodes.function

import io.github.valtechmobility.knotengruen.core.model.ContextScope
import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.JsTypeError
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgUtil
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.MessageProperty
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.invoke
import io.github.valtechmobility.knotengruen.core.model.isTruthy
import io.github.valtechmobility.knotengruen.core.model.jsTypeOf
import io.github.valtechmobility.knotengruen.core.model.looseEquals
import io.github.valtechmobility.knotengruen.core.model.toJsString
import io.github.valtechmobility.knotengruen.mustache.Mustache
import io.github.valtechmobility.knotengruen.mustache.MustacheContext
import io.github.valtechmobility.knotengruen.mustache.MustacheToken
import io.github.valtechmobility.knotengruen.mustache.ViewContext
import kotlin.coroutines.cancellation.CancellationException

/**
 * The `template` node (Node-RED 5.0.8 `80-template.js`): renders a mustache (or plain) template against the
 * message plus `flow.x` / `global[store].x` / `env.X` values and writes the result (string, parsed JSON or
 * parsed YAML) to a message property or to flow/global context.
 *
 * Quirks kept (D10): templates containing partials (`{{>x}}`) fail with "tokens.forEach is not a function";
 * JSON output escapes backslashes and control characters of top-level message strings only; a `fieldType`
 * other than msg/flow/global neither sends nor calls done. YAML output supports a flat subset ([YamlSubset]).
 */
public class TemplateNode(env: NodeEnv) : KgNode(env) {
    /** `80-template.js` assigns `this.name = n.name`: an empty (or non-string) name is kept as configured. */
    override val nodeName: KgValue get() = config["name"]

    private val field = config["field"].takeIf { it.isTruthy() }?.toJsString() ?: "payload"
    private val template: KgValue = config["template"]
    private val syntax = config["syntax"].takeIf { it.isTruthy() }?.toJsString() ?: "mustache"
    private val fieldType = config["fieldType"].takeIf { it.isTruthy() }?.toJsString() ?: "msg"
    private val outputFormat = config["output"].takeIf { it.isTruthy() }?.toJsString() ?: "str"

    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        try {
            var template = template
            if (msg.containsKey("template") && (template.looseEquals(KgString("")) || template == KgNull)) {
                template = msg["template"]
            }
            val value = if (syntax == "mustache") render(template, msg) else template
            output(msg, value, send, done)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            done(e.message ?: e.toString())
        }
    }

    private suspend fun render(template: KgValue, msg: KgObject): KgValue {
        if (template !is KgString) {
            // mustache.js: truthy non-strings fail while scanning, falsy ones in render's type check
            if (template.isTruthy()) throw JsTypeError("this.tail.search is not a function")
            val type = template.jsTypeOf() // typeStr(): arrays are truthy, so never "array" here
            throw JsTypeError(
                "Invalid template! Template should be a \"string\" but \"$type\" was given as the first argument " +
                    "for mustache#render(template, view, partials)"
            )
        }
        val parsed = Mustache.parse(template.value)
        // 80-template.js `extractTokens` recurses into token[4], which for partials is the indentation string
        if (containsPartial(parsed.tokens)) throw JsTypeError("tokens.forEach is not a function")
        val resolved = mutableMapOf<String, KgValue>()
        for (name in parsed.tagNames()) {
            val envName = parseEnv(name)
            if (envName != null) {
                resolved[name] = red.util.evaluateNodeProperty(KgString(envName), "env", this, null)
                continue
            }
            val ctx = parseContext(name) ?: continue
            resolved[name] = scope(ctx.type).get(ctx.field, ctx.store)
        }
        return KgString(parsed.render(TemplateNodeContext(msg, null, outputFormat == "json", resolved)))
    }

    private fun containsPartial(tokens: List<MustacheToken>): Boolean =
        tokens.any { it.kind == MustacheToken.Kind.PARTIAL || containsPartial(it.children) }

    private fun scope(type: String): ContextScope = if (type == "flow") context.flow else context.global

    private suspend fun output(msg: KgObject, rendered: KgValue, send: Send, done: Done) {
        var value = rendered
        if (outputFormat == "json") value = KgJson.parse(value.toJsString())
        if (outputFormat == "yaml") value = YamlSubset.load(value.toJsString())
        when (fieldType) {
            "msg" -> {
                MessageProperty.set(msg, field, value)
                send(msg)
                done()
            }

            "flow", "global" -> {
                val key = KgUtil.parseContextStore(field)
                try {
                    scope(fieldType).set(key.key, value, key.store)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    done(e)
                    return
                }
                send(msg)
                done()
            }
        }
    }

    /**
     * Node-RED's `NodeContext`: msg first (JSON-escaped in JSON mode), then pre-resolved context/env tokens, else "".
     */
    private class TemplateNodeContext(
        msg: KgValue,
        parent: ViewContext?,
        private val escapeStrings: Boolean,
        private val resolved: Map<String, KgValue>,
    ) : MustacheContext {
        private val msgContext = ViewContext(msg, parent)

        override fun lookup(name: String): KgValue {
            val value = msgContext.lookup(name)
            if (value != KgUndefined) {
                if (escapeStrings && value is KgString) {
                    return KgString(
                        value.value.replace("\\", "\\\\").replace("\n", "\\n").replace("\t", "\\t")
                            .replace("\r", "\\r").replace("\u000c", "\\f").replace("\b", "\\b")
                    )
                }
                return value
            }
            if (parseEnv(name) != null || parseContext(name) != null) return resolved[name] ?: KgUndefined
            return KgString("")
        }

        // like 80-template.js, pushed contexts never escape strings
        override fun push(view: KgValue): MustacheContext = TemplateNodeContext(view, msgContext, false, resolved)
    }

    private class ContextRef(val type: String, val store: String?, val field: String)

    public companion object {
        public val type: NodeType = NodeType("template", "node-red/template") { TemplateNode(it) }

        private val contextPattern = Regex("^(flow|global)(\\[(\\w+)\\])?\\.(.+)")
        private val envPattern = Regex("^env\\.(.+)")

        private fun parseEnv(key: String): String? = envPattern.find(key)?.groupValues?.get(1)

        private fun parseContext(key: String): ContextRef? {
            val m = contextPattern.find(key) ?: return null
            // `(match[3] === '') ? "default" : match[3]`: an absent store is undefined (the default store)
            return ContextRef(m.groupValues[1], m.groups[STORE_GROUP]?.value, m.groupValues[KEY_GROUP])
        }
    }
}

private const val STORE_GROUP = 3
private const val KEY_GROUP = 4
