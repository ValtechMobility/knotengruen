// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("ktlint:standard:max-line-length")

package io.github.valtechmobility.knotengruen.admin.api

import io.github.valtechmobility.knotengruen.core.model.CredentialDef
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import kotlin.test.Test

class FlowOpsTest {
    private fun flows(json: String) = KgJson.parse(json) as KgArray
    private fun body(json: String) = KgJson.parse(json) as KgObject

    private val config = flows(
        """[
        {"id":"t1","type":"tab","label":""},
        {"id":"g1","type":"group","z":"t1","nodes":["n1"]},
        {"id":"n1","type":"link out","z":"t1","g":"g1","links":["n2"],"x":1,"y":1,"wires":[],"credentials":{"a":1}},
        {"id":"c1","type":"conf","z":"t1"},
        {"id":"gc","type":"conf"},
        {"id":"n2","type":"link in","z":"t1","cfg":"gc","x":1,"y":2,"wires":[[]]},
        {"id":"sf","type":"subflow","name":"S"},
        {"id":"sn","type":"x","z":"sf","x":1,"y":1},
        {"id":"sg","type":"group","z":"sf"},
        {"id":"sc","type":"conf","z":"sf"}
        ]"""
    )

    @Test
    fun getFlowSplitsNodesConfigsAndGroups() {
        val tab = FlowOps.getFlow(config, "t1")!!
        KgJson.stringify(tab) shouldBe """{"id":"t1","nodes":[{"id":"g1","type":"group","z":"t1","nodes":["n1"]},""" +
            """{"id":"n1","type":"link out","z":"t1","g":"g1","links":["n2"],"x":1,"y":1},""" +
            """{"id":"n2","type":"link in","z":"t1","cfg":"gc","x":1,"y":2,"wires":[[]]}],"configs":[{"id":"c1","type":"conf","z":"t1"}]}"""
        val global = FlowOps.getFlow(config, "global")!!
        KgJson.stringify(global) shouldBe """{"id":"global","configs":[{"id":"gc","type":"conf","_users":["n2"]}],""" +
            // parseConfig's key order: configs before nodes (conformance/admin/flows/flow-api)
            """"subflows":[{"id":"sf","type":"subflow","name":"S","configs":[{"id":"sc","type":"conf","z":"sf"}],""" +
            """"nodes":[{"id":"sn","type":"x","z":"sf","x":1,"y":1},{"id":"sg","type":"group","z":"sf"}]}]}"""
        FlowOps.getFlow(config, "nope") shouldBe null
    }

    @Test
    fun getFlowMarksSubflowInstancesLikeParseConfig() {
        val flows = KgJson.parse(
            """[{"id":"t1","type":"tab"},{"id":"i1","type":"subflow:sf","z":"t1","x":1,"y":1},""" +
                """{"id":"sf","type":"subflow","name":"S"},{"id":"i2","type":"subflow:sf","z":"sf","x":1,"y":1}]"""
        ) as KgArray
        KgJson.stringify(FlowOps.getFlow(flows, "t1")!!) shouldBe
            """{"id":"t1","nodes":[{"id":"i1","type":"subflow:sf","z":"t1","x":1,"y":1,"subflow":"sf"}]}"""
        KgJson.stringify(FlowOps.getFlow(flows, "global")!!) shouldBe
            """{"id":"global","subflows":[{"id":"sf","type":"subflow","name":"S","configs":[],""" +
            """"nodes":[{"id":"i2","type":"subflow:sf","z":"sf","x":1,"y":1,"subflow":"sf"}]}]}"""
    }

    @Test
    fun addFlowValidatesNodes() {
        shouldThrow<IllegalArgumentException> {
            FlowOps.addFlow(config, body("""{"nodes":[{"id":"x","type":"tab"}]}"""), "new")
        }
            .message shouldBe "invalid node type: tab"
        val added = FlowOps.addFlow(
            config,
            body(
                """{"label":"L","info":"i","disabled":true,"env":[],"nodes":[{"id":"a","type":"x"}],"configs":[{"id":"b","type":"c"}]}"""
            ),
            "new"
        )
        KgJson.stringify(KgArray(added.items.takeLast(3).toMutableList())) shouldBe
            """[{"type":"tab","label":"L","id":"new","info":"i","disabled":true,"env":[]},{"id":"a","type":"x","z":"new"},{"id":"b","type":"c","z":"new"}]"""
    }

    @Test
    fun updateFlowReplacesTabOrGlobalPart() {
        val tab = FlowOps.updateFlow(
            config,
            "t1",
            body("""{"label":"N","credentials":{"k":"v"},"nodes":[{"id":"q","type":"x"}],"configs":[]}""")
        )!!
        tab.items.map {
            (it as KgObject)["id"].let(KgJson::stringify)
        }.filter { it.startsWith("\"t") || it == "\"q\"" } shouldBe
            listOf("\"t1\"", "\"q\"")
        val global = FlowOps.updateFlow(
            config,
            "global",
            body(
                """{"configs":[{"id":"g2","type":"conf"}],"subflows":[{"id":"sf2","type":"subflow","nodes":[{"id":"m","type":"x","z":"sf2"}],"configs":[]}]}"""
            )
        )!!
        global.items.map { KgJson.stringify((it as KgObject)["id"]) } shouldBe
            listOf("\"t1\"", "\"g1\"", "\"n1\"", "\"c1\"", "\"n2\"", "\"g2\"", "\"m\"", "\"sf2\"")
        FlowOps.updateFlow(config, "nope", body("{}")) shouldBe null
    }

    @Test
    fun removeFlow() {
        FlowOps.removeFlow(config, "t1")!!.items.size shouldBe 5
        FlowOps.removeFlow(config, "nope") shouldBe null
        shouldThrow<IllegalArgumentException> { FlowOps.removeFlow(config, "global") }
    }
}

class MustacheTest {
    private fun ctx(json: String) = KgJson.parse(json)

    @Test
    fun rendersVariablesSectionsAndStandaloneLines() {
        val template = "a {{x}} {{{x}}} {{missing}}\n  {{#list}}\n- {{.}}\n  {{/list}}\n{{^empty}}none{{/empty}}{{#fl" +
            "ag}}{{y.z}}{{/flag}}{{#no}}x{{/no}}"
        Mustache.render(template, ctx("""{"x":"<&>","list":["1","2"],"empty":[],"flag":true,"y":{"z":"Z"}}""")) shouldBe
            "a &lt;&amp;&gt; <&> \n- 1\n- 2\nnoneZ"
        Mustache.render("{{#a}}{{#a}}in{{/a}}{{/a}}", ctx("""{"a":{"a":1}}""")) shouldBe "in"
        Mustache.render("{{n}}{{q}}", ctx("""{"n":null,"q":"'\"/`="}""")) shouldBe "&#39;&quot;&#x2F;&#x60;&#x3D;"
        shouldThrow<IllegalArgumentException> { Mustache.render("{{#a}}", ctx("{}")) }
    }

    @Test
    fun fnvMatchesReferenceImplementation() {
        fnv1a64("") shouldBe "cbf29ce484222325"
        fnv1a64("a") shouldBe "af63dc4c8601ec8c"
    }
}

class SmallUnitsTest {
    @Test
    fun credentialsAreMasked() {
        val defs = mapOf(
            "http-request" to
                mapOf("user" to CredentialDef(), "password" to CredentialDef("password"), "token" to CredentialDef())
        )
        val stored = KgJson.parse("""{"user":"u","password":"","token":null}""") as KgObject
        KgJson.stringify(Credentials.mask("http-request", stored, defs)) shouldBe
            """{"user":"u","has_password":false,"token":""}"""
        KgJson.stringify(Credentials.mask("subflow:abc", stored, defs)) shouldBe
            """{"has_user":true,"has_password":false,"has_token":false}"""
        KgJson.stringify(Credentials.mask("tab", null, defs)) shouldBe "{}"
        Credentials.dashed("http  request") shouldBe "http-request"
    }

    @Test
    fun settingsExtendFollowsReference() {
        val target = KgJson.parse("""{"a":{"b":1,"c":2},"d":"x","e":1}""") as KgObject
        RuntimeSettings.extend(
            target,
            KgJson.parse("""{"a":{"c":null,"f":[1]},"d":{"g":1},"e":null,"h":{"i":true}}""") as KgObject
        )
        KgJson.stringify(target) shouldBe """{"a":{"b":1,"f":[1]},"d":{"g":1},"h":{"i":true}}"""
    }

    @Test
    fun localeHelpers() {
        val catalog = KgJson.parse("""{"a_plural":"x","n":{"b_plural":"y","b_other":"z"}}""") as KgObject
        KgJson.stringify(Locales.migrate(catalog)) shouldBe """{"n":{"b_other":"z"},"a_other":"x"}"""
        val target = KgJson.parse("""{"a":"","n":{"x":"1"}}""") as KgObject
        Locales.merge(KgJson.parse("""{"a":"A","n":{"x":"2","y":"3"},"z":"Z"}""") as KgObject, target)
        KgJson.stringify(target) shouldBe """{"a":"A","n":{"x":"1","y":"3"},"z":"Z"}"""
        Locales.isValidLanguage("en-US") shouldBe true
        Locales.isValidLanguage("../x") shouldBe false
    }

    @Test
    fun topicPatterns() {
        val p = CommsHub.topicPattern("status/#")
        p.matches("status") shouldBe true
        p.matches("status/a/b") shouldBe true
        p.matches("statusx") shouldBe false
        CommsHub.topicPattern("a/+/c").matches("a/b/c") shouldBe true
        CommsHub.topicPattern("a/+/c").matches("a/b/x/c") shouldBe false
        CommsHub.topicPattern("a.b").matches("axb") shouldBe false
    }

    @Test
    fun deploymentTypes() {
        DeploymentType.fromHeader("nodes") shouldBe DeploymentType.NODES
        DeploymentType.fromHeader(null) shouldBe DeploymentType.FULL
        DeploymentType.fromHeader("weird") shouldBe DeploymentType.FULL
    }
}
