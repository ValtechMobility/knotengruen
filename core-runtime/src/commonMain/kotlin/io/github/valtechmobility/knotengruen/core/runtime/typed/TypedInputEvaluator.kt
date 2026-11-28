// detekt: port of Node-RED util.evaluateNodeProperty; control flow mirrors the upstream code
@file:Suppress("CyclomaticComplexMethod")

package io.github.valtechmobility.knotengruen.core.runtime.typed

import io.github.valtechmobility.knotengruen.core.model.JsRegExp
import io.github.valtechmobility.knotengruen.core.model.JsTypeError
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgBuffer
import io.github.valtechmobility.knotengruen.core.model.KgDate
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgOpaque
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgUtil
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.KnotengruenClock
import io.github.valtechmobility.knotengruen.core.model.KnotengruenTimeZone
import io.github.valtechmobility.knotengruen.core.model.NodeContext
import io.github.valtechmobility.knotengruen.core.model.UnsupportedFeatureException
import io.github.valtechmobility.knotengruen.core.model.formatIsoDate
import io.github.valtechmobility.knotengruen.core.model.isTruthy
import io.github.valtechmobility.knotengruen.core.model.jsUtcOffsetMinutes
import io.github.valtechmobility.knotengruen.core.model.toJsNumber
import io.github.valtechmobility.knotengruen.core.model.toJsString
import io.github.valtechmobility.knotengruen.core.runtime.EnvSource
import io.github.valtechmobility.knotengruen.core.runtime.env.evaluateEnvProperty

/** An error with a Node-RED error `code` (Node-RED `createError(code, message)`). */
public class CodedException(public val code: String, message: String) : Exception(message)

/** The `node` argument of Node-RED's `evaluateNodeProperty`. */
public interface PropertyScope {
    /** `util.getSetting(node, name)`. */
    public fun getSetting(name: String): KgValue

    /** `node.context()`, or null if the node has none (`node.context` is not a function). */
    public val context: NodeContext?
}

/**
 * Port of Node-RED's `util.evaluateNodeProperty` (5.0.8, docs/project/node-red-runtime-reference.md §3) for all typed
 * input types: `str`, `num`, `json`, `re` ([JsRegExp] in a [KgOpaque]), `date` (now as number; `object` →
 * [KgDate]; `iso`; otherwise a moment format via [MomentFormat]), `bin`, `msg`, `flow`, `global`, `bool`, `env`;
 * `jsonata` throws [UnsupportedFeatureException]; other types (`cred`, `node`, `conf-type`, unknown) return the
 * value unchanged. A null [PropertyScope] means "no node": `env` then reads [processEnv] and `flow`/`global`
 * return the value.
 */
public class TypedInputEvaluator(
    private val clock: KnotengruenClock = KnotengruenClock.System,
    private val timeZone: KnotengruenTimeZone = KnotengruenTimeZone.systemDefault(),
    private val processEnv: EnvSource = EnvSource.Empty,
) {
    /** Evaluates [value] of [type]; `flow`/`global` read the node's context. */
    public suspend fun evaluate(value: KgValue, type: String, scope: PropertyScope?, msg: KgObject?): KgValue {
        if ((type == "flow" || type == "global") && scope != null) {
            val parts = KgUtil.parseContextStore(value.toJsString())
            val key = if (parts.key.contains(
                    "[msg"
                )
            ) {
                KgUtil.normalisePropertyExpressionToString(parts.key, msg)
            } else {
                parts.key
            }
            val context = scope.context ?: throw JsTypeError("node.context is not a function")
            return (if (type == "flow") context.flow else context.global).get(key, parts.store)
        }
        return evaluateSync(value, type, scope, msg)
    }

    /**
     * Evaluates every type except context reads: `flow`/`global` with a [scope] fail like Node-RED's fake env
     * node (`node.context is not a function`) if it has no context, or must use [evaluate].
     */
    public fun evaluateSync(value: KgValue, type: String, scope: PropertyScope?, msg: KgObject?): KgValue =
        when (type) {
            "str" -> KgString(value.toJsString())

            "num" -> KgNumber(value.toJsNumber())

            "json" -> KgJson.parse(value.toJsString())

            "re" -> KgOpaque(JsRegExp.compile(value.toJsString()))

            "date" -> date(value)

            "bin" -> bin(value)

            "msg" -> if (msg != null) KgUtil.getMessageProperty(msg, value.toJsString()) else value

            "flow", "global" -> when {
                scope == null -> value
                scope.context == null -> throw JsTypeError("node.context is not a function")
                else -> throw IllegalStateException("context properties need the suspending evaluate()")
            }

            "bool" -> KgBool(
                value.toJsString().let { it.length == TRUE_LENGTH && it.equals("true", ignoreCase = true) }
            )

            "jsonata" -> throw UnsupportedFeatureException("jsonata")

            "env" -> evaluateEnvProperty(value.toJsString()) { name ->
                scope?.getSetting(name) ?: processEnv[name]?.let { KgString(it) } ?: KgUndefined
            }

            else -> value
        }

    private fun date(value: KgValue): KgValue {
        val now = clock.nowMillis().toDouble()
        return when {
            !value.isTruthy() -> KgNumber(now)
            value == KgString("object") -> KgDate(now)
            value == KgString("iso") -> KgString(formatIsoDate(now))
            else -> KgString(MomentFormat.format(now, jsUtcOffsetMinutes(now, timeZone), value.toJsString()))
        }
    }

    private fun bin(value: KgValue): KgBuffer = when (val data = KgJson.parse(value.toJsString())) {
        is KgArray -> KgBuffer(ByteArray(data.size) { toUint8(data.items[it]) })
        is KgString -> KgUtil.ensureBuffer(data)
        else -> throw CodedException("INVALID_BUFFER_DATA", "Not string or array")
    }

    /** Typed-array element conversion (ToNumber, then modulo 2^8; NaN/Infinity → 0). */
    private fun toUint8(v: KgValue): Byte {
        val d = v.toJsNumber()
        if (d.isNaN() || d.isInfinite()) return 0
        return (d.toLong() and BYTE_MASK.toLong()).toByte()
    }
}

private const val TRUE_LENGTH = 4
private const val BYTE_MASK = 0xFF
