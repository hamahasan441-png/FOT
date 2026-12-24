package com.fot.bridge;

/** Writes one flat JSON object. The bridge needs no more than this. */
final class Json {
    private final StringBuilder out = new StringBuilder("{");

    Json put(String name, String value) { return raw(name, quote(value)); }
    Json put(String name, long value) { return raw(name, Long.toString(value)); }
    Json put(String name, double value) { return raw(name, number(value)); }

    Json raw(String name, String json) {
        if (out.length() > 1) out.append(',');
        out.append(quote(name)).append(':').append(json);
        return this;
    }

    String end() { return out + "}"; }

    private static String number(double v) {
        if (!Double.isFinite(v)) throw new IllegalStateException("A price is not a number.");
        return Double.toString(v);
    }

    static String quote(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
            else b.append(c);
        }
        return b.append('"').toString();
    }

    /** Bars as rows of time, open, high, low, close and volume. */
    static final class Rows {
        private final StringBuilder out = new StringBuilder("[");

        void add(Market.Bar b) {
            if (out.length() > 1) out.append(',');
            out.append(row(b));
        }

        String end() { return out + "]"; }

        static String row(Market.Bar b) {
            return "[" + b.time() + "," + number(b.open()) + "," + number(b.high()) + "," + number(b.low()) + "," + number(b.close()) + "," + number(b.volume()) + "]";
        }
    }
}
