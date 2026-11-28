package io.github.valtechmobility.knotengruen.core.model

/** A segment of a normalised property expression: an object key or an array index. */
public sealed class PathPart {
    public data class Key(val name: String) : PathPart()
    public data class Index(val index: Int) : PathPart()
}

/** Error with Node-RED code `INVALID_EXPR`. */
public class InvalidExpressionException(message: String) : Exception(message) {
    public val code: String = "INVALID_EXPR"
}

/**
 * Message/object property access, ported from Node-RED util.js (see docs/project/node-red-runtime-reference.md §3).
 * Delegates to [KgUtil]; a nested `[msg.x]` reference without [msg] is mapped to its JS property key
 * (e.g. `"msg,x"`), exactly as JS would coerce the nested parts array when used as a key.
 */
public object MessageProperty {
    /** `normalisePropertyExpression(expr, msg)`; nested `[msg.x]` refs are resolved against [msg] when given. */
    public fun normalise(expr: String, msg: KgObject? = null): List<PathPart> =
        KgUtil.normalisePropertyExpression(expr, msg).map { it.toPathPart() }

    /** Canonical string form (`normalisePropertyExpression(expr, msg, true)`). */
    public fun normaliseToString(expr: String, msg: KgObject? = null): String =
        KgUtil.normalisePropertyExpressionToString(expr, msg)

    /** `getMessageProperty`: strips a leading `msg.`; a missing parent throws like a JS TypeError. */
    public fun get(msg: KgValue, expr: String): KgValue = KgUtil.getMessageProperty(msg, expr)

    /** `setMessageProperty`; [KgUndefined] deletes; returns false if the path cannot be set. */
    public fun set(msg: KgValue, expr: String, value: KgValue, createMissing: Boolean = value != KgUndefined): Boolean =
        KgUtil.setMessageProperty(msg, expr, value, createMissing)
}
