package com.fot.bridge;

import com.dukascopy.api.Filter;
import com.dukascopy.api.IAccount;
import com.dukascopy.api.IBar;
import com.dukascopy.api.IContext;
import com.dukascopy.api.IHistory;
import com.dukascopy.api.IMessage;
import com.dukascopy.api.IStrategy;
import com.dukascopy.api.ITick;
import com.dukascopy.api.Instrument;
import com.dukascopy.api.OfferSide;
import com.dukascopy.api.Period;
import com.dukascopy.api.system.ClientFactory;
import com.dukascopy.api.system.IClient;
import com.dukascopy.api.system.ISystemListener;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Prices from Dukascopy through the official JForex SDK and the login of the owner. The SDK gives its data to a
 * "strategy" that runs inside the client. The one here places no orders: the order interface is never asked for.
 */
public final class JForexMarket implements Market {
    private static final String ADDRESS = "https://platform.dukascopy.com/%s/jforex.jnlp";
    private static final int MAX_INSTRUMENTS = 20;
    private static final long ANSWER_SECONDS = 40;
    private static final Map<Integer, Period> PERIODS = Map.of(1, Period.ONE_MIN, 5, Period.FIVE_MINS, 15, Period.FIFTEEN_MINS,
        30, Period.THIRTY_MINS, 60, Period.ONE_HOUR, 240, Period.FOUR_HOURS, 1_440, Period.DAILY);

    private final IClient client;
    private final boolean demo;
    private final String jnlp;
    private final Map<Instrument, Quote> quotes = new ConcurrentHashMap<>();
    private final Set<Instrument> followed = new LinkedHashSet<>();
    private volatile IContext context;
    private volatile boolean connected;
    private volatile boolean loggedIn;
    private volatile boolean closing;
    private String user;
    private String password;
    private Thread recovery;

    public JForexMarket(boolean demo) throws ReflectiveOperationException {
        this.demo = demo;
        this.jnlp = String.format(ADDRESS, demo ? "demo" : "live");
        client = ClientFactory.getDefaultInstance();
        client.setSystemListener(new ISystemListener() {
            @Override public void onStart(long id) {}
            @Override public void onStop(long id) { context = null; }
            @Override public void onConnect() { connected = true; System.out.println("Connected to Dukascopy (" + (demo ? "demo" : "live") + ")."); }
            @Override public void onDisconnect() {
                connected = false;
                if (!closing && loggedIn) { System.out.println("The connection to Dukascopy was lost."); recover(); }
            }
        });
    }

    /** The picture for the PIN of a live account. */
    public BufferedImage pinPicture() throws Exception { return client.getCaptchaImage(jnlp); }

    /** Logs in and waits until prices can be read. [pin] is null when the account asks for none. */
    public void login(String user, String password, String pin) throws Exception {
        this.user = user;
        this.password = password;
        if (pin == null) client.connect(jnlp, user, password); else client.connect(jnlp, user, password, pin);
        // The login server has answered. The prices come from another server, and on a phone that connection can take long.
        System.out.println("The login was accepted. Connecting to the price server. This can take up to 2 minutes.");
        if (!waitFor(() -> client.isConnected(), 120)) throw new TimeoutException("The price server of Dukascopy (port 10443) did not answer within 2 minutes. Try another network, for example Wi-Fi instead of mobile data.");
        connected = true;
        openContext();
        loggedIn = true;
    }

    private void openContext() throws Exception {
        if (context != null) return;
        client.startStrategy(new Reader());
        if (!waitFor(() -> context != null, 30)) throw new TimeoutException("The price reader did not start.");
        Set<Instrument> again;
        synchronized (followed) { again = Set.copyOf(followed); }
        if (!again.isEmpty()) ask(() -> { context.setSubscribedInstruments(again, false); return null; });
    }

    private synchronized void recover() {
        if (recovery != null && recovery.isAlive()) return;
        recovery = new Thread(this::reconnect, "fot-bridge-reconnect");
        recovery.setDaemon(true);
        recovery.start();
    }

    /** First the light way, which keeps the session. A new login needs a new PIN on a live account, so only the owner can do that. */
    private void reconnect() {
        long pause = 3;
        for (int turn = 1; !closing; turn++) {
            try {
                TimeUnit.SECONDS.sleep(pause);
                if (!client.isConnected()) {
                    if (turn <= 5 && client.isReconnectAllowed() || !demo) client.reconnect();
                    else client.connect(jnlp, user, password);
                }
                if (waitFor(client::isConnected, 20)) { connected = true; openContext(); return; }
            } catch (InterruptedException e) {
                return;
            } catch (Exception e) {
                System.out.println("Connecting again failed: " + e.getClass().getSimpleName());
            }
            if (!demo && turn == 5) System.out.println("If this goes on, stop the bridge and log in again with a new PIN.");
            pause = Math.min(pause * 2, 60);
        }
    }

    public void close() {
        closing = true;
        client.disconnect();
    }

    @Override public State state() {
        if (connected && context != null) return State.CONNECTED;
        return loggedIn && !closing ? State.CONNECTING : State.DISCONNECTED;
    }

    @Override public boolean demo() { return demo; }

    @Override public long serverTime() {
        IContext c = context;
        return c == null ? System.currentTimeMillis() : c.getTime();
    }

    @Override public Listing find(String symbol) throws Refused {
        if (state() != State.CONNECTED) throw Refused.offline();
        Instrument i = instrument(symbol);
        return new Listing(symbol, i.getName(), i.getType().name(), i.getPrimaryJFCurrency().getCurrencyCode(), i.getSecondaryJFCurrency().getCurrencyCode(), i.getTickScale());
    }

    @Override public List<Listing> all() throws Refused {
        if (state() != State.CONNECTED) throw Refused.offline();
        List<Listing> out = new ArrayList<>();
        for (Instrument i : client.getAvailableInstruments()) {
            out.add(new Listing(i.toString().replace("/", ""), i.getName(), i.getType().name(), i.getPrimaryJFCurrency().getCurrencyCode(), i.getSecondaryJFCurrency().getCurrencyCode(), i.getTickScale()));
        }
        out.sort(java.util.Comparator.comparing(Listing::symbol));
        return out;
    }

    /** Symbols have no slash here: EURUSD, XAUUSD, USATECH.IDXUSD. */
    private Instrument instrument(String symbol) throws Refused {
        for (Instrument i : client.getAvailableInstruments()) if (i.toString().replace("/", "").equals(symbol)) return i;
        throw Refused.unknown(symbol);
    }

    @Override public Bars bars(String symbol, int minutes, int limit, Long since, Long until) throws Refused {
        if (state() != State.CONNECTED) throw Refused.offline();
        Instrument i = instrument(symbol);
        Period period = PERIODS.get(minutes);
        follow(i);
        return ask(() -> read(i, period, limit, since, until));
    }

    /**
     * Prices arrive only for instruments that were asked for. The set is kept in the order of the last question, so when
     * it is full the market that was asked for longest ago is let go. FOT asks again for every market it shows.
     */
    private void follow(Instrument i) throws Refused {
        Set<Instrument> next;
        synchronized (followed) {
            if (followed.remove(i)) { followed.add(i); return; }
            List<Instrument> kept = new ArrayList<>(followed);
            next = new LinkedHashSet<>(kept.subList(Math.max(0, kept.size() - (MAX_INSTRUMENTS - 1)), kept.size()));
            next.add(i);
        }
        ask(() -> { context.setSubscribedInstruments(new HashSet<>(next), false); return null; });
        synchronized (followed) { followed.clear(); followed.addAll(next); }
    }

    private Bars read(Instrument i, Period period, int limit, Long since, Long until) throws Exception {
        IHistory history = context.getHistory();
        long now = context.getTime();
        long step = period.getInterval();
        long running = history.getBarStart(period, now);
        long newest = running - step;
        if (until != null) newest = Math.min(newest, history.getBarStart(period, until + 1) - step);
        List<Bar> closed = new ArrayList<>();
        if (since == null) {
            for (IBar b : history.getBars(i, period, OfferSide.BID, Filter.WEEKENDS, limit, newest, 0)) closed.add(bar(b));
        } else {
            long from = history.getBarStart(period, since);
            if (from < since) from += step;
            // The filter leaves out the flat bars of a closed market, so one stretch can hold fewer bars than it is long.
            while (closed.size() < limit && from <= newest) {
                long to = Math.min(newest, from + (limit - 1L) * step);
                for (IBar b : history.getBars(i, period, OfferSide.BID, Filter.WEEKENDS, from, to)) if (closed.size() < limit) closed.add(bar(b));
                from = to + step;
            }
            if (closed.size() == limit && closed.get(limit - 1).time() < newest) return new Bars(closed, null, null, now);
        }
        IBar open = until == null ? history.getBar(i, period, OfferSide.BID, 0) : null;
        Quote quote = quotes.get(i);
        if (quote == null) {
            ITick last = history.getLastTick(i);
            if (last != null) quote = new Quote(last.getBid(), last.getAsk(), last.getTime());
        }
        return new Bars(closed, open == null || open.getTime() != running ? null : bar(open), until == null ? quote : null, now);
    }

    private static Bar bar(IBar b) { return new Bar(b.getTime(), b.getOpen(), b.getHigh(), b.getLow(), b.getClose(), b.getVolume()); }

    /** The SDK allows its data only on the thread of the reader. */
    private <T> T ask(Callable<T> question) throws Refused {
        IContext c = context;
        if (c == null) throw Refused.offline();
        Future<T> answer = c.executeTask(question);
        try {
            return answer.get(ANSWER_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            answer.cancel(true);
            throw new Refused(503, "SLOW_ANSWER", "Dukascopy is still loading these bars. The next request asks again.");
        } catch (ExecutionException e) {
            throw new Refused(503, "NO_ANSWER", "Dukascopy did not give these bars: " + e.getCause().getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw Refused.offline();
        }
    }

    private static boolean waitFor(java.util.function.BooleanSupplier done, int seconds) throws InterruptedException {
        for (int i = 0; i < seconds * 5; i++) {
            if (done.getAsBoolean()) return true;
            TimeUnit.MILLISECONDS.sleep(200);
        }
        return done.getAsBoolean();
    }

    private final class Reader implements IStrategy {
        @Override public void onStart(IContext c) { context = c; }
        @Override public void onTick(Instrument i, ITick t) { quotes.put(i, new Quote(t.getBid(), t.getAsk(), t.getTime())); }
        @Override public void onBar(Instrument i, Period p, IBar ask, IBar bid) {}
        @Override public void onMessage(IMessage m) {}
        @Override public void onAccount(IAccount a) {}
        @Override public void onStop() { context = null; }
    }
}
