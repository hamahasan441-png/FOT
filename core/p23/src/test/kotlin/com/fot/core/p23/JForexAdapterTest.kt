package com.fot.core.p23

import com.fot.core.marketdata.ProviderResult
import com.fot.core.p23.marketdata.BrokerFunction
import com.fot.core.p23.marketdata.DukascopyBinaryAdapter
import com.fot.core.p23.marketdata.FunctionState
import com.fot.core.p23.marketdata.JForexAdapter
import com.fot.core.p23.marketdata.RithmicAdapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JForexAdapterTest {
    private val brokers = listOf(JForexAdapter, DukascopyBinaryAdapter, RithmicAdapter)

    @Test fun every_function_has_one_state_with_a_reason_and_real_money_stays_off() = brokers.forEach { b ->
        assertEquals(BrokerFunction.entries, b.functions.map { it.function })
        assertTrue(b.label, b.functions.all { it.reason.isNotBlank() })
        assertEquals("real money stays off", FunctionState.OFF, b.state(BrokerFunction.REAL_ORDERS).state)
        assertTrue(b.needs.isNotEmpty())
    }

    @Test fun only_the_prices_of_dukascopy_are_available_and_nothing_of_an_account() {
        val available = brokers.flatMap { b -> b.functions.filter { it.state == FunctionState.AVAILABLE }.map { b.id to it.function } }
        assertEquals(listOf(BrokerFunction.LOGIN, BrokerFunction.LIVE_QUOTES, BrokerFunction.HISTORICAL_BARS, BrokerFunction.INSTRUMENTS).map { "jforex" to it }, available)
        listOf(BrokerFunction.ACCOUNT, BrokerFunction.POSITIONS, BrokerFunction.TRADE_HISTORY).forEach { assertEquals(FunctionState.OFF, JForexAdapter.state(it).state) }
    }

    @Test fun no_connection_is_claimed_or_tried() = brokers.forEach { b ->
        val r = b.connect()
        assertTrue("$r", r is ProviderResult.Failure && "No connection was tried" in r.toString())
    }

    @Test fun a_missing_permission_and_a_missing_interface_are_not_the_same() {
        assertEquals(FunctionState.BLOCKED, RithmicAdapter.state(BrokerFunction.LOGIN).state)
        assertEquals(FunctionState.UNSUPPORTED, DukascopyBinaryAdapter.state(BrokerFunction.LOGIN).state)
    }
}
