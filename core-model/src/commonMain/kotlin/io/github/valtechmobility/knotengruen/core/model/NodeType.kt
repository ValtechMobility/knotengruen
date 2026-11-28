package io.github.valtechmobility.knotengruen.core.model

/** A registrable node type (Node-RED `RED.nodes.registerType`). */
public class NodeType(
    public val type: String,
    /** Node-RED node set the editor HTML comes from, e.g. `node-red/inject`. */
    public val nodeSet: String,
    public val credentials: Map<String, CredentialDef> = emptyMap(),
    public val adminRoutes: List<AdminRoute> = emptyList(),
    public val factory: (NodeEnv) -> KgNode,
)

public data class CredentialDef(val type: String = "text")

/** An HTTP admin endpoint contributed by a node type (e.g. `POST /inject/:id`). Served by admin-api. */
public class AdminRoute(
    public val method: String,
    /** Ktor-style path, e.g. `/inject/{id}`. */
    public val path: String,
    public val permission: String? = null,
    public val handler: suspend (red: Red, request: AdminRequest) -> AdminResponse,
)

public class AdminRequest(public val pathParams: Map<String, String>, public val body: KgValue)

public class AdminResponse(public val status: Int, public val body: KgValue = KgUndefined)

/** A group of node types shipped together (one per nodes-* module). */
public interface NodeModule {
    public val types: List<NodeType>

    /**
     * Message catalogs of the module's node sets (DECISIONS D48): the texts of errors, warnings and status the node
     * code refers to by key (`red.t("<namespace>:<key>")`), kept in a separate `*-messages` module. The default
     * `Knotengruen` entry point registers them; a host that leaves the catalogs out never reads this property, so
     * implement it as a getter (no backing field): then the catalog module is not loaded (JVM) or not even linked
     * into the app (R8, Kotlin/JS dead-code elimination).
     */
    public val messages: List<MessageCatalog> get() = emptyList()
}
