package com.capo.exec

import com.capo.config.CapoProperties
import com.capo.config.ExecutionMode
import com.capo.config.ExecutionProperties
import com.capo.config.TwakProperties
import org.junit.jupiter.api.Test
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The execution-mode switch resolves to the right [ExecutionPort] implementation. */
class ExecutionConfigTest {

    private val config = ExecutionConfig()

    private fun props(execution: ExecutionProperties) =
        CapoProperties(universe = listOf("WBNB", "USDT"), execution = execution)

    @Test
    fun `PAPER mode yields the paper adapter`() {
        val port = config.executionPort(props(ExecutionProperties(mode = ExecutionMode.PAPER)))
        assertIs<PaperExecutionAdapter>(port)
        assertTrue(port.isPaper)
    }

    @Test
    fun `TWAK_MAINNET mode yields the twak CLI adapter`() {
        val port = config.executionPort(
            props(
                ExecutionProperties(
                    mode = ExecutionMode.TWAK_MAINNET,
                    twak = TwakProperties(accessId = "id", hmacSecret = "secret", walletPassword = "pw"),
                ),
            ),
        )
        assertIs<TwakCliExecutionAdapter>(port)
        assertFalse(port.isPaper)
    }
}
