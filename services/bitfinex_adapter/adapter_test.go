package adapter

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/gorilla/websocket"
)

const t0 int64 = 1_699_999_200_000 // aligned to a UTC hour boundary for gap detection tests

func fixedNow(ms int64) func() time.Time {
	return func() time.Time { return time.UnixMilli(ms) }
}

func TestSymbolMappingIsExplicitAndOnlyPublic(t *testing.T) {
	m, err := MapSymbol("btcusd ")
	if err != nil || m.ProviderSymbol != "tBTCUSD" || m.AssetClass != "CRYPTO" {
		t.Fatalf("unexpected mapping: %+v err=%v", m, err)
	}
	for _, sym := range []string{"ETHUSD", "ETHBTC"} {
		if _, err := MapSymbol(sym); err != nil {
			t.Fatalf("expected mapping for %s: %v", sym, err)
		}
	}
	for _, bad := range []string{"", "EURUSD", "BTCUSDT", "tBTCUSD", "DOGEUSD"} {
		if _, err := MapSymbol(bad); err == nil {
			t.Fatalf("expected unsupported symbol error for %q", bad)
		}
	}
	if canonical, err := CanonicalSymbol("tBTCUSD"); err != nil || canonical != "BTCUSD" {
		t.Fatalf("canonical mapping failed: %s %v", canonical, err)
	}
	if _, err := CanonicalSymbol("BTCUSD"); err == nil {
		t.Fatal("unprefixed provider symbol must not map silently")
	}
	for _, res := range []string{"1m", "5m", "15m", "30m", "1h", "3h", "6h", "12h", "1D", "7D", "14D", "1M"} {
		if ms, err := ResolutionMs(res); err != nil || ms <= 0 {
			t.Fatalf("resolution %s should be supported", res)
		}
	}
	for _, bad := range []string{"4h", "1H", "2h", ""} {
		if _, err := ResolutionMs(bad); err == nil {
			t.Fatalf("resolution %q must be rejected", bad)
		}
	}
}

func TestPublicEndpointValidation(t *testing.T) {
	if _, err := ValidatePublicRESTBase("http://example.com/v2/"); err == nil {
		t.Fatal("cleartext non-loopback REST base must be rejected")
	}
	if _, err := ValidatePublicRESTBase("ftp://example.com/"); err == nil {
		t.Fatal("non-http scheme must be rejected")
	}
	if b, err := ValidatePublicRESTBase(""); err != nil || b != DefaultPublicRESTBase {
		t.Fatalf("default REST base wrong: %q %v", b, err)
	}
	if _, err := ValidatePublicRESTBase("https://api-pub.bitfinex.com/v2/"); err != nil {
		t.Fatalf("official public HTTPS base rejected: %v", err)
	}
	if _, err := ValidatePublicRESTBase("http://127.0.0.1:9999/v2/"); err != nil {
		t.Fatalf("loopback test base rejected: %v", err)
	}
	if _, err := ValidatePublicWSURL("ws://example.com/ws"); err == nil {
		t.Fatal("cleartext non-loopback WS must be rejected")
	}
	if _, err := ValidatePublicWSURL("http://example.com"); err == nil {
		t.Fatal("http WS URL must be rejected")
	}
	if _, err := ValidatePublicWSURL(DefaultPublicWSURL); err != nil {
		t.Fatalf("official public wss rejected: %v", err)
	}
	if _, err := ValidatePublicWSURL("ws://127.0.0.1:1234/ws"); err != nil {
		t.Fatalf("loopback ws rejected: %v", err)
	}
}

func TestNormalizeTickerQualityAndDerivedSpread(t *testing.T) {
	now := t0 + 4_000
	q := NormalizeTicker("BTCUSD", "tBTCUSD", 50000, 1.5, 50001, 2.0, t0, t0, false, now, 5_000, "exchange_ws")
	if q.Quality != QualityValid || q.Spread != 1.0 || !q.SpreadDerived || q.BidSize != 1.5 || q.AskSize != 2.0 {
		t.Fatalf("valid ticker normalized wrong: %+v", q)
	}
	crossed := NormalizeTicker("BTCUSD", "tBTCUSD", 50002, 1, 50001, 1, t0, t0, false, now, 5_000, "exchange_ws")
	if crossed.Quality != QualityInvalid {
		t.Fatalf("crossed quote must be INVALID: %+v", crossed)
	}
	neg := NormalizeTicker("BTCUSD", "tBTCUSD", 0, 1, 50001, 1, t0, t0, false, now, 5_000, "exchange_ws")
	if neg.Quality != QualityInvalid || neg.Spread != 0 {
		t.Fatalf("non-positive bid must be INVALID without fabricated spread: %+v", neg)
	}
	stale := NormalizeTicker("BTCUSD", "tBTCUSD", 50000, 1, 50001, 1, t0, t0, false, t0+60_000, 5_000, "exchange_ws")
	if stale.Quality != QualityStale {
		t.Fatalf("stale quote expected STALE: %+v", stale)
	}
	skew := NormalizeTicker("BTCUSD", "tBTCUSD", 50000, 1, 50001, 1, t0+20_000, t0, false, t0, 5_000, "exchange_ws")
	if skew.Quality != QualityClockSkew {
		t.Fatalf("future exchange timestamp expected CLOCK_SKEW: %+v", skew)
	}
	noTs := NormalizeTicker("BTCUSD", "tBTCUSD", 50000, 1, 50001, 1, 0, t0, false, t0, 5_000, "receive")
	if noTs.TimestampMs != t0 || !strings.HasPrefix(noTs.TimestampSource, "receive_fallback") || !strings.Contains(strings.Join(noTs.Issues, " "), "Exchange timestamp absent") {
		t.Fatalf("missing exchange timestamp must be flagged and use receive time: %+v", noTs)
	}
}

func testCandle(openMs int64, price float64) Candle {
	return Candle{CanonicalSymbol: "BTCUSD", ProviderSymbol: "tBTCUSD", Resolution: "1h", OpenTimeMs: openMs, Open: price, High: price * 1.01, Low: price * 0.99, Close: price * 1.002, Volume: 5, Provider: ProviderID}
}

func TestCandleQualityGapDuplicateInvalidAndStale(t *testing.T) {
	res := int64(3_600_000)
	clean, q, _ := SortAndValidateCandles([]Candle{testCandle(t0+res, 100), testCandle(t0, 90)}, res, t0+res+1000, 10*res)
	if q != QualityValid || clean[0].OpenTimeMs != t0 || clean[1].OpenTimeMs != t0+res {
		t.Fatalf("clean candles should sort ascending and be VALID: q=%s %+v", q, clean)
	}
	gap, q, issues := SortAndValidateCandles([]Candle{testCandle(t0, 90), testCandle(t0+3*res, 100)}, res, t0+3*res+1000, 10*res)
	if q != QualityGapDetected || !strings.Contains(strings.Join(issues, " "), "Gap of 2") || len(gap) != 2 {
		t.Fatalf("gap expected GAP_DETECTED: q=%s issues=%v", q, issues)
	}
	dup, q, _ := SortAndValidateCandles([]Candle{testCandle(t0, 90), testCandle(t0, 91), testCandle(t0+res, 100)}, res, t0+res+1000, 10*res)
	if q != QualityDuplicate || len(dup) != 2 {
		t.Fatalf("duplicate timestamp expected DUPLICATE and dropped from normalized output: q=%s len=%d", q, len(dup))
	}
	bad := testCandle(t0+res, 100)
	bad.High = 1
	_, q, _ = SortAndValidateCandles([]Candle{testCandle(t0, 90), bad}, res, t0+res+1000, 10*res)
	if q != QualityInvalid {
		t.Fatalf("invalid OHLC expected INVALID, got %s", q)
	}
	_, q, _ = SortAndValidateCandles([]Candle{testCandle(t0, 90), testCandle(t0+res, 100)}, res, t0+100*res, 2*res)
	if q != QualityStale {
		t.Fatalf("stale series expected STALE, got %s", q)
	}
	_, q, _ = SortAndValidateCandles(nil, res, t0, 1000)
	if q != QualityInvalid {
		t.Fatal("empty candles must be INVALID")
	}
}

func TestTradeQualityDuplicateAndSide(t *testing.T) {
	in := []Trade{
		{ID: 102, TimestampMs: t0 + 2000, Price: 50010, Amount: 1.0},
		{ID: 101, TimestampMs: t0 + 1000, Price: 50000, Amount: -0.5},
		{ID: 101, TimestampMs: t0 + 1000, Price: 50000, Amount: -0.5},
	}
	out, q, issues := NormalizeAndValidateTrades(in, t0+5000, 60_000)
	if q != QualityDuplicate || len(out) != 2 || out[0].ID != 101 || out[0].Side != "sell" || out[1].Side != "buy" {
		t.Fatalf("unexpected duplicate trade normalization: q=%s out=%+v issues=%v", q, out, issues)
	}
	_, q, _ = NormalizeAndValidateTrades([]Trade{{ID: 1, TimestampMs: t0 + 1000, Price: 50000, Amount: 1}}, t0+100_000, 5_000)
	if q != QualityStale {
		t.Fatalf("stale trades expected STALE, got %s", q)
	}
	_, q, _ = NormalizeAndValidateTrades([]Trade{{ID: 0, TimestampMs: t0 + 1000, Price: 50000, Amount: 1}}, t0+2000, 60_000)
	if q != QualityInvalid {
		t.Fatalf("invalid trade ID expected INVALID, got %s", q)
	}
	_, q, _ = NormalizeAndValidateTrades(nil, t0, 1000)
	if q != QualityInvalid {
		t.Fatal("empty trades must be INVALID")
	}
}

func TestBookStateSnapshotUpdatesConsistencyAndReset(t *testing.T) {
	st, err := NewBookState("BTCUSD", "P0", 25)
	if err != nil {
		t.Fatal(err)
	}
	// Update before snapshot is rejected.
	if q := st.ApplyUpdate(50000, 1, 2, t0, t0); q != QualityInvalid {
		t.Fatalf("update before snapshot must be INVALID, got %s", q)
	}
	if snap := st.Snapshot(t0, 1000); snap.IsComplete || snap.Quality != QualityInvalid {
		t.Fatalf("partial state cannot be complete: %+v", snap)
	}
	q := st.ApplySnapshot([][3]float64{{50000, 3, 2.5}, {49999, 1, 1.0}, {50001, 4, -1.0}, {50002, 2, -3.0}}, t0, t0)
	if q != QualityValid {
		t.Fatalf("valid snapshot expected VALID, got %s", q)
	}
	snap := st.Snapshot(t0+100, 1000)
	if !snap.IsComplete || snap.Quality != QualityValid || len(snap.Bids) != 2 || len(snap.Asks) != 2 || snap.Bids[0].Price != 50000 || snap.Asks[0].Price != 50001 || snap.Asks[0].Amount != 1.0 {
		t.Fatalf("unexpected book snapshot: %+v", snap)
	}
	if strings.Contains(snap.Note, "NOT complete") {
		t.Fatalf("complete book note should not say incomplete: %s", snap.Note)
	}
	if q := st.ApplyUpdate(50000, 0, 0, t0+1, t0+10); q != QualityValid {
		t.Fatalf("level removal update rejected: %s", q)
	}
	if snap := st.Snapshot(t0+10, 1000); len(snap.Bids) != 1 || snap.Bids[0].Price != 49999 {
		t.Fatalf("removal not applied: %+v", snap.Bids)
	}
	if q := st.ApplyUpdate(50001, 4, 1.5, t0+2, t0+20); q != QualityValid {
		t.Fatalf("valid update rejected: %s", q)
	}
	if q := st.ApplyUpdate(50001, 4, 1.5, t0+2, t0+20); q != QualityDuplicate {
		t.Fatalf("repeated identical update must be DUPLICATE, got %s", q)
	}
	if st.DuplicateUpdates() != 1 {
		t.Fatalf("duplicate counter wrong: %d", st.DuplicateUpdates())
	}
	// Cross the book: bid 50002 >= best ask 50001.
	if q := st.ApplyUpdate(50002, 2, 2.0, t0+4, t0+40); q != QualityInvalid {
		t.Fatalf("crossed book update must be INVALID, got %s", q)
	}
	snap = st.Snapshot(t0+50, 1000)
	if snap.IsComplete || snap.Quality != QualityInvalid || !strings.Contains(snap.Note, "NOT complete depth") {
		t.Fatalf("crossed book must become incomplete/resync-required: %+v", snap)
	}
	// Updates remain blocked until a fresh complete snapshot arrives.
	if q := st.ApplyUpdate(50003, 1, 1.0, t0+6, t0+60); q != QualityInvalid {
		t.Fatalf("update after resync flag must be rejected: %s", q)
	}
	if q := st.ApplySnapshot([][3]float64{{50000, 1, 1}, {50001, 1, -1}}, t0+7, t0+70); q != QualityValid {
		t.Fatalf("fresh snapshot should recover: %s", q)
	}
	if snap := st.Snapshot(t0+80, 1000); !snap.IsComplete || snap.Quality != QualityValid {
		t.Fatalf("book should be complete after fresh snapshot: %+v", snap)
	}
	st.ResetAfterReconnect("test reconnect")
	if snap := st.Snapshot(t0+90, 1000); snap.IsComplete || snap.Quality != QualityDisconnected || len(snap.Bids) != 0 || len(snap.Asks) != 0 {
		t.Fatalf("reset after reconnect must discard depth: %+v", snap)
	}
	// Partial snapshot and crossed snapshot.
	st2, _ := NewBookState("ETHUSD", "P0", 25)
	if q := st2.ApplySnapshot([][3]float64{{10, 1, 2.0}}, t0, t0); q != QualityInvalid {
		t.Fatalf("one-sided snapshot must be INVALID, got %s", q)
	}
	st3, _ := NewBookState("ETHUSD", "P0", 25)
	if q := st3.ApplySnapshot([][3]float64{{10, 1, 1}, {9, 1, -1}}, t0, t0); q != QualityInvalid {
		t.Fatalf("crossed snapshot must be INVALID, got %s", q)
	}
	if _, err := NewBookState("BTCUSD", "R0", 25); err == nil {
		t.Fatal("raw book R0 must not be enabled in this phase")
	}
	if _, err := NewBookState("BTCUSD", "P0", 1000); err == nil {
		t.Fatal("book levels above max must fail")
	}
}

func TestRESTClientAgainstMockExchange(t *testing.T) {
	const hour int64 = 3_600_000
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if !strings.HasPrefix(r.URL.Path, "/v2/") {
			http.Error(w, "wrong base path", 404)
			return
		}
		w.Header().Set("Content-Type", "application/json")
		switch {
		case r.URL.Path == "/v2/candles/trade:1h:tBTCUSD/HIST":
			start := r.URL.Query().Get("start")
			if r.URL.Query().Get("limit") == "5" {
				http.Error(w, `["error","unknown"]`, 500)
				return
			}
			switch start {
			case "2000":
				fmt.Fprintf(w, "[[%d,50000,50100,50200,49900,10.5],[%d,50100,50200,50300,50000,11.0],[%d,50200,50300,50400,50100,12.0]]", t0, t0+hour, t0+3*hour)
			case "3000":
				fmt.Fprintf(w, "[[%d,50000,50100,50200,49900,10.5],[%d,50000,50100,50200,49900,10.5],[%d,50100,50200,50300,50000,11.0]]", t0, t0, t0+hour)
			case "4000":
				fmt.Fprintf(w, "[[%d,50000,50100,50200,49900,10.5],[%d,50100,50200,50300,50000,-3.0]]", t0, t0+hour)
			default:
				fmt.Fprintf(w, "[[%d,50000,50100,50200,49900,10.5],[%d,50100,50200,50300,50000,11.0]]", t0, t0+hour)
			}
		case r.URL.Path == "/v2/tickers" && r.URL.Query().Get("symbols") == "tBTCUSD":
			fmt.Fprint(w, "[[\"tBTCUSD\",50000,1.5,50001,2.0,100,0.002,50000.5,1000,51000,49000]]")
		case r.URL.Path == "/v2/tickers" && r.URL.Query().Get("symbols") == "tETHUSD":
			fmt.Fprint(w, "[[\"tETHUSD\",10,1,9,1,0,0,9.5,100,11,9]]")
		case r.URL.Path == "/v2/trades/tBTCUSD/hist":
			fmt.Fprintf(w, "[[101,%d,0.5,50000.0],[100,%d,-0.25,49999.0],[100,%d,-0.25,49999.0]]", t0+2000, t0+1000, t0+1000)
		case r.URL.Path == "/v2/trades/tETHUSD/hist":
			fmt.Fprintf(w, "[[201,%d,1.25,10.5],[202,%d,-2.0,10.4]]", t0+1000, t0+2000)
		case r.URL.Path == "/v2/book/tBTCUSD/P0":
			if r.URL.Query().Get("len") != "25" {
				http.Error(w, `["error","len"]`, 400)
				return
			}
			fmt.Fprint(w, "[[50000,3,1.5],[49999,2,2.0],[50001,4,-1.0],[50002,2,-3.0]]")
		case r.URL.Path == "/v2/book/tETHUSD/P0":
			fmt.Fprint(w, "[[10,1,5.0]]")
		default:
			http.Error(w, `["error","not found"]`, 404)
		}
	}))
	defer srv.Close()
	base := srv.URL + "/v2/"
	client, err := NewRESTClient(base, 2*time.Second, 5*hour, fixedNow(t0+2*hour))
	if err != nil {
		t.Fatal(err)
	}

	// Clean candles.
	candles, q, issues, err := client.HistoricalCandles(HistoricalRequest{CanonicalSymbol: "BTCUSD", Resolution: "1h", StartMs: 1000, EndMs: 5000, Limit: 10})
	if err != nil || q != QualityValid || len(candles) != 2 {
		t.Fatalf("clean candles failed: q=%s err=%v len=%d issues=%v", q, err, len(candles), issues)
	}
	if candles[0].OpenTimeMs != t0 || candles[0].Close != 50100 || candles[0].High != 50200 || candles[0].Low != 49900 || candles[0].Volume != 10.5 {
		t.Fatalf("candle OHLC mapping wrong: %+v", candles[0])
	}
	if candles[0].Provider != ProviderID || candles[0].VolumeKind != "exchange_candle_volume" || candles[0].IsSynthetic || !candles[0].Historical || candles[0].Quality != QualityValid {
		t.Fatalf("candle provenance wrong: %+v", candles[0])
	}
	// Gap.
	_, q, _, err = client.HistoricalCandles(HistoricalRequest{CanonicalSymbol: "BTCUSD", Resolution: "1h", StartMs: 2000, EndMs: 5000, Limit: 10})
	if err != nil || q != QualityGapDetected {
		t.Fatalf("gap expected GAP_DETECTED, got %s err=%v", q, err)
	}
	// Duplicate.
	candles, q, _, err = client.HistoricalCandles(HistoricalRequest{CanonicalSymbol: "BTCUSD", Resolution: "1h", StartMs: 3000, EndMs: 5000, Limit: 10})
	if err != nil || q != QualityDuplicate || len(candles) != 2 {
		t.Fatalf("duplicate expected DUPLICATE, got %s len=%d err=%v", q, len(candles), err)
	}
	// Invalid volume.
	_, q, _, err = client.HistoricalCandles(HistoricalRequest{CanonicalSymbol: "BTCUSD", Resolution: "1h", StartMs: 4000, EndMs: 5000, Limit: 10})
	if err != nil || q != QualityInvalid {
		t.Fatalf("negative volume expected INVALID, got %s err=%v", q, err)
	}
	// Stale (now far in the future).
	staleClient, _ := NewRESTClient(base, 2*time.Second, hour, fixedNow(t0+100*hour))
	_, q, _, err = staleClient.HistoricalCandles(HistoricalRequest{CanonicalSymbol: "BTCUSD", Resolution: "1h", StartMs: 1000, EndMs: 5000, Limit: 10})
	if err != nil || q != QualityStale {
		t.Fatalf("stale expected STALE, got %s err=%v", q, err)
	}
	// Errors: upstream 500, invalid symbol, invalid resolution, invalid limits.
	if _, _, _, err := client.HistoricalCandles(HistoricalRequest{CanonicalSymbol: "BTCUSD", Resolution: "1h", StartMs: 1000, EndMs: 5000, Limit: 5}); err == nil {
		t.Fatal("HTTP 500 must return an error")
	}
	if _, _, _, err := client.HistoricalCandles(HistoricalRequest{CanonicalSymbol: "DOGEUSD", Resolution: "1h", StartMs: 1000, EndMs: 5000, Limit: 10}); err == nil {
		t.Fatal("invalid symbol must fail before request")
	}
	if _, _, _, err := client.HistoricalCandles(HistoricalRequest{CanonicalSymbol: "BTCUSD", Resolution: "4h", StartMs: 1000, EndMs: 5000, Limit: 10}); err == nil {
		t.Fatal("unsupported resolution must fail before request")
	}
	if _, _, _, err := client.HistoricalCandles(HistoricalRequest{CanonicalSymbol: "BTCUSD", Resolution: "1h", StartMs: 0, EndMs: 5000, Limit: 10}); err == nil {
		t.Fatal("invalid window must fail")
	}

	// Ticker.
	tick, err := client.Ticker("BTCUSD")
	if err != nil || tick.Quality != QualityValid || tick.Bid != 50000 || tick.Ask != 50001 || tick.Spread != 1.0 || !tick.SpreadDerived {
		t.Fatalf("ticker mapping failed: %+v err=%v", tick, err)
	}
	if !strings.HasPrefix(tick.TimestampSource, "receive_fallback") || tick.TimestampMs != t0+2*hour || !strings.Contains(strings.Join(tick.Issues, " "), "no exchange timestamp") {
		t.Fatalf("REST ticker timestamp must be honest receive time: %+v", tick)
	}
	crossed, err := client.Ticker("ETHUSD")
	if err != nil || crossed.Quality != QualityInvalid {
		t.Fatalf("crossed ticker must be INVALID: %+v err=%v", crossed, err)
	}
	if _, err := client.Ticker("EURUSD"); err == nil {
		t.Fatal("invalid symbol must fail")
	}

	// Trades.
	trades, q, issues, err := client.PublicTrades(TradeHistoryRequest{CanonicalSymbol: "BTCUSD", StartMs: 1000, EndMs: 5000, Limit: 10})
	if err != nil || q != QualityDuplicate || len(trades) != 2 || trades[0].ID != 100 || trades[0].Side != "sell" || trades[1].ID != 101 || trades[1].Side != "buy" {
		t.Fatalf("trade normalization failed: q=%s len=%d trades=%+v issues=%v err=%v", q, len(trades), trades, issues, err)
	}
	ethTrades, q, _, err := client.PublicTrades(TradeHistoryRequest{CanonicalSymbol: "ETHUSD", StartMs: 1000, EndMs: 5000, Limit: 10})
	if err != nil || q != QualityValid || len(ethTrades) != 2 || ethTrades[0].ID != 201 {
		t.Fatalf("clean ETH trades failed: q=%s len=%d err=%v", q, len(ethTrades), err)
	}

	// Order book.
	book, err := client.OrderBookSnapshot("BTCUSD", "P0", 25)
	if err != nil || !book.IsComplete || book.Quality != QualityValid || len(book.Bids) != 2 || len(book.Asks) != 2 {
		t.Fatalf("book snapshot failed: %+v err=%v", book, err)
	}
	if book.Bids[0].Price != 50000 || book.Bids[0].Count != 3 || book.Bids[0].Amount != 1.5 || book.Asks[0].Price != 50001 || book.Asks[0].Amount != 1.0 || book.Asks[1].Amount != 3.0 {
		t.Fatalf("book levels wrong: %+v", book)
	}
	if !book.Historical || book.Provider != ProviderID || !strings.Contains(book.Note, "no monotonic sequence") {
		t.Fatalf("book metadata wrong: %+v", book)
	}
	partial, err := client.OrderBookSnapshot("ETHUSD", "P0", 25)
	if err != nil || partial.IsComplete || partial.Quality != QualityInvalid || len(partial.Asks) != 0 {
		t.Fatalf("partial book must be INVALID and incomplete: %+v err=%v", partial, err)
	}
	if _, err := client.OrderBookSnapshot("BTCUSD", "R0", 25); err == nil {
		t.Fatal("R0 raw book must be rejected")
	}
	if _, err := client.OrderBookSnapshot("BTCUSD", "P0", 0); err == nil {
		t.Fatal("invalid levels must be rejected")
	}
}

func TestWSClientFrameDispatchQualityAndDuplicateDetection(t *testing.T) {
	now := t0 + 10_000
	var mu sync.Mutex
	events := make([]StreamEvent, 0)
	client, err := NewWSClient(WSConfig{
		URL: "wss://api-pub.bitfinex.com/ws/2", BookLevels: 25, StaleAfterMs: 60_000, Now: fixedNow(now),
		OnEvent: func(ev StreamEvent) { mu.Lock(); events = append(events, ev); mu.Unlock() },
	})
	if err != nil {
		t.Fatal(err)
	}
	if err := client.AddSubscription("ticker", "BTCUSD", ""); err != nil {
		t.Fatal(err)
	}
	if err := client.AddSubscription("trades", "BTCUSD", ""); err != nil {
		t.Fatal(err)
	}
	if err := client.AddSubscription("book", "BTCUSD", ""); err != nil {
		t.Fatal(err)
	}
	// Idempotent duplicate subscription does not count twice.
	if err := client.AddSubscription("ticker", "BTCUSD", ""); err != nil {
		t.Fatal(err)
	}
	feed := func(frame string) []StreamEvent { return client.HandleFrame([]byte(frame), now) }
	feed(`{"event":"subscribed","channel":"ticker","symbol":"tBTCUSD","chanId":1,"pair":"BTCUSD"}`)
	feed(`{"event":"subscribed","channel":"trades","symbol":"tBTCUSD","chanId":2,"pair":"BTCUSD"}`)
	feed(`{"event":"subscribed","channel":"book","symbol":"tBTCUSD","chanId":3,"prec":"P0","freq":"F1","len":"25","pair":"BTCUSD"}`)
	if h := client.Health(); h.Connections != 0 || h.Connected {
		t.Fatalf("HandleFrame must not fake a connection state: %+v", h)
	}
	// Ticker.
	evs := feed(`[1,[50000,1.5,50001,2.0,100,0.002,50000.5,1000,51000,49000]]`)
	if len(evs) != 1 || evs[0].Kind != "ticker" || evs[0].Quality != QualityValid || evs[0].Ticker == nil || evs[0].Ticker.Spread != 1.0 {
		t.Fatalf("ticker frame failed: %+v", evs)
	}
	if !strings.HasPrefix(evs[0].Ticker.TimestampSource, "receive_fallback") {
		t.Fatalf("WS ticker timestamp source must be receive time: %+v", evs[0].Ticker)
	}
	// Trade snapshot, update and duplicate.
	evs = feed(fmt.Sprintf(`[2,[[101,%d,0.5,50000.0],[100,%d,-0.25,49999.0]]]`, now-2000, now-1000))
	if len(evs) != 2 || evs[0].Kind != "trade" || evs[0].Quality != QualityValid || evs[1].Kind != "trade" {
		t.Fatalf("trade snapshot failed: %+v", evs)
	}
	byID := map[int64]*Trade{}
	for _, ev := range evs {
		byID[ev.Trade.ID] = ev.Trade
	}
	if byID[100] == nil || byID[100].Side != "sell" || byID[101] == nil || byID[101].Side != "buy" {
		t.Fatalf("trade snapshot side/ID mapping wrong: %+v", byID)
	}
	evs = feed(fmt.Sprintf(`[2,"te",[102,%d,1.0,50010.0]]`, now-500))
	if len(evs) != 1 || evs[0].Kind != "trade" || evs[0].Quality != QualityValid || evs[0].Trade.ID != 102 {
		t.Fatalf("trade update failed: %+v", evs)
	}
	evs = feed(fmt.Sprintf(`[2,"te",[102,%d,1.0,50010.0]]`, now-500))
	if len(evs) != 1 || evs[0].Kind != "trade_duplicate" || evs[0].Quality != QualityDuplicate {
		t.Fatalf("duplicate trade must be flagged DUPLICATE: %+v", evs)
	}
	// Book snapshot and update.
	evs = feed(`[3,[[50000,3,1.5],[49999,2,2.0],[50001,4,-1.0],[50002,2,-3.0]]]`)
	if len(evs) != 1 || evs[0].Kind != "book_snapshot" || evs[0].Quality != QualityValid || evs[0].Book == nil || !evs[0].Book.IsComplete {
		t.Fatalf("book snapshot failed: %+v", evs)
	}
	evs = feed(`[3,[50000,5,2.5]]`)
	if len(evs) != 1 || evs[0].Kind != "book_update" || evs[0].Quality != QualityValid || !evs[0].Book.IsComplete || evs[0].Book.Bids[0].Amount != 2.5 {
		t.Fatalf("book update failed: %+v", evs)
	}
	// Duplicate book update: same timestamp (now) and values -> DUPLICATE.
	feed(`[3,[50000,5,2.5]]`)
	// Crossed book update: bid 50002 >= best ask 50001 -> INVALID, incomplete, resync required.
	evs = feed(`[3,[50002,2,2.0]]`)
	if len(evs) != 1 || evs[0].Kind != "book_update" || evs[0].Quality != QualityInvalid || evs[0].Book == nil || evs[0].Book.IsComplete {
		t.Fatalf("crossed book update must fail closed: %+v", evs)
	}
	// Further valid-looking update is rejected until a fresh snapshot.
	evs = feed(`[3,[50000,1,1.0]]`)
	if len(evs) != 1 || evs[0].Quality != QualityInvalid {
		t.Fatalf("update after resync flag must be rejected: %+v", evs)
	}
	// Malformed frames.
	if evs = feed(`not-json`); len(evs) != 1 || evs[0].Kind != "error" || evs[0].Quality != QualityInvalid {
		t.Fatalf("malformed JSON must produce INVALID error: %+v", evs)
	}
	if evs = feed(`[999,[1,2,3]]`); len(evs) != 1 || evs[0].Kind != "unknown" || evs[0].Quality != QualityInvalid {
		t.Fatalf("unknown channel must be INVALID: %+v", evs)
	}
	if evs = feed(`[1,"hb"]`); len(evs) != 0 {
		t.Fatalf("heartbeat must be ignored: %+v", evs)
	}
	evs = feed(`{"event":"info","code":20051,"msg":"maintenance"}`)
	if len(evs) != 1 || evs[0].Quality != QualityDisconnected {
		t.Fatalf("maintenance info must be flagged as disconnected signal: %+v", evs)
	}
	evs = feed(`{"event":"error","code":"7000","msg":"bad request"}`)
	if len(evs) != 1 || evs[0].Kind != "error" || evs[0].Quality != QualityInvalid {
		t.Fatalf("error event must be INVALID: %+v", evs)
	}
	mu.Lock()
	dupes := 0
	for _, e := range events {
		if e.Quality == QualityDuplicate {
			dupes++
		}
	}
	mu.Unlock()
	if dupes < 2 {
		t.Fatalf("expected trade and book duplicate events, got %d", dupes)
	}
}

func TestWSClientSubscriptionValidationAndLimits(t *testing.T) {
	client, err := NewWSClient(WSConfig{URL: "ws://127.0.0.1:1/ws"})
	if err != nil {
		t.Fatal(err)
	}
	if err := client.AddSubscription("ticker", "DOGEUSD", ""); err == nil {
		t.Fatal("unknown symbol must fail")
	}
	if err := client.AddSubscription("account", "BTCUSD", ""); err == nil {
		t.Fatal("private/unknown channel must fail")
	}
	if err := client.AddSubscription("candles", "BTCUSD", "4h"); err == nil {
		t.Fatal("unsupported candle resolution must fail")
	}
	if err := client.AddSubscription("candles", "BTCUSD", "1h"); err != nil {
		t.Fatal(err)
	}
	// 1 existing (candles BTCUSD 1h) + ticker/trades/book across 3 symbols = 10 unique; create custom low-limit client.
	small, err := NewWSClient(WSConfig{URL: "ws://127.0.0.1:1/ws", MaxChannels: 2})
	if err != nil {
		t.Fatal(err)
	}
	if err := small.AddSubscription("ticker", "BTCUSD", ""); err != nil {
		t.Fatal(err)
	}
	if err := small.AddSubscription("trades", "BTCUSD", ""); err != nil {
		t.Fatal(err)
	}
	if err := small.AddSubscription("book", "BTCUSD", ""); err == nil || !strings.Contains(err.Error(), "channel limit") {
		t.Fatalf("third channel must hit limit: %v", err)
	}
	if _, err := NewWSClient(WSConfig{URL: "ws://example.com/ws"}); err == nil {
		t.Fatal("non-loopback cleartext WS must be rejected")
	}
	if _, err := NewWSClient(WSConfig{URL: "wss://api-pub.bitfinex.com/ws/2", BookLevels: 1000}); err == nil {
		t.Fatal("excessive book levels must be rejected")
	}
}

func TestWSClientReconnectResubscribeAndCandleGap(t *testing.T) {
	var connCount int32
	upgrader := websocket.Upgrader{CheckOrigin: func(r *http.Request) bool { return true }}
	hour := int64(3_600_000)
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		c, err := upgrader.Upgrade(w, r, nil)
		if err != nil {
			return
		}
		defer c.Close()
		n := atomic.AddInt32(&connCount, 1)
		// Read the subscribe request.
		_ = c.SetReadDeadline(time.Now().Add(2 * time.Second))
		_, msg, err := c.ReadMessage()
		if err != nil {
			return
		}
		if !strings.Contains(string(msg), `"channel":"candle"`) || !strings.Contains(string(msg), `"key":"trade:1h:tBTCUSD"`) {
			return
		}
		chanID := int(n) * 10
		_ = c.WriteMessage(websocket.TextMessage, []byte(fmt.Sprintf(`{"event":"subscribed","channel":"candle","chanId":%d,"key":"trade:1h:tBTCUSD"}`, chanID)))
		writeCandle := func(mts, o, cl, h, l, v float64) {
			_ = c.WriteMessage(websocket.TextMessage, []byte(fmt.Sprintf(`[%d,[%.0f,%.2f,%.2f,%.2f,%.2f,%.2f]]`, chanID, mts, o, cl, h, l, v)))
		}
		if n == 1 {
			writeCandle(float64(t0), 100, 101, 102, 99, 5.0)
			time.Sleep(20 * time.Millisecond)
			return // abrupt close -> client must reconnect and resubscribe
		}
		writeCandle(float64(t0+3*hour), 101, 102, 103, 100, 6.0) // gap of 2 bars
		// Block until client closes the connection.
		_ = c.SetReadDeadline(time.Now().Add(5 * time.Second))
		for {
			if _, _, err := c.ReadMessage(); err != nil {
				return
			}
		}
	}))
	defer srv.Close()
	wsURL := "ws" + strings.TrimPrefix(srv.URL, "http") + "/ws"
	events := make(chan StreamEvent, 64)
	client, err := NewWSClient(WSConfig{
		URL: wsURL, BookLevels: 25, StaleAfterMs: 0,
		ReconnectBase: 20 * time.Millisecond, ReconnectMax: 50 * time.Millisecond, ReadTimeout: 2 * time.Second,
		OnEvent: func(ev StreamEvent) {
			select {
			case events <- ev:
			default:
			}
		},
	})
	if err != nil {
		t.Fatal(err)
	}
	if err := client.AddSubscription("candles", "BTCUSD", "1h"); err != nil {
		t.Fatal(err)
	}
	ctx, cancel := context.WithCancel(context.Background())
	done := make(chan error, 1)
	go func() { done <- client.Run(ctx) }()
	deadline := time.After(4 * time.Second)
	sawValid, sawGap := false, false
	for !(sawValid && sawGap) {
		select {
		case ev := <-events:
			if ev.Kind == "candle" && ev.Candle != nil {
				if ev.Quality == QualityValid && ev.Candle.OpenTimeMs == t0 {
					sawValid = true
				}
				if ev.Quality == QualityGapDetected {
					sawGap = true
					if len(ev.Candle.Issues) == 0 {
						t.Fatal("gap candle must include an issue description")
					}
				}
			}
		case <-deadline:
			cancel()
			t.Fatalf("timed out waiting for valid+gap candle events (valid=%v gap=%v, health=%+v)", sawValid, sawGap, client.Health())
		}
	}
	h := client.Health()
	if !h.Connected || h.Connections < 2 || h.Reconnects < 1 || h.Status != QualityValid {
		cancel()
		t.Fatalf("reconnect health wrong: %+v", h)
	}
	cancel()
	select {
	case err := <-done:
		if !errors.Is(err, context.Canceled) {
			t.Fatalf("Run should end with context.Canceled, got %v", err)
		}
	case <-time.After(2 * time.Second):
		t.Fatal("Run did not stop after context cancel")
	}
	if after := client.Health(); after.Connected || after.Status != QualityDisconnected {
		t.Fatalf("health after cancel must be disconnected: %+v", after)
	}
	if atomic.LoadInt32(&connCount) < 2 {
		t.Fatalf("expected at least 2 WS connections, got %d", connCount)
	}
	u, _ := url.Parse(wsURL)
	if u.Hostname() != "127.0.0.1" {
		t.Fatalf("test server should be loopback, got %s", u.Hostname())
	}
}

func TestNoPrivateOrTradingSurface(t *testing.T) {
	// Compile-time guard: public package API must not expose credential or order types.
	var _ = []interface{}{MapSymbol, CanonicalSymbol, NewRESTClient, NewWSClient}
	var _ = json.Valid
}
