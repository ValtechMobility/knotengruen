package io.github.valtechmobility.knotengruen.core.model

/**
 * JS `err.name` of an exception: `TypeError`/`RangeError`/`SyntaxError` for the JS error types (JSON parse errors
 * ([KgJsonException]) are `SyntaxError` like `JSON.parse`'s), else `Error`.
 */
public fun jsErrorName(e: Throwable): String = when (e) {
    is JsTypeError -> "TypeError"
    is JsRangeError -> "RangeError"
    is JsSyntaxError, is KgJsonException -> "SyntaxError"
    is JsError -> e.name
    else -> "Error"
}

/** JS `Error.prototype.toString()`: `"<name>: <message>"`, or just the name without a message. */
public fun jsErrorToString(e: Throwable): String =
    e.message?.takeIf { it.isNotEmpty() }?.let { "${jsErrorName(e)}: $it" } ?: jsErrorName(e)

/** A JS-like `error.stack`: the [jsErrorToString] line followed by the Kotlin stack frames. */
public fun jsErrorStack(e: Throwable): String =
    (listOf(jsErrorToString(e)) + e.stackTraceToString().lines().drop(1).filter { it.isNotBlank() }).joinToString("\n")

/**
 * A JS `Error` with the own properties Node-RED copies from an error into `msg.error` (Flow `handleError`): [name]
 * for `err.toString()`, [code] and [jsCause], e.g. got's `RequestError` with `code: "ECONNREFUSED"` and
 * `cause: {errno, code, syscall, address, port}`.
 */
public open class JsError(
    message: String,
    public val name: String = "Error",
    public val code: String? = null,
    public val jsCause: KgValue = KgUndefined,
) : Exception(message) {
    /** JS `err.toString()`. */
    override fun toString(): String = jsErrorToString(this)
}
