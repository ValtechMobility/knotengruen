// detekt: port of Node-RED 16-range.js; control flow mirrors the upstream code
@file:Suppress("NestedBlockDepth")

package io.github.valtechmobility.knotengruen.nodes.function

import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.MessageProperty
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.invoke
import io.github.valtechmobility.knotengruen.core.model.isTruthy
import io.github.valtechmobility.knotengruen.core.model.toJsNumber
import io.github.valtechmobility.knotengruen.core.model.toJsString
import kotlin.math.ceil
import kotlin.math.floor

/** The `range` node (Node-RED 5.0.8 `16-range.js`): scales, clamps, wraps or drops numeric values. */
public class RangeNode(env: NodeEnv) : KgNode(env) {
    private val action = config["action"].takeIf { it is KgString }?.toJsString()
    internal val round: Boolean = config["round"].isTruthy()
    private var minin = config["minin"].toJsNumber()
    private var maxin = config["maxin"].toJsNumber()
    private var minout = config["minout"].toJsNumber()
    private var maxout = config["maxout"].toJsNumber()
    private val property = config["property"].takeIf { it.isTruthy() }?.toJsString() ?: "payload"

    init {
        if (minin > maxin) {
            minin = maxin.also { maxin = minin }
            minout = maxout.also { maxout = minout }
        }
        if (round) {
            maxout = floor(maxout)
            minout = ceil(minout)
        }
    }

    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        val value = MessageProperty.get(msg, property)
        if (value != KgUndefined) {
            var n = value.toJsNumber()
            if (!n.isNaN()) {
                when (action) {
                    "drop" -> if (n < minin || n > maxin) {
                        done()
                        return
                    }

                    "clamp" -> {
                        if (n < minin) n = minin
                        if (n > maxin) n = maxin
                    }

                    "roll" -> {
                        val divisor = maxin - minin
                        n = ((n - minin) % divisor + divisor) % divisor + minin
                    }
                }
                var result = ((n - minin) / (maxin - minin) * (maxout - minout)) + minout
                if (round) result = jsRound(result)
                MessageProperty.set(msg, property, KgNumber(result))
                send(msg)
            } else {
                log(red.t("range.errors.notnumber") + ": " + value.toJsString())
            }
        } else {
            send(msg) // If no payload - just pass it on.
        }
        done()
    }

    public companion object {
        public val type: NodeType = NodeType("range", "node-red/range") { RangeNode(it) }
    }
}
