// Package adapter implements FOT's bounded Bitfinex PUBLIC market-data adapter.
//
// Security boundary: public market data only. No API key, no account, no private endpoints, no
// order or trading functions exist in this package. Exchange trades, order-book levels, candle
// volume, best bid/ask and derived spread are kept as distinct typed values and never fabricated.
package adapter

import (
	"fmt"
	"math"
	"strings"
)

// QualityFlag matches the canonical FOT P2.3 data quality vocabulary.
type QualityFlag string

const (
	QualityValid         QualityFlag = "VALID"
	QualityStale         QualityFlag = "STALE"
	QualityDelayed       QualityFlag = "DELAYED"
	QualityDisconnected  QualityFlag = "DISCONNECTED"
	QualityGapDetected   QualityFlag = "GAP_DETECTED"
	QualityDuplicate     QualityFlag = "DUPLICATE"
	QualityClockSkew     QualityFlag = "CLOCK_SKEW"
	QualityInvalid       QualityFlag = "INVALID"
	QualitySynthetic     QualityFlag = "SYNTHETIC"
	QualityNotConfigured QualityFlag = "NOT_CONFIGURED"
)

const (
	ProviderID            = "bitfinex"
	ProviderName          = "Bitfinex public market data"
	DefaultPublicRESTBase = "https://api-pub.bitfinex.com/v2/"
	DefaultPublicWSURL    = "wss://api-pub.bitfinex.com/ws/2"
	MaxChannels           = 25
	MaxBookLevels         = 100
	MaxCandleLimit        = 5000
	MaxTradeLimit         = 5000
	FundingPrefix         = "f"
	TradingPrefix         = "t"
)

type InstrumentMapping struct {
	CanonicalSymbol string
	ProviderSymbol  string
	AssetClass      string
	TickSize        float64
	SessionProfile  string
}

// InstrumentMappings is explicit. Unknown symbols are rejected, never guessed.
var InstrumentMappings = []InstrumentMapping{
	{CanonicalSymbol: "BTCUSD", ProviderSymbol: "tBTCUSD", AssetClass: "CRYPTO", TickSize: 0.5, SessionProfile: "24x7"},
	{CanonicalSymbol: "ETHUSD", ProviderSymbol: "tETHUSD", AssetClass: "CRYPTO", TickSize: 0.01, SessionProfile: "24x7"},
	{CanonicalSymbol: "ETHBTC", ProviderSymbol: "tETHBTC", AssetClass: "CRYPTO", TickSize: 0.00001, SessionProfile: "24x7"},
}

// MapSymbol maps a canonical FOT symbol to the documented Bitfinex public trading symbol.
func MapSymbol(canonical string) (InstrumentMapping, error) {
	c := strings.ToUpper(strings.TrimSpace(canonical))
	for _, m := range InstrumentMappings {
		if m.CanonicalSymbol == c {
			return m, nil
		}
	}
	return InstrumentMapping{}, fmt.Errorf("unsupported Bitfinex symbol %q (mapped symbols: BTCUSD, ETHUSD, ETHBTC)", canonical)
}

// CanonicalSymbol maps a provider symbol back to the canonical FOT symbol.
func CanonicalSymbol(provider string) (string, error) {
	p := strings.TrimSpace(provider)
	for _, m := range InstrumentMappings {
		if m.ProviderSymbol == p {
			return m.CanonicalSymbol, nil
		}
	}
	return "", fmt.Errorf("unmapped Bitfinex provider symbol %q", provider)
}

// Candle is a normalized exchange candle. VolumeKind marks candle volume as exchange candle
// volume, distinct from individual exchange trades or order-book size.
type Candle struct {
	CanonicalSymbol string      `json:"canonicalSymbol"`
	ProviderSymbol  string      `json:"providerSymbol"`
	Resolution      string      `json:"resolution"`
	OpenTimeMs      int64       `json:"openTimeMs"`
	CloseTimeMs     int64       `json:"closeTimeMs,omitempty"`
	Open            float64     `json:"open"`
	High            float64     `json:"high"`
	Low             float64     `json:"low"`
	Close           float64     `json:"close"`
	Volume          float64     `json:"volume"`
	Provider        string      `json:"provider"`
	VolumeKind      string      `json:"volumeKind"`
	IsSynthetic     bool        `json:"isSynthetic"`
	Historical      bool        `json:"historical"`
	ReceivedAtMs    int64       `json:"receivedAtMs"`
	Quality         QualityFlag `json:"quality"`
	Issues          []string    `json:"issues,omitempty"`
}

// TickerQuote is a best bid/ask snapshot. Spread is a derived metric (Ask - Bid) and is never
// presented as an exchange-provided value.
type TickerQuote struct {
	CanonicalSymbol    string      `json:"canonicalSymbol"`
	ProviderSymbol     string      `json:"providerSymbol"`
	Bid                float64     `json:"bid"`
	Ask                float64     `json:"ask"`
	BidSize            float64     `json:"bidSize"`
	AskSize            float64     `json:"askSize"`
	Spread             float64     `json:"spread"`
	SpreadDerived      bool        `json:"spreadDerived"`
	TimestampMs        int64       `json:"timestampMs"`
	ReceiveTimestampMs int64       `json:"receiveTimestampMs"`
	TimestampSource    string      `json:"timestampSource"`
	Provider           string      `json:"provider"`
	Historical         bool        `json:"historical"`
	Quality            QualityFlag `json:"quality"`
	Issues             []string    `json:"issues,omitempty"`
}

// Trade is an exchange trade (public tape). Amount sign follows Bitfinex convention: positive
// means buy-side aggressor, negative means sell-side aggressor.
type Trade struct {
	ID              int64       `json:"id"`
	CanonicalSymbol string      `json:"canonicalSymbol"`
	ProviderSymbol  string      `json:"providerSymbol"`
	TimestampMs     int64       `json:"timestampMs"`
	Price           float64     `json:"price"`
	Amount          float64     `json:"amount"`
	Side            string      `json:"side"`
	Provider        string      `json:"provider"`
	Historical      bool        `json:"historical"`
	ReceivedAtMs    int64       `json:"receivedAtMs"`
	Quality         QualityFlag `json:"quality"`
	Issues          []string    `json:"issues,omitempty"`
}

// BookSyncState is the explicit synchronization lifecycle for a public order book.
type BookSyncState string

const (
	BookSyncInitializing   BookSyncState = "INITIALIZING"
	BookSyncSynchronized   BookSyncState = "SYNCHRONIZED"
	BookSyncStale          BookSyncState = "STALE"
	BookSyncDesynchronized BookSyncState = "DESYNCHRONIZED"
	BookSyncReconnecting   BookSyncState = "RECONNECTING"
	BookSyncError          BookSyncState = "ERROR"
)

// BookLevel is an order-book price level from the exchange (aggregated by requested precision).
type BookLevel struct {
	Price  float64 `json:"price"`
	Count  int64   `json:"count"`
	Amount float64 `json:"amount"`
}

// OrderBookSnapshot is derived from exchange order-book levels only. IsComplete is true only
// when a full requested snapshot has been received and no consistency violation occurred.
type OrderBookSnapshot struct {
	CanonicalSymbol   string        `json:"canonicalSymbol"`
	ProviderSymbol    string        `json:"providerSymbol"`
	Precision         string        `json:"precision"`
	Bids              []BookLevel   `json:"bids"`
	Asks              []BookLevel   `json:"asks"`
	IsComplete        bool          `json:"isComplete"`
	TimestampMs       int64         `json:"timestampMs"`
	ReceiveAtMs       int64         `json:"receiveAtMs"`
	Provider          string        `json:"provider"`
	Historical        bool          `json:"historical"`
	Quality           QualityFlag   `json:"quality"`
	SyncState         BookSyncState `json:"syncState"`
	SequenceSupported bool          `json:"sequenceSupported"`
	ResyncCount       int           `json:"resyncCount"`
	Issues            []string      `json:"issues,omitempty"`
	Note              string        `json:"note"`
}

type HistoricalRequest struct {
	CanonicalSymbol string
	Resolution      string
	StartMs         int64
	EndMs           int64
	Limit           int
}

type TradeHistoryRequest struct {
	CanonicalSymbol string
	StartMs         int64
	EndMs           int64
	Limit           int
}

// ResolutionMs returns the duration of a supported Bitfinex candle resolution. Only documented
// resolutions are accepted; e.g. 4h is rejected because Bitfinex does not document it.
func ResolutionMs(resolution string) (int64, error) {
	switch resolution {
	case "1m":
		return 60_000, nil
	case "5m":
		return 5 * 60_000, nil
	case "15m":
		return 15 * 60_000, nil
	case "30m":
		return 30 * 60_000, nil
	case "1h":
		return 60 * 60_000, nil
	case "3h":
		return 3 * 60 * 60_000, nil
	case "6h":
		return 6 * 60 * 60_000, nil
	case "12h":
		return 12 * 60 * 60_000, nil
	case "1D":
		return 24 * 60 * 60_000, nil
	case "7D":
		return 7 * 24 * 60 * 60_000, nil
	case "14D":
		return 14 * 24 * 60 * 60_000, nil
	case "1M":
		return 30 * 24 * 60 * 60_000, nil
	default:
		return 0, fmt.Errorf("unsupported Bitfinex candle resolution %q", resolution)
	}
}

func finitePositive(v float64) bool { return !math.IsNaN(v) && !math.IsInf(v, 0) && v > 0 }

func finiteNonNegative(v float64) bool { return !math.IsNaN(v) && !math.IsInf(v, 0) && v >= 0 }

func validOHLC(o, h, l, c, v float64) bool {
	if !finitePositive(o) || !finitePositive(h) || !finitePositive(l) || !finitePositive(c) || !finiteNonNegative(v) {
		return false
	}
	return h >= o && h >= c && h >= l && l <= o && l <= c
}

func tradeSide(amount float64) string {
	if amount > 0 {
		return "buy"
	}
	if amount < 0 {
		return "sell"
	}
	return "unknown"
}

func roundTo(v float64, digits int) float64 {
	p := math.Pow10(digits)
	return math.Round(v*p) / p
}
