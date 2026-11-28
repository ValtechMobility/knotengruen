package io.github.valtechmobility.knotengruen.nodes.network.http

import org.kotlincrypto.hash.md.MD5
import org.kotlincrypto.hash.sha2.SHA256
import org.kotlincrypto.hash.sha2.SHA512

/**
 * Hex message digests for HTTP digest authentication (Node's `crypto.createHash(...).digest('hex')`), via KotlinCrypto.
 */
internal object Hashes {
    fun md5Hex(input: String): String = MD5().digest(input.encodeToByteArray()).toHex()
    fun sha256Hex(input: String): String = SHA256().digest(input.encodeToByteArray()).toHex()
    fun sha512Hex(input: String): String = SHA512().digest(input.encodeToByteArray()).toHex()

    private fun ByteArray.toHex(): String =
        joinToString("") { (it.toInt() and BYTE_MASK).toString(HEX_RADIX).padStart(HEX_BYTE_WIDTH, '0') }
}

private const val BYTE_MASK = 0xff
private const val HEX_RADIX = 16
private const val HEX_BYTE_WIDTH = 2
