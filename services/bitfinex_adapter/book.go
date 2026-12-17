package adapter

import (
	"fmt"
	"math"
	"sort"
	"sync"
)

// BookState maintains a public order-book snapshot and incremental updates with consistency
// checks. Partial snapshots are flagged incomplete and never presented as complete depth.
// Bitfinex public P0/P1/P2/P3 book updates do not expose a monotonic sequence number, so gap
// detection relies on snapshot presence, crossed-book checks, malformed updates and reconnect
// resynchronization. This limitation is explicit and no sequence number is fabricated.
type BookState struct {
	mu             sync.Mutex
	canonical      string
	provider       string
	precision      string
	maxLevels      int
	bids           map[float64]BookLevel
	asks           map[float64]BookLevel
	complete       bool
	lastTsMs       int64
	lastReceiveMs  int64
	lastUpdateKey  string
	duplicates     int
	invalidUpdates int
	crossedEvents  int
	resyncRequired bool
	quality        QualityFlag
	issues         []string
}

func NewBookState(canonical, precision string, maxLevels int) (*BookState, error) {
	m, err := MapSymbol(canonical)
	if err != nil {
		return nil, err
	}
	if maxLevels <= 0 || maxLevels > MaxBookLevels {
		return nil, fmt.Errorf("book levels must be 1..%d", MaxBookLevels)
	}
	switch precision {
	case "P0", "P1", "P2", "P3":
	default:
		return nil, fmt.Errorf("unsupported book precision %q (allowed: P0, P1, P2, P3; raw R0 is not enabled in this phase)", precision)
	}
	return &BookState{
		canonical: m.CanonicalSymbol, provider: m.ProviderSymbol, precision: precision, maxLevels: maxLevels,
		bids: map[float64]BookLevel{}, asks: map[float64]BookLevel{}, quality: QualityNotConfigured,
	}, nil
}

// ResetAfterReconnect discards the book and requires a fresh snapshot. Old depth is never reused
// as if it were current after a connection loss.
func (b *BookState) ResetAfterReconnect(reason string) {
	b.mu.Lock()
	defer b.mu.Unlock()
	b.bids = map[float64]BookLevel{}
	b.asks = map[float64]BookLevel{}
	b.complete = false
	b.lastUpdateKey = ""
	b.resyncRequired = true
	b.quality = QualityDisconnected
	b.issues = append(b.issues, "Reset after reconnect: "+reason)
}

// ApplySnapshot replaces both sides with a full exchange snapshot. Entries are triplets
// [price, count, amount] with positive amount = bid, negative amount = ask. An empty snapshot or
// a snapshot missing one side is incomplete and INVALID, never silently treated as valid depth.
func (b *BookState) ApplySnapshot(entries [][3]float64, tsMs, receiveMs int64) QualityFlag {
	b.mu.Lock()
	defer b.mu.Unlock()
	b.bids = map[float64]BookLevel{}
	b.asks = map[float64]BookLevel{}
	b.issues = make([]string, 0)
	b.invalidUpdates = 0
	b.crossedEvents = 0
	b.lastUpdateKey = ""
	b.lastTsMs = tsMs
	b.lastReceiveMs = receiveMs
	invalid := 0
	for _, e := range entries {
		price, count, amount := e[0], e[1], e[2]
		if !finitePositive(price) || math.IsNaN(count) || math.IsInf(count, 0) || count < 0 || math.IsNaN(amount) || math.IsInf(amount, 0) {
			invalid++
			continue
		}
		if amount == 0 {
			continue
		}
		level := BookLevel{Price: price, Count: int64(count)}
		if amount > 0 {
			level.Amount = amount
			b.bids[price] = level
		} else {
			level.Amount = -amount // magnitude, side is implied by the book side
			b.asks[price] = level
		}
	}
	if invalid > 0 || len(b.bids) == 0 || len(b.asks) == 0 {
		b.complete = false
		b.resyncRequired = true
		b.quality = QualityInvalid
		if invalid > 0 {
			b.issues = append(b.issues, fmt.Sprintf("%d invalid snapshot level(s) ignored.", invalid))
		}
		if len(b.bids) == 0 || len(b.asks) == 0 {
			b.issues = append(b.issues, "Partial/incomplete order-book snapshot (missing bid or ask side); not presented as complete depth.")
		}
		return b.quality
	}
	bestBid := b.bestBidLocked()
	bestAsk := b.bestAskLocked()
	if bestBid >= bestAsk {
		b.complete = false
		b.crossedEvents++
		b.resyncRequired = true
		b.quality = QualityInvalid
		b.issues = append(b.issues, "Crossed book snapshot (best bid >= best ask); resync required.")
		return b.quality
	}
	if len(b.bids)+len(b.asks) > b.maxLevels*2 {
		b.issues = append(b.issues, fmt.Sprintf("Snapshot contains more than %d levels per side; extra levels kept for depth integrity.", b.maxLevels))
	}
	b.complete = true
	b.resyncRequired = false
	b.quality = QualityValid
	return b.quality
}

// ApplyUpdate applies one incremental update [price, count, amount]. count == 0 removes the
// level. Updates before a valid snapshot are rejected (INVALID); repeated identical updates are
// flagged DUPLICATE and ignored; a crossed book flags INVALID and blocks further use until resync.
func (b *BookState) ApplyUpdate(price, count, amount float64, tsMs, receiveMs int64) QualityFlag {
	b.mu.Lock()
	defer b.mu.Unlock()
	if !b.complete || b.resyncRequired {
		b.invalidUpdates++
		b.quality = QualityInvalid
		b.issues = append(b.issues, "Book update rejected: no valid complete snapshot loaded (resync required).")
		return QualityInvalid
	}
	if !finitePositive(price) || math.IsNaN(count) || math.IsInf(count, 0) || count < 0 || math.IsNaN(amount) || math.IsInf(amount, 0) || tsMs <= 0 {
		b.invalidUpdates++
		b.issues = append(b.issues, "Malformed book update rejected.")
		return QualityInvalid
	}
	if tsMs < b.lastTsMs {
		b.issues = append(b.issues, "Out-of-order book update timestamp rejected.")
		return QualityClockSkew
	}
	key := fmt.Sprintf("%.10g|%.10g|%.10g|%d", price, count, amount, tsMs)
	if key == b.lastUpdateKey {
		b.duplicates++
		return QualityDuplicate
	}
	b.lastUpdateKey = key
	b.lastTsMs = tsMs
	b.lastReceiveMs = receiveMs
	if count == 0 || amount == 0 {
		delete(b.bids, price)
		delete(b.asks, price)
	} else if amount > 0 {
		b.bids[price] = BookLevel{Price: price, Count: int64(count), Amount: amount}
		delete(b.asks, price)
	} else {
		b.asks[price] = BookLevel{Price: price, Count: int64(count), Amount: -amount}
		delete(b.bids, price)
	}
	bestBid, bestAsk := b.bestBidLocked(), b.bestAskLocked()
	if bestBid <= 0 || bestAsk <= 0 {
		b.complete = false
		b.resyncRequired = true
		b.crossedEvents++
		b.issues = append(b.issues, "Book lost a side after updates; marked incomplete and resync required.")
		b.quality = QualityInvalid
		return b.quality
	}
	if bestBid >= bestAsk {
		b.complete = false
		b.resyncRequired = true
		b.crossedEvents++
		b.issues = append(b.issues, "Crossed book after incremental update; marked incomplete and resync required.")
		b.quality = QualityInvalid
		return b.quality
	}
	b.quality = QualityValid
	return QualityValid
}

func (b *BookState) bestBidLocked() float64 {
	best := 0.0
	for p := range b.bids {
		if p > best {
			best = p
		}
	}
	return best
}

func (b *BookState) bestAskLocked() float64 {
	best := math.MaxFloat64
	for p := range b.asks {
		if p < best {
			best = p
		}
	}
	if best == math.MaxFloat64 {
		return 0
	}
	return best
}

// Snapshot returns a cloned view. Bid levels are sorted best (highest) first and ask levels best
// (lowest) first. Quality reflects completeness, staleness and book validity.
func (b *BookState) Snapshot(nowMs, staleAfterMs int64) OrderBookSnapshot {
	b.mu.Lock()
	defer b.mu.Unlock()
	bids := make([]BookLevel, 0, len(b.bids))
	for _, l := range b.bids {
		bids = append(bids, l)
	}
	asks := make([]BookLevel, 0, len(b.asks))
	for _, l := range b.asks {
		asks = append(asks, l)
	}
	sort.Slice(bids, func(i, j int) bool { return bids[i].Price > bids[j].Price })
	sort.Slice(asks, func(i, j int) bool { return asks[i].Price < asks[j].Price })
	quality := b.quality
	issues := append([]string(nil), b.issues...)
	complete := b.complete && !b.resyncRequired && len(bids) > 0 && len(asks) > 0
	if !complete && quality == QualityValid {
		quality = QualityInvalid
	}
	if complete && staleAfterMs > 0 && nowMs > 0 && b.lastTsMs > 0 && nowMs-b.lastTsMs > staleAfterMs {
		quality = QualityStale
		issues = append(issues, fmt.Sprintf("Order book is stale by %d ms beyond threshold.", nowMs-b.lastTsMs-staleAfterMs))
	}
	note := "Derived from Bitfinex public order-book levels. Public P0..P3 updates have no monotonic sequence number; no sequence is fabricated."
	if b.duplicates > 0 {
		note += fmt.Sprintf(" Duplicate updates ignored: %d.", b.duplicates)
	}
	if !complete {
		note += " NOT complete depth: partial or resync-required state."
	}
	return OrderBookSnapshot{
		CanonicalSymbol: b.canonical, ProviderSymbol: b.provider, Precision: b.precision,
		Bids: bids, Asks: asks, IsComplete: complete, TimestampMs: b.lastTsMs, ReceiveAtMs: b.lastReceiveMs,
		Provider: ProviderID, Quality: quality, Issues: issues, Note: note,
	}
}

func (b *BookState) DuplicateUpdates() int {
	b.mu.Lock()
	defer b.mu.Unlock()
	return b.duplicates
}

func (b *BookState) InvalidUpdates() int {
	b.mu.Lock()
	defer b.mu.Unlock()
	return b.invalidUpdates
}
