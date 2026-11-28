package io.github.valtechmobility.knotengruen.host.node.runtime

import HostChannel
import KnotengruenRuntime
import RuntimeOptions
import createRuntime
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.await
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.js.Promise
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds

/** The JS facade, driven like a JS consumer would (plain objects, Promises, listeners); real time. */
class KnotengruenRuntimeFacadeTest {
    private val runtimes = mutableListOf<KnotengruenRuntime>()

    private fun runtime(options: dynamic = null): KnotengruenRuntime =
        createRuntime(options.unsafeCast<RuntimeOptions?>()).also { runtimes.add(it) }

    @AfterTest
    fun closeAll() {
        runtimes.forEach { it.close() }
    }

    private fun json(text: String): dynamic = JSON.parse(text)

    // real time: the runtime runs on Dispatchers.Default, runTest's virtual clock would time out immediately
    private suspend fun <T> Promise<T>.get(): T = withContext(Dispatchers.Default) {
        withTimeout(10.seconds) { await() }
    }

    /** Waits (real time) until [condition] holds. */
    private suspend fun eventually(condition: () -> Boolean) = withContext(Dispatchers.Default) {
        withTimeout(10.seconds) { while (!condition()) delay(10) }
    }

    private suspend fun rejection(promise: Promise<*>): dynamic {
        var error: dynamic = null
        try {
            promise.get()
        } catch (e: Throwable) {
            error = e
        }
        return error ?: throw AssertionError("promise did not reject")
    }

    private fun HostChannel.received(): MutableList<dynamic> = mutableListOf<dynamic>().also { list ->
        on("message") { list.add(it) }
    }

    @Test
    fun createRuntimeRegistersAllNodeModules() = runTest {
        val rt = runtime()
        rt.state shouldBe "created"
        val expected = listOf("inject", "debug", "change", "switch", "template", "join", "http request") +
            listOf("host in", "host out", "start")
        rt.nodeTypes.toList() shouldContainAll expected
    }

    @Test
    fun injectToHostOutReachesChannelListeners() = runTest {
        val rt = runtime()
        val received = rt.channel("events").received()
        val rev = rt.setFlows(
            """[{"id":"t1","type":"tab"},
            {"id":"i","type":"inject","z":"t1","once":true,"props":[{"p":"payload"}],"payload":"42","payloadType":"num","wires":[["o"]]},
            {"id":"o","type":"host out","z":"t1","channel":"events","wires":[]}]"""
        ).get()
        rev.length shouldBe 64
        rt.start().get()
        rt.state shouldBe "started"
        eventually { received.size == 1 }
        (received[0].payload as Double) shouldBe 42.0
        (received[0]._msgid is String) shouldBe true
    }

    @Test
    fun hostInThroughSwitchToHostOut() = runTest {
        val rt = runtime()
        val high = rt.channel("high").received()
        val low = rt.channel("low").received()
        rt.setFlows(
            json(
                """[{"id":"t1","type":"tab"},
                {"id":"i","type":"host in","z":"t1","channel":"in","wires":[["s"]]},
                {"id":"s","type":"switch","z":"t1","property":"payload","propertyType":"msg",
                 "rules":[{"t":"gt","v":"10","vt":"num"},{"t":"else"}],"checkall":"true","outputs":2,"wires":[["h"],["l"]]},
                {"id":"h","type":"host out","z":"t1","channel":"high","wires":[]},
                {"id":"l","type":"host out","z":"t1","channel":"low","wires":[]}]"""
            )
        ).get()
        rt.start().get()
        val msg = json("""{"payload": 50, "extra": {"buf": null}}""")
        rt.channel("in").send(msg).get() shouldBe 1
        msg.payload = 1 // the message was converted when sent
        rt.channel("in").send(json("""{"payload": 5}""")).get() shouldBe 1
        rt.channel("nobody").send(json("""{"payload": 5}""")).get() shouldBe 0
        eventually { high.size == 1 && low.size == 1 }
        (high[0].payload as Double) shouldBe 50.0
        (low[0].payload as Double) shouldBe 5.0
    }

    @Test
    fun removedChannelListenersReceiveNothing() = runTest {
        val rt = runtime()
        val received = mutableListOf<dynamic>()
        val remove = rt.channel("out").on("message") { received.add(it) }
        val kept = rt.channel("out").received()
        rt.setFlows(
            """[{"id":"i","type":"host in","z":"t1","channel":"in","wires":[["o"]]},{"id":"t1","type":"tab"},
            {"id":"o","type":"host out","z":"t1","channel":"out","wires":[]}]"""
        ).get()
        rt.start().get()
        remove()
        rt.channel("in").send(json("""{"payload": 1}""")).get()
        eventually { kept.size == 1 }
        received.size shouldBe 0
    }

    @Test
    fun missingTypesRejectAndEmitRuntimeEvent() = runTest {
        val rt = runtime()
        val events = mutableListOf<dynamic>()
        rt.on("runtime") { events.add(it) }
        val error = rejection(rt.setFlows("""[{"id":"x","type":"nope","wires":[]}]"""))
        (error.code as String) shouldBe "MISSING_TYPES"
        (error.types as Array<String>).toList() shouldBe listOf("nope")
        (error is Throwable) shouldBe true
        eventually { events.any { it.type == "missing-types" } }
    }

    @Test
    fun invalidFlowsRejectWithInvalidArgument() = runTest {
        val rt = runtime()
        (rejection(rt.setFlows("{not json")).code as String) shouldBe "INVALID_ARGUMENT"
        (rejection(rt.setFlows(json("""{"a":1}"""))).code as String) shouldBe "INVALID_ARGUMENT"
        (rejection(rt.setFlows(json("[]"), null, "bogus")).code as String) shouldBe "INVALID_ARGUMENT"
    }

    @Test
    fun debugStatusAndRuntimeEventsAreDelivered() = runTest {
        val rt = runtime()
        val debug = mutableListOf<dynamic>()
        val status = mutableListOf<dynamic>()
        val events = mutableListOf<dynamic>()
        rt.on("debug") { debug.add(it) }
        rt.on("status") { status.add(it) }
        rt.on("runtime") { events.add(it) }
        val rev = rt.setFlows(
            """[{"id":"t1","type":"tab"},
            {"id":"i","type":"inject","z":"t1","once":true,"props":[{"p":"payload"}],"payload":"hi","payloadType":"str","wires":[["d"]]},
            {"id":"d","type":"debug","z":"t1","active":true,"tosidebar":true,"console":false,"tostatus":true,
             "complete":"payload","targetType":"msg","statusVal":"payload","statusType":"auto","wires":[]}]"""
        ).get()
        rt.start().get()
        eventually { debug.isNotEmpty() && status.any { it.status.text == "hi" } }
        (debug[0].id as String) shouldBe "d"
        (debug[0].msg as String) shouldBe "hi"
        (status.first { it.status.text == "hi" }.nodeId as String) shouldBe "d"
        eventually { events.any { it.type == "flows-started" } }
        events.map { it.type as String } shouldContain "deployed"
        (events.first { it.type == "deployed" }.revision as String) shouldBe rev
    }

    @Test
    fun uncaughtErrorsAndLogsAreDelivered() = runTest {
        val rt = runtime(json("""{"logLevel": "warn"}"""))
        val errors = mutableListOf<dynamic>()
        val logs = mutableListOf<dynamic>()
        rt.on("uncaughtError") { errors.add(it) }
        rt.on("log") { logs.add(it) }
        rt.setFlows(
            """[{"id":"t1","type":"tab"},
            {"id":"i","type":"inject","z":"t1","once":true,"props":[{"p":"payload"}],"payload":"1","payloadType":"num","wires":[["c"]]},
            {"id":"c","type":"change","z":"t1","rules":[{"t":"set","p":"payload","pt":"msg","to":"$$$","tot":"jsonata"}],"wires":[[]]}]"""
        ).get()
        rt.start().get()
        eventually { logs.any { it.level == "error" } }
        logs.none { it.level == "info" } shouldBe true // below logLevel
        val log = logs.first { it.level == "error" }
        (log.nodeId as String) shouldBe "c"
        (log.message as String) shouldContain "unsupported: jsonata"
    }

    @Test
    fun nodeErrorsWithAMessageAreUncaught() = runTest {
        val rt = runtime()
        val errors = mutableListOf<dynamic>()
        rt.on("uncaughtError") { errors.add(it) }
        rt.setFlows(
            """[{"id":"t1","type":"tab"},
            {"id":"i","type":"inject","z":"t1","once":true,"props":[{"p":"payload"}],"payload":"1","payloadType":"num","wires":[["h"]]},
            {"id":"h","type":"http request","z":"t1","method":"GET","ret":"txt","url":"","wires":[[]]}]"""
        ).get()
        rt.start().get()
        eventually { errors.isNotEmpty() }
        (errors[0].nodeId as String) shouldBe "h"
        (errors[0].nodeType as String) shouldBe "http request"
        (errors[0].flowId as String) shouldBe "t1"
        (errors[0].msg.payload as Double) shouldBe 1.0
    }

    @Test
    fun locationProviderOptionFeedsLocationSwitch() = runTest {
        // the provider's next answer: a Promise, a plain value, null, or a rejection / throw
        val state: dynamic = js("({ answer: function() { return Promise.resolve({ lat: 1, lng: 1 }); } })")
        val options: dynamic = js("({})")
        options.locationProvider = js("(function(state) { return function() { return state.answer(); }; })")(state)
        val rt = runtime(options)
        val inside = rt.channel("inside").received()
        val outside = rt.channel("outside").received()
        val errors = mutableListOf<dynamic>()
        rt.on("uncaughtError") { errors.add(it) }
        val square = """{"type":"Polygon","coordinates":[[[0,0],[2,0],[2,2],[0,2],[0,0]]]}"""
        rt.setFlows(
            json(
                """[{"id":"t1","type":"tab"},
                {"id":"i","type":"host in","z":"t1","channel":"in","wires":[["s"]]},
                {"id":"s","type":"location_switch","z":"t1","rules":[{"t":"inside","v":$square,"vt":"object"},{"t":"else"}],
                 "outputs":2,"wires":[["a"],["b"]]},
                {"id":"a","type":"host out","z":"t1","channel":"inside","wires":[]},
                {"id":"b","type":"host out","z":"t1","channel":"outside","wires":[]}]"""
            )
        ).get()
        rt.start().get()
        suspend fun send(payload: Int) = rt.channel("in").send(json("""{"payload": $payload}""")).get()
        send(1)
        eventually { inside.size == 1 }
        state.answer = js("(function() { return { lat: 5, lng: 5 }; })")
        send(2)
        eventually { outside.size == 1 }
        state.answer = js("(function() { return Promise.resolve(null); })")
        send(3)
        state.answer = js("(function() { return Promise.reject(new Error('gps unavailable')); })")
        send(4)
        eventually { errors.size == 1 }
        state.answer = js("(function() { throw 'no gps'; })")
        send(5)
        eventually { errors.size == 2 }
        state.answer = js("(function() { return { lat: 'x', lng: 1 }; })")
        send(6)
        state.answer = js("(function() { return Promise.resolve({ lat: 1, lng: 1 }); })")
        send(7)
        eventually { inside.size == 2 }
        (inside.map { it.payload as Double }) shouldBe listOf(1.0, 7.0)
        (outside.map { it.payload as Double }) shouldBe listOf(2.0)
        (errors[0].message as String) shouldContain "gps unavailable"
        (errors[0].msg.payload as Double) shouldBe 4.0
        (errors[1].message as String) shouldContain "no gps"
        (errors[1].msg.payload as Double) shouldBe 5.0
    }

    @Test
    fun httpUrlExpanderOptionExpandsTheConfiguredUrl() = runTest {
        // a local server answering "hello" on every path; the hook replaces {base} with its URL
        val server: dynamic = js(
            "require('http').createServer(function(q, r) { r.end('hello:' + q.url); })"
        )
        val listening = Promise<Unit> { resolve, _ -> server.listen(0, "127.0.0.1") { resolve(Unit) } }
        listening.get()
        try {
            val base = "http://127.0.0.1:" + (server.address().port as Int)
            val state: dynamic = js("({ calls: [] })")
            state.answer =
                js("(function(base) { return function(url) { return url.replace('{base}', base); }; })")(base)
            val options: dynamic = js("({})")
            options.httpUrlExpander = js(
                "(function(s) { return function(url, msg) { s.calls.push([url, msg.topic]); return s.answer(url); }; })"
            )(state)
            val rt = runtime(options)
            val out = rt.channel("out").received()
            val errors = mutableListOf<dynamic>()
            rt.on("uncaughtError") { errors.add(it) }
            rt.setFlows(
                json(
                    """[{"id":"t1","type":"tab"},
                    {"id":"i","type":"host in","z":"t1","channel":"in","wires":[["r"]]},
                    {"id":"r","type":"http request","z":"t1","method":"GET","ret":"txt","url":"{base}/items/{{id}}",
                     "wires":[["o"]]},
                    {"id":"o","type":"host out","z":"t1","channel":"out","wires":[]}]"""
                )
            ).get()
            rt.start().get()
            suspend fun send(msg: String) = rt.channel("in").send(json(msg)).get()
            send("""{"topic":"a","id":"42"}""")
            eventually { out.size == 1 }
            (out[0].payload as String) shouldBe "hello:/items/42"
            (JSON.stringify(state.calls)) shouldBe """[["{base}/items/{{id}}","a"]]"""
            state.answer = js("(function(b) { return function() { return Promise.resolve(b + '/async'); }; })")(base)
            send("""{"topic":"b"}""")
            eventually { out.size == 2 }
            (out[1].payload as String) shouldBe "hello:/async"
            state.answer = js("(function() { return Promise.reject(new Error('no base URL')); })")
            send("""{"topic":"c"}""")
            eventually { errors.size == 1 }
            state.answer = js("(function() { throw 'boom'; })")
            send("""{"topic":"d"}""")
            eventually { errors.size == 2 }
            state.answer = js("(function() { return 42; })")
            send("""{"topic":"e"}""")
            eventually { errors.size == 3 }
            (errors.map { it.message as String }) shouldBe
                listOf("no base URL", "boom", "httpUrlExpander must return a string, got number")
            (errors[0].msg.topic as String) shouldBe "c"
            out.size shouldBe 2
        } finally {
            server.close()
        }
    }

    @Test
    fun clockOptionIsDateNowOfTheFlows() = runTest {
        // R-NODEJS-19: typed input `date` and log timestamps read the host's clock
        val state: dynamic = js("({ now: 1710243000000 })")
        val options: dynamic = js("({})")
        options.clock = js("(function(s) { return function() { return s.now; }; })")(state)
        val rt = runtime(options)
        val out = rt.channel("out").received()
        rt.setFlows(
            json(
                """[{"id":"t1","type":"tab"},
                {"id":"i","type":"host in","z":"t1","channel":"in","wires":[["c"]]},
                {"id":"c","type":"change","z":"t1","rules":[{"t":"set","p":"payload","pt":"msg","to":"","tot":"date"}],
                 "wires":[["o"]]},
                {"id":"o","type":"host out","z":"t1","channel":"out","wires":[]}]"""
            )
        ).get()
        rt.start().get()
        rt.channel("in").send(json("{}")).get()
        eventually { out.size == 1 }
        (out[0].payload as Double) shouldBe 1710243000000.0
        state.now = 1710246600000.0 // a JS number (a Kotlin Long is an object in JS)
        rt.channel("in").send(json("{}")).get()
        eventually { out.size == 2 }
        (out[1].payload as Double) shouldBe 1710246600000.0
    }

    @Test
    fun clockMustBeAFunction() = runTest {
        val e = runCatching { runtime(json("""{"clock": 5}""")) }.exceptionOrNull().asDynamic()
        (e.code as String) shouldBe "INVALID_ARGUMENT"
        (e.message as String) shouldContain "clock"
    }

    @Test
    fun httpUrlExpanderMustBeAFunction() = runTest {
        val e = runCatching { runtime(json("""{"httpUrlExpander": "x"}""")) }.exceptionOrNull().asDynamic()
        (e.code as String) shouldBe "INVALID_ARGUMENT"
        (e.message as String) shouldContain "httpUrlExpander"
    }

    @Test
    fun locationProviderMustBeAFunction() = runTest {
        val e = runCatching { runtime(json("""{"locationProvider": 1}""")) }.exceptionOrNull().asDynamic()
        (e.code as String) shouldBe "INVALID_ARGUMENT"
        (e.message as String) shouldContain "locationProvider"
    }

    private suspend fun envPayload(options: dynamic): String? {
        val rt = runtime(options)
        val received = rt.channel("out").received()
        rt.setFlows(
            """[{"id":"t1","type":"tab"},
            {"id":"i","type":"inject","z":"t1","once":true,"props":[{"p":"payload"}],"payload":"KNOTENGRUEN_FACADE_TEST","payloadType":"env","wires":[["o"]]},
            {"id":"o","type":"host out","z":"t1","channel":"out","wires":[]}]"""
        ).get()
        rt.start().get()
        eventually { received.isNotEmpty() }
        return received[0].payload as? String
    }

    @Test
    fun envComesFromOptionsOrProcessEnv() = runTest {
        js("process.env.KNOTENGRUEN_FACADE_TEST = 'from-process'")
        envPayload(null) shouldBe "from-process"
        envPayload(json("""{"env": {"KNOTENGRUEN_FACADE_TEST": "from-options"}}""")) shouldBe "from-options"
        (envPayload(json("""{"env": false}""")) == "from-process") shouldBe false
    }

    @Test
    fun getFlowsReturnsFlowsAndRevision() = runTest {
        val rt = runtime()
        val rev = rt.setFlows(json("""[{"id":"t1","type":"tab","label":"Flow 1"}]""")).get()
        val result = rt.getFlows().get()
        (result.rev as String) shouldBe rev
        (JSON.stringify(result.flows)) shouldBe """[{"id":"t1","type":"tab","label":"Flow 1"}]"""
    }

    @Test
    fun invalidOptionsAndEventsThrow() = runTest {
        val e1 = runCatching { runtime(json("""{"logLevel": "loud"}""")) }.exceptionOrNull().asDynamic()
        (e1.code as String) shouldBe "INVALID_ARGUMENT"
        val e2 = runCatching { runtime(json("""{"fileStorage": true}""")) }.exceptionOrNull().asDynamic()
        (e2.message as String) shouldContain "userDir"
        val rt = runtime()
        val e3 = runCatching { rt.on("nope") {} }.exceptionOrNull().asDynamic()
        (e3.code as String) shouldBe "INVALID_ARGUMENT"
        val e4 = runCatching { rt.channel("x").on("data") {} }.exceptionOrNull().asDynamic()
        (e4.message as String) shouldContain "\"message\""
    }

    @Test
    fun closedRuntimeRejectsCalls() = runTest {
        val rt = runtime()
        rt.start().get()
        rt.stop().get()
        rt.state shouldBe "stopped"
        rt.close().get()
        rt.close().get()
        rt.state shouldBe "closed"
        (rejection(rt.start()).code as String) shouldBe "INVALID_STATE"
        (rejection(rt.channel("x").send(json("{}"))).code as String) shouldBe "INVALID_STATE"
    }

    @Test
    fun fileStorageKeepsFlowsAcrossRuntimes() = runTest {
        val fs: dynamic = js("require('fs')")
        val dir = fs.mkdtempSync(js("require('path').join(require('os').tmpdir(), 'knotengruen-facade-')")) as String
        try {
            val options = json("""{"fileStorage": true}""")
            options.userDir = dir
            val first = runtime(options)
            val rev = first.setFlows(json("""[{"id":"t1","type":"tab"}]""")).get()
            first.close().get()
            (fs.readFileSync("$dir/flows.json", "utf8") as String) shouldBe """[{"id":"t1","type":"tab"}]"""
            val second = runtime(options)
            second.start().get()
            (second.getFlows().get().rev as String) shouldBe rev
            second.reload().get() shouldBe rev
            (rejection(runtime().reload()).code as String) shouldBe "INVALID_STATE"
        } finally {
            fs.rmSync(dir, js("({recursive: true, force: true})"))
        }
    }

    @Test
    fun stopFlowsKeepsTheFlowsStoppedAcrossRuntimes() = runTest {
        val fs: dynamic = js("require('fs')")
        val dir = fs.mkdtempSync(js("require('path').join(require('os').tmpdir(), 'knotengruen-facade-')")) as String
        try {
            val options = json("""{"fileStorage": true}""")
            options.userDir = dir
            val first = runtime(options)
            first.setFlows(json("""[{"id":"t1","type":"tab"}]""")).get()
            first.flowState shouldBe "stop"
            first.start().get()
            first.flowState shouldBe "start"
            first.stopFlows().get()
            first.flowState shouldBe "stop"
            first.state shouldBe "started"
            first.close().get()
            val config = fs.readFileSync("$dir/.config.runtime.json", "utf8") as String
            config shouldContain "\"runtimeFlowState\": \"stop\""
            val second = runtime(options)
            second.start().get()
            second.flowState shouldBe "stop"
            second.startFlows().get()
            second.flowState shouldBe "start"
        } finally {
            fs.rmSync(dir, js("({recursive: true, force: true})"))
        }
    }

    @Test
    fun stateInContextOptionsKeepFilterAndCounterStateAcrossRuntimes() = runTest {
        val fs: dynamic = js("require('fs')")
        val dir = fs.mkdtempSync(js("require('path').join(require('os').tmpdir(), 'knotengruen-facade-')")) as String
        val flows = """[{"id":"t1","type":"tab"},
            {"id":"hin","type":"host in","z":"t1","channel":"in","wires":[["f","c"]]},
            {"id":"f","type":"rbe","z":"t1","func":"rbe","gap":"","inout":"out","septopics":true,"property":"payload","topi":"topic","wires":[["fo"]]},
            {"id":"c","type":"counter","z":"t1","init":"0","step":"1","mode":"increment","outputs":"1","wires":[["co"]]},
            {"id":"fo","type":"host out","z":"t1","channel":"filtered","wires":[]},
            {"id":"co","type":"host out","z":"t1","channel":"counted","wires":[]}]"""

        /** Runs the flows on a new runtime with both options on, sends [payloads], returns (filtered, counts). */
        suspend fun run(filteredCount: Int, vararg payloads: Int): Pair<List<Int>, List<Int>> {
            val options = json("""{"contextStorage": {"default": {"module": "localfilesystem"}}}""")
            options.userDir = dir
            options.filterStateInContext = true
            options.counterStateInContext = true
            val rt = runtime(options)
            val filtered = rt.channel("filtered").received()
            val counted = rt.channel("counted").received()
            rt.setFlows(flows).get()
            rt.start().get()
            payloads.forEach { rt.channel("in").send(json("""{"payload":$it}""")).get() }
            eventually { counted.size == payloads.size && filtered.size == filteredCount }
            rt.close().get()
            return filtered.map { (it.payload as Double).toInt() } to counted.map { (it.count as Double).toInt() }
        }
        try {
            run(1, 1) shouldBe (listOf(1) to listOf(1))
            run(1, 1, 2) shouldBe (listOf(2) to listOf(2, 3))
        } finally {
            fs.rmSync(dir, js("({recursive: true, force: true})"))
        }
    }

    @Test
    fun stateInContextOptionsMustBeBooleans() = runTest {
        for (option in listOf("filterStateInContext", "counterStateInContext")) {
            val e = runCatching { runtime(json("""{"$option": "yes"}""")) }.exceptionOrNull().asDynamic()
            (e.code as String) shouldBe "INVALID_ARGUMENT"
            (e.message as String) shouldContain option
        }
    }
}
