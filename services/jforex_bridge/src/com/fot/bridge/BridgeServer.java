package com.fot.bridge;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Answers questions about prices over HTTP, on the loopback address of this device only. Every request needs the
 * pairing code, because every app on a phone can reach its loopback address. Only GET exists, and nothing here can
 * change an account.
 */
public final class BridgeServer implements AutoCloseable {
    static final int VERSION = 1;
    static final int MAX_BARS = 1_000;
    private static final Set<Integer> MINUTES = Set.of(1, 5, 15, 30, 60, 240, 1_440);

    private final Market market;
    private final byte[] expected;
    private final HttpServer http;
    private final ExecutorService workers = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "fot-bridge-http");
        t.setDaemon(true);
        return t;
    });

    public BridgeServer(Market market, String code, int port) throws IOException {
        this.market = market;
        this.expected = ("Bearer " + code).getBytes(StandardCharsets.UTF_8);
        http = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 16);
        http.createContext("/", this::handle);
        http.setExecutor(workers);
        http.start();
    }

    public int port() { return http.getAddress().getPort(); }

    @Override public void close() {
        http.stop(0);
        workers.shutdownNow();
    }

    private void handle(HttpExchange x) throws IOException {
        try (x) {
            try {
                send(x, 200, answer(x));
            } catch (Market.Refused e) {
                send(x, e.status, new Json().put("code", e.code).put("message", e.getMessage()).end());
            } catch (RuntimeException e) {
                System.err.println("Request failed: " + e);
                send(x, 500, new Json().put("code", "BRIDGE_FAULT").put("message", "The bridge has a fault: " + e.getClass().getSimpleName() + ".").end());
            }
        }
    }

    private String answer(HttpExchange x) throws Market.Refused {
        // A web page can point a name of its own at 127.0.0.1. It cannot send this Host.
        String host = x.getRequestHeaders().getFirst("Host");
        if (host == null || !host.equals("127.0.0.1:" + port())) throw new Market.Refused(403, "WRONG_HOST", "This address is not allowed.");
        String given = x.getRequestHeaders().getFirst("Authorization");
        if (given == null || !MessageDigest.isEqual(expected, given.getBytes(StandardCharsets.UTF_8)))
            throw new Market.Refused(401, "WRONG_CODE", "The pairing code is missing or wrong.");
        if (!x.getRequestMethod().equals("GET")) throw new Market.Refused(405, "READ_ONLY", "The bridge only reads.");
        Map<String, String> q = query(x.getRequestURI().getRawQuery());
        return switch (x.getRequestURI().getPath()) {
            case "/v1/status" -> new Json().put("version", VERSION).put("state", market.state().name())
                .put("account", market.demo() ? "DEMO" : "LIVE").put("serverTime", market.serverTime()).end();
            case "/v1/instrument" -> listing(market.find(symbol(q)));
            case "/v1/bars" -> bars(q);
            case "/v1/instruments" -> {
                StringBuilder all = new StringBuilder("[");
                for (Market.Listing l : market.all()) all.append(all.length() > 1 ? "," : "").append(listing(l));
                yield new Json().raw("instruments", all.append(']').toString()).end();
            }
            default -> throw new Market.Refused(404, "UNKNOWN_PATH", "The bridge does not know this question.");
        };
    }

    private static String listing(Market.Listing l) {
        return new Json().put("symbol", l.symbol()).put("name", l.name()).put("type", l.type()).put("base", l.base())
            .put("quote", l.quote()).put("precision", l.precision()).end();
    }

    private String bars(Map<String, String> q) throws Market.Refused {
        int minutes = (int) number(q, "minutes", -1L);
        if (!MINUTES.contains(minutes)) throw new Market.Refused(400, "BAD_REQUEST", "The bridge does not know this bar size.");
        long limit = number(q, "limit", 500L);
        if (limit < 1 || limit > MAX_BARS) throw new Market.Refused(400, "BAD_REQUEST", "limit must be from 1 to " + MAX_BARS + ".");
        Long since = q.containsKey("since") ? (Long) number(q, "since", 0L) : null;
        Long until = q.containsKey("until") ? (Long) number(q, "until", 0L) : null;
        Market.Bars got = market.bars(symbol(q), minutes, (int) limit, since, until);
        Json.Rows closed = new Json.Rows();
        for (Market.Bar b : got.closed()) closed.add(b);
        Json out = new Json().put("serverTime", got.serverTime()).raw("closed", closed.end())
            .raw("open", got.open() == null ? "null" : Json.Rows.row(got.open()));
        if (got.quote() != null) out.put("bid", got.quote().bid()).put("ask", got.quote().ask()).put("quoteTime", got.quote().time());
        return out.end();
    }

    private static String symbol(Map<String, String> q) throws Market.Refused {
        String s = q.getOrDefault("symbol", "").toUpperCase(Locale.ROOT);
        if (!s.matches("[A-Z0-9.]{3,24}")) throw new Market.Refused(400, "BAD_REQUEST", "Use a symbol such as EURUSD.");
        return s;
    }

    private static long number(Map<String, String> q, String name, long otherwise) throws Market.Refused {
        String v = q.get(name);
        if (v == null) return otherwise;
        try {
            return Long.parseLong(v);
        } catch (NumberFormatException e) {
            throw new Market.Refused(400, "BAD_REQUEST", name + " must be a whole number.");
        }
    }

    private static Map<String, String> query(String raw) {
        Map<String, String> out = new HashMap<>();
        if (raw != null) for (String part : raw.split("&")) {
            int at = part.indexOf('=');
            if (at > 0) out.put(part.substring(0, at), URLDecoder.decode(part.substring(at + 1), StandardCharsets.UTF_8));
        }
        return out;
    }

    private static void send(HttpExchange x, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().set("Content-Type", "application/json");
        x.getResponseHeaders().set("Cache-Control", "no-store");
        x.sendResponseHeaders(status, bytes.length);
        x.getResponseBody().write(bytes);
    }
}
