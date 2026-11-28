// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.extra

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.NodeStatus
import io.github.valtechmobility.knotengruen.testkit.NodeTestHelper
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeSameInstanceAs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.test.Test

/** R-EXTRA-13..15 and the "location_switch geofencing" feature of the spec. */
class LocationSwitchNodeTest {
    private var location: Location? = Location(1.0, 1.0)
    private var calls = 0
    private val provider = LocationProvider {
        calls++
        location
    }

    private fun square(lat0: Int, lng0: Int, lat1: Int, lng1: Int) =
        "[[$lng0,$lat0],[$lng1,$lat0],[$lng1,$lat1],[$lng0,$lat1],[$lng0,$lat0]]"

    private fun geometry(json: String) =
        """{"type":"FeatureCollection","features":[{"type":"Feature","properties":{},"geometry":$json}]}"""

    private fun inside(geometryJson: String) = """{"t":"inside","v":${geometry(geometryJson)},"vt":"object"}"""

    private fun polygon(vararg rings: String) = """{"type":"Polygon","coordinates":[${rings.joinToString(",")}]}"""

    private val otherwise = """{"t":"else"}"""

    private val geofence = listOf(inside(polygon(square(0, 0, 2, 2))), otherwise)

    private fun flow(rules: List<String>) = """[
        {"id":"f1","type":"tab"},
        {"id":"n1","type":"location_switch","z":"f1","name":"","rules":[${rules.joinToString(",")}],
         "outputs":${rules.size},"wires":[${(1..rules.size).joinToString(",") { "[\"h$it\"]" }}]},
        ${(1..maxOf(rules.size, 1)).joinToString(",") { """{"id":"h$it","type":"helper","z":"f1"}""" }}
    ]"""

    private suspend fun TestScope.start(
        rules: List<String>,
        locationProvider: LocationProvider? = provider,
    ): NodeTestHelper = NodeTestHelper(this, messages = ExtraNodes().messages).also {
        it.load(ExtraNodes(locationProvider = locationProvider).types, flow(rules))
    }

    private fun TestScope.send(helper: NodeTestHelper, msg: KgObject = message("p")) {
        helper.getNode("n1")!!.receive(msg)
        runCurrent()
    }

    private fun message(payload: String) = KgObject().also { it["payload"] = KgString(payload) }

    private fun NodeTestHelper.received(outputs: Int): List<Int> = (1..outputs).map { helperNode("h$it").messages.size }

    private suspend fun TestScope.routeAt(lat: Double, lng: Double, rules: List<String> = geofence): List<Int> {
        location = Location(lat, lng)
        val helper = start(rules)
        send(helper)
        return helper.received(rules.size).also { helper.unload() }
    }

    @Test
    fun `The position decides the output`() = runTest {
        routeAt(1.0, 1.0) shouldContainExactly listOf(1, 0)
        routeAt(1.0, 3.0) shouldContainExactly listOf(0, 1)
        routeAt(3.0, 1.0) shouldContainExactly listOf(0, 1)
        routeAt(-1.0, -1.0) shouldContainExactly listOf(0, 1)
    }

    @Test
    fun `A hole is outside`() = runTest {
        val rules = listOf(inside(polygon(square(0, 0, 4, 4), square(1, 1, 3, 3))), otherwise)
        routeAt(2.0, 2.0, rules) shouldContainExactly listOf(0, 1)
        routeAt(0.5, 0.5, rules) shouldContainExactly listOf(1, 0)
    }

    @Test
    fun `Any polygon of a MultiPolygon counts`() = runTest {
        val multi = """{"type":"MultiPolygon","coordinates":[[${square(0, 0, 1, 1)}],[${square(5, 5, 6, 6)}]]}"""
        routeAt(5.5, 5.5, listOf(inside(multi), otherwise)) shouldContainExactly listOf(1, 0)
    }

    @Test
    fun `the message object itself is sent on the first matching output only`() = runTest {
        val helper = start(listOf(inside(polygon(square(0, 0, 2, 2))), inside(polygon(square(0, 0, 5, 5))), otherwise))
        val msg = message("p").also { it["topic"] = KgString("t") }
        send(helper, msg)
        val sent = helper.calls("n1").sends.single() as KgArray
        sent.items shouldHaveSize 3
        sent.items[0] shouldBeSameInstanceAs msg
        sent.items[1] shouldBe KgNull
        sent.items[2] shouldBe KgNull
        helper.calls("n1").errors.shouldBeEmpty()
        helper.calls("n1").warnings.shouldBeEmpty()
        helper.unload()
    }

    @Test
    fun `no match and no otherwise sends nothing`() = runTest {
        location = Location(9.0, 9.0)
        val helper = start(listOf(inside(polygon(square(0, 0, 2, 2)))))
        send(helper)
        helper.calls("n1").sends.shouldBeEmpty()
        helper.calls("n1").errors.shouldBeEmpty()
        helper.unload()
    }

    @Test
    fun `the provider is asked for every message`() = runTest {
        val helper = start(geofence)
        send(helper)
        location = Location(5.0, 5.0)
        send(helper)
        helper.received(2) shouldContainExactly listOf(1, 1)
        calls shouldBe 2
        helper.unload()
    }

    @Test
    fun `No position fix drops the message`() = runTest {
        location = null
        val helper = start(geofence)
        send(helper)
        helper.calls("n1").sends.shouldBeEmpty()
        helper.calls("n1").errors.shouldBeEmpty()
        helper.calls("n1").logs.filter { it.first == LogLevel.DEBUG } shouldHaveSize 1
        helper.unload()
    }

    @Test
    fun `NaN and out-of-range positions drop the message`() = runTest {
        for (bad in listOf(
            Location(Double.NaN, 1.0),
            Location(1.0, Double.NaN),
            Location(91.0, 1.0),
            Location(-91.0, 1.0),
            Location(1.0, 181.0),
            Location(1.0, -181.0),
            Location(Double.POSITIVE_INFINITY, 0.0)
        )) {
            location = bad
            val helper = start(geofence)
            send(helper)
            helper.calls("n1").sends.shouldBeEmpty()
            helper.calls("n1").errors.shouldBeEmpty()
            helper.unload()
        }
    }

    @Test
    fun `A failing provider is reported to catch nodes`() = runTest {
        val helper = start(geofence, LocationProvider { throw IllegalStateException("gps unavailable") })
        val msg = message("p")
        send(helper, msg)
        helper.calls("n1").sends.shouldBeEmpty()
        val error = helper.calls("n1").errors.single()
        error.message shouldContain "gps unavailable"
        error.msg shouldBeSameInstanceAs msg
        // the node keeps working after a failure
        helper.unload()
    }

    @Test
    fun `a provider timing out with a cancellation is reported like a failure`() = runTest {
        val helper = start(geofence, LocationProvider { withTimeout(10) { awaitCancellation() } })
        val msg = message("p")
        send(helper, msg)
        advanceUntilIdle()
        helper.calls("n1").sends.shouldBeEmpty()
        val error = helper.calls("n1").errors.single()
        error.message shouldContain "Timed out"
        error.msg shouldBeSameInstanceAs msg
        // the node still handles later messages
        send(helper, message("q"))
        advanceUntilIdle()
        helper.calls("n1").errors shouldHaveSize 2
        helper.unload()
    }

    @Test
    fun `a suspending provider keeps the message order`() = runTest {
        val first = CompletableDeferred<Location>()
        var n = 0
        val helper = start(
            geofence,
            LocationProvider { if (n++ == 0) first.await() else Location(5.0, 5.0) }
        )
        send(helper, message("1"))
        send(helper, message("2"))
        helper.calls("n1").sends.shouldBeEmpty()
        first.complete(Location(1.0, 1.0))
        advanceUntilIdle()
        val sends = helper.calls("n1").sends.map { ((it as KgArray).items.indexOfFirst { m -> m != KgNull }) }
        sends shouldContainExactly listOf(0, 1)
        helper.helperNode("h1").messages.single()["payload"] shouldBe KgString("1")
        helper.helperNode("h2").messages.single()["payload"] shouldBe KgString("2")
        helper.unload()
    }

    @Test
    fun `a delaying provider keeps the message order`() = runTest {
        var n = 0
        val helper = start(
            geofence,
            LocationProvider {
                val delayMs = if (n++ == 0) 1000L else 10L
                delay(delayMs)
                Location(1.0, 1.0)
            }
        )
        repeat(3) { send(helper, message("$it")) }
        advanceUntilIdle()
        helper.helperNode("h1").messages.map { it["payload"] } shouldContainExactly
            listOf(KgString("0"), KgString("1"), KgString("2"))
        helper.unload()
    }

    @Test
    fun `close cancels pending lookups`() = runTest {
        var cancelled = 0
        val helper = start(
            geofence,
            LocationProvider {
                try {
                    awaitCancellation()
                } finally {
                    cancelled++
                }
            }
        )
        send(helper)
        send(helper)
        helper.unload()
        advanceUntilIdle()
        cancelled shouldBe 1 // the second message never reached the provider
        helper.calls("n1").sends.shouldBeEmpty()
        helper.calls("n1").errors.shouldBeEmpty()
    }

    @Test
    fun `without a provider the node fails to start`() = runTest {
        val helper = start(geofence, locationProvider = null)
        helper.getNode("n1").shouldBeNull()
        helper.logs.filter { it.level == LogLevel.ERROR }.single().msg.toString() shouldContain
            "location_switch: no location provider configured"
        helper.unload()
    }

    @Test
    fun `malformed GeoJSON is reported at start and its rule never matches`() = runTest {
        val bad = """{"t":"inside","v":{"type":"FeatureCollection"},"vt":"object"}"""
        val helper = start(listOf(bad, otherwise))
        helper.calls("n1").errors.single().message shouldContain "rule 1"
        helper.calls("n1").statuses shouldContainExactly
            listOf(NodeStatus(fill = "red", shape = "ring", text = "invalid rules"))
        send(helper)
        helper.received(2) shouldContainExactly listOf(0, 1)
        helper.unload()
    }

    @Test
    fun `non-polygon features are warned about at start`() = runTest {
        val collection = """{"type":"FeatureCollection","features":[
            {"type":"Feature","geometry":{"type":"Point","coordinates":[1,1]}},
            {"type":"Feature","geometry":${polygon(square(0, 0, 2, 2))}}]}"""
        val helper = start(listOf("""{"t":"inside","v":$collection,"vt":"object"}""", otherwise))
        helper.calls("n1").warnings.single().toString() shouldContain "ignored non-polygon geometries: 1 Point"
        helper.calls("n1").errors.shouldBeEmpty()
        send(helper)
        helper.received(2) shouldContainExactly listOf(1, 0)
        helper.unload()
    }

    @Test
    fun `ignored geometries are counted by type`() = runTest {
        val point = """{"type":"Feature","geometry":{"type":"Point","coordinates":[1,1]}}"""
        val line = """{"type":"Feature","geometry":{"type":"LineString","coordinates":[[0,0],[1,1]]}}"""
        val collection = """{"type":"FeatureCollection","features":[${List(500) { point }.joinToString(",")},$line]}"""
        val helper = start(listOf("""{"t":"inside","v":$collection,"vt":"object"}""", otherwise))
        helper.calls("n1").warnings.single().toString() shouldBe
            "rule 1: ignored non-polygon geometries: 500 Point, 1 LineString"
        helper.unload()
    }

    @Test
    fun `areas outside the WGS 84 ranges are warned about`() = runTest {
        val helper = start(listOf(inside(polygon("[[190,0],[200,0],[200,10],[190,10],[190,0]]")), otherwise))
        helper.calls("n1").warnings.single().toString() shouldContain "outside -180..180"
        helper.unload()
    }

    @Test
    fun `unknown rule types never match and are warned about once`() = runTest {
        val helper = start(listOf("""{"t":"outside","v":{}}""", otherwise))
        helper.calls("n1").warnings.single().toString() shouldContain "\"outside\""
        send(helper)
        send(helper)
        helper.received(2) shouldContainExactly listOf(0, 2)
        helper.calls("n1").warnings shouldHaveSize 1
        helper.unload()
    }

    @Test
    fun `a legacy config with a sorted otherwise routes as before`() = runTest {
        // an earlier port saved `else` last and wired its outputs in that order
        val legacy = listOf(otherwise, inside(polygon(square(0, 0, 2, 2))))
        routeAt(1.0, 1.0, legacy) shouldContainExactly listOf(1, 0)
        routeAt(1.0, 1.0, legacy.reversed()) shouldContainExactly listOf(1, 0)
    }

    @Test
    fun `a GeoJSON string value is accepted`() = runTest {
        val rule = """{"t":"inside","v":${KgString(geometry(polygon(square(0, 0, 2, 2)))).let {
            quote(it.value)
        }},"vt":"json"}"""
        routeAt(1.0, 1.0, listOf(rule, otherwise)) shouldContainExactly listOf(1, 0)
    }

    private fun quote(text: String) =
        "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""
}
