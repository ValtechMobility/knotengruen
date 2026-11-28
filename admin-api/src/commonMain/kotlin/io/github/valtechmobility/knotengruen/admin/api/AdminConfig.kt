package io.github.valtechmobility.knotengruen.admin.api

import io.ktor.http.ContentType
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Static configuration of the admin server.
 *
 * Editor assets are read at runtime from the installed npm packages (never copied into this repository):
 * [editorClient] is `@node-red/editor-client` (with `public/`, `templates/`, `locales/`) and [nodes] is
 * `@node-red/nodes` (with `core/`, `locales/`, `icons/`), e.g. [DirectoryAssetSource]s.
 */
public data class AdminConfig(
    val editorClient: AssetSource,
    val nodes: AssetSource,
    /** Node sets of [nodes] offered in the palette (docs/project/DECISIONS.md D6); others are hidden. */
    val nodeSets: List<String> = InScopeNodeSets.ALL,
    /** Node sets that are not part of `@node-red/nodes`, served like third-party modules (after the core sets). */
    val extraNodeSets: List<EditorNodeSet> = emptyList(),
    /** Node-RED `httpAdminRoot`. */
    val adminRoot: String = "/",
    /** Node-RED `httpNodeRoot`, reported to the editor. */
    val httpNodeRoot: String = "/",
    val version: String = "5.0.8",
    /** Node-RED `instanceId`; feeds the editor cache buster. */
    val instanceId: String = "knotengruen",
    /**
     * The context store names in Node-RED's order (`listStores().stores`, `contextStorage`); the default store is
     * [defaultContextStore], or the first name if that is null.
     */
    val contextStores: List<String> = listOf("memory"),
    /** Node-RED `webSocketKeepAliveTime`. */
    val webSocketKeepAlive: Duration = 15.seconds,
    /** Node-RED `flowFilePretty`. */
    val flowFilePretty: Boolean = true,
    /**
     * Node-RED `apiMaxLength` in bytes (default 5 MB): larger request bodies get `413`; also the largest `/comms`
     * websocket frame accepted (Node-RED: 100 MB).
     */
    val apiMaxLength: Long = DEFAULT_API_MAX_LENGTH,
    /** Messages a `/comms` connection may have queued; a stalled client beyond this is disconnected. */
    val commsQueueLimit: Int = DEFAULT_COMMS_QUEUE_LIMIT,
    /**
     * Host names (without port) accepted in the `Host` header besides `localhost`, `127.0.0.1`, `[::1]` and the
     * bind host of [AdminServer.start]; `"*"` accepts any host. Requests naming another host get `403` (protection
     * against DNS rebinding; not in Node-RED). A wildcard bind (`0.0.0.0`, `::`) without entries accepts any host.
     */
    val allowedHosts: List<String> = emptyList(),
    /** Node-RED `listStores().default` (`GET /settings` `context.default`); null: the first of [contextStores]. */
    val defaultContextStore: String? = null,
    /**
     * Node-RED `runtimeState`: with [RuntimeStateSettings.enabled] `POST /flows/state` is routed (stop/start flows);
     * with [RuntimeStateSettings.ui] as well the editor's Deploy menu offers "Stop flows"/"Start flows".
     */
    val runtimeState: RuntimeStateSettings = RuntimeStateSettings(),
) {
    public companion object {
        /** Node-RED's default `apiMaxLength` (`5mb`). */
        public const val DEFAULT_API_MAX_LENGTH: Long = 5L * 1024 * 1024

        /** Default [commsQueueLimit]. */
        public const val DEFAULT_COMMS_QUEUE_LIMIT: Int = 10_000
    }
}

/**
 * Node-RED's `runtimeState` setting: [enabled] routes `POST /flows/state` (stop/start the flows without
 * undeploying them); [ui] also shows "Stop flows"/"Start flows" in the editor's Deploy menu (only with [enabled]).
 * Both default to false, like Node-RED.
 */
public data class RuntimeStateSettings(val enabled: Boolean = false, val ui: Boolean = false)

/**
 * The node sets of `@node-red/nodes` this runtime implements (docs/project/PLAN.md table, docs/project/DECISIONS.md
 * D6), including the inert `tls-config` / `http proxy` config nodes (`node-red/tls`, `node-red/httpproxy`, D12) the
 * http request dialog uses.
 */
public object InScopeNodeSets {
    public val ALL: List<String> = listOf(
        "junction", "inject", "debug", "complete", "catch", "status", "link", "comment", "global-config", "unknown",
        "switch", "change", "range", "template", "delay", "trigger", "rbe", "httprequest", "tls", "httpproxy", "split",
        "sort", "batch"
    ).map { "node-red/$it" }
}

/**
 * The editor side of a node set that is not part of `@node-red/nodes` (e.g. the host bridge nodes), served like a
 * node set of the third-party module [module]. The editor uses the set [id] as i18n namespace of its nodes.
 *
 * [icons] are served at `GET /icons/<module>/<icon>` and listed by `GET /icons` (Node-RED's module `icons/`
 * directory); [files] at their path below the admin root (what a Node-RED node registers with
 * `RED.httpAdmin.get(path)`, or `resources/<module>/...` for its `resources/` directory). The editor's own files and
 * Admin API routes take precedence over [files]; within a module the first set declaring an icon wins, and the first
 * set declaring a file path wins.
 *
 * @throws IllegalArgumentException if an icon name is not a single safe path segment or a file path is not a safe
 *   relative path (an optional leading `/`; no empty, `.` or `..` segments, `\`, `?`, `#` or `%`).
 */
public class EditorNodeSet(
    public val module: String,
    /** Set name within [module]. */
    public val name: String,
    public val version: String,
    public val types: List<String>,
    /** Node definitions; may embed help (`data-help-name` scripts, optional `data-lang`, default `en-US`). */
    public val html: String,
    /** Message catalogs as JSON text by language (`en-US`, ...). */
    public val messages: Map<String, String> = emptyMap(),
    /** Icons by file name (e.g. `throttle.png`). */
    public val icons: Map<String, EditorAsset> = emptyMap(),
    /** Static editor files by path below the admin root (e.g. `/fsm/graph.js`). */
    public val files: Map<String, EditorAsset> = emptyMap(),
) {
    init {
        icons.keys.forEach { require(AssetPaths.join(listOf(it)) != null) { "invalid icon name '$it' in set $id" } }
        files.keys.forEach { require(filePath(it) != null) { "invalid file path '$it' in set $id" } }
    }

    /** `<module>/<name>`. */
    public val id: String get() = "$module/$name"

    internal companion object {
        /** The normalized form of a declared file path (no leading `/`), or null if it is not safe. */
        fun filePath(path: String): String? = path.removePrefix("/").takeIf { p -> p.none { it in "?#%" } }
            ?.let { AssetPaths.segments(it) }?.let { AssetPaths.join(it) }
    }
}

/**
 * A file a node set ships for the editor (icon or static file): its HTTP [contentType] (e.g. `image/png`,
 * `application/javascript`) and its content, read by [bytes] each time it is served (so bundled content can stay
 * encoded until the editor asks for it).
 *
 * @throws IllegalArgumentException if [contentType] is not a valid `type/subtype` content type.
 */
public class EditorAsset(public val contentType: String, public val bytes: () -> ByteArray) {
    init {
        val parsed = contentType.takeIf { it.isNotBlank() }?.let { runCatching { ContentType.parse(it) }.getOrNull() }
        require(parsed != null && parsed.contentType.isNotEmpty() && parsed.contentSubtype.isNotEmpty()) {
            "invalid content type '$contentType'"
        }
    }
}
