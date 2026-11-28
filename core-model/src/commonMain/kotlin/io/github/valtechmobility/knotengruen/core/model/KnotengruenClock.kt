package io.github.valtechmobility.knotengruen.core.model

/**
 * The runtime's wall clock, Node-RED's `Date.now()`: milliseconds since 1970-01-01T00:00:00Z. One per runtime
 * (`KnotengruenConfig.clock`, [Red.clock]); every node and runtime service that reads the current time uses it — the
 * typed input `date`, inject crontab schedules, debug status throttling and timestamps, `datetime_switch`, the
 * `throttle` time mode, cookie expiry of http request, log timestamps.
 *
 * Our own type rather than `kotlin.time.Clock` (needs Kotlin 2.1.20+) or `kotlinx.datetime.Clock` (deprecated since
 * kotlinx-datetime 0.7), so the public API does not change with the host's Kotlin or kotlinx-datetime version (the
 * artifacts do not depend on kotlinx-datetime at all, see [KnotengruenTimeZone]). Tests
 * pass a clock that follows virtual time, e.g. `KnotengruenClock { start + testScheduler.currentTime }`, so that
 * `delay`-based timers and wall time move together.
 *
 * Mostly called on the runtime's dispatcher, but also from other threads (e.g. http request's cookie handling while
 * following redirects): it must be thread-safe and must not block. A log record falls back to the system clock if it
 * throws; any other reader fails with the exception.
 */
public fun interface KnotengruenClock {
    /** The current time in milliseconds since the Unix epoch. */
    public fun nowMillis(): Long

    public companion object {
        /** The system clock. */
        public val System: KnotengruenClock = KnotengruenClock { platformCurrentTimeMillis() }
    }
}
