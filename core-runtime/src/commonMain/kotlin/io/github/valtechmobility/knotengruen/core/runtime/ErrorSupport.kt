package io.github.valtechmobility.knotengruen.core.runtime

import io.github.valtechmobility.knotengruen.core.model.InvalidExpressionException
import io.github.valtechmobility.knotengruen.core.model.JsError
import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.isTruthy
import io.github.valtechmobility.knotengruen.core.model.jsErrorToString
import io.github.valtechmobility.knotengruen.core.model.toJsString

/**
 * JS `logMessage.toString()` for values passed to `node.error`: strings as-is, [KgValue]s via `String(v)`,
 * [Throwable]s like a JS `Error` ([jsErrorToString]).
 * Kotlin nodes should pass a String where the JS node passes a string, and throw where it passes an `Error`.
 */
public fun errorMessageOf(error: Any): String = when (error) {
    is String -> error
    is KgValue -> error.toJsString()
    is Throwable -> jsErrorToString(error)
    else -> error.toString()
}

/** `code` of an error, if it has one (Node-RED copies own `code` properties into `msg.error.code`). */
internal fun errorCodeOf(error: Any): String? = when (error) {
    is InvalidExpressionException -> error.code
    is JsError -> error.code
    is io.github.valtechmobility.knotengruen.core.runtime.typed.CodedException -> error.code
    else -> null
}

/** `cause` of an error, if it has one (Node-RED copies it into `msg.error.cause`). */
internal fun errorCauseOf(error: Any): KgValue? = (error as? JsError)?.jsCause?.takeIf { it != KgUndefined }

/** JS truthiness of a `done(err)` argument. */
internal fun isTruthyError(error: Any?): Boolean = when (error) {
    null -> false
    is KgBool -> error.value
    is KgValue -> error.isTruthy()
    is String -> error.isNotEmpty()
    is Boolean -> error
    else -> true
}
