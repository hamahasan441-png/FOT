package com.fot.core.p23.marketdata

/** What a source of market data can give, one thing at a time. */
enum class DataFunction(val label: String) {
    HISTORY_BARS("Past bars"), HISTORY_TICKS("Past ticks"), LIVE_BARS("Live bars"), LIVE_QUOTES("Live bid and ask"), LIVE_TRADES("Live single trades"),
    DEPTH("Order book"), SENTIMENT("Positions of others"), ACCOUNT("Account"), ORDERS("Orders"),
}

enum class Access(val label: String) {
    WORKS("Works"),
    /** Built. The owner must give an account, a file or an agreement. */
    NEEDS_OWNER("Needs you"),
    /** Something outside the app is missing, and the owner cannot give it with a tap. */
    BLOCKED("Blocked"),
    /** The provider has no official way for an app. */
    UNAVAILABLE("Not offered"),
    /** Left out on purpose. */
    OFF("Off in this app"),
}

/** How far a function was tried. */
enum class Proof(val label: String) { REAL_DATA("Tried with real data"), RECORDED_ONLY("Tried with recorded or made messages only"), NEVER("Never tried") }

data class ProviderFunction(val function: DataFunction, val access: Access, val proof: Proof, val reason: String)

data class ProviderEntry(
    val id: String,
    val label: String,
    val markets: String,
    /** What a volume of this source means. */
    val volume: String,
    val terms: String,
    /** Only what the source is asked about. A function that is not here is not offered. */
    val functions: List<ProviderFunction>,
) {
    fun state(f: DataFunction): ProviderFunction = functions.firstOrNull { it.function == f } ?: ProviderFunction(f, Access.UNAVAILABLE, Proof.NEVER, "The source does not offer it.")
    val works: Boolean get() = functions.any { it.access == Access.WORKS }
}

/** Every source with the true state of each function. The texts name what is missing; nothing here is a plan. */
object ProviderMatrix {
    private const val NO_REAL_MONEY = "FOT has no path for orders with real money."
    private const val RITHMIC = "Rithmic lets an app log in only after the app passed its conformance test, and gives its protocol only to developers it accepted. FOT has neither. The list of its futures is under Settings, Market data, Rithmic."
    private const val DEMO_ACCOUNT = "Built. It needs your demo account, and nobody has tried it on a phone with one."

    val entries: List<ProviderEntry> = listOf(
        ProviderEntry("binance-spot", "Binance spot", "Crypto", "Executed on this exchange, not on the whole market.", "Binance terms, accepted by you before the first use.", listOf(
            ProviderFunction(DataFunction.HISTORY_BARS, Access.WORKS, Proof.REAL_DATA, "Monthly archives with checksums."),
            ProviderFunction(DataFunction.HISTORY_TICKS, Access.WORKS, Proof.REAL_DATA, "Single trades of the archive. They have no bid and ask."),
            ProviderFunction(DataFunction.LIVE_BARS, Access.WORKS, Proof.REAL_DATA, "Finished bars, public, without an account."),
            ProviderFunction(DataFunction.LIVE_QUOTES, Access.WORKS, Proof.RECORDED_ONLY, "From the public stream."),
            ProviderFunction(DataFunction.LIVE_TRADES, Access.WORKS, Proof.REAL_DATA, "Each trade states the side that took the price. The stream was tried with recorded messages only."),
            ProviderFunction(DataFunction.DEPTH, Access.WORKS, Proof.REAL_DATA, "Snapshots on request. The stream of changes was tried with recorded messages only."),
            ProviderFunction(DataFunction.ORDERS, Access.OFF, Proof.NEVER, NO_REAL_MONEY),
        )),
        ProviderEntry("dukascopy-files", "Dukascopy files", "Forex, metals, indices", "Quotes of one bank. Forex has no central volume.", "The terms of the bank apply to the files that you have.", listOf(
            ProviderFunction(DataFunction.HISTORY_TICKS, Access.NEEDS_OWNER, Proof.RECORDED_ONLY, "Import a ZIP with BI5 files under Research, Data. Bid and ask are kept."),
            ProviderFunction(DataFunction.HISTORY_BARS, Access.NEEDS_OWNER, Proof.RECORDED_ONLY, "Import BI5 or CSV files under Research, Data."),
        )),
        ProviderEntry("dukascopy-datafeed", "Dukascopy direct download", "Forex, metals, indices", "Quotes of one bank.", "See the page on data export of the bank.", listOf(
            ProviderFunction(DataFunction.HISTORY_TICKS, Access.BLOCKED, Proof.REAL_DATA, "On 2026-12-25 the server of the bank refused a direct download (HTTP 429) and named its own way for data export. FOT does not go around that."),
        )),
        ProviderEntry("jforex", "Dukascopy JForex", "Forex, metals, indices", "Quotes of one bank.", "Your account with the bank.", listOf(
            ProviderFunction(DataFunction.LIVE_QUOTES, Access.NEEDS_OWNER, Proof.RECORDED_ONLY, DEMO_ACCOUNT),
            ProviderFunction(DataFunction.LIVE_BARS, Access.NEEDS_OWNER, Proof.RECORDED_ONLY, DEMO_ACCOUNT),
            ProviderFunction(DataFunction.HISTORY_BARS, Access.NEEDS_OWNER, Proof.RECORDED_ONLY, DEMO_ACCOUNT),
            ProviderFunction(DataFunction.ORDERS, Access.OFF, Proof.NEVER, NO_REAL_MONEY),
        )),
        ProviderEntry("cftc", "CFTC", "Futures", "Positions of large traders, twice a week.", "Public data of the United States.", listOf(
            ProviderFunction(DataFunction.SENTIMENT, Access.WORKS, Proof.REAL_DATA, "Known to the public three days after the count. FOT uses them only from then on."),
        )),
        ProviderEntry("myfxbook", "Myfxbook", "Forex, metals", "Positions of the site's members, not of the market.", "Your account with the site. The free plan allows 100 requests a day.", listOf(
            ProviderFunction(DataFunction.SENTIMENT, Access.NEEDS_OWNER, Proof.RECORDED_ONLY, "Sign in with your account under Market data. Nobody has tried it with a real account yet. There is no history, so a mission cannot test it."),
        )),
        ProviderEntry("rithmic", "Rithmic", "Futures of CME Group and other exchanges", "Trades and depth of the exchange.", "An account at a firm that clears through Rithmic, paid exchange data, and the conformance test of Rithmic for FOT.", listOf(
            ProviderFunction(DataFunction.LIVE_TRADES, Access.BLOCKED, Proof.NEVER, RITHMIC),
            ProviderFunction(DataFunction.LIVE_QUOTES, Access.BLOCKED, Proof.NEVER, RITHMIC),
            ProviderFunction(DataFunction.LIVE_BARS, Access.BLOCKED, Proof.NEVER, RITHMIC),
            ProviderFunction(DataFunction.HISTORY_BARS, Access.BLOCKED, Proof.NEVER, RITHMIC),
            ProviderFunction(DataFunction.DEPTH, Access.BLOCKED, Proof.NEVER, RITHMIC),
            ProviderFunction(DataFunction.ORDERS, Access.OFF, Proof.NEVER, NO_REAL_MONEY),
        )),
        ProviderEntry("xm", "XM", "Forex", "Positions of the broker's clients.", "No public terms for an app were found.", listOf(
            ProviderFunction(DataFunction.SENTIMENT, Access.UNAVAILABLE, Proof.NEVER, "No official interface for apps was found."),
        )),
    )

    fun of(id: String): ProviderEntry? = entries.firstOrNull { it.id == id }

    /** Sources that can give [f] now, or would after a step of the owner. */
    fun offering(f: DataFunction): List<Pair<ProviderEntry, ProviderFunction>> = entries.map { it to it.state(f) }.filter { (_, s) -> s.access == Access.WORKS || s.access == Access.NEEDS_OWNER }
        .sortedBy { (_, s) -> s.access.ordinal }
}
