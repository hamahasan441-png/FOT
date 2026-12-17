package adapter

import (
	"fmt"
	"math"
	"sort"
)

// NormalizeTicker validates a best bid/ask pair and derives spread. Unknown/invalid data is
// never treated as valid. TimestampSource records whether the timestamp came from the exchange
// payload or only from local receive time.
func NormalizeTicker(canonical, providerSymbol string, bid, bidSize, ask, askSize float64, exchangeTsMs, receiveMs int64, historical bool, nowMs, staleAfterMs int64, timestampSource string) TickerQuote {
	q := TickerQuote{
		CanonicalSymbol:    canonical,
		ProviderSymbol:     providerSymbol,
		Bid:                bid,
		Ask:                ask,
		BidSize:            bidSize,
		AskSize:            askSize,
		TimestampMs:        exchangeTsMs,
		ReceiveTimestampMs: receiveMs,
		TimestampSource:    timestampSource,
		Provider:           ProviderID,
		Historical:         historical,
		SpreadDerived:      true,
	}
	issues := make([]string, 0, 3)
	if exchangeTsMs <= 0 {
		q.TimestampMs = receiveMs
		q.TimestampSource = "receive_fallback_no_exchange_timestamp"
		issues = append(issues, "Exchange timestamp absent; timestamp is local receive time.")
	}
	if !finitePositive(bid) || !finitePositive(ask) || !finiteNonNegative(bidSize) || !finiteNonNegative(askSize) {
		q.Quality = QualityInvalid
		q.Issues = append(issues, "Bid/ask prices or sizes are invalid.")
		return q
	}
	if ask < bid {
		q.Quality = QualityInvalid
		q.Issues = append(issues, "Crossed quote: ask < bid.")
		return q
	}
	if exchangeTsMs > 0 && receiveMs > 0 && exchangeTsMs > receiveMs+5000 {
		q.Quality = QualityClockSkew
		q.Spread = ask - bid
		q.Issues = append(issues, "Exchange timestamp is ahead of receive time by more than 5 seconds.")
		return q
	}
	q.Spread = ask - bid
	if staleAfterMs > 0 && nowMs > 0 && q.TimestampMs > 0 {
		age := nowMs - q.TimestampMs
		if age > staleAfterMs {
			q.Quality = QualityStale
			q.Issues = append(issues, fmt.Sprintf("Quote is stale by %d ms beyond threshold.", age-staleAfterMs))
		}
	}
	if q.Quality == "" {
		q.Quality = QualityValid
	}
	q.Issues = append(q.Issues, issues...)
	return q
}

// SortAndValidateCandles sorts candles ascending by open time, drops exact duplicate timestamps
// from the returned slice (flagging DUPLICATE) and detects gaps, invalid OHLCV and staleness.
// Priority of aggregate quality: INVALID > GAP_DETECTED > DUPLICATE > STALE > VALID.
func SortAndValidateCandles(in []Candle, resolutionMs, nowMs, staleAfterMs int64) ([]Candle, QualityFlag, []string) {
	if len(in) == 0 {
		return nil, QualityInvalid, []string{"No candles returned."}
	}
	cp := append([]Candle(nil), in...)
	sort.SliceStable(cp, func(i, j int) bool { return cp[i].OpenTimeMs < cp[j].OpenTimeMs })
	out := make([]Candle, 0, len(cp))
	issues := make([]string, 0)
	flags := map[QualityFlag]bool{}
	var prevOpen int64 = -1
	dupes := 0
	gaps := 0
	invalid := 0
	for _, c := range cp {
		if c.OpenTimeMs <= 0 || resolutionMs <= 0 || !validOHLC(c.Open, c.High, c.Low, c.Close, c.Volume) {
			invalid++
			c.Issues = append(c.Issues, "Invalid OHLCV or timestamp.")
			out = append(out, c)
			if prevOpen >= 0 {
				if c.OpenTimeMs > prevOpen {
					prevOpen = c.OpenTimeMs
				}
			} else {
				prevOpen = c.OpenTimeMs
			}
			continue
		}
		if prevOpen >= 0 {
			if c.OpenTimeMs == prevOpen {
				dupes++
				flags[QualityDuplicate] = true
				issues = append(issues, fmt.Sprintf("Duplicate candle timestamp %d dropped from normalized output (flagged).", c.OpenTimeMs))
				continue
			}
			if c.OpenTimeMs < prevOpen {
				flags[QualityClockSkew] = true
				issues = append(issues, fmt.Sprintf("Out-of-order candle timestamp %d after %d.", c.OpenTimeMs, prevOpen))
			} else {
				delta := c.OpenTimeMs - prevOpen
				if delta > resolutionMs && resolutionMs > 0 && prevOpen%resolutionMs == 0 && c.OpenTimeMs%resolutionMs == 0 && (delta/resolutionMs)-1 >= 1 {
					gaps++
					flags[QualityGapDetected] = true
					issues = append(issues, fmt.Sprintf("Gap of %d bar(s) between %d and %d.", (delta/resolutionMs)-1, prevOpen, c.OpenTimeMs))
				}
			}
		}
		prevOpen = c.OpenTimeMs
		out = append(out, c)
	}
	stale := false
	if staleAfterMs > 0 && nowMs > 0 && len(out) > 0 && out[len(out)-1].OpenTimeMs > 0 {
		if age := nowMs - out[len(out)-1].OpenTimeMs; age > staleAfterMs+resolutionMs {
			stale = true
			flags[QualityStale] = true
			issues = append(issues, fmt.Sprintf("Last candle is stale by %d ms beyond threshold.", age-staleAfterMs-resolutionMs))
		}
	}
	quality := QualityValid
	switch {
	case invalid > 0:
		quality = QualityInvalid
	case gaps > 0:
		quality = QualityGapDetected
	case flags[QualityClockSkew]:
		quality = QualityClockSkew
	case dupes > 0:
		quality = QualityDuplicate
	case stale:
		quality = QualityStale
	}
	for i := range out {
		out[i].Quality = quality
	}
	if len(issues) == 0 {
		issues = append(issues, "Candles sorted ascending (UTC epoch ms); no gaps or duplicates detected.")
	}
	return out, quality, issues
}

// NormalizeAndValidateTrades maps raw exchange trades, rejecting invalid entries, dropping exact
// duplicate trade IDs (flagged DUPLICATE) and sorting ascending by timestamp then ID. Trade IDs
// are checked for exact duplicates only; missing IDs are not treated as a gap on a multi-pair feed.
func NormalizeAndValidateTrades(in []Trade, nowMs, staleAfterMs int64) ([]Trade, QualityFlag, []string) {
	if len(in) == 0 {
		return nil, QualityInvalid, []string{"No trades returned."}
	}
	cp := append([]Trade(nil), in...)
	sort.SliceStable(cp, func(i, j int) bool {
		if cp[i].TimestampMs == cp[j].TimestampMs {
			return cp[i].ID < cp[j].ID
		}
		return cp[i].TimestampMs < cp[j].TimestampMs
	})
	out := make([]Trade, 0, len(cp))
	seen := make(map[int64]bool, len(cp))
	issues := make([]string, 0)
	invalid, duplicates := 0, 0
	for _, t := range cp {
		t.Side = tradeSide(t.Amount)
		t.Provider = ProviderID
		if t.ID <= 0 || t.TimestampMs <= 0 || !finitePositive(t.Price) || !finitePositive(math.Abs(t.Amount)) {
			invalid++
			t.Quality = QualityInvalid
			t.Issues = append(t.Issues, "Invalid trade ID, price, amount or timestamp.")
			out = append(out, t)
			continue
		}
		if seen[t.ID] {
			duplicates++
			t.Quality = QualityDuplicate
			t.Issues = append(t.Issues, "Duplicate exchange trade ID dropped from normalized output (flagged).")
			continue
		}
		seen[t.ID] = true
		out = append(out, t)
	}
	stale := false
	if staleAfterMs > 0 && nowMs > 0 && len(out) > 0 {
		lastTs := out[len(out)-1].TimestampMs
		if age := nowMs - lastTs; age > staleAfterMs {
			stale = true
			issues = append(issues, fmt.Sprintf("Last trade is stale by %d ms beyond threshold.", age-staleAfterMs))
		}
	}
	quality := QualityValid
	switch {
	case invalid > 0:
		quality = QualityInvalid
	case duplicates > 0:
		quality = QualityDuplicate
	case stale:
		quality = QualityStale
	}
	if len(issues) == 0 {
		issues = append(issues, "Trades normalized with UTC epoch ms timestamps; no duplicates or invalid rows.")
	}
	if quality != QualityValid {
		issues = append(issues, fmt.Sprintf("invalid=%d duplicates=%d stale=%v", invalid, duplicates, stale))
	}
	return out, quality, issues
}
