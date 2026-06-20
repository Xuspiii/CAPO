package com.capo.exec

import java.nio.charset.StandardCharsets
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Signs TWAK REST requests with HMAC-SHA256 over `METHOD;PATH;SORTED_QUERY;ACCESS_ID;NONCE;DATE`.
 * Used only by the superseded [TwakMainnetExecutionAdapter]; the active CLI path signs locally and
 * needs no request signing.
 */
class TwakRequestSigner(
    private val accessId: String,
    hmacSecret: String,
) {
    private val keySpec = SecretKeySpec(hmacSecret.toByteArray(StandardCharsets.UTF_8), HMAC_ALGO)

    /** Base64(HMAC-SHA256(secret, "METHOD;PATH;SORTED_QUERY;ACCESS_ID;NONCE;DATE")). */
    fun sign(method: String, path: String, sortedQuery: String, nonce: String, date: String): String {
        val plaintext = listOf(method.uppercase(), path, sortedQuery, accessId, nonce, date).joinToString(";")
        val mac = Mac.getInstance(HMAC_ALGO).apply { init(keySpec) }
        val raw = mac.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
        return Base64.getEncoder().encodeToString(raw)
    }

    /** The request headers TWAK expects, including the `Authorization` HMAC signature. */
    fun headers(method: String, path: String, sortedQuery: String, nonce: String, date: String): Map<String, String> =
        linkedMapOf(
            "X-TW-CREDENTIAL" to accessId,
            "X-TW-NONCE" to nonce,
            "X-TW-DATE" to date,
            "Authorization" to "HMAC-SHA256 Signature=${sign(method, path, sortedQuery, nonce, date)}",
            "Content-Type" to "application/json",
        )

    private companion object {
        const val HMAC_ALGO = "HmacSHA256"
    }
}
