package com.fot.core.marketdata

/**
 * Connection state of the active market-data feed.
 * SYNTHETIC_DEMO and NOT_CONFIGURED are terminal for this state machine: a synthetic or
 * unconfigured feed can never become CONNECTED (which is required for a LIVE label).
 */
enum class MarketConnectionState(val label: String) {
    DISCONNECTED("Disconnected"),
    CONNECTING("Connecting"),
    CONNECTED("Connected"),
    RECONNECTING("Reconnecting"),
    STALE("Stale data"),
    ERROR("Error"),
    SYNTHETIC_DEMO("Synthetic demo feed"),
    NOT_CONFIGURED("Not configured");

    /** True only for states that prove a live-capable connection is currently healthy. */
    val provesLiveConnection: Boolean get() = this == CONNECTED
}

/** Deterministic exponential backoff with a hard cap. */
data class BackoffPolicy(
    val baseDelayMs: Long = 1_000L,
    val multiplier: Double = 2.0,
    val maxDelayMs: Long = 60_000L,
) {
    init {
        require(baseDelayMs > 0) { "baseDelayMs must be positive" }
        require(multiplier >= 1.0) { "multiplier must be >= 1.0" }
        require(maxDelayMs >= baseDelayMs) { "maxDelayMs must be >= baseDelayMs" }
    }

    /** attempt is 1-based (1 = first retry). Result never exceeds maxDelayMs. */
    fun delayForAttempt(attempt: Int): Long {
        val safeAttempt = attempt.coerceAtLeast(1)
        var delay = baseDelayMs.toDouble()
        var i = 1
        while (i < safeAttempt && delay < maxDelayMs.toDouble()) {
            delay *= multiplier
            i++
        }
        return delay.coerceAtMost(maxDelayMs.toDouble()).toLong()
    }
}

/**
 * Feed connection manager with reconnect backoff and stale-data detection.
 * Synthetic feeds stay in SYNTHETIC_DEMO; unconfigured feeds stay NOT_CONFIGURED.
 */
class ConnectionManager(
    private val backoffPolicy: BackoffPolicy = BackoffPolicy(),
    private val staleThresholdMs: Long = 5 * 60_000L,
) {
    var state: MarketConnectionState = MarketConnectionState.DISCONNECTED
        private set
    var identity: FeedIdentity? = null
        private set
    var consecutiveFailures: Int = 0
        private set
    var nextRetryDelayMs: Long? = null
        private set
    var lastErrorAtMs: Long? = null
        private set
    var lastDataAtMs: Long? = null
        private set

    fun connect(feed: FeedIdentity): MarketConnectionState {
        identity = feed
        consecutiveFailures = 0
        nextRetryDelayMs = null
        lastErrorAtMs = null
        state = when {
            feed.sourceKind == DataSourceKind.SYNTHETIC_DEMO || feed.isSynthetic -> MarketConnectionState.SYNTHETIC_DEMO
            feed.sourceKind == DataSourceKind.NOT_CONFIGURED -> MarketConnectionState.NOT_CONFIGURED
            else -> MarketConnectionState.CONNECTING
        }
        return state
    }

    /**
     * Marks the transport as connected. Only a non-synthetic, licensed live/delayed feed can be
     * CONNECTED. Synthetic and not-configured identities are forced to their honest states.
     */
    fun onConnected(feed: FeedIdentity): MarketConnectionState {
        if (identity?.feedId != feed.feedId) connect(feed)
        if (feed.sourceKind == DataSourceKind.SYNTHETIC_DEMO || feed.isSynthetic) {
            state = MarketConnectionState.SYNTHETIC_DEMO
            consecutiveFailures = 0
            nextRetryDelayMs = null
            return state
        }
        if (feed.sourceKind == DataSourceKind.NOT_CONFIGURED) {
            state = MarketConnectionState.NOT_CONFIGURED
            return state
        }
        consecutiveFailures = 0
        nextRetryDelayMs = null
        state = MarketConnectionState.CONNECTED
        return state
    }

    /** Error path: schedules a reconnect with exponential backoff for live-capable feeds. */
    fun onError(nowMs: Long): MarketConnectionState {
        lastErrorAtMs = nowMs
        val current = identity
        when {
            current == null -> state = MarketConnectionState.ERROR
            current.sourceKind == DataSourceKind.SYNTHETIC_DEMO || current.isSynthetic -> state = MarketConnectionState.SYNTHETIC_DEMO
            current.sourceKind == DataSourceKind.NOT_CONFIGURED -> state = MarketConnectionState.NOT_CONFIGURED
            else -> {
                consecutiveFailures += 1
                nextRetryDelayMs = backoffPolicy.delayForAttempt(consecutiveFailures)
                state = MarketConnectionState.RECONNECTING
            }
        }
        return state
    }

    /** An error that trying again cannot repair: no reconnect is scheduled. */
    fun onPermanentError(nowMs: Long): MarketConnectionState {
        onError(nowMs)
        if (state == MarketConnectionState.RECONNECTING) state = MarketConnectionState.ERROR
        nextRetryDelayMs = null
        return state
    }

    /** Any accepted data refresh proves liveness for live feeds and revives a STALE feed. */
    fun onData(nowMs: Long): MarketConnectionState {
        lastDataAtMs = nowMs
        val current = identity
        if (current != null && !current.isSynthetic && current.sourceKind != DataSourceKind.NOT_CONFIGURED) {
            if (state == MarketConnectionState.STALE) state = MarketConnectionState.CONNECTED
            if (state == MarketConnectionState.RECONNECTING) {
                consecutiveFailures = 0
                nextRetryDelayMs = null
                state = MarketConnectionState.CONNECTED
            }
        }
        return state
    }

    /** Moves a live CONNECTED feed to STALE when too much time has passed without data. */
    fun checkStale(nowMs: Long): MarketConnectionState {
        val current = identity
        val last = lastDataAtMs
        if (state == MarketConnectionState.CONNECTED && last != null && nowMs - last > staleThresholdMs) {
            state = MarketConnectionState.STALE
        }
        return state
    }

    /** True only when LIVE may be displayed: live-capable identity + CONNECTED + not stale. */
    fun liveLabelAllowed(): Boolean {
        val current = identity ?: return false
        return current.isLiveCapable && state == MarketConnectionState.CONNECTED
    }

    fun disconnect() {
        state = MarketConnectionState.DISCONNECTED
        nextRetryDelayMs = null
    }
}
