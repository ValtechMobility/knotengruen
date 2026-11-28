package io.github.valtechmobility.knotengruen.nodes.network

import io.github.valtechmobility.knotengruen.core.model.KgObject

/**
 * Expands the host's own placeholders in the configured URL of http request nodes before Node-RED's mustache
 * rendering (R-NETWORK-15), passed as `NetworkNodes(urlExpander = …)`. Node-RED's `${VAR}` substitution only
 * replaces whole property values at flow load; this hook can rewrite parts of the URL per message.
 *
 * Per message the node takes its configured URL, calls [expand], and then treats the result like Node-RED treats the
 * configured URL: `{{…}}` placeholders in the result are rendered with mustache, an empty result is "No url
 * specified", a non-http scheme is rejected and a missing `http://` is added. A URL taken from `msg.url` (no URL
 * configured) is never passed to the hook.
 *
 * [expand] is called once per message on the runtime's single-threaded dispatcher; it may suspend (other messages are
 * processed meanwhile, so calls for several messages may overlap) and should switch to another dispatcher for
 * blocking work. Anything it throws (also its own `withTimeout`) is reported as a node error with the exception's
 * message (like "No url specified": no request, the message completes and reaches catch nodes). The request timeout
 * does not cover the hook: a hook that never returns keeps the message open, so bound slow work yourself.
 */
public fun interface HttpUrlExpander {
    /**
     * The expanded [url] (the node's configured URL, unchanged by mustache) for [msg]. [msg] is a copy of the message:
     * changes to it are ignored.
     */
    public suspend fun expand(url: String, msg: KgObject): String
}
