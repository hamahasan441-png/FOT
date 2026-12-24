package com.fot.core.p23

import com.fot.core.marketdata.ProviderResult
import com.fot.core.p23.marketdata.BrokerFunction
import com.fot.core.p23.marketdata.DukascopyBinaryAdapter
import com.fot.core.p23.marketdata.FunctionState
import com.fot.core.p23.marketdata.JForexAdapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JForexAdapterTest {
    private val brokers = listOf(JForexAdapter, DukascopyBinaryAdapter)

    @Test fun every_function_has_one_state_with_a_reason_and_none_is_called_available() = brokers.forEach { b ->
        assertEquals(BrokerFunction.entries, b.functions.map { it.function })
        assertTrue(b.label, b.functions.all { it.reason.isNotBlank() && it.state != FunctionState.AVAILABLE })
        assertEquals("real money stays off", FunctionState.OFF, b.state(BrokerFunction.REAL_ORDERS).state)
        assertTrue(b.needs.isNotEmpty())
    }

    @Test fun no_connection_is_claimed_or_tried() = brokers.forEach { b ->
        val r = b.connect()
        assertTrue("$r", r is ProviderResult.Failure && "No connection was tried" in r.toString())
    }

    @Test fun a_missing_permission_and_a_missing_interface_are_not_the_same() {
        assertEquals(FunctionState.BLOCKED, JForexAdapter.state(BrokerFunction.LOGIN).state)
        assertEquals(FunctionState.UNSUPPORTED, DukascopyBinaryAdapter.state(BrokerFunction.LOGIN).state)
    }
}
