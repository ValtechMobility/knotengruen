package io.github.valtechmobility.knotengruen.nodes.network

/** Facts about the platform engine that tests need to know. */
expect object Platform {
    /** Node.js: the test CA is trusted process-wide (NODE_EXTRA_CA_CERTS), not per client. */
    val testCaTrustedProcessWide: Boolean

    /** Node.js http rejects malformed responses (no `insecureHTTPParser`); OkHttp (JVM/Android) parses leniently. */
    val strictResponseParser: Boolean

    /** The `User-Agent` the HTTP client sends by default: OkHttp's `okhttp/<version>`, none from Node's http module. */
    val defaultUserAgentPrefix: String?
}
