package com.fot.core.p23.marketdata

import com.fot.core.marketdata.ProviderResult

private const val NO_REAL_MONEY = "FOT has no path for orders with real money."

/**
 * Dukascopy JForex. The owner downloads the official SDK into FOT, or runs it in Termux on the same phone (V5-DEC-14),
 * and logs in with an own account. Through it FOT reads prices, bars and the list of instruments. It sends no order:
 * the adapter for demo orders stays locked until somebody tried it on a demo account (`omega/orders/JForexDemoBroker`).
 */
object JForexAdapter : BrokerAdapter {
    private const val PRICES = "With your account, through the SDK that you download into FOT or the Termux bridge. Nobody has tried it on a phone with an account yet."
    private const val NOT_READ = "FOT reads prices only. It never asks the SDK for the account."
    override val id = "jforex"
    override val label = "Dukascopy JForex"
    override val functions = BrokerFunction.entries.map { f ->
        when (f) {
            BrokerFunction.LOGIN, BrokerFunction.LIVE_QUOTES, BrokerFunction.HISTORICAL_BARS, BrokerFunction.INSTRUMENTS -> FunctionStatus(f, FunctionState.AVAILABLE, PRICES)
            BrokerFunction.HISTORICAL_TICKS -> FunctionStatus(f, FunctionState.OFF, "FOT asks the SDK for bars only. Ticks that you have can be imported under Research, Data.")
            BrokerFunction.MARKET_DEPTH -> FunctionStatus(f, FunctionState.OFF, "FOT does not read the depth of the bank.")
            BrokerFunction.ACCOUNT, BrokerFunction.POSITIONS, BrokerFunction.TRADE_HISTORY -> FunctionStatus(f, FunctionState.OFF, NOT_READ)
            BrokerFunction.REAL_ORDERS -> FunctionStatus(f, FunctionState.OFF, NO_REAL_MONEY)
        }
    }
    override val needs = listOf(
        "A demo account with Dukascopy. Log in under Settings, Market data, Dukascopy: inside FOT, or with the Termux bridge.",
        "A live account asks for a PIN picture that Android cannot show inside FOT. Use the Termux bridge for it.",
        "Login and password stay in memory while FOT runs and are never stored, so FOT asks for them after every start.",
    )
    override fun connect(): ProviderResult<BrokerSession> =
        ProviderResult.Failure("NEEDS_LOGIN", "Log in under Settings, Market data, Dukascopy. No connection was tried from here.")
}

/**
 * Rithmic. It lets an app log in only after the app passed the conformance test of Rithmic, and gives its protocol and a
 * test login only to developers it accepted. FOT has neither, so it opens no connection and claims none.
 */
object RithmicAdapter : BrokerAdapter {
    private const val WHY = "Rithmic lets an app log in only after the app passed its conformance test. FOT has not taken it."
    override val id = "rithmic"
    override val label = "Rithmic"
    override val functions = BrokerFunction.entries.map { f ->
        if (f == BrokerFunction.REAL_ORDERS) FunctionStatus(f, FunctionState.OFF, NO_REAL_MONEY) else FunctionStatus(f, FunctionState.BLOCKED, WHY)
    }
    override val needs = listOf(
        "An account with a futures broker or a funded-account firm that clears through Rithmic, with access for apps switched on by that firm.",
        "The protocol files and a test login from Rithmic, then its conformance test of FOT. Only after it Rithmic names the servers for real accounts.",
        "Paid market data of the exchanges, for example CME Group, on that account.",
        "Until then: past futures bars that you have can be imported under Research, Data.",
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
