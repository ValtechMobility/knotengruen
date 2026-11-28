package io.github.valtechmobility.knotengruen.core.model

import java.time.DateTimeException
import java.time.Instant
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import java.util.TimeZone

// Shared by the jvm and android compilations (srcDir in build.gradle.kts): java.time is on Android since API 26, the
// library's minSdk (kotlinx-datetime used the same java.time rules before).

private const val MS_PER_SECOND = 1000L

/** Rules of a `java.time` zone; the long name comes from `java.util.TimeZone` (what JS shows, in English). */
private class JavaZoneRules(private val zone: ZoneId) : TimeZoneRules {
    // normalized(): `UTC+01:00`, `GMT-3` become offsets, which java.util.TimeZone names `GMT+01:00` (not GMT)
    private val legacy: TimeZone by lazy { TimeZone.getTimeZone(zone.normalized()) }

    override fun offsetMillisAt(epochMillis: Long): Long =
        zone.rules.getOffset(Instant.ofEpochMilli(epochMillis)).totalSeconds * MS_PER_SECOND

    override fun longName(epochMillis: Long): String? =
        legacy.getDisplayName(legacy.inDaylightTime(Date(epochMillis)), TimeZone.LONG, Locale.US)
}

internal actual fun platformTimeZone(id: String): KnotengruenTimeZone? = try {
    KnotengruenTimeZone(id, JavaZoneRules(ZoneId.of(id)))
} catch (ignored: DateTimeException) {
    null
}

internal actual fun platformSystemTimeZone(): KnotengruenTimeZone {
    val zone = ZoneId.systemDefault()
    return KnotengruenTimeZone(zone.id, JavaZoneRules(zone))
}

internal actual fun platformCurrentTimeMillis(): Long = System.currentTimeMillis()
