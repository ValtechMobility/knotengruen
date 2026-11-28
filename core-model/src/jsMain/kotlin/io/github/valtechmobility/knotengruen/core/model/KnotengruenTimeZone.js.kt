package io.github.valtechmobility.knotengruen.core.model

import kotlin.js.Date
import kotlin.math.floor
import kotlin.math.roundToLong

// Kotlin/JS: the process zone through JS `Date` (exactly what Node-RED's `Date` sees), fixed offsets parsed
// in common code, named zones through `Intl.DateTimeFormat` (Node.js ships full ICU).

@JsName("Intl")
@Suppress("UnusedPrivateProperty", "UnusedParameter") // external declaration: parameters describe the JS API
private external object JsIntl {
    class DateTimeFormat(locales: String, options: dynamic) {
        fun formatToParts(date: Date): Array<dynamic>

        fun resolvedOptions(): dynamic
    }
}

private const val MS_PER_MINUTE = 60_000.0
private const val MS_PER_SECOND = 1000L
private const val MS_PER_DAY = 86_400_000L
private const val MS_PER_HOUR = 3_600_000L
private const val MS_PER_MINUTE_LONG = 60_000L
private const val HOURS_PER_DAY = 24

/** Intl's long zone name (what V8's `Date.prototype.toString()` shows); [intlZone] null = the process zone. */
private fun intlLongName(epochMillis: Long, intlZone: String?): String? {
    val options: dynamic = js("({})")
    options.timeZoneName = "long"
    if (intlZone != null) options.timeZone = intlZone
    return try {
        JsIntl.DateTimeFormat("en-US", options).formatToParts(Date(epochMillis.toDouble()))
            .firstOrNull { it.type == "timeZoneName" }?.value as String?
    } catch (ignored: Throwable) {
        null
    }
}

/** The process zone: JS `Date`'s local time (`getTimezoneOffset`, full DST rules of `TZ` / the OS setting). */
private object SystemZoneRules : TimeZoneRules {
    override fun offsetMillisAt(epochMillis: Long): Long =
        (-Date(epochMillis.toDouble()).getTimezoneOffset() * MS_PER_MINUTE).roundToLong()

    override fun longName(epochMillis: Long): String? = intlLongName(epochMillis, null)
}

private class FixedOffsetRules(private val id: String, offsetSeconds: Int) : TimeZoneRules {
    private val offsetMillis = offsetSeconds * MS_PER_SECOND

    override fun offsetMillisAt(epochMillis: Long): Long = offsetMillis

    // Intl knows UTC/GMT (and on newer Node.js offset ids); otherwise no name
    override fun longName(epochMillis: Long): String? = intlLongName(epochMillis, if (id == "Z") "UTC" else id)
}

/** A named zone: the offset is the difference between the zone's local fields from `Intl` and UTC. */
private class IntlZoneRules(private val id: String, private val format: JsIntl.DateTimeFormat) : TimeZoneRules {
    override fun offsetMillisAt(epochMillis: Long): Long {
        val seconds = floor(epochMillis.toDouble() / MS_PER_SECOND).toLong() * MS_PER_SECOND
        val parts = format.formatToParts(Date(seconds.toDouble()))
        fun part(type: String): Int = (parts.first { it.type == type }.value as String).toInt()
        val yearOfEra = part("year")
        val bc = parts.any { it.type == "era" && (it.value as String).startsWith("B") }
        val year = if (bc) 1 - yearOfEra else yearOfEra
        // some ICU versions report midnight as hour 24 even with h23
        val hour = part("hour") % HOURS_PER_DAY
        val local = daysFromCivil(year.toLong(), part("month"), part("day")) * MS_PER_DAY + hour * MS_PER_HOUR +
            part("minute") * MS_PER_MINUTE_LONG + part("second") * MS_PER_SECOND
        return local - seconds
    }

    override fun longName(epochMillis: Long): String? = intlLongName(epochMillis, id)
}

/** A formatter giving the local fields of zone [id], or null if Intl does not know the zone (RangeError). */
private fun intlFormat(id: String): JsIntl.DateTimeFormat? {
    val options: dynamic = js("({})")
    options.timeZone = id
    options.hourCycle = "h23"
    options.era = "short"
    options.year = "numeric"
    options.month = "numeric"
    options.day = "numeric"
    options.hour = "numeric"
    options.minute = "numeric"
    options.second = "numeric"
    return try {
        JsIntl.DateTimeFormat("en-US", options)
    } catch (ignored: Throwable) {
        null
    }
}

/** Process zone id from Intl (e.g. `Europe/Berlin`), `SYSTEM` if Intl has none. */
private fun systemZoneId(): String = try {
    JsIntl.DateTimeFormat("en-US", js("({})")).resolvedOptions().timeZone as String? ?: "SYSTEM"
} catch (ignored: Throwable) {
    "SYSTEM"
}

internal actual fun platformTimeZone(id: String): KnotengruenTimeZone? {
    if (id == "SYSTEM") return KnotengruenTimeZone(id, SystemZoneRules)
    parseFixedOffsetSeconds(id)?.let { return KnotengruenTimeZone(id, FixedOffsetRules(id, it)) }
    // Intl also accepts some offset spellings java.time rejects: only region-like ids go to Intl
    if (id.isEmpty() || id[0] == '+' || id[0] == '-') return null
    return intlFormat(id)?.let { KnotengruenTimeZone(id, IntlZoneRules(id, it)) }
}

internal actual fun platformSystemTimeZone(): KnotengruenTimeZone = KnotengruenTimeZone(systemZoneId(), SystemZoneRules)

internal actual fun platformCurrentTimeMillis(): Long = Date.now().toLong()
