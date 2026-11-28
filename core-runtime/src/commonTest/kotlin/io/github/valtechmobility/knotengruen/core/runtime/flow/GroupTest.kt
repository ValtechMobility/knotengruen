// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.core.runtime.flow

import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.runtime.fixture
import io.github.valtechmobility.knotengruen.core.runtime.flowOf
import io.github.valtechmobility.knotengruen.core.runtime.objOf
import io.github.valtechmobility.knotengruen.core.runtime.typed.TypedInputEvaluator
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

/** Ports of `flows/Group_spec.js` plus group/subflow env inheritance through the runtime. */
class GroupTest {
    private val doubling = object : SettingScope {
        override fun getSetting(key: String): KgValue = KgString(key + key)
        override fun error(message: String) {}
    }
    private val typed = TypedInputEvaluator()

    @Test
    fun `getSetting - returns group name-id`() {
        val group = Group(doubling, objOf("""{"name":"g1","id":"group1"}""")).also { it.start(null, typed) }
        group.getSetting("NR_GROUP_NAME") shouldBe KgString("g1")
        group.getSetting("NR_GROUP_ID") shouldBe KgString("group1")
    }

    @Test
    fun `getSetting - returns cloned env var property`() {
        val group = Group(
            doubling,
            objOf("""{"name":"g1","id":"group1","env":[{"name":"jsonEnvVar","type":"json","value":"{\"a\":1}"}]}""")
        )
            .also { it.start(null, typed) }
        val result = group.getSetting("jsonEnvVar") as KgObject
        result["a"] shouldBe KgNumber(1.0)
        result["a"] = KgNumber(2.0)
        result["b"] = KgString("hello")
        val result2 = group.getSetting("jsonEnvVar") as KgObject
        result2["a"] shouldBe KgNumber(1.0)
        result2.containsKey("b") shouldBe false
    }

    @Test
    fun `getSetting - delegates to parent if not found`() {
        val group = Group(doubling, objOf("""{"name":"g1","id":"group1"}""")).also { it.start(null, typed) }
        group.getSetting("123") shouldBe KgString("123123")
    }

    @Test
    fun `getSetting - delegates to parent if explicit requested`() {
        val parentGroup = Group(doubling, objOf("""{"name":"g0","id":"group0"}"""))
        val group = Group(parentGroup, objOf("""{"name":"g1","id":"group1"}"""))
        parentGroup.start(null, typed)
        group.start(null, typed)
        group.getSetting("\$parent.NR_GROUP_NAME") shouldBe KgString("g0")
        group.getSetting("\$parent.NR_GROUP_ID") shouldBe KgString("group0")
    }

    @Test
    fun `subflow instances inherit the env of their group, groups inside subflows are copied per instance`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab","env":[{"name":"T","value":"tab","type":"str"},{"name":"G","value":"tab","type":"str"}]},
                {"id":"g1","type":"group","z":"t1","name":"G1","env":[{"name":"G","value":"group","type":"str"}]},
                {"id":"i1","x":1,"y":1,"z":"t1","g":"g1","type":"subflow:sf1","name":"inst","wires":[]},
                {"id":"i2","x":1,"y":1,"z":"t1","type":"subflow:sf1","wires":[],"env":[{"name":"S","value":"instance","type":"str"}]},
                {"id":"sf1","type":"subflow","in":[],"out":[],"env":[{"name":"S","value":"template","type":"str"}]},
                {"id":"sg","type":"group","z":"sf1","name":"SG","env":[{"name":"IN","value":"inner","type":"str"}]},
                {"id":"n","x":1,"y":1,"z":"sf1","g":"sg","type":"test","foo":"${'$'}{G}","bar":"${'$'}{IN}","baz":"${'$'}{S}","wires":[]}]"""
            )
        )
        fun props(id: String) = listOf("foo", "bar", "baz").map { (f[id].config[it] as KgString).value }
        props("i1-n") shouldBe listOf("group", "inner", "template")
        props("i2-n") shouldBe listOf("tab", "inner", "instance")
        val env = f["i1-n"].nodeEnv
        env.getSetting("NR_GROUP_ID") shouldBe KgString("i1-sg")
        env.getSetting("NR_GROUP_NAME") shouldBe KgString("SG")
        env.getSetting("NR_SUBFLOW_NAME") shouldBe KgString("inst")
        env.getSetting("NR_SUBFLOW_ID") shouldBe KgString("i1")
        env.getSetting("NR_SUBFLOW_PATH") shouldBe KgString("t1/i1")
        env.getSetting("NR_NODE_PATH") shouldBe KgString("t1/i1/n")
        env.getSetting("NR_FLOW_ID") shouldBe KgString("t1")
        env.getSetting("T") shouldBe KgString("tab")
        f["i2-n"].nodeEnv.getSetting("NR_SUBFLOW_NAME") shouldBe KgUndefined
        // the node is in a group: $parent skips the group only, so the subflow env is found
        f["i2-n"].nodeEnv.getSetting("\$parent.S") shouldBe KgString("instance")
        (f["i2-n"].nodeEnv as NodeInstance).flow.getSetting("\$parent.S") shouldBe KgUndefined
        f.runtime.stop()
    }

    @Test
    fun `subflow cred env values come from template and instance credentials`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},
                {"id":"i1","x":1,"y":1,"z":"t1","type":"subflow:sf1","wires":[],"env":[{"name":"B","type":"cred"}]},
                {"id":"i2","x":1,"y":1,"z":"t1","type":"subflow:sf1","wires":[],"env":[{"name":"A","type":"cred"}]},
                {"id":"sf1","type":"subflow","in":[],"out":[],"env":[{"name":"A","type":"cred"},{"name":"B","type":"cred"}]},
                {"id":"n","x":1,"y":1,"z":"sf1","type":"test","wires":[]}]"""
            ),
            objOf("""{"sf1":{"A":"ta","B":"tb"},"i1":{"B":"ib"}}""")
        )
        f["i1-n"].nodeEnv.getSetting("A") shouldBe KgString("ta")
        f["i1-n"].nodeEnv.getSetting("B") shouldBe KgString("ib")
        // the instance overrides A without own credentials: the template value is used
        f["i2-n"].nodeEnv.getSetting("A") shouldBe KgString("ta")
        f.runtime.stop()
    }

    @Test
    fun `cyclic group nesting starts the groups as top-level (RT-4)`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},
                {"id":"g1","type":"group","z":"t1","g":"g2","env":[{"name":"G","value":"g1","type":"str"}]},
                {"id":"g2","type":"group","z":"t1","g":"g1"},
                {"id":"g3","type":"group","z":"t1","g":"g3"},
                {"id":"g4","type":"group","z":"t1","g":"g3"},
                {"id":"n1","x":1,"y":1,"z":"t1","g":"g1","type":"test","foo":"${'$'}{G}","wires":[]},
                {"id":"n2","x":1,"y":1,"z":"t1","g":"g4","type":"test","wires":[]}]"""
            )
        )
        (f["n1"].config["foo"] as KgString).value shouldBe "g1"
        f["n2"].nodeEnv.getSetting("NR_GROUP_ID") shouldBe KgString("g4")
        f.runtime.stop()
    }
}
