@file:OptIn(ExperimentalCoroutinesApi::class)

package io.github.valtechmobility.knotengruen.nodes.contrib

import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.nodes.common.CommonNodes
import io.github.valtechmobility.knotengruen.testkit.NodeTestHelper
import io.github.valtechmobility.knotengruen.testkit.asKnotengruenClock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent

/** A realistic `Date.now()` at virtual time 0 (2024-01-01T00:00:00Z); the runtime clock of [load] adds virtual time. */
internal const val BASE_MILLIS: Long = 1_704_067_200_000

/**
 * The flows of [load]: [nodes] (JSON objects without `z`/`wires` boilerplate: give `wires` where needed) on tab `f1`
 * together with helper `h1`, `h2`, a catch node (all errors → `hc`) and a complete node for `n1` (→ `hd`).
 */
internal fun contribFlow(vararg nodes: String): String = """[{"id":"f1","type":"tab"},
        ${nodes.joinToString(",\n")},
        {"id":"c1","type":"catch","z":"f1","scope":null,"uncaught":false,"wires":[["hc"]]},
        {"id":"d1","type":"complete","z":"f1","scope":["n1"],"uncaught":false,"wires":[["hd"]]},
        {"id":"h1","type":"helper","z":"f1"},{"id":"h2","type":"helper","z":"f1"},
        {"id":"hc","type":"helper","z":"f1"},{"id":"hd","type":"helper","z":"f1"}]"""

/** Loads [contribFlow] of [nodes] with the contrib and common node types. */
internal suspend fun TestScope.load(vararg nodes: String): NodeTestHelper = load(ContribNodes(), KgObject(), *nodes)

/**
 * Loads [contribFlow] of [nodes] with the types of [contrib] and the common node types and runtime [settings];
 * `Date.now()` is [BASE_MILLIS] plus the virtual time of the test scheduler.
 */
internal suspend fun TestScope.load(contrib: ContribNodes, settings: KgObject, vararg nodes: String): NodeTestHelper =
    NodeTestHelper(
        this,
        settings,
        messages = ContribNodes().messages,
        clock = testScheduler.asKnotengruenClock(BASE_MILLIS)
    ).also {
        it.load(contrib.types + CommonNodes.types, contribFlow(*nodes))
    }

/** Sends [json] to node `n1` and runs the scheduler until idle (no time advance). */
internal fun TestScope.send(helper: NodeTestHelper, json: String = "{}") {
    helper.getNode("n1")!!.receive(KgJson.parse(json) as KgObject)
    runCurrent()
}

/** Messages received by helper [id]. */
internal fun NodeTestHelper.received(id: String = "h1"): List<KgObject> = calls(id).received // also across restarts

/** `node.error` texts of `n1`. */
internal fun NodeTestHelper.errorTexts(): List<String> = calls("n1").errors.map { it.message }

/** A message property as JSON text (for compact assertions). */
internal fun KgObject.json(key: String): String = KgJson.stringifyOrNull(this[key]) ?: "undefined"
