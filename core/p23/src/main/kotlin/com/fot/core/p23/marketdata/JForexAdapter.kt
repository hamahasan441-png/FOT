package com.fot.core.p23.marketdata

import com.fot.core.marketdata.ProviderResult

private const val NO_REAL_MONEY = "FOT has no path for orders with real money."

/**
 * Dukascopy JForex. The official SDK 3.6.51 was examined on 2026-12-24 (fot-qx/integration/PHASE08_BROKER_COMPATIBILITY.md):
 * it is the desktop client, it states no licence for use inside another app, and what follows the answer of the login
 * server was not seen. So the app holds no part of it and opens no connection to the bank.
 *
 * Live prices take another way: the owner runs the SDK in Termux on the same phone, and the app reads candles from that
 * bridge (`live/JForexBridgeSource`). It is a source of prices and no broker connection.
 */
object JForexAdapter : BrokerAdapter {
    private const val WHY = "The official SDK may not be put into the app without a permission of Dukascopy, and nobody has tested it on a phone with an account."
    override val id = "jforex"
    override val label = "Dukascopy JForex"
    override val functions = BrokerFunction.entries.map { f ->
        if (f == BrokerFunction.REAL_ORDERS) FunctionStatus(f, FunctionState.OFF, NO_REAL_MONEY) else FunctionStatus(f, FunctionState.BLOCKED, WHY)
    }
    override val needs = listOf(
        "Live prices do not need this: the SDK that the owner downloads into the app, or the JForex bridge, gives them. See Settings > Market data > Dukascopy.",
        "A written permission of Dukascopy to ship its SDK, or parts of it, in an Android app.",
        "A demo account of the owner, for a test of the login and the prices on a phone.",
        "Until then: files with past ticks or bars that the owner has can be imported under Research > Data.",
    )
    override fun connect(): ProviderResult<BrokerSession> = ProviderResult.Failure("BLOCKED", "$WHY No connection was tried.")
}

/** Dukascopy binary options. The bank offers them on its own platforms, and no interface for applications is published. */
object DukascopyBinaryAdapter : BrokerAdapter {
    private const val WHY = "Dukascopy offers binary options only on its own desktop and mobile platforms. It publishes no interface for applications."
    override val id = "dukascopy.binary"
    override val label = "Dukascopy binary options"
    override val functions = BrokerFunction.entries.map { f ->
        if (f == BrokerFunction.REAL_ORDERS) FunctionStatus(f, FunctionState.OFF, NO_REAL_MONEY) else FunctionStatus(f, FunctionState.UNSUPPORTED, WHY)
    }
    override val needs = listOf(
        "An official interface of Dukascopy for binary options. The product is not offered in every country.",
        "Until then: Master AI can test the direction of a strategy as binary contracts, with the payout that the owner reads on the platform.",
    )
    override fun connect(): ProviderResult<BrokerSession> = ProviderResult.Failure("UNSUPPORTED", "$WHY No connection was tried.")
}
