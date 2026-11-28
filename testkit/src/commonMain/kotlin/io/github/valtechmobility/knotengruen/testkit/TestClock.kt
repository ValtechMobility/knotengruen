package io.github.valtechmobility.knotengruen.testkit

import io.github.valtechmobility.knotengruen.core.model.KnotengruenClock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestCoroutineScheduler

/**
 * A runtime clock that follows this scheduler's virtual time: [startMillis] plus [TestCoroutineScheduler.currentTime]
 * With the runtime on a `StandardTestDispatcher` of the same scheduler, `advanceTimeBy` moves the wall
 * clock (`Date.now()`: typed input `date`, crontab, `datetime_switch`, throttle, …) and the `delay`-based timers
 * (intervals, delays, timeouts) together. Hosts outside the testkit write the same one-liner:
 * `KnotengruenClock { startMillis + scheduler.currentTime }`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun TestCoroutineScheduler.asKnotengruenClock(startMillis: Long): KnotengruenClock =
    KnotengruenClock { startMillis + currentTime }
