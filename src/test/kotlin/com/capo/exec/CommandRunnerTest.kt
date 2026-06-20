package com.capo.exec

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/** The OS-specific command wrapping (Windows npm `.cmd` shims need `cmd /c`). */
class CommandRunnerTest {

    private val cmd = listOf("twak", "swap", "USDC", "WBNB", "--json")

    @Test
    fun `windows routes through cmd slash c so npm cmd shims resolve`() {
        assertEquals(listOf("cmd", "/c", "twak", "swap", "USDC", "WBNB", "--json"), effectiveCommand(cmd, windows = true))
    }

    @Test
    fun `non-windows runs the command as-is`() {
        assertEquals(cmd, effectiveCommand(cmd, windows = false))
    }

    @Test
    fun `windows quotes args with cmd metacharacters so the ampersand in x402 urls is not a separator`() {
        val url = "https://h/x402/v3/cryptocurrency/quotes/latest?symbol=ETH,CAKE,USDC&convert=USD"
        val wrapped = effectiveCommand(listOf("twak", "x402", "request", url, "--max-payment", "1", "--json"), windows = true)
        assertEquals(
            listOf("cmd", "/c", "twak", "x402", "request", "\"$url\"", "--max-payment", "1", "--json"),
            wrapped,
        )
    }

    @Test
    fun `non-windows leaves the ampersand url untouched (no shell parsing)`() {
        val url = "https://h?a=1&b=2"
        assertEquals(
            listOf("twak", "x402", "request", url),
            effectiveCommand(listOf("twak", "x402", "request", url), windows = false),
        )
    }

    @Test
    fun `quoteForCmd only wraps args that need it`() {
        assertEquals("USDC", quoteForCmd("USDC"))                       // plain → untouched
        assertEquals("--max-payment", quoteForCmd("--max-payment"))     // flag → untouched
        assertEquals("\"a&b\"", quoteForCmd("a&b"))                     // metachar → quoted
    }
}
