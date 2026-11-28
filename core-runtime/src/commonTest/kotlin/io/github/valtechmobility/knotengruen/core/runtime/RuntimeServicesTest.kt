// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS", "ktlint:standard:max-line-length")

package io.github.valtechmobility.knotengruen.core.runtime

import io.github.valtechmobility.knotengruen.core.model.InvalidExpressionException
import io.github.valtechmobility.knotengruen.core.model.JsRangeError
import io.github.valtechmobility.knotengruen.core.model.JsSyntaxError
import io.github.valtechmobility.knotengruen.core.model.JsTypeError
import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgBuffer
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.MessageCatalog
import io.github.valtechmobility.knotengruen.core.model.NodeModule
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.UnsupportedFeatureException
import io.github.valtechmobility.knotengruen.core.runtime.messages.CoreRuntimeMessages
import io.github.valtechmobility.knotengruen.core.runtime.typed.TypedInputEvaluator
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldMatch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class RuntimeServicesTest {
    @Test
    fun `i18n translates node and runtime keys with interpolation`() {
        val i18n = EN_US
        i18n.translate("inject.errors.toolong") shouldBe "Interval too large"
        i18n.translate("runtime:nodes.flow.error-loop") shouldBe "Message exceeded maximum number of catches"
        i18n.translate("runtime:nodes.flows.stopping-error", mapOf("message" to "x")) shouldBe "Error stopping node: x"
        i18n.translate("runtime:nodes.flows.stopping-error") shouldBe "Error stopping node: __message__"
        i18n.translate("runtime:nodes.flows.stopping-error", mapOf("message" to null)) shouldBe "Error stopping node: "
        i18n.translate("runtime:nodes.flows.stopping-error", mapOf("message" to KgNumber(1.0))) shouldBe
            "Error stopping node: 1"
        i18n.translate("no.such.key") shouldBe "no.such.key"
        i18n.translate("runtime:nodes.flow") shouldBe "nodes.flow"
        i18n.translate("x:y") shouldBe "y"
        I18n.identity.translate("a.b", emptyMap()) shouldBe "a.b"
        (i18n as Translator).translate("inject.errors.toolong", emptyMap()) shouldBe "Interval too large"
    }

    @Test
    fun `red exposes settings, util, t and getNode`() = runTest {
        val f = fixture(settings = """{"foo":"bar"}""")
        val red = f.runtime.red
        red.settings["foo"] shouldBe KgString("bar")
        red.settings.has("foo") shouldBe true
        red.settings.has("nope") shouldBe false
        red.t("inject.errors.toolong") shouldBe "Interval too large"
        red.util.generateId() shouldMatch Regex("[0-9a-f]{16}")
        assertSame(f.runtime.events, red.events)
        assertSame(f.runtime.comms, red.comms)
        assertSame(f.runtime.linkTargets, red.linkTargets)
        f.runtime.start(
            flowOf("""[{"id":"t1","type":"tab"},{"id":"n","x":1,"y":1,"z":"t1","type":"test","wires":[]}]""")
        )
        val node = red.getNode("n")!!
        red.util.evaluateNodeProperty(KgString("5"), "num", node, null) shouldBe KgNumber(5.0)
        assertNull(red.getNode("missing"))
        assertSame(f.runtime.envOf(node), f["n"].nodeEnv)
        val seen = mutableListOf<String>()
        f.runtime.eachNode { seen += (it["id"] as KgString).value }
        seen shouldContainExactly listOf("t1", "n")
        f.runtime.flows.size shouldBe 2
    }

    @Test
    fun `runtime property evaluator`() = runTest {
        val f = fixture(env = mapOf("E" to "ev"))
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab","env":[{"name":"O","value":"{\"a\":1}","type":"json"}]},{"id":"n","x":1,"y":1,"z":"t1","type":"test","wires":[]}]"""
            )
        )
        val node = f["n"]
        val ev = f.runtime.evaluator
        val msg = objOf("""{"payload":{"a":[1,2]}}""")
        ev.evaluate(KgNumber(1.0), "str", node, null) shouldBe KgString("1")
        ev.evaluate(KgString("TRUE"), "bool", node, null) shouldBe KgBool(true)
        ev.evaluate(KgString("x"), "bool", node, null) shouldBe KgBool(false)
        (ev.evaluate(KgString("""{"a":2}"""), "json", node, null) as KgObject)["a"] shouldBe KgNumber(2.0)
        ev.evaluate(KgString("payload.a[1]"), "msg", node, msg) shouldBe KgNumber(2.0)
        ev.evaluate(KgString("payload"), "msg", node, null) shouldBe KgString("payload")
        ev.evaluate(KgString("E"), "env", node, null) shouldBe KgString("ev")
        ev.evaluate(KgString("\${E}"), "env", node, null) shouldBe KgString("ev")
        ev.evaluate(KgString("a-\${E}-\${NOPE}"), "env", node, null) shouldBe KgString("a-ev-")
        ev.evaluate(KgString("NOPE"), "env", node, null) shouldBe KgString("")
        (ev.evaluate(KgString("O"), "env", node, null) as KgObject)["a"] shouldBe KgNumber(1.0)
        node.context.flow.set("k", KgNumber(3.0))
        node.context.global.set("g", KgNumber(4.0))
        ev.evaluate(KgString("k"), "flow", node, null) shouldBe KgNumber(3.0)
        ev.evaluate(KgString("#:(memory)::g"), "global", node, null) shouldBe KgNumber(4.0)
        ev.evaluate(KgString("x"), "other", node, null) shouldBe KgString("x")
        assertFailsWith<UnsupportedFeatureException> { ev.evaluate(KgString("1"), "jsonata", node, null) }
        val detached = RuntimePropertyEvaluator(TypedInputEvaluator(), EnvSource.of(mapOf("P" to "pv"))) { null }
        detached.evaluate(KgString("E"), "env", node, null) shouldBe KgString("")
        detached.evaluate(KgString("P"), "env", node, null) shouldBe KgString("pv")
        detached.evaluate(KgString("NR_NODE_ID"), "env", node, null) shouldBe KgString("n")
        detached.evaluate(KgString("NR_NODE_NAME"), "env", node, null) shouldBe KgString("")
        detached.evaluate(KgString("NR_NODE_PATH"), "env", node, null) shouldBe KgString("")
    }

    @Test
    fun `missing types stop the start and emit a runtime-state event`() = runTest {
        val f = fixture()
        val notes = mutableListOf<CommsMessage>()
        f.runtime.comms.subscribe { notes += it }
        f.runtime.start(
            flowOf("""[{"id":"t1","type":"tab"},{"id":"n","x":1,"y":1,"z":"t1","type":"nope","wires":[]}]""")
        )
        f.runtime.missingTypes shouldContainExactly listOf("nope")
        assertNull(f.runtime.getNode("n"))
        val note = notes.single { it.topic == "notification/runtime-state" }
        (note.data as KgObject)["error"] shouldBe KgString("missing-types")
        f.runtime.stop()
    }

    @Test
    fun `redeploy restarts flows and emits runtime-deploy`() = runTest {
        val f = fixture()
        val events = mutableListOf<String>()
        listOf("flows:starting", "flows:started", "flows:stopping", "flows:stopped").forEach { e ->
            f.runtime.events.on(e) { events += e }
        }
        f.runtime.setFlows(
            flowOf("""[{"id":"t1","type":"tab"},{"id":"n","x":1,"y":1,"z":"t1","type":"test","wires":[]}]"""),
            type = DeployType.NODES
        )
        f.runtime.started shouldBe false
        f.runtime.startFlows()
        io.github.valtechmobility.knotengruen.core.model.KgJson.stringify(
            f.runtime.comms.retained().single {
                it.topic ==
                    "notification/runtime-state"
            }.data
        ) shouldBe
            "{\"state\":\"start\"}"
        f.runtime.setFlows(
            flowOf("""[{"id":"t1","type":"tab"},{"id":"n","x":1,"y":1,"z":"t1","type":"test","wires":[]}]""")
        )
        events shouldContainExactly
            listOf(
                "flows:starting",
                "flows:started",
                "flows:stopping",
                "flows:stopped",
                "flows:starting",
                "flows:started"
            )
        // like Node-RED, runtime-state events of a deploy carry deploy:true (the editor then shows no stop/start toast)
        f.runtime.comms.retained().single { it.topic == "notification/runtime-state" }.data.let {
            io.github.valtechmobility.knotengruen.core.model.KgJson.stringify(it) shouldBe
                "{\"state\":\"start\",\"deploy\":true}"
        }
        f.runtime.comms.retained().any { it.topic == "notification/runtime-deploy" } shouldBe true
        f.runtime.stop()
        f.runtime.stop()
        f.runtime.started shouldBe false
    }

    @Test
    fun `credentials are attached to nodes`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab","env":[{"name":"U","value":"envuser","type":"str"}]},
                {"id":"n","x":1,"y":1,"z":"t1","type":"test","wires":[],"credentials":{"pass":"p1"}},
                {"id":"m","x":1,"y":1,"z":"t1","type":"test","wires":[]}]"""
            ),
            objOf("""{"m":{"user":"${'$'}{U}"}}""")
        )
        f["n"].config.credentials["pass"] shouldBe KgString("p1")
        f["m"].config.credentials["user"] shouldBe KgString("envuser")
        f.runtime.flows.items.none { (it as KgObject).containsKey("credentials") } shouldBe true
    }

    @Test
    fun `i18n without catalogs returns the keys without namespace (D48)`() {
        I18n.keys.namespaces shouldBe emptySet()
        I18n.keys.translate("inject.errors.toolong") shouldBe "inject.errors.toolong"
        I18n.keys.translate("runtime:nodes.flow.error-loop") shouldBe "nodes.flow.error-loop"
        I18n.keys.translate("a-module/a-set:x.errors.y", mapOf("p" to 1)) shouldBe "x.errors.y"
    }

    @Test
    fun `i18n translates the namespaces of node module catalogs (D48)`() {
        val i18n = I18n(
            CoreRuntimeMessages.catalogs + MessageCatalog("a-module/a-set") { """{"x":{"y":"value __p__"}}""" }
        )
        i18n.namespaces shouldBe setOf("node-red", "runtime", "a-module/a-set")
        i18n.translate("a-module/a-set:x.y", mapOf("p" to 1)) shouldBe "value 1"
        i18n.translate("a-module/a-set:x.z") shouldBe "x.z"
        i18n.translate("inject.errors.toolong") shouldBe "Interval too large"
    }

    @Test
    fun `i18n returns the key when a prefix of a nested key is a string`() {
        // i18next: a path that does not resolve completely returns the key (checked with the reference runtime)
        EN_US.translate("runtime:nodes.flow.error-loop.x") shouldBe "nodes.flow.error-loop.x"
        EN_US.translate("inject.errors.toolong.more") shouldBe "inject.errors.toolong.more"
    }

    @Test
    fun `credential store extract rules`() {
        val log = RuntimeLog()
        val logs = mutableListOf<LogEntry>()
        log.addHandler { logs += it }
        val registry = NodeRegistry().apply { registerAll(probeTypes(Probe())) }
        registry.register(NodeType("plain", "x/plain") { error("unused") })
        val store = CredentialStore(registry, log, EN_US)
        store.add("a", objOf("""{"user":"u","pass":"p"}"""))
        store.dirty shouldBe true
        store.export()
        store.dirty shouldBe false
        store.extract(objOf("""{"id":"a","type":"test","credentials":{"user":"u2","pass":"__PWRD__"}}"""))
        store.get("a")!!["user"] shouldBe KgString("u2")
        store.get("a")!!["pass"] shouldBe KgString("p")
        store.extract(objOf("""{"id":"a","type":"test","credentials":{"user":" "}}"""))
        store.get("a")!!["user"] shouldBe KgUndefined
        store.extract(objOf("""{"id":"s","type":"subflow:x","credentials":{"k":"v","p":"__PWRD__"}}"""))
        store.get("s")!!.keys() shouldContainExactly listOf("k")
        store.extract(objOf("""{"id":"s","type":"subflow:x","credentials":{"k":""}}"""))
        store.get("s")!!.keys() shouldContainExactly emptyList()
        store.extract(objOf("""{"id":"u","type":"unknown","credentials":{"k":"v"}}"""))
        store.get("u")!!["k"] shouldBe KgString("v")
        store.extract(objOf("""{"id":"p","type":"plain","credentials":{"k":"v"}}"""))
        assertNull(store.get("p"))
        logs.single().level shouldBe LogLevel.WARN
        store.clean(flowOf("""[{"id":"a"}]"""))
        assertNull(store.get("s"))
        store.delete("a")
        assertNull(store.get("a"))
        store.add("z", KgObject())
        store.clear()
        assertNull(store.get("z"))
    }

    @Test
    fun `credential store extracts global-config map credentials`() {
        val log = RuntimeLog()
        val logs = mutableListOf<LogEntry>()
        log.addHandler { logs += it }
        // nodes-common registers global-config without a credentials definition (91-global-config.js)
        val registry = NodeRegistry().apply { register(NodeType("global-config", "x/gc") { error("unused") }) }
        val store = CredentialStore(registry, log, EN_US)
        fun map() = store.get("gc")!!["map"] as KgObject
        store.extract(
            objOf("""{"id":"gc","type":"global-config","credentials":{"map":{"A":"a1","has_A":true,"B":"b1"}}}""")
        )
        map().keys() shouldContainExactly listOf("A", "has_A", "B")
        map()["A"] shouldBe KgString("a1")
        map()["has_A"] shouldBe KgBool(true)
        store.export()
        store.extract(
            objOf("""{"id":"gc","type":"global-config","credentials":{"map":{"A":"__PWRD__","has_A":true,"B":"b2"}}}""")
        )
        map()["A"] shouldBe KgString("a1")
        map()["B"] shouldBe KgString("b2")
        store.dirty shouldBe true
        store.extract(objOf("""{"id":"gc","type":"global-config","credentials":{"map":{"A":"__PWRD__"}}}"""))
        map().keys() shouldContainExactly listOf("A")
        map()["A"] shouldBe KgString("a1")
        // an empty value is removed with its flag and then stored again as "" (JS falsy checks)
        store.extract(objOf("""{"id":"gc","type":"global-config","credentials":{"map":{"A":""}}}"""))
        map().keys() shouldContainExactly listOf("A")
        map()["A"] shouldBe KgString("")
        store.extract(objOf("""{"id":"gc","type":"global-config","credentials":{}}"""))
        map().keys() shouldContainExactly emptyList()
        logs shouldBe emptyList()
    }

    @Test
    fun `global cred env vars resolve from inline global-config credentials`() = runTest {
        val f =
            fixture(extraTypes = listOf(NodeType("global-config", "x/gc") { ProbeNode(it, Probe(), ProbeMode.TEST) }))
        fun flows(creds: String) = flowOf(
            """[{"id":"t1","type":"tab"},
            {"id":"gc","type":"global-config","env":[{"name":"C","value":"","type":"cred"}],"credentials":$creds},
            {"id":"1","x":10,"y":10,"z":"t1","type":"test","wires":[]}]"""
        )
        f.runtime.start(flows("""{"map":{"C":"secret","has_C":true}}"""))
        f["1"].nodeEnv.getSetting("C") shouldBe KgString("secret")
        f.runtime.setFlows(flows("""{"map":{"C":"__PWRD__","has_C":true}}"""))
        f["1"].nodeEnv.getSetting("C") shouldBe KgString("secret")
        f.runtime.flows.items.none { (it as KgObject).containsKey("credentials") } shouldBe true
        f.runtime.stop()
    }

    @Test
    fun `link targets resolve by id, flow-local name and unique name`() = runTest {
        val f = fixture(
            extraTypes = listOf(NodeType("link in", "x/link") { ProbeNode(it, Probe(), ProbeMode.TEST) })
        )
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},{"id":"t2","type":"tab"},
                {"id":"li1","x":1,"y":1,"z":"t1","type":"link in","name":"a","wires":[]},
                {"id":"li2","x":1,"y":1,"z":"t2","type":"link in","name":"a","wires":[]},
                {"id":"li3","x":1,"y":1,"z":"t2","type":"link in","name":"b","wires":[]},
                {"id":"li4","x":1,"y":1,"z":"t2","type":"link in","wires":[]},
                {"id":"src","x":1,"y":1,"z":"t1","type":"test","wires":[]},
                {"id":"src2","x":1,"y":1,"z":"t3","type":"test","wires":[]}]"""
            )
        )
        val links = f.runtime.linkTargets
        listOf("li1", "li2", "li3", "li4").forEach { links.register(f.runtime.getNode(it)!!) }
        links.register(f.runtime.getNode("li1")!!)
        val src = f["src"]
        links.getTargetNode(src, "li2").id shouldBe "li2"
        links.getTargetNode(src, "a").id shouldBe "li1"
        links.getTargetNode(src, "b").id shouldBe "li3"
        links.getTargetNode(src, "li4").id shouldBe "li4"
        assertFailsWith<IllegalStateException> { links.getTargetNode(f["src2"], "a") }.message shouldBe
            "Multiple link-in nodes named 'a' found"
        assertFailsWith<IllegalStateException> { links.getTargetNode(src, "zzz") }.message shouldBe
            "target link-in node 'zzz' not found"
        assertFailsWith<IllegalStateException> { links.getTargetNode(src, "src") }
        assertFailsWith<IllegalArgumentException> { links.register(src) }
        links.remove(src)
        links.remove(f.runtime.getNode("li3")!!)
        assertFailsWith<IllegalStateException> { links.getTargetNode(src, "b") }
        links.clear()
        assertFailsWith<IllegalStateException> { links.getTargetNode(src, "li2") }
    }

    @Test
    fun `link targets exclude link-in nodes inside subflow instances from the name fallback`() = runTest {
        // link in nodes register while they are constructed, like LinkInNode
        val linkIn = NodeType("link in", "x/link") { env ->
            ProbeNode(env, Probe(), ProbeMode.TEST).also { env.red.linkTargets.register(it) }
        }
        val f = fixture(extraTypes = listOf(linkIn))
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},{"id":"t2","type":"tab"},
                {"id":"sf1","type":"subflow","name":"S","in":[],"out":[]},
                {"id":"sf2","type":"subflow","name":"N","in":[],"out":[]},
                {"id":"na","z":"sf2","type":"link in","name":"a","x":1,"y":1,"wires":[]},
                {"id":"nested","z":"sf1","type":"subflow:sf2","x":1,"y":1,"wires":[]},
                {"id":"sa","z":"sf1","type":"link in","name":"a","x":1,"y":1,"wires":[]},
                {"id":"sb","z":"sf1","type":"link in","name":"b","x":1,"y":1,"wires":[]},
                {"id":"li1","x":1,"y":1,"z":"t1","type":"link in","name":"a","wires":[]},
                {"id":"s1","x":1,"y":1,"z":"t2","type":"subflow:sf1","wires":[]},
                {"id":"src","x":1,"y":1,"z":"t2","type":"test","wires":[]}]"""
            )
        )
        val links = f.runtime.linkTargets
        links.getTargetNode(f["src"], "a").id shouldBe "li1"
        assertFailsWith<IllegalStateException> { links.getTargetNode(f["src"], "b") }.message shouldBe
            "target link-in node 'b' not found"
        // by id and by name inside the instance's own flow they are still found
        links.getTargetNode(f["src"], "s1-sb").id shouldBe "s1-sb"
        // a link-in of a nested subflow instance was registered too, and is excluded as well
        f.runtime.getNode("s1-nested-na")!!.type shouldBe "link in"
        f.runtime.stop()
    }

    @Test
    fun `comms forwards runtime events and supports unsubscribe`() {
        val events = EventBus()
        val comms = RuntimeComms(events)
        val got = mutableListOf<CommsMessage>()
        val sub = comms.subscribe { got += it }
        events.emit("runtime-event", objOf("""{"id":"x","retain":false}"""))
        got.single().topic shouldBe "notification/x"
        events.emit("node-status", objOf("""{"id":"n","status":{"text":"a"}}"""))
        events.emit("node-status", objOf("""{"id":"n"}"""))
        comms.retained().none { it.topic == "status/n" } shouldBe true
        events.emit("node-status", objOf("""{"id":"m","status":{}}"""))
        got.size shouldBe 2
        got.map { it.retain } shouldBe listOf(false, true)
        comms.publish("r", KgString("d"), true)
        comms.retained().single { it.topic == "r" } shouldBe CommsMessage("r", KgString("d"), retain = true)
        got.last().retain shouldBe true
        sub.cancel()
        comms.publish("t", KgString("d"), false)
        got.size shouldBe 3
        events.listenerCount("node-status") shouldBe 1
        val s = events.on("e") { error("removed") }
        s.cancel()
        events.emit("e", KgUndefined)
    }

    @Test
    fun `error helpers mimic JS error strings`() {
        errorMessageOf("s") shouldBe "s"
        errorMessageOf(KgNumber(1.0)) shouldBe "1"
        errorMessageOf(IllegalStateException("m")) shouldBe "Error: m"
        errorMessageOf(IllegalStateException()) shouldBe "Error"
        errorMessageOf(JsTypeError("t")) shouldBe "TypeError: t"
        errorMessageOf(JsRangeError("r")) shouldBe "RangeError: r"
        errorMessageOf(JsSyntaxError("s")) shouldBe "SyntaxError: s"
        errorMessageOf(42) shouldBe "42"
        errorCodeOf(InvalidExpressionException("x")) shouldBe "INVALID_EXPR"
        errorCodeOf("x") shouldBe null
        isTruthyError(null) shouldBe false
        isTruthyError("") shouldBe false
        isTruthyError(KgBool(false)) shouldBe false
        isTruthyError(KgString("x")) shouldBe true
        isTruthyError(false) shouldBe false
        isTruthyError(Exception()) shouldBe true
        isTruthyError(KgBuffer(ByteArray(0))) shouldBe true
    }

    @Test
    fun `registry registers node modules`() {
        val type = NodeType("t", "x/t") { error("unused") }
        val module = object : NodeModule {
            override val types = listOf(type)
        }
        val registry = NodeRegistry().apply { registerModule(module) }
        assertSame(type, registry["t"])
        assertTrue("t" in registry)
        registry.all() shouldContainExactly listOf(type)
        registry.clear()
        assertNull(registry["t"])
    }

    @Test
    fun `log handlers can be removed`() {
        val log = RuntimeLog()
        val got = mutableListOf<LogEntry>()
        val sub = log.addHandler { got += it }
        log.log(LogLevel.INFO, "a")
        sub.cancel()
        log.log(LogLevel.INFO, "b")
        got.map { it.msg } shouldContainExactly listOf("a")
    }
}
