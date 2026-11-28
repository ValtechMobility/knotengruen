package io.github.valtechmobility.knotengruen.acceptance.steps

import io.github.valtechmobility.knotengruen.core.model.KnotengruenClock
import io.github.valtechmobility.knotengruen.testkit.asKnotengruenClock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.withTimeout
import java.util.concurrent.locks.LockSupport
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * How a scenario's time passes. Cucumber steps are blocking; every interaction with the runtime goes through [run],
 * every wait through [advance] or [awaitCondition], so the same steps work on virtual and on real time.
 */
sealed interface Clock : AutoCloseable {
    /** The dispatcher the scenario's runtimes run on (`KnotengruenConfig.dispatcher`). */
    val dispatcher: CoroutineDispatcher

    /** The dispatcher of the scenario's observers (host channel collectors, observability flows). */
    val collectorDispatcher: CoroutineDispatcher

    /** Runs [block] to completion and returns its result (rethrows its exception). */
    fun <T> run(block: suspend CoroutineScope.() -> T): T

    /** Lets [duration] pass. */
    fun advance(duration: Duration)

    /**
     * Lets time pass until [condition] holds, at most [within] of scenario time; fails with an [AssertionError]
     * built from [description] otherwise.
     */
    fun awaitCondition(within: Duration, description: () -> String, condition: () -> Boolean)

    companion object {
        /** Real-time limit of one blocking step, so a hang fails the scenario instead of the build. */
        val STEP_LIMIT: Duration = 60.seconds
    }
}

/**
 * Virtual time (kotlinx-coroutines-test): the runtime runs on a [StandardTestDispatcher] that only this thread
 * drives. Timers fire when [advance]/[awaitCondition] move the virtual clock, so timing scenarios are exact and need
 * no wall-clock waits. Work done on other threads (file storage I/O) is awaited by [run], which then lets virtual
 * time move on in 1 ms steps, like `runTest` does while it waits for other dispatchers.
 *
 * The runtimes' wall clock ([wallClock], `KnotengruenConfig.clock`: `Date.now()`) follows virtual time from the real
 * time at the scenario's start, so timestamps and timers move together. [advance] still yields the thread
 * for at least 1 ms per 100 ms of virtual time for work on other threads.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class VirtualClock : Clock {
    val scheduler = TestCoroutineScheduler()
    override val dispatcher: CoroutineDispatcher = StandardTestDispatcher(scheduler, "runtime")
    override val collectorDispatcher: CoroutineDispatcher = UnconfinedTestDispatcher(scheduler, "observers")
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    /** `Date.now()` of the scenario's runtimes: the real time at the start plus virtual time. */
    var wallClock: KnotengruenClock = scheduler.asKnotengruenClock(KnotengruenClock.System.nowMillis())
        private set

    /** Lets the wall clock read [epochMillis] now (it keeps following virtual time). */
    fun setWallClock(epochMillis: Long) {
        wallClock = scheduler.asKnotengruenClock(epochMillis - scheduler.currentTime)
    }

    override fun <T> run(block: suspend CoroutineScope.() -> T): T {
        val result = scope.async { block() }
        val real = TimeSource.Monotonic.markNow()
        while (!result.isCompleted) {
            scheduler.runCurrent()
            if (result.isCompleted) break
            if (real.elapsedNow() > Clock.STEP_LIMIT) {
                result.cancel()
                throw AssertionError("step did not finish within ${Clock.STEP_LIMIT} (real time)")
            }
            // nothing runnable at this instant: let other threads deliver (I/O), then let virtual time move on
            LockSupport.parkNanos(PARK_NANOS)
            scheduler.runCurrent()
            // virtual time only moves after a real-time grace period, so fast I/O (file storage, localfilesystem
            // context) completes without timers firing in between
            if (!result.isCompleted && real.elapsedNow() >= IO_GRACE) scheduler.advanceTimeBy(1.milliseconds)
        }
        result.getCompletionExceptionOrNull()?.let { throw it }
        @Suppress("UNCHECKED_CAST")
        return result.getCompleted()
    }

    override fun advance(duration: Duration) {
        var left = duration
        var sinceYield = Duration.ZERO
        scheduler.runCurrent()
        while (left > Duration.ZERO) {
            val step = minOf(left, SLICE)
            scheduler.advanceTimeBy(step)
            scheduler.runCurrent()
            left -= step
            sinceYield += step
            if (sinceYield >= YIELD_EVERY) {
                sinceYield = Duration.ZERO
                LockSupport.parkNanos(YIELD_NANOS)
                scheduler.runCurrent()
            }
        }
    }

    override fun awaitCondition(within: Duration, description: () -> String, condition: () -> Boolean) {
        scheduler.runCurrent()
        var left = within
        val real = TimeSource.Monotonic.markNow()
        while (!condition()) {
            if (left <= Duration.ZERO || real.elapsedNow() > Clock.STEP_LIMIT) {
                throw AssertionError(description() + " (waited $within of virtual time)")
            }
            val step = minOf(left, SLICE)
            LockSupport.parkNanos(PARK_NANOS)
            advance(step)
            left -= step
        }
    }

    /** Virtual time in milliseconds since the scenario started. */
    val now: Long get() = scheduler.currentTime

    override fun close() {
        scope.cancel()
        scheduler.runCurrent()
    }

    private companion object {
        val SLICE = 10.milliseconds
        val IO_GRACE = 50.milliseconds
        val YIELD_EVERY = 100.milliseconds
        const val PARK_NANOS = 100_000L
        const val YIELD_NANOS = 1_000_000L
    }
}

/**
 * Real time on `Dispatchers.Default`, for scenarios that talk to real servers (http request, the admin HTTP API):
 * their I/O and timeouts cannot follow a virtual clock. Waits for positive outcomes are generous (they only end early).
 */
class RealClock : Clock {
    override val dispatcher: CoroutineDispatcher = Dispatchers.Default
    override val collectorDispatcher: CoroutineDispatcher = Dispatchers.Default

    override fun <T> run(block: suspend CoroutineScope.() -> T): T = runBlocking {
        withTimeout(Clock.STEP_LIMIT) { block() }
    }

    override fun advance(duration: Duration) {
        runBlocking { delay(duration) }
    }

    override fun awaitCondition(within: Duration, description: () -> String, condition: () -> Boolean) {
        val limit = within * LOAD_FACTOR + GRACE
        val real = TimeSource.Monotonic.markNow()
        runBlocking {
            while (!condition()) {
                if (real.elapsedNow() > limit) throw AssertionError(description() + " (waited $limit)")
                delay(POLL)
            }
        }
    }

    override fun close() = Unit

    private companion object {
        const val LOAD_FACTOR = 3
        val GRACE = 10.seconds
        val POLL = 5.milliseconds
    }
}
