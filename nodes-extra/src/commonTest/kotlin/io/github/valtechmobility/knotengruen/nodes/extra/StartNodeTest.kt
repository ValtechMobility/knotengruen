// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

@file:OptIn(InternalKnotengruenApi::class)

package io.github.valtechmobility.knotengruen.nodes.extra

import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgOpaque
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.KnotengruenClock
import io.github.valtechmobility.knotengruen.core.runtime.InternalKnotengruenApi
import io.github.valtechmobility.knotengruen.core.runtime.context.ContextStore
import io.github.valtechmobility.knotengruen.core.runtime.context.ContextStoreFactory
import io.github.valtechmobility.knotengruen.core.runtime.context.MemoryContextStore
import io.github.valtechmobility.knotengruen.testkit.NodeTestHelper
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test

/** R-EXTRA-3..5 (docs/superpowers/specs/nodes-extra.md); there is no Node-RED spec to port. */
class StartNodeTest {
    private val dir = Path(SystemTemporaryDirectory, "knotengruen-start-${Random.nextLong().toULong()}")

    @AfterTest
    fun removeDir() = removeRecursively(dir)

    private val flow = """[{"id":"f1","type":"tab"},
        {"id":"s1","type":"start","z":"f1","x":1,"y":1,"name":"boot","wires":[["h1"]]},
        {"id":"h1","type":"helper","z":"f1","x":1,"y":1}]"""

    private val withoutStart = """[{"id":"f1","type":"tab"},{"id":"h1","type":"helper","z":"f1","x":1,"y":1}]"""

    private fun fileStorage() = KgJson.parse(
        """{"contextStorage":{"default":{"module":"localfilesystem",
           "config":{"dir":${KgJson.stringify(KgString(dir.toString()))},"flushInterval":3600}}}}"""
    ) as KgObject

    private fun memoryStorage() = KgJson.parse("""{"contextStorage":{"default":{"module":"memory"}}}""") as KgObject

    private fun storeSettings(store: ContextStore) = KgObject().also { s ->
        s["contextStorage"] = KgObject().also { c ->
            c["default"] = KgObject().also { it["module"] = KgOpaque(ContextStoreFactory { store }) }
        }
    }

    private suspend fun TestScope.start(
        settings: KgObject = KgObject(),
        flows: String = flow,
        env: Map<String, String> = emptyMap(),
    ): NodeTestHelper = NodeTestHelper(
        this,
        settings,
        env = env,
        messages = ExtraNodes().messages,
        clock = KnotengruenClock { NOW }
    ).also { it.load(ExtraNodes().types, flows) }

    private fun propsFlow(props: String) = """[{"id":"f1","type":"tab"},
        {"id":"s1","type":"start","z":"f1","props":$props,"wires":[["h1"]]},
        {"id":"h1","type":"helper","z":"f1"}]"""

    /** The message sent with [props] (without `_msgid`), as JSON. */
    private suspend fun TestScope.sentWith(props: String, env: Map<String, String> = emptyMap()): String {
        val helper = start(flows = propsFlow(props), env = env)
        advance(100)
        val message = helper.helperNode("h1").messages.single()
        message.remove("_msgid")
        helper.unload()
        return KgJson.stringify(message)
    }

    private fun TestScope.advance(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test
    fun `fires once 100 ms after start with only _msgid`() = runTest {
        val helper = start()
        advance(100)
        val messages = helper.helperNode("h1").messages
        messages shouldHaveSize 1
        messages[0].keys() shouldContainExactly listOf("_msgid")
        messages[0]["_msgid"].shouldBeInstanceOf<KgString>()
        advance(10_000)
        messages shouldHaveSize 1
        helper.unload()
    }

    // Props like inject's, but a missing or empty p is payload and a missing vt is date (clock fixed at NOW)

    @Test
    fun `props - a date property is the runtime clock in ms`() = runTest {
        sentWith("""[{"p":"payloadOutput","v":"","vt":"date"}]""") shouldBe """{"payloadOutput":1234556677}"""
    }

    @Test
    fun `props - an empty entry is payload with the date`() = runTest {
        sentWith("""[{}]""") shouldBe """{"payload":1234556677}"""
        sentWith("""[{"p":"","v":"x","vt":"str"}]""") shouldBe """{"payload":"x"}"""
    }

    @Test
    fun `props - typed inputs are evaluated like inject`() = runTest {
        sentWith("""[{"p":"payloadOutput","vt":"str","v":"exampleValue"}]""") shouldBe
            """{"payloadOutput":"exampleValue"}"""
        sentWith(
            """[{"p":"n","vt":"num","v":"42"},{"p":"b","vt":"bool","v":"true"},{"p":"j","vt":"json","v":"{\"a\":[1]}"},
               {"p":"e","vt":"env","v":"START_ENV"},{"p":"deep.x","vt":"str","v":"y"},
               {"p":"iso","vt":"date","v":"iso"}]""",
            env = mapOf("START_ENV" to "from env")
        ) shouldBe
            """{"n":42,"b":true,"j":{"a":[1]},"e":"from env","deep":{"x":"y"},"iso":"1970-01-15T06:55:56.677Z"}"""
    }

    @Test
    fun `props - empty or missing props send an empty message`() = runTest {
        sentWith("[]") shouldBe "{}"
        sentWith("null") shouldBe "{}"
        sentWith("""[null,"x",{"p":"a","vt":"str","v":"b"}]""") shouldBe """{"a":"b"}"""
    }

    @Test
    fun `props - an evaluation error is reported like inject, nothing is sent and the flag is not set`() = runTest {
        val helper = start(
            flows = propsFlow("""[{"p":"a","vt":"json","v":"{"},{"p":"b","vt":"jsonata","v":"1+1"},{"p":"c"}]""")
        )
        advance(1000)
        helper.helperNode("h1").messages.shouldBeEmpty()
        val call = helper.calls("s1").errors.single()
        call.msg!!["c"] shouldBe KgNumber(NOW.toDouble()) // the message as built so far, like inject's done(err)
        val error = call.message
        error shouldContain "unsupported: jsonata"
        error shouldContain "; "
        helper.getNode("s1")!!.context.get("started") shouldBe KgUndefined
        helper.unload()
    }

    @Test
    fun `does not fire before 100 ms`() = runTest {
        val helper = start()
        advanceTimeBy(99)
        runCurrent()
        helper.helperNode("h1").messages.shouldBeEmpty()
        advance(1)
        helper.helperNode("h1").messages shouldHaveSize 1
        helper.unload()
    }

    @Test
    fun `sets the started flag in node context`() = runTest {
        val helper = start()
        val node = helper.getNode("s1")!!
        node.context.get("started") shouldBe KgUndefined
        advance(100)
        node.context.get("started") shouldBe KgBool(true)
        helper.unload()
    }

    @Test
    fun `does not send when started is true`() = runTest {
        val helper = start()
        helper.getNode("s1")!!.context.set("started", KgBool(true))
        advance(1000)
        helper.helperNode("h1").messages.shouldBeEmpty()
        helper.calls("s1").warnings.shouldBeEmpty()
        helper.unload()
    }

    @Test
    fun `only boolean true counts as started`() = runTest {
        val helper = start()
        val node = helper.getNode("s1")!!
        node.context.set("started", KgString("true"))
        advance(100)
        helper.helperNode("h1").messages shouldHaveSize 1
        node.context.get("started") shouldBe KgBool(true)
        helper.unload()
    }

    @Test
    fun `close before 100 ms cancels the send`() = runTest {
        val helper = start()
        advance(50)
        helper.setFlows(withoutStart)
        advance(1000)
        helper.helperNode("h1").messages.shouldBeEmpty()
        helper.unload()
    }

    @Test
    fun `restarting the flows without a deploy does not fire again with a configured store`() = runTest {
        val helper = start(memoryStorage())
        advance(100)
        helper.runtime.stop()
        helper.runtime.startFlows()
        advance(1000)
        helper.calls("s1").sends shouldHaveSize 1
        helper.helperNode("h1").messages.shouldBeEmpty()
        helper.unload()
    }

    @Test
    fun `without contextStorage a restart fires again because closing deletes node context like Node-RED`() = runTest {
        val helper = start()
        advance(100)
        helper.runtime.stop()
        helper.runtime.startFlows()
        advance(100)
        helper.calls("s1").sends shouldHaveSize 2
        helper.unload()
    }

    @Test
    fun `two start nodes each fire once`() = runTest {
        val helper = start(
            flows = """[{"id":"f1","type":"tab"},
                {"id":"s1","type":"start","z":"f1","x":1,"y":1,"wires":[["h1"]]},
                {"id":"s2","type":"start","z":"f1","x":1,"y":1,"wires":[["h1"]]},
                {"id":"h1","type":"helper","z":"f1","x":1,"y":1}]"""
        )
        advance(1000)
        helper.helperNode("h1").messages shouldHaveSize 2
        helper.unload()
    }

    @Test
    fun `each subflow instance fires once and keeps its flag while the subflow template exists`() = runTest {
        fun instance(id: String) = """{"id":"$id","type":"subflow:sf1","z":"f1","x":1,"y":1,"wires":[["h1"]]},"""
        fun flows(vararg instances: String) = """[{"id":"f1","type":"tab"},
            {"id":"sf1","type":"subflow","name":"S","in":[],"out":[{"x":1,"y":1,"wires":[{"id":"st","port":0}]}]},
            {"id":"st","type":"start","z":"sf1","x":1,"y":1,"wires":[]},
            ${instances.joinToString("") { instance(it) }}
            {"id":"h1","type":"helper","z":"f1","x":1,"y":1}]"""
        val helper = start(memoryStorage(), flows("i1", "i2"))
        advance(1000)
        helper.helperNode("h1").messages shouldHaveSize 2
        helper.setFlows(flows("i1"))
        advance(1000)
        // Node-RED's context clean keeps `<templateNodeId>:<instanceId>` scopes as long as the template node exists
        helper.setFlows(flows("i1", "i2"))
        advance(1000)
        helper.helperNode("h1").messages.shouldBeEmpty()
        helper.setFlows(flows("i1", "i2", "i3"))
        advance(1000)
        helper.helperNode("h1").messages shouldHaveSize 1 // only the new instance i3
        helper.unload()
    }

    @Test
    fun `store errors are warned and the message is still sent`() = runTest {
        val failing = object : ContextStore by MemoryContextStore() {
            override suspend fun get(scope: String, key: String): KgValue = error("read failed")
            override suspend fun set(scope: String, key: String, value: KgValue) = error("write failed")
            override suspend fun flush() = error("flush failed")
        }
        val helper = start(storeSettings(failing))
        advance(100)
        helper.helperNode("h1").messages shouldHaveSize 1
        val warnings = helper.calls("s1").warnings.map { it.toString() }
        warnings shouldHaveSize 3
        warnings[0] shouldContain "read failed"
        warnings[1] shouldContain "write failed"
        warnings[2] shouldContain "flush failed"
        helper.unload()
    }

    @Test
    fun `a flush failure is warned and the message is still sent`() = runTest {
        val store = object : ContextStore by MemoryContextStore() {
            override suspend fun flush() = error("disk full")
        }
        val helper = start(storeSettings(store))
        advance(100)
        helper.helperNode("h1").messages shouldHaveSize 1
        helper.calls("s1").warnings.map { it.toString() }.single() shouldContain "disk full"
        helper.unload()
    }

    @Test
    fun `the send is not delayed by the flush`() = runTest {
        var helper: NodeTestHelper? = null
        var sendsAtFlush = -1
        val store = object : ContextStore by MemoryContextStore() {
            override suspend fun flush() {
                sendsAtFlush = helper!!.calls("s1").sends.size
            }
        }
        helper = start(storeSettings(store))
        advance(100)
        sendsAtFlush shouldBe 1
        helper.unload()
    }

    @Test
    fun `localfilesystem flag survives a second runtime on the same directory`() = runTest {
        val first = start(fileStorage())
        advance(100)
        first.helperNode("h1").messages shouldHaveSize 1
        // the first runtime is not closed (as after a hard kill): only the flush wrote the flag
        val second = start(fileStorage())
        advance(1000)
        second.helperNode("h1").messages.shouldBeEmpty()
        second.unload()
        first.unload()
    }

    @Test
    fun `deploying without the node and then with it again fires again`() = runTest {
        val helper = start(fileStorage())
        advance(100)
        helper.setFlows(withoutStart)
        advance(100)
        helper.setFlows(flow)
        advance(100)
        helper.calls("s1").sends shouldHaveSize 2
        helper.helperNode("h1").messages shouldHaveSize 1
        helper.unload()
    }
}

private const val NOW = 1234556677L

private fun removeRecursively(path: Path) {
    val metadata = SystemFileSystem.metadataOrNull(path) ?: return
    if (metadata.isDirectory) SystemFileSystem.list(path).forEach { removeRecursively(it) }
    SystemFileSystem.delete(path, mustExist = false)
}
