package adapter

import (
	"errors"
	"fmt"
	"math"
	"net/http"
	"net/url"
	"strings"
	"time"

	"github.com/bitfinexcom/bitfinex-api-go/pkg/models/common"
	bitfinexRest "github.com/bitfinexcom/bitfinex-api-go/v2/rest"
)

// ValidatePublicRESTBase allows HTTPS bases and loopback HTTP for local tests only.
func ValidatePublicRESTBase(base string) (string, error) {
	b := strings.TrimSpace(base)
	if b == "" {
		b = DefaultPublicRESTBase
	}
	u, err := url.Parse(b)
	if err != nil || u.Host == "" {
		return "", errors.New("invalid Bitfinex REST base URL")
	}
	if u.Scheme != "https" && u.Scheme != "http" {
		return "", errors.New("Bitfinex REST base URL must be https (or loopback http for tests)")
	}
	if u.Scheme == "http" {
		h := u.Hostname()
		if h != "127.0.0.1" && h != "localhost" && h != "::1" {
			return "", errors.New("cleartext Bitfinex REST base is allowed only for loopback tests")
		}
	}
	if !strings.HasSuffix(b, "/") {
		b += "/"
	}
	return b, nil
}

// ValidatePublicWSURL allows wss URLs and loopback ws for local tests only.
func ValidatePublicWSURL(raw string) (string, error) {
	u, err := url.Parse(strings.TrimSpace(raw))
	if err != nil || u.Host == "" {
		return "", errors.New("invalid Bitfinex WebSocket URL")
	}
	if u.Scheme != "wss" && u.Scheme != "ws" {
		return "", errors.New("Bitfinex WebSocket URL must be wss (or loopback ws for tests)")
	}
	if u.Scheme == "ws" {
		h := u.Hostname()
		if h != "127.0.0.1" && h != "localhost" && h != "::1" {
			return "", errors.New("cleartext Bitfinex WebSocket URL is allowed only for loopback tests")
		}
	}
	return u.String(), nil
}

// RESTClient wraps the official bitfinex-api-go REST client for public market data only.
// No credentials or private endpoints are referenced anywhere in this type.
type RESTClient struct {
	rest         *bitfinexRest.Client
	httpClient   *http.Client
	base         string
	now          func() time.Time
	staleAfterMs int64
}

func NewRESTClient(baseURL string, timeout time.Duration, staleAfterMs int64, now func() time.Time) (*RESTClient, error) {
	base, err := ValidatePublicRESTBase(baseURL)
	if err != nil {
		return nil, err
	}
	if timeout <= 0 || timeout > 60*time.Second {
		timeout = 10 * time.Second
	}
	if now == nil {
		now = time.Now
	}
	hc := &http.Client{Timeout: timeout}
	client := bitfinexRest.NewClientWithURLHttpDo(base, func(c *http.Client, r *http.Request) (*http.Response, error) {
		return c.Do(r)
	})
	return &RESTClient{rest: client, httpClient: hc, base: base, now: now, staleAfterMs: staleAfterMs}, nil
}

func (c *RESTClient) BaseURL() string { return c.base }

// HistoricalCandles fetches public historical candles using the official library, then sorts and
// validates them with FOT canonical quality rules (duplicates/gaps/invalid/stale).
func (c *RESTClient) HistoricalCandles(req HistoricalRequest) ([]Candle, QualityFlag, []string, error) {
	m, err := MapSymbol(req.CanonicalSymbol)
	if err != nil {
		return nil, QualityInvalid, nil, err
	}
	resMs, err := ResolutionMs(req.Resolution)
	if err != nil {
		return nil, QualityInvalid, nil, err
	}
	if req.Limit <= 0 || req.Limit > MaxCandleLimit {
		return nil, QualityInvalid, nil, fmt.Errorf("candle limit must be 1..%d", MaxCandleLimit)
	}
	if req.StartMs <= 0 || req.EndMs <= req.StartMs {
		return nil, QualityInvalid, nil, errors.New("candle window requires 0 < startMs < endMs")
	}
	nowMs := c.now().UnixMilli()
	snap, err := c.rest.Candles.HistoryWithQuery(
		m.ProviderSymbol, common.CandleResolution(req.Resolution),
		common.Mts(req.StartMs), common.Mts(req.EndMs), common.QueryLimit(req.Limit), common.OldestFirst,
	)
	if err != nil {
		return nil, QualityInvalid, nil, fmt.Errorf("Bitfinex public candles request failed: %w", err)
	}
	if snap == nil {
		return nil, QualityInvalid, []string{"Bitfinex returned an empty candle response."}, nil
	}
	out := make([]Candle, 0, len(snap.Snapshot))
	for _, k := range snap.Snapshot {
		if k == nil {
			continue
		}
		out = append(out, Candle{
			CanonicalSymbol: m.CanonicalSymbol, ProviderSymbol: m.ProviderSymbol, Resolution: req.Resolution,
			OpenTimeMs: k.MTS, CloseTimeMs: k.MTS + resMs - 1,
			Open: k.Open, High: k.High, Low: k.Low, Close: k.Close, Volume: k.Volume,
			Provider: ProviderID, VolumeKind: "exchange_candle_volume", IsSynthetic: false, Historical: true, ReceivedAtMs: nowMs,
		})
	}
	sorted, quality, issues := SortAndValidateCandles(out, resMs, nowMs, c.staleAfterMs)
	return sorted, quality, issues, nil
}

// Ticker fetches the best bid/ask. The REST ticker model carries no exchange timestamp, so the
// timestamp is local receive time and clearly marked as such. Spread is derived.
func (c *RESTClient) Ticker(canonical string) (TickerQuote, error) {
	m, err := MapSymbol(canonical)
	if err != nil {
		return TickerQuote{}, err
	}
	t, err := c.rest.Tickers.Get(m.ProviderSymbol)
	if err != nil {
		return TickerQuote{}, fmt.Errorf("Bitfinex public ticker request failed: %w", err)
	}
	if t == nil {
		return TickerQuote{}, errors.New("Bitfinex returned an empty ticker response")
	}
	nowMs := c.now().UnixMilli()
	q := NormalizeTicker(m.CanonicalSymbol, m.ProviderSymbol, t.Bid, t.BidSize, t.Ask, t.AskSize, 0, nowMs, false, nowMs, c.staleAfterMs, "receive_rest_ticker")
	q.Issues = append(q.Issues, "Bitfinex public REST ticker exposes no exchange timestamp; TimestampMs is local receive time.")
	return q, nil
}

// PublicTrades fetches recent public trades. Trades are exchange tape entries, kept separate
// from order-book levels and candle volume.
func (c *RESTClient) PublicTrades(req TradeHistoryRequest) ([]Trade, QualityFlag, []string, error) {
	m, err := MapSymbol(req.CanonicalSymbol)
	if err != nil {
		return nil, QualityInvalid, nil, err
	}
	if req.Limit <= 0 || req.Limit > MaxTradeLimit {
		return nil, QualityInvalid, nil, fmt.Errorf("trade limit must be 1..%d", MaxTradeLimit)
	}
	if req.StartMs <= 0 || req.EndMs <= req.StartMs {
		return nil, QualityInvalid, nil, errors.New("trade window requires 0 < startMs < endMs")
	}
	nowMs := c.now().UnixMilli()
	snap, err := c.rest.Trades.PublicHistoryWithQuery(
		m.ProviderSymbol, common.Mts(req.StartMs), common.Mts(req.EndMs), common.QueryLimit(req.Limit), common.OldestFirst,
	)
	if err != nil {
		return nil, QualityInvalid, nil, fmt.Errorf("Bitfinex public trades request failed: %w", err)
	}
	if snap == nil {
		return nil, QualityInvalid, []string{"Bitfinex returned an empty trades response."}, nil
	}
	in := make([]Trade, 0, len(snap.Snapshot))
	for _, t := range snap.Snapshot {
		in = append(in, Trade{
			ID: t.ID, CanonicalSymbol: m.CanonicalSymbol, ProviderSymbol: m.ProviderSymbol,
			TimestampMs: t.MTS, Price: t.Price, Amount: t.Amount,
			Provider: ProviderID, Historical: true, ReceivedAtMs: nowMs,
		})
	}
	normalized, quality, issues := NormalizeAndValidateTrades(in, nowMs, c.staleAfterMs)
	return normalized, quality, issues, nil
}

// OrderBookSnapshot fetches a public aggregated order book (precision P0..P3) with bounded
// levels. A partial snapshot (missing side / invalid entries) is marked incomplete, never complete depth.
func (c *RESTClient) OrderBookSnapshot(canonical, precision string, levels int) (OrderBookSnapshot, error) {
	m, err := MapSymbol(canonical)
	if err != nil {
		return OrderBookSnapshot{}, err
	}
	state, err := NewBookState(m.CanonicalSymbol, precision, levels)
	if err != nil {
		return OrderBookSnapshot{}, err
	}
	snap, err := c.rest.Book.All(m.ProviderSymbol, common.BookPrecision(precision), levels)
	if err != nil {
		return OrderBookSnapshot{}, fmt.Errorf("Bitfinex public order book request failed: %w", err)
	}
	nowMs := c.now().UnixMilli()
	entries := make([][3]float64, 0)
	if snap != nil {
		for _, lvl := range snap.Snapshot {
			if lvl == nil {
				continue
			}
			amt := math.Abs(lvl.Amount)
			if lvl.Side == common.Ask {
				amt = -amt
			}
			// count==0 or zero amount means the level is absent in the snapshot.
			if lvl.Count == 0 && lvl.Amount == 0 {
				continue
			}
			entries = append(entries, [3]float64{lvl.Price, float64(lvl.Count), amt})
		}
	}
	if len(entries) == 0 {
		// Never fabricate depth; return explicit incomplete INVALID snapshot.
		state.ApplySnapshot(nil, nowMs, nowMs)
		out := state.Snapshot(nowMs, c.staleAfterMs)
		out.Historical = true
		out.Issues = append(out.Issues, "Bitfinex returned no public order-book levels.")
		return out, nil
	}
	state.ApplySnapshot(entries, nowMs, nowMs)
	out := state.Snapshot(nowMs, c.staleAfterMs)
	out.Historical = true
	out.Note += " REST snapshot: TimestampMs is local receive time because the public book payload has no exchange timestamp."
	return out, nil
}
