package com.fot.bridge;

import java.util.List;

/** The read-only view of a market that the bridge hands out. It has no function for orders or for the account. */
public interface Market {

    enum State { CONNECTING, CONNECTED, DISCONNECTED }

    /** Prices are bid prices. The volume is what the bank quoted, in millions, not what was traded. */
    record Bar(long time, double open, double high, double low, double close, double volume) {}

    record Quote(double bid, double ask, long time) {}

    record Listing(String symbol, String name, String type, String base, String quote, int precision) {}

    /** Finished bars, oldest first. [open] is the running bar, and null unless [closed] goes up to it. */
    record Bars(List<Bar> closed, Bar open, Quote quote, long serverTime) {}

    /** A question the market cannot answer. The text is shown to the owner. */
    @SuppressWarnings("serial")
    final class Refused extends Exception {
        final int status;
        final String code;

        Refused(int status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }

        static Refused unknown(String symbol) { return new Refused(404, "UNKNOWN_SYMBOL", "Dukascopy does not offer " + symbol + "."); }
        static Refused offline() { return new Refused(503, "NOT_CONNECTED", "The bridge is not connected to Dukascopy."); }
    }

    State state();

    /** True for a demo account. */
    boolean demo();

    long serverTime();

    Listing find(String symbol) throws Refused;

    /** Every instrument the account can see, sorted by symbol. */
    List<Listing> all() throws Refused;

    /** At most [limit] bars of [minutes]: the first ones from [since] on, or the last ones. Nothing after [until] when it is given. */
    Bars bars(String symbol, int minutes, int limit, Long since, Long until) throws Refused;
}
