package io.github.valtechmobility.knotengruen.runtime.embed.testing

import io.github.valtechmobility.knotengruen.core.model.KnotengruenClock
import io.github.valtechmobility.knotengruen.runtime.embed.KnotengruenConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler

/**
 * A runtime clock that follows this scheduler's virtual time: [startMillis] plus [TestCoroutineScheduler.currentTime].
 * With the runtime on a `StandardTestDispatcher` of the same scheduler (see [virtualTime]), `advanceTimeBy` moves the
 * wall clock (`Date.now()`: typed input `date`, crontab, `datetime_switch`, throttle, …) and the timers (inject
 * intervals, delays, timeouts) together.
 */
@OptIn(ExperimentalCoroutinesApi::class)
public fun TestCoroutineScheduler.asKnotengruenClock(startMillis: Long): KnotengruenClock =
    KnotengruenClock { startMillis + currentTime }

/**
 * Runs the flows in [scheduler]'s virtual time: [KnotengruenConfig.dispatcher] becomes a `StandardTestDispatcher` of
 * [scheduler] and [KnotengruenConfig.clock] its clock starting at [startMillis] ([asKnotengruenClock]):
 * ```
 * @Test
 * fun `the ticker sends every second`() = runTest {
 *     val testNodes = TestNodes()
 *     val knotengruen = Knotengruen {
 *         nodes(CommonNodes, testNodes)
 *         virtualTime(testScheduler, startMillis = 1_700_000_000_000)
 *     }
 *     try {
 *         knotengruen.setFlows(flowsWithARepeatingInjectIntoTestNode)
 *         knotengruen.start()
 *         advanceTimeBy(3_500)
 *         assertEquals(3, testNodes.messages("t1").size)
 *     } finally {
 *         knotengruen.close() // always in the test body, see below
 *     }
 * }
 * ```
 * Close the runtime in the test body, in a `finally` block: when the body returns or throws, `runTest` runs every task
 * left on its scheduler until none is left, which never ends while a repeating timer (an inject node with an
 * interval) is running — the test hangs instead of failing.
 */
@OptIn(ExperimentalCoroutinesApi::class)
public fun KnotengruenConfig.virtualTime(scheduler: TestCoroutineScheduler, startMillis: Long) {
    dispatcher = StandardTestDispatcher(scheduler)
    clock = scheduler.asKnotengruenClock(startMillis)
}

/**
 * Runs [block] — typically `Knotengruen` calls like `setFlows`, `start` or `close` — to completion at the current
 * virtual time: only the tasks due now run (`runCurrent()`), virtual time does not move, so no timer fires meanwhile.
 * Awaiting such a call directly in `runTest` lets the test scheduler run later tasks (and advance virtual time)
 * whenever the test body waits, and `advanceUntilIdle()` never returns while a repeating timer runs.
 *
 * Does not suspend; use it inside `runTest` or with a scheduler of your own. Exceptions of [block] are rethrown.
 * @throws IllegalStateException if [block] has not completed when no task is due at the current virtual time any
 * more: it waits for a later time (a `delay`, a node timer — use `advanceTimeBy`) or for another thread (e.g.
 * `FileFlowStorage` I/O or an http request — await such calls directly instead). [block] is cancelled then.
 */
@OptIn(ExperimentalCoroutinesApi::class)
public fun <T> TestCoroutineScheduler.runAtCurrentTime(block: suspend CoroutineScope.() -> T): T {
    val job = Job()
    val call = CoroutineScope(StandardTestDispatcher(this) + job).async { block() }
    runCurrent()
    if (!call.isCompleted) {
        job.cancel()
        runCurrent() // let the cancellation run
        throw IllegalStateException(
            "runAtCurrentTime: the call did not complete at virtual time $currentTime ms; it waits for a later " +
                "time (use advanceTimeBy) or for another thread (await it directly)"
        )
    }
    job.complete()
    call.getCompletionExceptionOrNull()?.let { throw it }
    return call.getCompleted()
}
