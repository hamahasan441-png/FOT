package adapter

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"math"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/gorilla/websocket"
)

type WSConfig struct {
	URL           string
	MaxChannels   int
	BookLevels    int
	StaleAfterMs  int64
	ReconnectBase time.Duration
	ReconnectMax  time.Duration
	ReadTimeout   time.Duration
	Now           func() time.Time
	OnEvent       func(StreamEvent)
}

type WSHealth struct {
	Status         QualityFlag       `json:"status"`
	Connected      bool              `json:"connected"`
	Connections    int               `json:"connections"`
	Reconnects     int               `json:"reconnects"`
	LastMessageMs  int64             `json:"lastMessageMs"`
	LastError      string            `json:"lastError,omitempty"`
	ActiveChannels int               `json:"activeChannels"`
	ObservedAtMs   int64             `json:"observedAtMs"`
	Endpoint       string            `json:"endpoint"`
	BookStates     map[string]string `json:"bookStates,omitempty"`
	ResyncRequests int               `json:"resyncRequests"`
}

type StreamEvent struct {
	Kind            string             `json:"kind"`
	CanonicalSymbol string             `json:"canonicalSymbol,omitempty"`
	ProviderSymbol  string             `json:"providerSymbol,omitempty"`
	ChanID          int                `json:"chanId,omitempty"`
	Quality         QualityFlag        `json:"quality"`
	Detail          string             `json:"detail,omitempty"`
	Ticker          *TickerQuote       `json:"ticker,omitempty"`
	Trade           *Trade             `json:"trade,omitempty"`
	Book            *OrderBookSnapshot `json:"book,omitempty"`
	Candle          *Candle            `json:"candle,omitempty"`
}

type wsSubscription struct {
	kind       string // ticker | trades | book | candles
	canonical  string
	provider   string
	resolution string
	chanID     int
}

// WSClient is a bounded public market-data stream client with reconnect/resubscribe, health,
// duplicate detection and book consistency checks. It never sends authentication or trading
// messages. Public channel count is capped at MaxChannels (Bitfinex documented limit 25).
type WSClient struct {
	cfg WSConfig

	mu             sync.Mutex
	subs           []*wsSubscription
	books          map[int]*BookState
	candleLastMs   map[string]int64
	tradeSeen      map[int64]bool
	health         WSHealth
	resyncNeeded   bool
	forceReconnect bool
}

func NewWSClient(cfg WSConfig) (*WSClient, error) {
	u, err := ValidatePublicWSURL(defaultString(cfg.URL, DefaultPublicWSURL))
	if err != nil {
		return nil, err
	}
	cfg.URL = u
	if cfg.MaxChannels <= 0 || cfg.MaxChannels > MaxChannels {
		cfg.MaxChannels = MaxChannels
	}
	if cfg.BookLevels <= 0 {
		cfg.BookLevels = 25
	}
	if cfg.BookLevels > MaxBookLevels {
		return nil, fmt.Errorf("BookLevels must be <= %d", MaxBookLevels)
	}
	if cfg.ReconnectBase <= 0 {
		cfg.ReconnectBase = 250 * time.Millisecond
	}
	if cfg.ReconnectMax <= 0 {
		cfg.ReconnectMax = 30 * time.Second
	}
	if cfg.ReadTimeout <= 0 {
		cfg.ReadTimeout = 90 * time.Second
	}
	if cfg.Now == nil {
		cfg.Now = time.Now
	}
	return &WSClient{
		cfg: cfg, books: map[int]*BookState{}, candleLastMs: map[string]int64{}, tradeSeen: map[int64]bool{},
		health: WSHealth{Status: QualityNotConfigured, Connected: false, Endpoint: cfg.URL},
	}, nil
}

func defaultString(v, d string) string {
	if strings.TrimSpace(v) == "" {
		return d
	}
	return v
}

// AddSubscription validates and queues a public channel subscription. Call before Run.
func (c *WSClient) AddSubscription(kind, canonical, resolution string) error {
	c.mu.Lock()
	defer c.mu.Unlock()
	if len(c.subs) >= c.cfg.MaxChannels {
		return fmt.Errorf("public channel limit %d reached (Bitfinex MaxChannels)", c.cfg.MaxChannels)
	}
	m, err := MapSymbol(canonical)
	if err != nil {
		return err
	}
	k := strings.ToLower(strings.TrimSpace(kind))
	if k == "candle" {
		k = "candles"
	}
	switch k {
	case "ticker", "trades", "book":
		resolution = ""
	case "candles":
		if _, err := ResolutionMs(resolution); err != nil {
			return err
		}
	default:
		return fmt.Errorf("unsupported public channel kind %q (allowed: ticker, trades, book, candles)", kind)
	}
	for _, s := range c.subs {
		if s.kind == k && s.canonical == m.CanonicalSymbol && s.resolution == resolution {
			return nil // idempotent subscription
		}
	}
	c.subs = append(c.subs, &wsSubscription{kind: k, canonical: m.CanonicalSymbol, provider: m.ProviderSymbol, resolution: resolution})
	return nil
}

func (c *WSClient) Health() WSHealth {
	c.mu.Lock()
	defer c.mu.Unlock()
	h := c.health
	nowMs := c.cfg.Now().UnixMilli()
	h.ObservedAtMs = nowMs
	h.ActiveChannels = 0
	for _, s := range c.subs {
		if s.chanID > 0 {
			h.ActiveChannels++
		}
	}
	if len(c.books) > 0 {
		h.BookStates = make(map[string]string, len(c.books))
		for chanID, book := range c.books {
			snap := book.Snapshot(nowMs, c.cfg.StaleAfterMs)
			h.BookStates[fmt.Sprintf("%d", chanID)] = string(snap.SyncState)
			if h.Connected {
				switch snap.SyncState {
				case BookSyncDesynchronized, BookSyncError:
					h.Status = QualityInvalid
				case BookSyncStale:
					if h.Status == QualityValid {
						h.Status = QualityStale
					}
				}
			}
		}
	}
	return h
}

// Run connects, reads and reconnects with bounded exponential backoff until ctx is cancelled.
func (c *WSClient) Run(ctx context.Context) error {
	attempt := 0
	for {
		if ctx.Err() != nil {
			c.setDisconnected("context cancelled")
			return ctx.Err()
		}
		err := c.connectAndRead(ctx)
		if ctx.Err() != nil {
			c.setDisconnected("context cancelled")
			return ctx.Err()
		}
		if err == nil {
			err = errors.New("connection closed")
		}
		c.setDisconnected(err.Error())
		delay := c.cfg.ReconnectBase << minInt(attempt, 6)
		if delay > c.cfg.ReconnectMax {
			delay = c.cfg.ReconnectMax
		}
		attempt++
		select {
		case <-ctx.Done():
			return ctx.Err()
		case <-time.After(delay):
		}
	}
}

func minInt(a, b int) int {
	if a < b {
		return a
	}
	return b
}

func (c *WSClient) setDisconnected(reason string) {
	c.mu.Lock()
	defer c.mu.Unlock()
	c.health.Connected = false
	c.health.Status = QualityDisconnected
	c.health.LastError = reason
	for _, s := range c.subs {
		s.chanID = 0
	}
	for _, b := range c.books {
		b.ResetAfterReconnect(reason)
	}
	c.resyncNeeded = false
}

func (c *WSClient) markResyncNeeded() {
	c.mu.Lock()
	defer c.mu.Unlock()
	c.resyncNeeded = true
	c.health.ResyncRequests++
}

func (c *WSClient) consumeResyncRequired() bool {
	c.mu.Lock()
	defer c.mu.Unlock()
	needed := c.resyncNeeded || c.forceReconnect
	c.resyncNeeded = false
	c.forceReconnect = false
	return needed
}

func (c *WSClient) connectAndRead(ctx context.Context) error {
	dialer := websocket.Dialer{HandshakeTimeout: 10 * time.Second}
	conn, _, err := dialer.DialContext(ctx, c.cfg.URL, nil)
	if err != nil {
		c.mu.Lock()
		c.health.LastError = "dial failed: " + err.Error()
		c.health.Status = QualityDisconnected
		c.mu.Unlock()
		return fmt.Errorf("dial failed: %w", err)
	}
	defer conn.Close()
	stopWatch := make(chan struct{})
	defer close(stopWatch)
	go func() {
		select {
		case <-ctx.Done():
			_ = conn.Close()
		case <-stopWatch:
		}
	}()

	c.mu.Lock()
	c.health.Connections++
	if c.health.Connections > 1 {
		c.health.Reconnects++
	}
	c.health.Connected = true
	c.health.Status = QualityValid
	c.health.LastError = ""
	for _, s := range c.subs {
		s.chanID = 0
	}
	subsCopy := append([]*wsSubscription(nil), c.subs...)
	// A reconnect invalidates cached order-book depth: require fresh snapshots.
	for _, b := range c.books {
		b.ResetAfterReconnect("WebSocket reconnect/resubscribe")
	}
	c.mu.Unlock()

	for _, s := range subsCopy {
		msg, err := subscribeMessage(s, c.cfg.BookLevels)
		if err != nil {
			return err
		}
		if err := conn.WriteMessage(websocket.TextMessage, msg); err != nil {
			return fmt.Errorf("subscribe write failed: %w", err)
		}
	}

	_ = conn.SetReadDeadline(time.Now().Add(c.cfg.ReadTimeout))
	conn.SetPongHandler(func(string) error { return conn.SetReadDeadline(time.Now().Add(c.cfg.ReadTimeout)) })
	conn.SetPingHandler(func(appData string) error {
		_ = conn.SetReadDeadline(time.Now().Add(c.cfg.ReadTimeout))
		return conn.WriteControl(websocket.PongMessage, []byte(appData), time.Now().Add(5*time.Second))
	})
	for {
		msgType, data, err := conn.ReadMessage()
		if err != nil {
			return err
		}
		// Any text frame (book/trade/ticker/heartbeat) proves liveness. Extend the read deadline so
		// Bitfinex server heartbeats keep the connection alive.
		_ = conn.SetReadDeadline(time.Now().Add(c.cfg.ReadTimeout))
		if msgType != websocket.TextMessage {
			continue
		}
		c.handleMessage(data, c.cfg.Now().UnixMilli())
		if c.consumeResyncRequired() {
			return errors.New("book integrity failure or provider maintenance signal: reconnecting for fresh snapshot")
		}
	}
}

func subscribeMessage(s *wsSubscription, bookLevels int) ([]byte, error) {
	switch s.kind {
	case "ticker", "trades":
		return json.Marshal(map[string]interface{}{"event": "subscribe", "channel": s.kind, "symbol": s.provider})
	case "candles":
		return json.Marshal(map[string]interface{}{"event": "subscribe", "channel": "candle", "key": "trade:" + s.resolution + ":" + s.provider})
	case "book":
		return json.Marshal(map[string]interface{}{"event": "subscribe", "channel": "book", "symbol": s.provider, "prec": "P0", "freq": "F1", "len": strconv.Itoa(bookLevels)})
	default:
		return nil, fmt.Errorf("unknown subscription kind %q", s.kind)
	}
}

// handleMessage parses one WebSocket frame. It is exported for deterministic frame tests through
// HandleFrame; callers must not send any private/account frames.
func (c *WSClient) HandleFrame(data []byte, receiveMs int64) []StreamEvent {
	return c.handleMessage(data, receiveMs)
}

func (c *WSClient) emit(ev StreamEvent) {
	if c.cfg.OnEvent != nil {
		c.cfg.OnEvent(ev)
	}
}

func (c *WSClient) handleMessage(data []byte, receiveMs int64) []StreamEvent {
	events := make([]StreamEvent, 0, 1)
	defer func() {
		for _, ev := range events {
			c.emit(ev)
		}
	}()
	var parsed interface{}
	if err := json.Unmarshal(data, &parsed); err != nil {
		events = append(events, StreamEvent{Kind: "error", Quality: QualityInvalid, Detail: "Malformed JSON frame from Bitfinex."})
		return events
	}
	c.mu.Lock()
	c.health.LastMessageMs = receiveMs
	c.mu.Unlock()

	switch v := parsed.(type) {
	case map[string]interface{}:
		ev := c.handleEventMap(v, receiveMs)
		if ev != nil {
			events = append(events, *ev)
		}
	case []interface{}:
		if len(v) == 0 {
			return events
		}
		chanID := int(toFloat(v[0]))
		if chanID == 0 {
			// Channel 0 carries info/heartbeat/error frames.
			if len(v) > 1 {
				if m, ok := v[1].(map[string]interface{}); ok {
					if ev := c.handleEventMap(m, receiveMs); ev != nil {
						events = append(events, *ev)
					}
				}
			}
			return events
		}
		if len(v) < 2 {
			return events
		}
		c.mu.Lock()
		var sub *wsSubscription
		for _, s := range c.subs {
			if s.chanID == chanID {
				sub = s
				break
			}
		}
		c.mu.Unlock()
		if s, ok := v[1].(string); ok {
			if s == "hb" {
				return events
			}
			// Public trade events arrive as [chanId,"te"|"tu",[id,mts,amount,price]].
			if sub != nil && sub.kind == "trades" && (s == "te" || s == "tu") && len(v) >= 3 {
				events = append(events, c.handleTradesPayload(sub, chanID, v[1:], receiveMs)...)
				return events
			}
			events = append(events, StreamEvent{Kind: "unknown", ChanID: chanID, Quality: QualityInvalid, Detail: fmt.Sprintf("Unexpected string payload %q on channel %d.", s, chanID)})
			return events
		}
		if sub == nil {
			events = append(events, StreamEvent{Kind: "unknown", ChanID: chanID, Quality: QualityInvalid, Detail: "Data received for unknown/unsubscribed channel."})
			return events
		}
		switch sub.kind {
		case "ticker":
			if arr, ok := v[1].([]interface{}); ok && len(arr) >= 10 {
				q := NormalizeTicker(sub.canonical, sub.provider, toFloat(arr[0]), toFloat(arr[1]), toFloat(arr[2]), toFloat(arr[3]), 0, receiveMs, false, receiveMs, c.cfg.StaleAfterMs, "receive_ws_ticker")
				q.Issues = append(q.Issues, "Bitfinex public ticker stream exposes no exchange timestamp; TimestampMs is local receive time.")
				events = append(events, StreamEvent{Kind: "ticker", CanonicalSymbol: sub.canonical, ProviderSymbol: sub.provider, ChanID: chanID, Quality: q.Quality, Ticker: &q})
			} else {
				events = append(events, StreamEvent{Kind: "ticker", CanonicalSymbol: sub.canonical, ChanID: chanID, Quality: QualityInvalid, Detail: "Malformed ticker payload."})
			}
		case "trades":
			events = append(events, c.handleTradesPayload(sub, chanID, v[1], receiveMs)...)
		case "book":
			events = append(events, c.handleBookPayload(sub, chanID, v[1], receiveMs)...)
		case "candles":
			events = append(events, c.handleCandlePayload(sub, chanID, v[1], receiveMs)...)
		}
	}
	return events
}

func (c *WSClient) handleEventMap(m map[string]interface{}, receiveMs int64) *StreamEvent {
	event, _ := m["event"].(string)
	switch event {
	case "subscribed":
		channel, _ := m["channel"].(string)
		chanID := int(toFloat(m["chanId"]))
		symbol, _ := m["symbol"].(string)
		key, _ := m["key"].(string)
		c.mu.Lock()
		for _, s := range c.subs {
			if s.chanID != 0 {
				continue
			}
			kindMatch := (channel == "ticker" && s.kind == "ticker") || (channel == "trades" && s.kind == "trades") || (channel == "book" && s.kind == "book") || (channel == "candle" && s.kind == "candles")
			if !kindMatch {
				continue
			}
			match := false
			if channel == "candle" {
				match = key == "trade:"+s.resolution+":"+s.provider
			} else {
				match = symbol == s.provider || symbol == s.canonical || symbol == ""
			}
			if match {
				s.chanID = chanID
				if s.kind == "book" {
					b, err := NewBookState(s.canonical, "P0", c.cfg.BookLevels)
					if err == nil {
						c.books[chanID] = b
					} else if existing := c.books[chanID]; existing != nil {
						existing.MarkError("Book state could not be initialized for subscription: " + err.Error())
					}
				}
				c.mu.Unlock()
				return &StreamEvent{Kind: "subscribed", CanonicalSymbol: s.canonical, ProviderSymbol: s.provider, ChanID: chanID, Quality: QualityValid, Detail: "channel=" + channel}
			}
		}
		c.mu.Unlock()
		return &StreamEvent{Kind: "error", ChanID: chanID, Quality: QualityInvalid, Detail: "Received subscription confirmation for an unrequested channel."}
	case "error":
		code, _ := m["code"].(string)
		msg, _ := m["msg"].(string)
		chanID := int(toFloat(m["chanId"]))
		detail := fmt.Sprintf("Bitfinex WS error code=%s msg=%s", code, msg)
		c.mu.Lock()
		if chanID > 0 {
			if b := c.books[chanID]; b != nil {
				b.MarkError(detail + " (resync required)")
			}
		} else {
			for _, b := range c.books {
				if !b.ResyncRequired() {
					b.MarkError(detail + " (resync required)")
				}
			}
		}
		c.mu.Unlock()
		c.markResyncNeeded()
		return &StreamEvent{Kind: "error", Quality: QualityInvalid, Detail: detail}
	case "info":
		code := int(toFloat(m["code"]))
		msg, _ := m["msg"].(string)
		quality := QualityValid
		if code == 20051 || code == 20060 {
			// Platform maintenance / force reconnect signals. Do not fake health; Run reconnects and
			// requests fresh snapshots.
			quality = QualityDisconnected
			c.mu.Lock()
			c.forceReconnect = true
			c.mu.Unlock()
		}
		return &StreamEvent{Kind: "info", Quality: quality, Detail: fmt.Sprintf("code=%d msg=%s", code, msg)}
	case "pong":
		return nil
	default:
		return nil
	}
}

func (c *WSClient) handleTradesPayload(sub *wsSubscription, chanID int, payload interface{}, receiveMs int64) []StreamEvent {
	events := make([]StreamEvent, 0, 2)
	var rawTrades [][]interface{}
	switch p := payload.(type) {
	case []interface{}:
		if len(p) > 0 {
			switch first := p[0].(type) {
			case string:
				if (first == "te" || first == "tu") && len(p) >= 2 {
					if arr, ok := p[1].([]interface{}); ok {
						rawTrades = append(rawTrades, arr)
					}
				}
			case []interface{}:
				for _, item := range p {
					if arr, ok := item.([]interface{}); ok && len(arr) >= 4 {
						rawTrades = append(rawTrades, arr)
					}
				}
			}
		}
	}
	if len(rawTrades) == 0 {
		return []StreamEvent{{Kind: "trade", CanonicalSymbol: sub.canonical, ChanID: chanID, Quality: QualityInvalid, Detail: "Malformed trade payload."}}
	}
	for _, arr := range rawTrades {
		if len(arr) < 4 {
			events = append(events, StreamEvent{Kind: "trade", CanonicalSymbol: sub.canonical, ChanID: chanID, Quality: QualityInvalid, Detail: "Trade payload has fewer than 4 fields."})
			continue
		}
		id := int64(toFloat(arr[0]))
		mts := int64(toFloat(arr[1]))
		amount := toFloat(arr[2])
		price := toFloat(arr[3])
		t := Trade{ID: id, CanonicalSymbol: sub.canonical, ProviderSymbol: sub.provider, TimestampMs: mts, Price: price, Amount: amount, Provider: ProviderID, ReceivedAtMs: receiveMs, Side: tradeSide(amount)}
		var quality QualityFlag = QualityValid
		issues := make([]string, 0)
		if id <= 0 || mts <= 0 || !finitePositive(price) || !finitePositive(math.Abs(amount)) {
			quality = QualityInvalid
			issues = append(issues, "Invalid trade ID, timestamp, price or amount.")
		} else if mts > receiveMs+5000 {
			quality = QualityClockSkew
			issues = append(issues, "Exchange trade timestamp is ahead of receive time by more than 5 seconds.")
		} else {
			c.mu.Lock()
			if c.tradeSeen[id] {
				quality = QualityDuplicate
				issues = append(issues, "Duplicate exchange trade ID ignored.")
			} else {
				if len(c.tradeSeen) > 20_000 {
					c.tradeSeen = map[int64]bool{}
				}
				c.tradeSeen[id] = true
			}
			c.mu.Unlock()
		}
		t.Quality = quality
		t.Issues = issues
		if quality == QualityDuplicate {
			// Duplicate trades are reported with DUPLICATE quality and never applied to state.
			events = append(events, StreamEvent{Kind: "trade_duplicate", CanonicalSymbol: sub.canonical, ProviderSymbol: sub.provider, ChanID: chanID, Quality: QualityDuplicate, Detail: issues[0], Trade: &t})
			continue
		}
		events = append(events, StreamEvent{Kind: "trade", CanonicalSymbol: sub.canonical, ProviderSymbol: sub.provider, ChanID: chanID, Quality: quality, Trade: &t})
	}
	return events
}

func (c *WSClient) handleBookPayload(sub *wsSubscription, chanID int, payload interface{}, receiveMs int64) []StreamEvent {
	arr, ok := payload.([]interface{})
	if !ok {
		return []StreamEvent{{Kind: "book", CanonicalSymbol: sub.canonical, ChanID: chanID, Quality: QualityInvalid, Detail: "Malformed book payload."}}
	}
	c.mu.Lock()
	book := c.books[chanID]
	c.mu.Unlock()
	if book == nil {
		return []StreamEvent{{Kind: "book", CanonicalSymbol: sub.canonical, ChanID: chanID, Quality: QualityInvalid, Detail: "Book update without subscribed book state."}}
	}
	// Snapshot: first element is itself an array of [price, count, amount] triplets.
	if len(arr) > 0 {
		if _, isNested := arr[0].([]interface{}); isNested {
			entries := make([][3]float64, 0, len(arr))
			malformed := 0
			for _, item := range arr {
				lvl, ok := item.([]interface{})
				if !ok || len(lvl) < 3 {
					malformed++
					continue
				}
				entries = append(entries, [3]float64{toFloat(lvl[0]), toFloat(lvl[1]), toFloat(lvl[2])})
			}
			quality := book.ApplySnapshot(entries, receiveMs, receiveMs)
			if malformed > 0 {
				reason := fmt.Sprintf("%d malformed snapshot level(s) rejected; resync required.", malformed)
				book.MarkDesynchronized(reason)
				quality = QualityInvalid
			}
			if quality != QualityValid {
				c.markResyncNeeded()
			}
			snap := book.Snapshot(receiveMs, c.cfg.StaleAfterMs)
			snap.Issues = append(snap.Issues, "WS book snapshot has no exchange timestamp; TimestampMs is local receive time.")
			ev := StreamEvent{Kind: "book_snapshot", CanonicalSymbol: sub.canonical, ProviderSymbol: sub.provider, ChanID: chanID, Quality: quality, Book: &snap}
			if malformed > 0 {
				ev.Detail = fmt.Sprintf("%d malformed snapshot level(s) ignored.", malformed)
			}
			return []StreamEvent{ev}
		}
	}
	// Incremental update: [price, count, amount].
	if len(arr) < 3 {
		reason := "Book update has fewer than 3 fields; resync required."
		book.MarkDesynchronized(reason)
		c.markResyncNeeded()
		snap := book.Snapshot(receiveMs, c.cfg.StaleAfterMs)
		return []StreamEvent{{Kind: "book_update", CanonicalSymbol: sub.canonical, ProviderSymbol: sub.provider, ChanID: chanID, Quality: QualityInvalid, Detail: reason, Book: &snap}}
	}
	price, count, amount := toFloat(arr[0]), toFloat(arr[1]), toFloat(arr[2])
	quality := book.ApplyUpdate(price, count, amount, receiveMs, receiveMs)
	switch quality {
	case QualityDuplicate:
		return []StreamEvent{{Kind: "book_update", CanonicalSymbol: sub.canonical, ProviderSymbol: sub.provider, ChanID: chanID, Quality: QualityDuplicate, Detail: "Duplicate book update ignored."}}
	case QualityInvalid, QualityClockSkew:
		c.markResyncNeeded()
		snap := book.Snapshot(receiveMs, c.cfg.StaleAfterMs)
		return []StreamEvent{{Kind: "book_update", CanonicalSymbol: sub.canonical, ProviderSymbol: sub.provider, ChanID: chanID, Quality: quality, Detail: "Consistency violation; book marked incomplete and resync required.", Book: &snap}}
	default:
		snap := book.Snapshot(receiveMs, c.cfg.StaleAfterMs)
		snap.Issues = append(snap.Issues, "WS book update has no exchange timestamp; TimestampMs is local receive time.")
		return []StreamEvent{{Kind: "book_update", CanonicalSymbol: sub.canonical, ProviderSymbol: sub.provider, ChanID: chanID, Quality: quality, Book: &snap}}
	}
}

func (c *WSClient) handleCandlePayload(sub *wsSubscription, chanID int, payload interface{}, receiveMs int64) []StreamEvent {
	arr, ok := payload.([]interface{})
	if !ok || len(arr) < 6 {
		return []StreamEvent{{Kind: "candle", CanonicalSymbol: sub.canonical, ChanID: chanID, Quality: QualityInvalid, Detail: "Malformed candle payload."}}
	}
	mts := int64(toFloat(arr[0]))
	o, cl, h, l, vol := toFloat(arr[1]), toFloat(arr[2]), toFloat(arr[3]), toFloat(arr[4]), toFloat(arr[5])
	resMs, err := ResolutionMs(sub.resolution)
	if err != nil {
		return []StreamEvent{{Kind: "candle", CanonicalSymbol: sub.canonical, ChanID: chanID, Quality: QualityInvalid, Detail: err.Error()}}
	}
	quality := QualityValid
	issues := make([]string, 0)
	if mts <= 0 || !validOHLC(o, h, l, cl, vol) {
		quality = QualityInvalid
		issues = append(issues, "Invalid candle OHLCV or timestamp.")
	} else if mts > receiveMs+5000 {
		quality = QualityClockSkew
		issues = append(issues, "Candle timestamp is ahead of receive time by more than 5 seconds.")
	} else {
		c.mu.Lock()
		// Candle continuity is tracked per subscription identity across reconnects, not per channel id.
		key := sub.canonical + "|" + sub.resolution
		prev := c.candleLastMs[key]
		switch {
		case prev == 0:
			c.candleLastMs[key] = mts
		case mts == prev:
			quality = QualityDuplicate
			issues = append(issues, "Duplicate candle timestamp (update of current bar or repeated bar); not counted as a new bar.")
		case mts < prev:
			quality = QualityClockSkew
			issues = append(issues, "Out-of-order candle timestamp received.")
		case mts-prev > resMs:
			quality = QualityGapDetected
			issues = append(issues, fmt.Sprintf("Candle gap of %d bar(s) detected.", (mts-prev)/resMs-1))
			c.candleLastMs[key] = mts
		default:
			c.candleLastMs[key] = mts
		}
		if quality == QualityValid && c.cfg.StaleAfterMs > 0 && receiveMs-mts > c.cfg.StaleAfterMs+resMs {
			quality = QualityStale
			issues = append(issues, "Latest candle is beyond the freshness threshold.")
		}
		c.mu.Unlock()
	}
	candle := Candle{
		CanonicalSymbol: sub.canonical, ProviderSymbol: sub.provider, Resolution: sub.resolution,
		OpenTimeMs: mts, CloseTimeMs: mts + resMs - 1, Open: o, High: h, Low: l, Close: cl, Volume: vol,
		Provider: ProviderID, VolumeKind: "exchange_candle_volume", Historical: false, ReceivedAtMs: receiveMs, Quality: quality, Issues: issues,
	}
	return []StreamEvent{{Kind: "candle", CanonicalSymbol: sub.canonical, ProviderSymbol: sub.provider, ChanID: chanID, Quality: quality, Candle: &candle}}
}

func toFloat(v interface{}) float64 {
	switch n := v.(type) {
	case float64:
		return n
	case float32:
		return float64(n)
	case int:
		return float64(n)
	case int64:
		return float64(n)
	case json.Number:
		f, _ := n.Float64()
		return f
	case string:
		f, _ := strconv.ParseFloat(n, 64)
		return f
	default:
		return math.NaN()
	}
}
