package io.github.valtechmobility.knotengruen.nodes.function

import io.github.valtechmobility.knotengruen.core.model.JsRegExp
import io.github.valtechmobility.knotengruen.core.model.JsTypeError
import io.github.valtechmobility.knotengruen.core.model.KgDate
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgOpaque
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.toJsNumber
import io.github.valtechmobility.knotengruen.core.model.toJsString
import kotlin.math.floor

/* JS operator semantics needed by switch/change/range that core-model does not provide. */

/** JS `Math.round`: rounds half up (towards +∞), keeping -0 for values in [-0.5, -0]. */
internal fun jsRound(x: Double): Double {
    if (x.isNaN() || x.isInfinite()) return x
    val f = floor(x)
    val r = if (x - f >= HALF) f + 1 else f
    return if (r == 0.0 && (x < 0 || 1 / x < 0)) NEGATIVE_ZERO else r
}

/** ToPrimitive with hint "number" (Dates become their time value, other objects their string form). */
private fun KgValue.toPrimitiveNumberHint(): KgValue = when (this) {
    KgUndefined, KgNull, is io.github.valtechmobility.knotengruen.core.model.KgBool, is KgNumber, is KgString -> this
    is KgDate -> KgNumber(epochMillis)
    else -> KgString(toJsString())
}

/** JS IsLessThan(a, b); null means "undefined" (a NaN was involved). */
private fun lessThan(a: KgValue, b: KgValue): Boolean? {
    val pa = a.toPrimitiveNumberHint()
    val pb = b.toPrimitiveNumberHint()
    if (pa is KgString && pb is KgString) return pa.value < pb.value
    val na = pa.toJsNumber()
    val nb = pb.toJsNumber()
    if (na.isNaN() || nb.isNaN()) return null
    return na < nb
}

/** JS `a < b`. */
internal fun jsLt(a: KgValue, b: KgValue): Boolean = lessThan(a, b) == true

/** JS `a > b`. */
internal fun jsGt(a: KgValue, b: KgValue): Boolean = lessThan(b, a) == true

/** JS `a <= b`. */
internal fun jsLte(a: KgValue, b: KgValue): Boolean = lessThan(b, a) == false

/** JS `a >= b`. */
internal fun jsGte(a: KgValue, b: KgValue): Boolean = lessThan(a, b) == false

/** JS `obj[key]` where `obj` may be nullish (throws a [JsTypeError] like V8). */
internal fun jsProperty(obj: KgValue, key: String): KgValue = when (obj) {
    KgUndefined, KgNull -> throw JsTypeError("Cannot read properties of ${obj.toJsString()} (reading '$key')")
    is KgObject -> obj[key]
    else -> KgUndefined
}

/** The source of a JS RegExp value (typed input `re` yields a [KgOpaque] holding a [JsRegExp]); null otherwise. */
internal fun regExpSourceOf(value: KgValue): String? = ((value as? KgOpaque)?.value as? JsRegExp)?.source

private const val HALF = 0.5

private const val NEGATIVE_ZERO = -0.0
