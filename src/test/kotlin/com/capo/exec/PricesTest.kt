package com.capo.exec

import com.capo.domain.MarketSnapshot
import com.capo.domain.TokenQuote
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class PricesTest {

    private val snapshot = MarketSnapshot(
        asOf = Instant.EPOCH,
        quotes = mapOf("WBNB" to TokenQuote("WBNB", BigDecimal("600"))),
    )

    @Test fun `stable is always priced at one`() {
        assertEquals(0, BigDecimal.ONE.compareTo(priceOf("USDT", "USDT", snapshot)))
    }

    @Test fun `present token uses its snapshot price`() {
        assertEquals(0, BigDecimal("600").compareTo(priceOf("WBNB", "USDT", snapshot)))
    }

    @Test fun `missing non-stable token throws rather than guessing`() {
        assertFailsWith<IllegalStateException> { priceOf("ETH", "USDT", snapshot) }
    }

    @Test fun `priceOrNull returns null for a missing token instead of throwing`() {
        assertNull(priceOrNull("ETH", "USDT", snapshot))
        assertEquals(0, BigDecimal.ONE.compareTo(priceOrNull("USDT", "USDT", snapshot)!!))
        assertEquals(0, BigDecimal("600").compareTo(priceOrNull("WBNB", "USDT", snapshot)!!))
    }
}
