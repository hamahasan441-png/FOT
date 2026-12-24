package com.fot.core.p23.marketdata

import com.fot.core.marketdata.ProviderResult

/** What a broker can offer to an application. */
enum class BrokerFunction(val label: String) {
    LOGIN("Login"), LIVE_QUOTES("Live bid and ask"), HISTORICAL_TICKS("Past ticks"), HISTORICAL_BARS("Past bars"), MARKET_DEPTH("Market depth"),
    INSTRUMENTS("List of instruments"), ACCOUNT("Balance, equity and margin"), POSITIONS("Open positions and orders"), TRADE_HISTORY("Trade history"),
    REAL_ORDERS("Orders with real money"),
}

enum class FunctionState(val label: String) {
    AVAILABLE("Available"),
    /** It exists, and something outside the app is missing. */
    BLOCKED("Blocked"),
    /** The broker gives applications no official way to it. */
    UNSUPPORTED("Not supported"),
    /** The app does not do this, whatever the broker offers. */
    OFF("Off in this app"),
}

data class FunctionStatus(val function: BrokerFunction, val state: FunctionState, val reason: String)

/** An open session. Only an official client that was let in can make one. */
interface BrokerSession : AutoCloseable {
    val accountIsDemo: Boolean
    fun instruments(): List<String>
}

/** The edge between the app and a broker. A new broker, or a permission for one, changes only the class behind it. */
interface BrokerAdapter {
    val id: String
    val label: String
    /** Every function once, each with the reason for its state. */
    val functions: List<FunctionStatus>
    /** What has to happen before anything here can work. Empty when nothing is missing. */
    val needs: List<String>

    /** Opens a session, or says why there is none. It never pretends to be connected. */
    fun connect(): ProviderResult<BrokerSession>

    fun state(f: BrokerFunction): FunctionStatus = functions.first { it.function == f }
}
