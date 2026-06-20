package com.capo.exec

import org.junit.jupiter.api.Test
import java.util.Base64
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Deterministic checks for the HMAC-SHA256 signer (no clock/randomness needed). */
class TwakRequestSignerTest {

    private val signer = TwakRequestSigner(accessId = "acc-123", hmacSecret = "topsecret")

    @Test
    fun `signature is deterministic for identical inputs`() {
        val a = signer.sign("POST", "/v1/swap", "", "nonce-1", "Mon, 09 Jun 2026 00:00:00 GMT")
        val b = signer.sign("POST", "/v1/swap", "", "nonce-1", "Mon, 09 Jun 2026 00:00:00 GMT")
        assertEquals(a, b)
    }

    @Test
    fun `signature changes when any input changes`() {
        val base = signer.sign("POST", "/v1/swap", "", "nonce-1", "date-1")
        assertNotEquals(base, signer.sign("GET", "/v1/swap", "", "nonce-1", "date-1"))
        assertNotEquals(base, signer.sign("POST", "/v1/quote", "", "nonce-1", "date-1"))
        assertNotEquals(base, signer.sign("POST", "/v1/swap", "", "nonce-2", "date-1"))
        assertNotEquals(base, signer.sign("POST", "/v1/swap", "", "nonce-1", "date-2"))
    }

    @Test
    fun `signature decodes to 32 bytes (SHA-256 output)`() {
        val sig = signer.sign("POST", "/v1/swap", "", "n", "d")
        assertEquals(32, Base64.getDecoder().decode(sig).size)
    }

    @Test
    fun `headers carry credential, nonce, date and HMAC authorization`() {
        val h = signer.headers("POST", "/v1/swap", "", "nonce-1", "date-1")
        assertEquals("acc-123", h["X-TW-CREDENTIAL"])
        assertEquals("nonce-1", h["X-TW-NONCE"])
        assertEquals("date-1", h["X-TW-DATE"])
        assertTrue(h["Authorization"]!!.startsWith("HMAC-SHA256 Signature="))
    }
}
