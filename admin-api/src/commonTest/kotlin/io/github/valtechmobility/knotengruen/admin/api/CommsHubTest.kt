package io.github.valtechmobility.knotengruen.admin.api

import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds

class CommsHubTest {
    @Test
    fun batchesStatusEventsAndHeartbeats() = runTest {
        val hub = CommsHub(backgroundScope, 1.seconds)
        hub.start()
        val events = FakeEvents()
        val subscriptions = hub.listen(events)
        val connection = hub.connect()
        val frames = mutableListOf<String>()
        backgroundScope.launch { connection.pump { frames += it } }
        runCurrent()

        repeat(60) { hub.publish("t", KgNumber(it + 1.0), false) }
        advanceTimeBy(60)
        frames.size shouldBe 1
        frames[0].split("\"topic\"").size - 1 shouldBe 50
        advanceTimeBy(60)
        frames.size shouldBe 2
        frames[1].split("\"topic\"").size - 1 shouldBe 10

        // clearing a status that was never shown, events without status/id, and malformed events publish nothing
        events.emit("node-status", obj("id" to "n", "status" to obj()))
        events.emit("node-status", obj("id" to "n"))
        events.emit("node-status", obj("status" to obj("text" to "x")))
        events.emit("comms", KgString("bad"))
        events.emit("runtime-event", obj("payload" to obj()))
        events.emit("event-log", obj("id" to "e", "payload" to obj("type" to "t")))
        events.emit("runtime-event", obj("id" to "r"))
        advanceTimeBy(60)
        frames.last() shouldBe """[{"topic":"event-log/e","data":{"type":"t"}},{"topic":"notification/r","data":{}}]"""

        // falsy data is dropped but still triggers a send, like Node-RED
        hub.publish("f", KgBool(false), false)
        advanceTimeBy(60)
        frames.last() shouldBe "[]"

        // retained status: replayed on subscribe, cleared by an empty status
        events.emit("node-status", obj("id" to "n", "status" to obj("fill" to "red")))
        connection.receive("""{"subscribe":"status/+"}""")
        advanceTimeBy(60)
        frames.last() shouldBe
            """[{"topic":"status/n","data":{"fill":"red"}},{"topic":"status/n","data":{"fill":"red"}}]"""
        events.emit("node-status", obj("id" to "n", "status" to obj()))
        events.emit("node-status", obj("id" to "n"))
        connection.receive("""{"subscribe":"status/#"}""")
        connection.receive("[1]")
        advanceTimeBy(60)
        frames.last() shouldBe """[{"topic":"status/n","data":{}}]"""

        advanceTimeBy(1000)
        frames.last() shouldStartWith """[{"topic":"hb","data":"""

        subscriptions.forEach { it.cancel() }
        hub.disconnect(connection)
        hub.stop()
    }

    @Test
    fun slowConnectionIsClosedWhenItsQueueOverflows() = runTest {
        val hub = CommsHub(backgroundScope, 1.seconds, queueLimit = 5)
        hub.start()
        val connection = hub.connect()
        val blocked = kotlinx.coroutines.CompletableDeferred<Unit>()
        val pump = backgroundScope.launch { connection.pump { blocked.await() } }
        runCurrent()
        repeat(4) { hub.publish("t", KgNumber(it + 1.0), false) }
        advanceTimeBy(60)
        connection.overflowed.isCompleted shouldBe false
        repeat(10) { hub.publish("t", KgNumber(it + 1.0), false) }
        runCurrent()
        connection.overflowed.isCompleted shouldBe true
        pump.cancel()
        hub.disconnect(connection)
        hub.stop()
    }

    @Test
    fun fastProducerOverflowsAConnectionThatKeepsUp() = runTest {
        val hub = CommsHub(backgroundScope, 1.seconds, queueLimit = 100)
        hub.start()
        val connection = hub.connect()
        val frames = mutableListOf<String>()
        backgroundScope.launch { connection.pump { frames += it } }
        runCurrent()
        // 80 messages per 50 ms batch window, but only 50 are sent per window: the backlog grows
        repeat(20) {
            repeat(80) { hub.publish("t", KgNumber(1.0), false) }
            advanceTimeBy(50)
        }
        connection.overflowed.isCompleted shouldBe true
        hub.disconnect(connection)
        hub.stop()
    }
}
