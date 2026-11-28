package io.github.valtechmobility.knotengruen.nodes.network

import io.github.valtechmobility.knotengruen.core.model.NodeModule
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransport
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransports

/**
 * Node types of the network family (Node-RED `core/network`) with the platform's default http transport
 * ([HttpTransports.default]). `NetworkNodes(transport = …)` makes the http request node's requests through a
 * host-supplied [HttpTransport] instead (e.g. `HttpTransports.okHttp(appClient)` on Android/JVM, or the host's own
 * networking); `NetworkNodes(urlExpander = …)` adds a host hook for the configured URLs ([HttpUrlExpander]).
 */
public object NetworkNodes : NodeModule {
    override val types: List<NodeType> = listOf(
        HttpRequestNode.type,
        TlsConfigNode.type,
        HttpProxyConfigNode.type
    )

    /**
     * The network node types with http request traffic on [transport] (default: the platform's default transport,
     * shared with [NetworkNodes]; shared by all nodes of the module) whose configured URLs go through the host's
     * [urlExpander] before mustache rendering, e.g.
     * `NetworkNodes(urlExpander = { url, _ -> url.replace("{base}", baseUrl) })`.
     */
    public operator fun invoke(
        transport: HttpTransport = HttpTransports.default,
        urlExpander: HttpUrlExpander? = null,
    ): NodeModule {
        val httpRequest = HttpRequestNode.typeWith(transport, urlExpander)
        val types = listOf(httpRequest, TlsConfigNode.type, HttpProxyConfigNode.type)
        return object : NodeModule {
            override val types: List<NodeType> = types
        }
    }
}
