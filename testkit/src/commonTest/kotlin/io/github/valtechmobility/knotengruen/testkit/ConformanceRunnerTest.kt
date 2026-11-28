// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS", "ktlint:standard:max-line-length")

package io.github.valtechmobility.knotengruen.testkit

import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.invoke
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConformanceRunnerTest {
    @Test
    fun `runs switch eq-string-two-outputs against its golden`() = runTest {
        val files = ConformanceRunner.loadCases("${RepoPaths.conformanceCases}/function/switch")
        val file = files.single { it.casePath.endsWith("eq-string-two-outputs.case.json") }
        assertNotNull(file.golden)
        ConformanceRunner.assertMatches(this, listOf(SwitchStub.type), file)
    }

    @Test
    fun `loads all cases`() {
        assertTrue(ConformanceRunner.loadCases(RepoPaths.conformanceCases).isNotEmpty())
        ConformanceRunner.loadCases("${RepoPaths.conformanceCases}/does-not-exist").size shouldBe 0
    }

    @Test
    fun `collects errors, waits for timeout without expectCount and reports differences`() = runTest {
        val case = ConformanceCase.parse(
            "fail",
            """{"flow":[{"id":"f","type":"fail","wires":[["h"]]},{"id":"h","type":"helper"}],
               "steps":[{"waitMs":10},{"receive":"f","msg":{"payload":1}}],"timeoutMs":50}"""
        )
        val result = ConformanceRunner.run(this, listOf(FailStub.type), case)
        KgJson.stringify(result) shouldBe """{"messages":[],"errors":[{"node":"f","error":"Error: failed"}]}"""
        currentTime shouldBe 50
        val golden = KgJson.parse("""{"messages":[],"errors":[]}""") as KgObject
        assertTrue(ConformanceRunner.compare(golden, result)!!.startsWith("expected"))
        assertFailsWith<AssertionError> {
            ConformanceRunner.assertMatches(this, listOf(FailStub.type), ConformanceFile("x", case, golden))
        }
        assertFailsWith<AssertionError> {
            ConformanceRunner.assertMatches(this, listOf(FailStub.type), ConformanceFile("x", case, null))
        }
        val withStack = KgJson.parse(
            """{"messages":[{"node":"h","msg":{"_msgid":"1","error":{"message":"m","stack":"s"}}}],"errors":[]}"""
        ) as KgObject
        val noStack = KgJson.parse(
            """{"messages":[{"node":"h","msg":{"error":{"message":"m"}}}],"errors":[]}"""
        ) as KgObject
        assertNull(ConformanceRunner.compare(withStack, noStack))
    }

    @Test
    fun `awaitCount waits for the captured messages before the next step`() = runTest {
        // d1 answers after 300 ms, d2 after 10 ms: a 100 ms gap would let d2 overtake d1, awaitCount cannot
        val case = ConformanceCase.parse(
            "await",
            """{"flow":[{"id":"d1","type":"delay","timeout":300,"wires":[["h"]]},
                       {"id":"d2","type":"delay","timeout":10,"wires":[["h"]]},{"id":"h","type":"helper"}],
               "steps":[{"receive":"d1","msg":{"payload":1}},{"awaitCount":1},{"receive":"d2","msg":{"payload":2}}],
               "expectCount":2,"timeoutMs":1000}"""
        )
        val result = ConformanceRunner.run(this, listOf(DelayStub.type), case)
        KgJson.stringify(result) shouldBe
            """{"messages":[{"node":"h","msg":{"payload":1}},{"node":"h","msg":{"payload":2}}],"errors":[]}"""
        currentTime shouldBe 310
    }

    @Test
    fun `awaitCount that is never reached ends at the case timeout`() = runTest {
        val case = ConformanceCase.parse(
            "await-timeout",
            """{"flow":[{"id":"d1","type":"delay","timeout":10,"wires":[["h"]]},{"id":"h","type":"helper"}],
               "steps":[{"receive":"d1","msg":{"payload":1}},{"awaitCount":2},{"receive":"d1","msg":{"payload":2}}],
               "timeoutMs":200}"""
        )
        val result = ConformanceRunner.run(this, listOf(DelayStub.type), case)
        KgJson.stringify(result) shouldBe """{"messages":[{"node":"h","msg":{"payload":1}}],"errors":[]}"""
        currentTime shouldBe 200
    }

    @Test
    fun `deploy steps redeploy and keep capturing on the new node instances`() = runTest {
        // full deploy: the delay and the helper are new instances; nodes deploy: the unchanged delay keeps running
        val flow = { ms: Int, helper: String ->
            """[{"id":"t","type":"tab"},{"id":"d","type":"delay","z":"t","x":1,"y":1,"timeout":$ms,""" +
                """"wires":[["$helper"]]},{"id":"h1","type":"helper","z":"t","x":1,"y":2},""" +
                """{"id":"h2","type":"helper","z":"t","x":1,"y":3}]"""
        }
        val case = ConformanceCase.parse(
            "deploy",
            """{"flow":${flow(100, "h1")},"steps":[{"receive":"d","msg":{"payload":"dropped"}},
                {"deploy":${flow(50, "h2")}},{"receive":"d","msg":{"payload":"after full"}},{"awaitCount":1},
                {"receive":"d","msg":{"payload":"kept"}},{"deploy":${flow(50, "h1")},"deployType":"nodes"}],
               "timeoutMs":500}"""
        )
        val result = ConformanceRunner.run(this, listOf(DelayStub.type), case)
        KgJson.stringify(result["messages"]) shouldBe
            """[{"node":"h2","msg":{"payload":"after full"}},{"node":"h1","msg":{"payload":"kept"}}]"""
        assertFailsWith<IllegalStateException> {
            ConformanceRunner.run(
                this,
                listOf(DelayStub.type),
                ConformanceCase.parse("x", """{"flow":[],"steps":[{"deploy":[],"deployType":"partial"}]}""")
            )
        }
    }

    @Test
    fun `settings and captureDebug`() = runTest {
        val case = { capture: Boolean ->
            ConformanceCase.parse(
                "debug",
                """{"flow":[{"id":"d","type":"debug","wires":[["h"]]},{"id":"h","type":"helper"}],
                   "steps":[{"receive":"d","msg":{"payload":{"a":1}}},{"receive":"d","msg":{"payload":"[1]"}}],
                   "settings":{"nodeMessageBufferMaxLength":5},"captureDebug":$capture,"expectCount":2}"""
            )
        }
        val result = ConformanceRunner.run(this, listOf(DebugStub.type), case(true))
        // the message is parsed without _msgid, a string stays text, log records are left out
        KgJson.stringify(result["debug"]) shouldBe
            """[{"id":"d","msg":{"payload":{"a":1}},"format":"Object"},{"id":"d","msg":"[1]","format":"string[3]"}]"""
        KgJson.stringify(result["messages"]) shouldBe
            """[{"node":"h","msg":{"payload":5}},{"node":"h","msg":{"payload":5}}]"""
        assertTrue(!ConformanceRunner.run(this, listOf(DebugStub.type), case(false)).containsKey("debug"))
        KgJson.stringify(
            ConformanceRunner.stripDebug(KgJson.parse("""{"msg":"not json","format":"Object"}"""))
        ) shouldBe
            """{"msg":"not json","format":"Object"}"""
        ConformanceRunner.stripDebug(KgString("x")) shouldBe KgString("x")
    }

    @Test
    fun `runAll reports pass, fail and skip per case`() = runTest {
        val files = ConformanceRunner.loadCases(RepoPaths.conformanceCases)
        val reports = ConformanceRunner.runAll(this, listOf(SwitchStub.type), files)
        reports.size shouldBe files.size
        reports.single { it.file.casePath.endsWith("eq-string-two-outputs.case.json") }.status shouldBe CaseStatus.PASS
        val http = reports.filter { it.file.case.requires.contains("http-test-server") }
        assertTrue(http.isNotEmpty())
        assertTrue(http.all { it.status == CaseStatus.SKIP && it.detail!!.startsWith("requires") })
        assertTrue(http.all { it.skipReason == SkipReason.REQUIRES && "http-test-server" in it.skipSubjects })
        val missing = reports.filter { it.status == CaseStatus.SKIP && it.detail!!.startsWith("missing node types") }
        assertTrue(missing.isNotEmpty())
        assertTrue(missing.all { it.skipReason == SkipReason.MISSING_TYPES && it.skipSubjects.isNotEmpty() })
        println(ConformanceRunner.summary(reports))
        assertTrue(ConformanceRunner.summary(reports).contains("PASS: "))
    }

    @Test
    fun `runAll fails cases without golden and reports exceptions as failures`() = runTest {
        val case = ConformanceCase.parse(
            "c",
            """{"flow":[{"id":"f","type":"fail"}],"steps":[{"receive":"nope"}],"requires":["a","b"]}"""
        )
        val golden = KgJson.parse("""{"messages":[],"errors":[]}""") as KgObject
        case.requires shouldBe listOf("a", "b")
        case.title shouldBe "c"
        val reports = ConformanceRunner.runAll(
            this,
            listOf(FailStub.type),
            listOf(ConformanceFile("nogolden", case, null), ConformanceFile("boom", case, golden)),
            available = setOf("a", "b")
        )
        reports[0].status shouldBe CaseStatus.FAIL // a missing golden is a regression, not a skip (MODEL-9)
        reports[0].detail shouldBe "no golden file"
        reports[1].status shouldBe CaseStatus.FAIL
        assertTrue(reports[1].toString().contains("unknown node nope"))
    }

    @Test
    fun `a golden with more messages than expectCount fails the case before it runs`() = runTest {
        // the reference finishes a tick after the expectCount-th message (setImmediate), so messages emitted in the
        // same tick are in its golden; this runner snapshots on another thread as soon as the count is reached, so
        // such a case would pass or fail by timing. `requires` is unavailable on purpose: the FAIL wins
        // over the SKIP, and over an exclusion in runGate.
        val case = ConformanceCase.parse(
            "c",
            """{"flow":[{"id":"f","type":"fail"}],"steps":[{"receive":"nope"}],"expectCount":1,"requires":["a"]}"""
        )
        val golden = KgJson.parse(
            """{"messages":[{"node":"h","msg":{}},{"node":"h","msg":{}}],"errors":[]}"""
        ) as KgObject
        val file = ConformanceFile("racy.case.json", case, golden)
        val expected = "expectCount 1 is below the golden's 2 message(s): the result would depend on timing"
        val report = ConformanceRunner.runAll(this, listOf(FailStub.type), listOf(file)).single()
        report.status shouldBe CaseStatus.FAIL
        report.detail shouldBe expected
        assertFailsWith<AssertionError> {
            ConformanceRunner.assertMatches(this, listOf(FailStub.type), file)
        }.message!!.contains("expectCount 1 is below") shouldBe true
        val gate = ConformanceRunner.runGate(
            this,
            listOf(FailStub.type),
            listOf(file),
            SkipPolicy.complete(exclusions = mapOf("racy" to "excluded"))
        )
        gate.reports.single().status shouldBe CaseStatus.FAIL
        gate.reports.single().detail shouldBe expected
    }

    @Test
    fun `expectCount equal to the golden's message count, or no messages in the golden, is fine`() {
        fun file(expectCount: Int?, golden: String) = ConformanceFile(
            "f",
            ConformanceCase.parse(
                "c",
                """{"flow":[],"steps":[]${expectCount?.let { ",\"expectCount\":$it" } ?: ""}}"""
            ),
            KgJson.parse(golden) as KgObject
        )
        val two = """{"messages":[{"node":"h","msg":{}},{"node":"h","msg":{}}],"errors":[]}"""
        assertNull(ConformanceRunner.expectCountProblem(file(2, two)))
        assertNull(ConformanceRunner.expectCountProblem(file(3, two)))
        assertNull(ConformanceRunner.expectCountProblem(file(null, two)))
        assertNull(ConformanceRunner.expectCountProblem(file(1, """{"errors":[]}""")))
        assertNotNull(ConformanceRunner.expectCountProblem(file(1, two)))
    }

    @Test
    fun `no repository case has an expectCount below its golden's message count`() {
        val racy = ConformanceRunner.loadCases(RepoPaths.conformanceCases)
            .mapNotNull { f -> ConformanceRunner.expectCountProblem(f)?.let { "${f.casePath}: $it" } }
        racy shouldBe emptyList()
    }

    @Test
    fun `compare renames parts ids, strips nested _msgid and supports library errors`() {
        fun obj(s: String) = KgJson.parse(s) as KgObject
        val e =
            obj(
                """{"messages":[{"node":"h","msg":{"parts":{"id":"aa","parts":{"id":"bb"}},"x":{"_msgid":"1"}}},{"node":"h","msg":{"parts":{"id":"aa"}}}],"errors":[]}"""
            )
        val a =
            obj(
                """{"messages":[{"node":"h","msg":{"parts":{"id":"zz","parts":{"id":"yy"}},"x":{}}},{"node":"h","msg":{"parts":{"id":"zz"}}}],"errors":[]}"""
            )
        assertNull(ConformanceRunner.compare(e, a))
        val wrong =
            obj(
                """{"messages":[{"node":"h","msg":{"parts":{"id":"zz","parts":{"id":"yy"}},"x":{}}},{"node":"h","msg":{"parts":{"id":"yy"}}}],"errors":[]}"""
            )
        assertNotNull(ConformanceRunner.compare(e, wrong))
        val e1 =
            obj(
                """{"messages":[{"node":"h","msg":{"error":{"message":"SyntaxError: Unexpected token x"}}}],"errors":[{"node":"j","error":"SyntaxError: bad"}]}"""
            )
        val a1 =
            obj(
                """{"messages":[{"node":"h","msg":{"error":{"message":"SyntaxError: other text"}}}],"errors":[{"node":"j","error":"SyntaxError: bad"}]}"""
            )
        assertNotNull(ConformanceRunner.compare(e1, a1))
        assertNull(ConformanceRunner.compare(e1, a1, MatchMode.LIBRARY_ERRORS))
    }

    @Test
    fun `library errors - third-party details are compared by prefix, Node-RED texts exactly`() {
        fun result(message: String, error: String) = KgJson.parse(
            """{"messages":[{"node":"h","msg":{"error":{"message":${KgJson.stringify(KgString(message))}}}}],""" +
                """"errors":[{"node":"j","error":${KgJson.stringify(KgString(error))}}]}"""
        ) as KgObject
        val golden =
            result(
                "SyntaxError: Unexpected token 'x', \"x\" is not valid JSON",
                "Invalid split property: SyntaxError: Expected ',' in JSON at position 4"
            )
        assertNull(
            ConformanceRunner.compare(
                golden,
                result("SyntaxError: Unexpected JSON token at offset 0", "Invalid split property: SyntaxError: x"),
                MatchMode.LIBRARY_ERRORS
            )
        )
        // the error class and Node-RED's own prefix must still match, and some detail must be present
        assertNotNull(
            ConformanceRunner.compare(
                golden,
                result("Error: Unexpected JSON token", "Invalid split property: SyntaxError: x"),
                MatchMode.LIBRARY_ERRORS
            )
        )
        assertNotNull(
            ConformanceRunner.compare(
                golden,
                result("SyntaxError: x", "Invalid split property: SyntaxError: "),
                MatchMode.LIBRARY_ERRORS
            )
        )
        // Node-RED catalog texts stay exact
        val catalog = result("change.errors.invalid-json", "batch.no-parts")
        assertNotNull(
            ConformanceRunner.compare(
                catalog,
                result("change.errors.invalid-jsonx", "batch.no-parts"),
                MatchMode.LIBRARY_ERRORS
            )
        )
        ConformanceRunner.libraryErrorPrefix("RequestError: connect ECONNREFUSED 127.0.0.1:1") shouldBe "RequestError: "
        ConformanceRunner.libraryErrorPrefix(
            "SyntaxError: Invalid regular expression: /(/: Unterminated group"
        ) shouldBe
            "SyntaxError: "
        ConformanceRunner.libraryErrorPrefix("duplicated mapping key (2:1)\n\n 1 | dup: 1") shouldBe ""
        ConformanceRunner.libraryErrorPrefix("Unclosed tag at 10") shouldBe null
    }

    @Test
    fun `output published while the runtime closes is not part of the result`() = runTest {
        // like the http request node's close-time status({}) reaching a helper: the result is a snapshot taken when the case ends,
        // not with the runtime stop (the publish stands in for it, deterministic without a second thread)
        val closer = NodeType("close-publisher", "test/close-publisher") { env ->
            object : KgNode(env) {
                override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
                    send(msg)
                    done()
                }

                override suspend fun onClose(removed: Boolean) {
                    red.comms.publish("debug", KgObject().also { it["msg"] = KgString("on close") })
                }
            }
        }
        val case = ConformanceCase.parse(
            "close-publisher",
            """{"flow":[{"id":"c","type":"close-publisher","wires":[["h"]]},{"id":"h","type":"helper"}],
               "steps":[{"receive":"c","msg":{"payload":"first"}}],"captureDebug":true,"expectCount":1}"""
        )
        val result = ConformanceRunner.run(this, listOf(closer), case)
        KgJson.stringify(result) shouldBe
            """{"messages":[{"node":"h","msg":{"payload":"first"}}],"errors":[],"debug":[]}"""
    }

    @Test
    fun `run releases the runtime when a step fails`() = runTest {
        var closed = 0
        val probe = NodeType("close-probe", "test/close-probe") { env ->
            object : KgNode(env) {
                override suspend fun onClose(removed: Boolean) {
                    closed++
                }
            }
        }
        val case = ConformanceCase.parse(
            "c",
            """{"flow":[{"id":"p","type":"close-probe"},{"id":"h","type":"helper"}],"steps":[{"receive":"nope"}]}"""
        )
        assertFailsWith<IllegalStateException> { ConformanceRunner.run(this, listOf(probe), case) }
        closed shouldBe 1
    }

    @Test
    fun `library errors - the error must be present at the same place`() {
        fun result(messages: List<Pair<String, String>>, errors: List<Pair<String, String>>) = KgJson.parse(
            """{"messages":[${messages.joinToString(",") { (node, text) ->
                """{"node":"$node","msg":{"error":{"message":${KgJson.stringify(KgString(text))}}}}"""
            }}],"errors":[${errors.joinToString(",") { (node, text) ->
                """{"node":"$node","error":${KgJson.stringify(KgString(text))}}"""
            }}]}"""
        ) as KgObject
        val golden = result(emptyList(), listOf("j" to "Unexpected token } in JSON at position 5"))
        val mode = MatchMode.LIBRARY_ERRORS
        assertNull(ConformanceRunner.compare(golden, result(emptyList(), listOf("j" to "bad JSON")), mode))
        // missing, reported by another node, moved into a message, or empty: not accepted
        assertNotNull(ConformanceRunner.compare(golden, result(emptyList(), emptyList()), mode))
        assertNotNull(ConformanceRunner.compare(golden, result(emptyList(), listOf("k" to "bad JSON")), mode))
        assertNotNull(ConformanceRunner.compare(golden, result(listOf("h" to "bad JSON"), emptyList()), mode))
        assertNotNull(ConformanceRunner.compare(golden, result(emptyList(), listOf("j" to "")), mode))
        // texts are paired per location: an extra msg.error does not disable the check of node.error texts
        val both = result(listOf("h" to "SyntaxError: Unexpected end of JSON input"), listOf("j" to "Unexpected x"))
        assertNotNull(
            ConformanceRunner.compare(both, result(listOf("h" to "SyntaxError: eof"), listOf("j" to "")), mode)
        )
        assertNull(
            ConformanceRunner.compare(both, result(listOf("h" to "SyntaxError: eof"), listOf("j" to "y")), mode)
        )
    }
}
