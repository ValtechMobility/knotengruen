package io.github.valtechmobility.knotengruen.nodes.extra

import io.github.valtechmobility.knotengruen.core.model.JsDateFields
import io.github.valtechmobility.knotengruen.core.model.KnotengruenTimeZone
import io.github.valtechmobility.knotengruen.core.model.jsDateFields
import io.github.valtechmobility.knotengruen.core.model.jsDateMillis

private val LOCAL = Regex("""^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})(?::(\d{2})(?:\.(\d{1,9}))?)?$""")

/** Epoch millis of an ISO local date-time `YYYY-MM-DDTHH:mm[:ss[.fraction]]` in [zone] (fraction cut to millis). */
internal fun localMillis(text: String, zone: KnotengruenTimeZone = KnotengruenTimeZone.UTC): Long {
    val parts = LOCAL.matchEntire(text)?.groupValues?.drop(1) ?: error("not a local date-time: $text")
    val (year, month, day, hour, minute) = parts.take(5).map { it.toInt() }
    val second = parts[5].ifEmpty { "0" }.toInt()
    val millis = parts[6].padEnd(3, '0').take(3).toInt()
    return jsDateMillis(year, month, day, hour, minute, second, millis, zone).toLong()
}

/** The calendar fields of an ISO local date-time `YYYY-MM-DDTHH:mm[:ss[.fraction]]`. */
internal fun localFields(text: String): JsDateFields =
    jsDateFields(localMillis(text).toDouble(), KnotengruenTimeZone.UTC)
