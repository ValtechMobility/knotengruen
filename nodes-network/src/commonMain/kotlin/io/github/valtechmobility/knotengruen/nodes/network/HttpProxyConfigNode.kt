package io.github.valtechmobility.knotengruen.nodes.network

import io.github.valtechmobility.knotengruen.core.model.CredentialDef
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeType

/**
 * The `http proxy` config node (`06-httpproxy.js`), registered so flows containing it load (D12). It only keeps its
 * properties and credentials: proxies are not implemented, so an http request node referencing it fails each
 * message with `unsupported: proxy`.
 */
internal class HttpProxyConfigNode(env: NodeEnv) : KgNode(env) {
    /** `06-httpproxy.js` assigns `this.name = n.name`: an empty (or non-string) name is kept as configured. */
    override val nodeName: KgValue get() = config["name"]

    companion object {
        val type: NodeType = NodeType(
            type = "http proxy",
            nodeSet = "node-red/httpproxy",
            credentials = mapOf("username" to CredentialDef("text"), "password" to CredentialDef("password"))
        ) { HttpProxyConfigNode(it) }
    }
}
