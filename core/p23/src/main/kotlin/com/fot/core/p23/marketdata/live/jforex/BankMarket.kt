package com.fot.core.p23.marketdata.live.jforex

/** The read-only view of Dukascopy that FOT uses. It has no function for orders or for the account, like the Termux bridge. */
interface BankMarket {
    enum class State { CONNECTING, CONNECTED, DISCONNECTED }

    /** Bid prices. The volume is what the bank quoted, in millions, not what was traded. */
    data class Bar(val time: Long, val open: Double, val high: Double, val low: Double, val close: Double, val volume: Double)

    data class Quote(val bid: Double, val ask: Double, val time: Long)

    data class Listing(val symbol: String, val name: String, val type: String, val base: String, val quote: String, val precision: Int)

    /** Finished bars, oldest first. [open] is the running bar, and null unless [closed] goes up to it. */
    data class Bars(val closed: List<Bar>, val open: Bar?, val quote: Quote?, val serverTime: Long)

    /** A question the market cannot answer. The text is shown to the owner. */
    class Refused(val status: Int, val code: String, message: String) : Exception(message) {
        companion object {
            fun unknown(symbol: String) = Refused(404, "UNKNOWN_SYMBOL", "Dukascopy does not offer $symbol.")
            fun offline() = Refused(503, "NOT_CONNECTED", "FOT is not logged in to Dukascopy.")
        }
    }

    val state: State
    val demo: Boolean
    fun serverTime(): Long
    fun find(symbol: String): Listing
    fun all(): List<Listing>
    fun bars(symbol: String, minutes: Int, limit: Int, since: Long?, until: Long?): Bars
}

/** The running SDK of the bank, for a part of FOT that needs more than prices. */
interface SdkReader {
    fun type(name: String): Class<*>
    /** Runs [work] with the `IContext` of the SDK, on the only thread where the SDK allows it. */
    fun <T> onReader(work: (context: Any) -> T): T
}
