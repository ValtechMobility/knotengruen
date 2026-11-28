import io.github.valtechmobility.knotengruen.core.model.KnotengruenClock
import io.github.valtechmobility.knotengruen.core.model.toJsString
import io.github.valtechmobility.knotengruen.nodes.common.CommonNodes
import io.github.valtechmobility.knotengruen.nodes.function.FunctionNodes
import io.github.valtechmobility.knotengruen.nodes.network.NetworkNodes
import io.github.valtechmobility.knotengruen.runtime.embed.Knotengruen
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private val FLOWS = """
[
 {"id":"t1","type":"tab","label":"consumer"},
 {"id":"i1","type":"inject","z":"t1","props":[{"p":"payload"}],"payload":"hello from Kotlin 2.0.21",
  "payloadType":"str","once":true,"onceDelay":"0.1","repeat":"","wires":[["c1"]]},
 {"id":"c1","type":"change","z":"t1","rules":[{"t":"set","p":"topic","pt":"msg","to":"consumer","tot":"str"}],
  "wires":[["d1"]]},
 {"id":"d1","type":"debug","z":"t1","active":true,"tosidebar":true,"complete":"true","wires":[]}
]
"""

/** Runs an inject -> change -> debug flow on Knotengruen and returns the debug message (shared by jvm and js). */
suspend fun runConsumerFlow(nowMillis: () -> Long): String = coroutineScope {
    val runtime = Knotengruen {
        nodes(CommonNodes, FunctionNodes, NetworkNodes)
        clock = KnotengruenClock { nowMillis() }
    }
    var result = ""
    val debug = launch(start = CoroutineStart.UNDISPATCHED) {
        // the debug sidebar object: `topic` and the encoded `msg` (complete message: JSON text)
        val sidebar = runtime.debugMessages.first()
        result = "topic=${sidebar["topic"]?.toJsString()} msg=${sidebar["msg"]?.toJsString()}"
    }
    runtime.setFlows(FLOWS)
    runtime.start()
    debug.join()
    runtime.close()
    result
}
