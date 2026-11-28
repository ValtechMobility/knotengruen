// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.contrib

import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.testkit.NodeTestHelper
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

/**
 * R-CONTRIB-3 (docs/superpowers/specs/nodes-contrib.md): node-red-contrib-counter 0.1.6 ships no tests; these follow
 * `counter.js` line by line. Behaviour against the real package is pinned by conformance/cases/contrib/counter.
 */
class CounterNodeTest : CounterNodeSpec(stateInContext = false)

/**
 * The counter cases, run by [CounterNodeTest] (count in memory, the package) and, with the count in node context
 *, by `CounterNodeStateInContextTest`. With the count in context the default store keeps values as JSON
 * (like `localfilesystem`) and [input] restarts the flows before every message after the first (a full deploy of
 * the same flows: the counter is unchanged), so each message counts from the value read back from the store.
 */
abstract class CounterNodeSpec(private val stateInContext: Boolean) {
    /** The counter node JSON of the running test by node name (set by [start]). */
    private var counterNode: (String) -> String = { error("start() first") }
    private var inputs = 0

    protected suspend fun TestScope.start(
        config: String = "",
        outputs: Int = 1,
        store: JsonContextStore = JsonContextStore(),
    ): NodeTestHelper {
        val wires = if (outputs == 1) """[["h1"]]""" else """[["h1"],["h2"]]"""
        val sep = if (config.isEmpty()) "" else ","
        counterNode = { name -> """{"id":"n1","type":"counter","z":"f1","name":"$name"$sep$config,"wires":$wires}""" }
        inputs = 0
        val contrib = ContribNodes(counterStateInContext = stateInContext)
        return load(contrib, if (stateInContext) store.settings() else KgObject(), counterNode(""))
    }

    /** Sends [json] to the counter (restarted first when the count is in context, see the class comment). */
    protected suspend fun TestScope.input(helper: NodeTestHelper, json: String = "{}") {
        if (stateInContext && inputs > 0) {
            helper.setFlows(contribFlow(counterNode("")))
            runCurrent()
        }
        inputs++
        send(helper, json)
    }

    /** `msg.count` of each message received by `h1`. */
    protected fun NodeTestHelper.counts() = received().map { it.json("count") }

    private suspend fun TestScope.sendTimes(helper: NodeTestHelper, n: Int, json: String = """{"payload":"x"}""") =
        repeat(n) { input(helper, json) }

    @Test
    fun `counts up by one from 0 with the editor defaults`() = runTest {
        val helper = start(""""init":"0","step":"1","lower":null,"upper":null,"mode":"increment","outputs":"1"""")
        sendTimes(helper, 3)
        helper.counts() shouldContainExactly listOf("1", "2", "3")
        helper.received()[0].json("payload") shouldBe "\"x\""
        helper.unload()
    }

    @Test
    fun `missing config counts up by one from 0`() = runTest {
        val helper = start()
        sendTimes(helper, 2)
        helper.counts() shouldContainExactly listOf("1", "2")
        helper.unload()
    }

    @Test
    fun `decrement mode with init and step`() = runTest {
        val helper = start(""""init":"10","step":2.5,"mode":"decrement"""")
        sendTimes(helper, 2)
        helper.counts() shouldContainExactly listOf("7.5", "5")
        helper.unload()
    }

    @Test
    fun `msg increment overrides the step and mode, falsy values count as 1`() = runTest {
        val helper = start(""""step":10,"mode":"decrement"""")
        for (inc in listOf("5", "\"2\"", "0", "null", "\"\"", "false", "true", "-3")) {
            input(helper, """{"increment":$inc}""")
        }
        helper.counts() shouldContainExactly listOf("5", "7", "8", "9", "10", "11", "12", "9")
        helper.errorTexts().shouldBeEmpty()
        helper.unload()
    }

    @Test
    fun `a non-numeric msg increment reports an error and keeps the count`() = runTest {
        val helper = start()
        input(helper, """{"increment":"abc"}""")
        input(helper, """{"increment":{}}""")
        helper.counts() shouldContainExactly listOf("0", "0")
        helper.errorTexts() shouldContainExactly
            listOf("increment is not a numeric value", "increment is not a numeric value")
        helper.received("hc").map { it.json("increment") } shouldContainExactly listOf("\"abc\"", "{}")
        helper.unload()
    }

    @Test
    fun `msg decrement wins over msg increment`() = runTest {
        val helper = start(""""init":5""")
        input(helper, """{"decrement":2}""")
        input(helper, """{"decrement":"1","increment":10}""")
        input(helper, """{"decrement":null}""")
        input(helper, """{"decrement":0,"increment":4}""")
        input(helper, """{"decrement":[3]}""")
        helper.counts() shouldContainExactly listOf("3", "2", "2", "2", "-1")
        helper.unload()
    }

    @Test
    fun `a non-numeric msg decrement reports an error and falls back to msg increment`() = runTest {
        val helper = start()
        input(helper, """{"decrement":"x"}""")
        input(helper, """{"decrement":"x","increment":5}""")
        input(helper, """{"decrement":"x","increment":"y"}""")
        helper.counts() shouldContainExactly listOf("1", "6", "6")
        helper.errorTexts() shouldContainExactly listOf(
            "decrement is not a numeric value",
            "decrement is not a numeric value",
            "decrement is not a numeric value",
            "increment is not a numeric value"
        )
        helper.unload()
    }

    @Test
    fun `msg reset sets init or the given number after counting, reset 0 is ignored`() = runTest {
        val helper = start(""""init":"3"""")
        input(helper, "{}")
        input(helper, """{"reset":true}""")
        input(helper, "{}")
        input(helper, """{"reset":10}""")
        input(helper, """{"reset":0}""")
        input(helper, """{"reset":"20"}""")
        input(helper, """{"reset":-2,"increment":5}""")
        input(helper, """{"reset":false}""")
        helper.counts() shouldContainExactly listOf("4", "3", "4", "10", "11", "3", "-2", "-1")
        helper.unload()
    }

    @Test
    fun `upper limit clamps and flags`() = runTest {
        val helper = start(""""upper":"2"""")
        sendTimes(helper, 3)
        helper.counts() shouldContainExactly listOf("1", "2", "2")
        helper.received().map { it.json("countUpperLimitReached") } shouldContainExactly
            listOf("undefined", "undefined", "true")
        helper.received().map { it.json("countLowerLimitReached") } shouldContainExactly
            listOf("undefined", "undefined", "undefined")
        helper.unload()
    }

    @Test
    fun `lower limit clamps and flags, also after a reset below it`() = runTest {
        val helper = start(""""init":1,"lower":"0","mode":"decrement"""")
        sendTimes(helper, 2)
        input(helper, """{"reset":-5,"increment":1}""")
        helper.counts() shouldContainExactly listOf("0", "0", "0")
        helper.received().map { it.json("countLowerLimitReached") } shouldContainExactly
            listOf("undefined", "true", "true")
        helper.unload()
    }

    @Test
    fun `a numeric lower or upper limit of 0 is no limit`() = runTest {
        val helper = start(""""lower":0,"upper":0,"mode":"decrement"""")
        sendTimes(helper, 2)
        input(helper, """{"increment":5}""")
        helper.counts() shouldContainExactly listOf("-1", "-2", "3")
        helper.unload()
    }

    @Test
    fun `non-numeric limits are ignored`() = runTest {
        val helper = start(""""lower":"low","upper":"high"""")
        input(helper, """{"increment":100}""")
        input(helper, """{"decrement":200}""")
        helper.counts() shouldContainExactly listOf("100", "-100")
        helper.errorTexts().shouldBeEmpty()
        helper.unload()
    }

    @Test
    fun `an existing msg count is overwritten in place`() = runTest {
        val helper = start()
        input(helper, """{"count":"old","payload":1}""")
        helper.received()[0].keys().filter { it != "_msgid" } shouldContainExactly listOf("count", "payload")
        helper.counts() shouldContainExactly listOf("1")
        helper.unload()
    }

    @Test
    fun `split output sends the count as payload and the untouched message`() = runTest {
        val helper = start(""""outputs":"2","upper":1""", outputs = 2)
        input(helper, """{"payload":"a","topic":"t"}""")
        input(helper, """{"payload":"b"}""")
        helper.received().map { KgJson.stringify(it.also { m -> m.remove("_msgid") }) } shouldContainExactly
            listOf("""{"payload":1}""", """{"payload":1,"countUpperLimitReached":true}""")
        helper.received("h2").map { it.json("payload") } shouldContainExactly listOf("\"a\"", "\"b\"")
        helper.received("h2").map { it.json("count") } shouldContainExactly listOf("undefined", "undefined")
        helper.received("h2")[0].json("topic") shouldBe "\"t\""
        helper.unload()
    }

    @Test
    fun `split output with both flags`() = runTest {
        val helper = start(""""outputs":2,"lower":"5","upper":"3"""", outputs = 2)
        input(helper, "{}")
        helper.received().map { KgJson.stringify(it.also { m -> m.remove("_msgid") }) } shouldContainExactly
            listOf("""{"payload":3,"countLowerLimitReached":true,"countUpperLimitReached":true}""")
        helper.unload()
    }

    @Test
    fun `any outputs value other than 1 is split`() = runTest {
        val helper = start(""""outputs":"x"""", outputs = 2)
        input(helper, """{"payload":"m"}""")
        helper.received()[0].json("payload") shouldBe "1"
        helper.received("h2")[0].json("payload") shouldBe "\"m\""
        helper.unload()
    }

    @Test
    fun `a non-numeric step reports an error and the count becomes NaN`() = runTest {
        val helper = start(""""step":"abc"""")
        sendTimes(helper, 2)
        input(helper, """{"reset":true}""")
        helper.errorTexts() shouldContainExactly List(3) { "step is not a numeric value" }
        helper.received().take(2).map { (it["count"] as KgNumber).value.isNaN() } shouldContainExactly
            listOf(true, true)
        helper.counts()[2] shouldBe "0"
        helper.unload()
    }

    @Test
    fun `a non-numeric init makes the count NaN`() = runTest {
        val helper = start(""""init":"abc"""")
        input(helper, "{}")
        (helper.received()[0]["count"] as KgNumber).value.isNaN() shouldBe true
        helper.unload()
    }

    @Test
    fun `an unknown mode reports an error and still sends the unchanged count`() = runTest {
        val helper = start(""""mode":"up"""")
        input(helper, "{}")
        input(helper, """{"increment":2}""")
        helper.counts() shouldContainExactly listOf("0", "2")
        helper.errorTexts() shouldContainExactly listOf("unknown mode 'up'")
        helper.unload()
    }

    @Test
    fun `done is never called so complete nodes never fire`() = runTest {
        val helper = start()
        sendTimes(helper, 2)
        helper.counts() shouldContainExactly listOf("1", "2")
        helper.received("hd").shouldBeEmpty()
        helper.unload()
    }
}
