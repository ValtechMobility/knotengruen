package io.github.valtechmobility.knotengruen.nodes.network.http

/** Digest authentication, ported from `buildDigestHeader` in Node-RED's 21-httprequest.js (5.0.8). */
internal object DigestAuth {
    private val challengeRe = Regex("([a-z0-9_-]+)=(?:\"([^\"]+)\"|([a-z0-9_-]+))", RegexOption.IGNORE_CASE)
    private val qopAuthRe = Regex("(^|,)\\s*auth\\s*($|,)")

    /** Hex digest for the challenge's algorithm (MD5 unless SHA-256 / SHA-512-256, `-sess` ignored). */
    fun digest(algorithm: String?, value: String): String = when (algorithm?.lowercase()?.removeSuffix("-sess")) {
        "sha-256" -> Hashes.sha256Hex(value)
        "sha-512-256" -> Hashes.sha512Hex(value).substring(0, SHA512_256_HEX_LENGTH)
        else -> Hashes.md5Hex(value)
    }

    private fun ha1(
        algorithm: String?,
        user: String,
        realm: String,
        pass: String,
        nonce: String,
        cnonce: String?,
    ): String {
        val ha1 = digest(algorithm, "$user:$realm:$pass")
        return if (algorithm != null &&
            algorithm.lowercase().endsWith("-sess")
        ) {
            digest(algorithm, "$ha1:$nonce:$cnonce")
        } else {
            ha1
        }
    }

    /**
     * The `Authorization: Digest …` value answering [authHeader] (a `WWW-Authenticate` value).
     * [user]/[pass] are JS-stringified (`undefined` when missing, like the reference).
     * @throws IllegalArgumentException with the reference's messages for invalid challenges.
     */
    fun buildHeader(
        user: String,
        pass: String,
        method: String,
        path: String,
        authHeader: String?,
        cnonceSource: () -> String = { randomHex32() },
    ): String {
        if (authHeader.isNullOrEmpty()) throw IllegalArgumentException("Invalid or missing WWW-Authenticate header")
        val challenge = LinkedHashMap<String, String>()
        challengeRe.findAll(authHeader).forEach { m ->
            challenge[m.groupValues[1]] =
                m.groups[2]?.value?.takeIf { it.isNotEmpty() } ?: m.groupValues[UNQUOTED_GROUP]
        }
        val nonce = challenge["nonce"]?.takeIf { it.isNotEmpty() }
            ?: throw IllegalArgumentException("Invalid digest challenge: missing nonce")
        val realm = challenge["realm"]?.takeIf { it.isNotEmpty() }
            ?: throw IllegalArgumentException("Invalid digest challenge: missing realm")
        // JS: /(^|,)\s*auth\s*($|,)/.test(challenge.qop) — test() stringifies undefined to "undefined"
        val qop = if (qopAuthRe.containsMatchIn(challenge["qop"] ?: "undefined")) "auth" else null
        val nc = qop?.let { "00000001" }
        val cnonce = qop?.let { cnonceSource() }
        val algorithm = challenge["algorithm"]?.takeIf { it.isNotEmpty() }
        val ha1 = ha1(algorithm, user, realm, pass, nonce, cnonce)
        val ha2 = digest(algorithm, "$method:$path")
        val response = if (qop != null) {
            digest(algorithm, "$ha1:$nonce:$nc:$cnonce:$qop:$ha2")
        } else {
            digest(algorithm, "$ha1:$nonce:$ha2")
        }
        val values = listOf(
            "username" to user, "realm" to realm, "nonce" to nonce, "uri" to path, "qop" to qop,
            "response" to response, "nc" to nc, "cnonce" to cnonce, "algorithm" to algorithm,
            "opaque" to challenge["opaque"]
        )
        return "Digest " + values.filter { !it.second.isNullOrEmpty() }.joinToString(", ") { (k, v) ->
            if (k == "qop" || k == "nc" || k == "algorithm") "$k=$v" else "$k=\"$v\""
        }
    }

    /** `crypto.randomUUID().replace(/-/g, '')`: a version 4 UUID from the platform's secure random generator. */
    private fun randomHex32(): String = secureRandomUuid().replace("-", "")
}

private const val SHA512_256_HEX_LENGTH = 64
private const val UNQUOTED_GROUP = 3
