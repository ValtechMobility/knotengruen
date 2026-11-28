package io.github.valtechmobility.knotengruen.admin.api

/**
 * `Host` / `Origin` validation of admin requests (D41b; Node-RED has none). The admin has no authentication and on
 * Android every app can reach the loopback port, so:
 * - the `Host` header must name a loopback host, the bind host or an [allowedHosts] entry (DNS rebinding);
 * - an `Origin` header must name the same host and port as `Host`, or a host listed in [allowedHosts] (e.g. the
 *   public name behind a reverse proxy that rewrites `Host`); this blocks cross-site requests and websocket
 *   hijacking, also from pages served on other loopback ports.
 *
 * `allowedHosts = ["*"]`, or a wildcard [bindHost] without [allowedHosts], disables the `Host` check.
 */
internal class HostCheck(allowedHosts: List<String>, bindHost: String?) {
    private val checkHost = "*" !in allowedHosts && !(allowedHosts.isEmpty() && bindHost in WILDCARDS)
    private val configured: Set<String> = allowedHosts.filter { it != "*" }.map(::normalise).toSet()
    private val bound: String? = bindHost?.takeIf { it !in WILDCARDS }?.let(::normalise)
    private val allowed: Set<String> = LOOPBACK + configured + listOfNotNull(bound)

    /** The reason to reject a request with these headers, or null to accept it. */
    fun reject(host: String?, origin: String?): String? {
        if (checkHost && host != null && hostName(host) !in allowed) return "Forbidden: invalid Host header"
        if (origin != null) {
            val authority = authority(origin)?.lowercase()
            val sameOrigin = host != null && authority == host.trim().lowercase()
            if (!sameOrigin && (authority == null || hostName(authority) !in configured)) {
                return "Forbidden: cross-origin request"
            }
        }
        return null
    }

    private companion object {
        val LOOPBACK = setOf("localhost", "127.0.0.1", "[::1]")
        val WILDCARDS = setOf("", "0.0.0.0", "::", "[::]")

        /** Host name of a `host[:port]` header value, IPv6 literals in brackets, lower case. */
        fun hostName(host: String): String {
            val h = host.trim().lowercase()
            return if (h.startsWith("[")) h.substringBefore(']') + "]" else h.substringBefore(':')
        }

        /** A configured host name: lower case, IPv6 literals in brackets. */
        fun normalise(name: String): String {
            val n = name.trim().lowercase()
            return if (':' in n && !n.startsWith("[")) "[$n]" else n
        }

        /** `host[:port]` of an origin (`scheme://host[:port]`); null for opaque origins such as `null`. */
        fun authority(origin: String): String? =
            origin.substringAfter("://", "").takeIf { it.isNotEmpty() }?.substringBefore('/')
    }
}
