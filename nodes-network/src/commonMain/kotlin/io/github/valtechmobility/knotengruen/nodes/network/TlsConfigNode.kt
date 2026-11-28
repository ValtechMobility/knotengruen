package io.github.valtechmobility.knotengruen.nodes.network

import io.github.valtechmobility.knotengruen.core.model.CredentialDef
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeType

/**
 * The `tls-config` config node (`05-tls.js`), registered so flows containing it load (D12). It only keeps its
 * properties and credentials: custom CAs, client certificates and `verifyservercert: false` are not implemented, so
 * an http request node referencing it fails each message with `unsupported: tls-config`.
 * The `tlsConfigDisableLocalFiles` setting is not exported.
 */
internal class TlsConfigNode(env: NodeEnv) : KgNode(env) {
    companion object {
        val type: NodeType = NodeType(
            type = "tls-config",
            nodeSet = "node-red/tls",
            credentials = mapOf(
                "certdata" to CredentialDef("text"),
                "keydata" to CredentialDef("text"),
                "cadata" to CredentialDef("text"),
                "p12data" to CredentialDef("text"),
                "passphrase" to CredentialDef("password")
            )
        ) { TlsConfigNode(it) }
    }
}
