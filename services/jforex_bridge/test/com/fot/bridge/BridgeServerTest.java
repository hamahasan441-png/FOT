package com.fot.bridge;

import java.io.IOException;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Checks what the bridge answers, with a made-up market. It needs neither the SDK nor an account. */
public final class BridgeServerTest {
    private static final String CODE = "abcdefghijklmnopqrstuvwxyz234567";
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private static final class Made implements Market {
        State state = State.CONNECTED;
        final List<String> asked = new ArrayList<>();

        @Override public State state() { return state; }
        @Override public boolean demo() { return true; }
        @Override public long serverTime() { return 1_000_000L; }
        @Override public Listing find(String symbol) throws Refused {
            if (!symbol.equals("EURUSD")) throw Refused.unknown(symbol);
            return new Listing("EURUSD", "EUR/\"USD\"", "FOREX", "EUR", "USD", 5);
        }
        @Override public List<Listing> all() throws Refused {
            if (state != State.CONNECTED) throw Refused.offline();
            return List.of(find("EURUSD"), new Listing("XAUUSD", "XAU/USD", "METAL", "XAU", "USD", 3));
        }
        @Override public Bars bars(String symbol, int minutes, int limit, Long since, Long until) throws Refused {
            if (state != State.CONNECTED) throw Refused.offline();
            asked.add(symbol + " " + minutes + " " + limit + " " + since + " " + until);
            return new Bars(List.of(new Bar(0, 1.1, 1.2, 0.00001, 1.15, 3)), new Bar(60_000, 1.15, 1.15, 1.15, 1.15, 0), new Quote(1.15, 1.1501, 61_000), 62_000);
        }
    }

    public static void main(String[] args) throws Exception {
        Made market = new Made();
        try (BridgeServer s = new BridgeServer(market, CODE, 0)) {
            same("status", "{\"version\":1,\"state\":\"CONNECTED\",\"account\":\"DEMO\",\"serverTime\":1000000}", ok(s, "/v1/status"));
            same("instrument", "{\"symbol\":\"EURUSD\",\"name\":\"EUR/\\\"USD\\\"\",\"type\":\"FOREX\",\"base\":\"EUR\",\"quote\":\"USD\",\"precision\":5}", ok(s, "/v1/instrument?symbol=eurusd"));
            same("bars", "{\"serverTime\":62000,\"closed\":[[0,1.1,1.2,1.0E-5,1.15,3.0]],\"open\":[60000,1.15,1.15,1.15,1.15,0.0],\"bid\":1.15,\"ask\":1.1501,\"quoteTime\":61000}",
                ok(s, "/v1/bars?symbol=EURUSD&minutes=5&limit=10&since=7"));
            ok(s, "/v1/bars?symbol=EURUSD&minutes=60&until=9");
            same("questions", List.of("EURUSD 5 10 7 null", "EURUSD 60 500 null 9"), market.asked);

            status(404, s, "/v1/instrument?symbol=NOPE");
            same("instruments", "{\"instruments\":[{\"symbol\":\"EURUSD\",\"name\":\"EUR/\\\"USD\\\"\",\"type\":\"FOREX\",\"base\":\"EUR\",\"quote\":\"USD\",\"precision\":5},{\"symbol\":\"XAUUSD\",\"name\":\"XAU/USD\",\"type\":\"METAL\",\"base\":\"XAU\",\"quote\":\"USD\",\"precision\":3}]}", ok(s, "/v1/instruments"));
            status(404, s, "/v1/orders");
            for (String q : List.of("symbol=EURUSD&minutes=7", "symbol=EURUSD&minutes=1&limit=1001", "symbol=EURUSD&minutes=1&limit=0", "symbol=EURUSD&minutes=1&since=x", "symbol=../x&minutes=1", "minutes=1"))
                status(400, s, "/v1/bars?" + q);
            market.state = Market.State.CONNECTING;
            status(503, s, "/v1/bars?symbol=EURUSD&minutes=1");
            same("bad questions never reach the market", 2, market.asked.size());

            URI status = URI.create("http://127.0.0.1:" + s.port() + "/v1/status");
            same("no code", 401, send(HttpRequest.newBuilder(status)).statusCode());
            same("wrong code", 401, send(HttpRequest.newBuilder(status).header("Authorization", "Bearer " + CODE + "x")).statusCode());
            same("only reads", 405, send(HttpRequest.newBuilder(status).header("Authorization", "Bearer " + CODE).POST(HttpRequest.BodyPublishers.noBody())).statusCode());
            check("another host name", raw(s.port(), "GET /v1/status HTTP/1.1\r\nHost: evil.example\r\nAuthorization: Bearer " + CODE + "\r\nConnection: close\r\n\r\n").startsWith("HTTP/1.1 403"));
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) for (InetAddress a : Collections.list(n.getInetAddresses())) {
                if (a.isLoopbackAddress()) continue;
                boolean reached = true;
                try (Socket socket = new Socket()) { socket.connect(new java.net.InetSocketAddress(a, s.port()), 500); } catch (IOException e) { reached = false; }
                check("not reachable at " + a, !reached);
            }
        }

        Path file = Files.createTempDirectory("fot-bridge").resolve("code");
        String code = PairingCode.read(file);
        check("a code", code.matches("[a-z2-7]{32}"));
        same("the code stays", code, PairingCode.read(file));
        Files.writeString(file, "short");
        check("a damaged code is replaced", PairingCode.read(file).length() == 32);
        System.out.println("BridgeServerTest: all checks passed");
    }

    private static String ok(BridgeServer s, String path) throws Exception {
        HttpResponse<String> r = get(s, path);
        same(path, 200, r.statusCode());
        return r.body();
    }

    private static void status(int wanted, BridgeServer s, String path) throws Exception {
        HttpResponse<String> r = get(s, path);
        same(path, wanted, r.statusCode());
        check(path + " says why", r.body().contains("\"message\":\""));
    }

    private static HttpResponse<String> get(BridgeServer s, String path) throws Exception {
        return send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + s.port() + path)).header("Authorization", "Bearer " + CODE));
    }

    private static HttpResponse<String> send(HttpRequest.Builder b) throws Exception { return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString()); }

    private static String raw(int port, String request) throws IOException {
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
            return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static void same(String what, Object wanted, Object got) { check(what + ": expected " + wanted + " but got " + got, wanted.equals(got)); }

    private static void check(String what, boolean good) { if (!good) throw new AssertionError(what); }
}
