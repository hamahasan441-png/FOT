package com.fot.core.p23.marketdata.live

import com.fot.core.common.FotClock
import com.fot.core.marketdata.FreshnessEvaluator
import com.fot.core.marketdata.GapDetector
import com.fot.core.marketdata.HistoryRequest
import com.fot.core.marketdata.InMemoryTimeSeriesRepository
import com.fot.core.marketdata.MarketDataPipeline
import com.fot.core.marketdata.PipelineUpdate
import com.fot.core.marketdata.ProviderResult
import com.fot.core.marketdata.SeriesKey
import com.fot.core.marketdata.SeriesSnapshot
import com.fot.core.model.Candle
import com.fot.core.model.Instrument
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.fetch.FeedRateLimiter
import com.fot.core.p23.marketdata.fetch.RateLimitDecision
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import kotlinx.serialization.Serializable
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.concurrent.withLock

/** One chart series the live feed keeps up to date. */
data class LiveSeriesId(val instrument: Instrument, val timeframe: Timeframe)

/** What is known about one live series. [snapshot] holds finished bars only. */
data class LiveSeriesState(
    val id: LiveSeriesId,
    val snapshot: SeriesSnapshot,
    /** Newest price of the running bar. It can still change, so only the display uses it. */
    val lastPrice: Double?,
    /** Why the newest request failed, or null. */
    val problem: String?,
    /** The newest offer, when the source has one. Only the display uses it. */
    val bid: Double? = null,
    val ask: Double? = null,
    /** The running bar while the connection works. It can still change, so it never becomes one of the bars of [snapshot]. */
    val forming: Candle? = null,
    val bankHealth: BankFeedHealth? = null,
)

/**
 * Keeps live series up to date (Phase 04). Each series has its own [MarketDataPipeline], so
 * validation, gap detection, freshness and the connection state are the ones of the app.
 *
 * - A finished bar is requested right after it ends; between bars one request a minute shows that
 *   the exchange still answers.
 * - After an interruption only the missing bars are requested. After a long one the series starts
 *   again, so it never has a hole.
 * - Failures that can pass are repeated with growing pauses. A pause the exchange asks for holds
 *   back every series, because the limit counts for the whole connection.
 *
 * Not thread-safe: [LiveFeedRunner] calls it from one thread. It never sleeps.
 */
class LiveMarketFeed(
    private val provider: LiveBarSource,
    private val localNowMs: () -> Long = { System.currentTimeMillis() },
    private val limiter: FeedRateLimiter = FeedRateLimiter(maxRequests = 5, windowMs = 1_000L),
    private val historyBars: Int = 500,
    private val maxBars: Int = 5_000,
    /** Bars that a series on the chart gets, in further requests after the first one. The tested chances need 1,400. */
    private val deepBars: Int = 2_000,
) {
    /** [nextAtMs] is the phone time of the next request, or null when there is none to make. */
    data class Step(val updates: List<LiveSeriesState>, val nextAtMs: Long?)

    private val series = LinkedHashMap<LiveSeriesId, Series>()
    private var clockReadAtMs: Long? = null
    private var blockedUntilMs = Long.MIN_VALUE
    private var halt: ProviderResult.Failure? = null

    /** Exchange clock minus phone clock, once known. */
    val clockOffsetMs: Long? get() = provider.clockOffsetMs

    /** The series that the owner looks at now. Their running bar is asked for every [NEAR_MS]; for the others once a minute is enough. */
    var near: Set<LiveSeriesId> = emptySet()
        set(value) {
            val before = field
            field = value
            (value - before).forEach { id -> series[id]?.soon() }
        }

    /** Makes every request that is due for [wanted] and forgets the series that are not in it. */
    fun step(wanted: Collection<LiveSeriesId>, stopped: () -> Boolean = { false }): Step {
        val updates = ArrayList<LiveSeriesState>()
        // A series nobody follows any more must not keep its live label.
        (series.keys - wanted.toSet()).forEach { id -> series.remove(id)?.let { updates += it.disconnect() } }
        wanted.forEach { id -> series.getOrPut(id) { Series(id) } }
        if (series.isEmpty()) return Step(updates, null)
        halt?.let { h -> return Step(updates + series.values.filter { it.problem != h.message }.map { it.fail(h) }, null) }
        if (localNowMs() < blockedUntilMs) return Step(updates, blockedUntilMs)

        // A shared clock failure backs off every series. A UI refresh must not bypass it.
        if (series.values.none { it.nextAtMs <= localNowMs() }) {
            return Step(updates, series.values.minOf { it.nextAtMs }.takeIf { it != Long.MAX_VALUE })
        }
        val failure = try { readClock() } catch (_: Exception) { unavailable("clock") }
        if (failure != null) {
            series.values.forEach { updates += it.fail(failure) }
        } else {
            for (s in series.values) {
                if (stopped()) break
                val now = localNowMs()
                if (s.nextAtMs > now) continue
                when (val slot = limiter.tryAcquire(now)) {
                    is RateLimitDecision.Wait -> s.nextAtMs = now + slot.retryAfterMs
                    RateLimitDecision.Allowed -> updates += try {
                        s.refresh()
                    } catch (_: Exception) {
                        // Never expose provider exception text (it may include login parameters).
                        s.fail(unavailable("prices"))
                    }
                }
                if (halt != null || localNowMs() < blockedUntilMs) break
            }
        }
        val next = if (halt != null) null else series.values.minOf { it.nextAtMs }.takeIf { it != Long.MAX_VALUE }
        return Step(updates, next?.let { maxOf(it, blockedUntilMs) })
    }

    /** The feed is switched off or the app left the screen. Bars stay, but nothing is live any more. */
    fun disconnect(): List<LiveSeriesState> {
        halt = null
        return series.values.map { it.disconnect() }
    }

    private fun unavailable(part: String) = ProviderResult.Failure(
        "SOURCE_UNAVAILABLE", "The source could not read $part. Retrying.", isTransient = true,
    )

    /** Which bar is finished is decided with the clock of the exchange. It is read again every hour. */
    private fun readClock(): ProviderResult.Failure? {
        val readAt = clockReadAtMs
        val now = localNowMs()
        if (provider.clockOffsetMs != null && readAt != null && now - readAt in 0 until CLOCK_VALID_MS) return null
        return when (val got = provider.syncClock()) {
            is ProviderResult.Failure -> got
            is ProviderResult.Success -> { clockReadAtMs = now; null }
        }
    }

    private inner class Series(val id: LiveSeriesId) {
        private val barMs = id.timeframe.minutes * 60_000L
        private val key = SeriesKey(provider.identity.feedId, id.instrument.id, id.timeframe)
        private val repository = InMemoryTimeSeriesRepository(maxBars)
        private val pipeline = MarketDataPipeline(
            provider, repository, clock = FotClock { provider.exchangeNowMs() },
            gapDetector = GapDetector { provider.closedAt(id.instrument, it) },
            freshnessEvaluator = FreshnessEvaluator(settleMs = BinanceSpotProvider.SETTLE_MS + AFTER_BAR_MS),
        )
        private var lastPrice: Double? = null
        private var offer: Pair<Double?, Double?> = null to null
        private var forming: Candle? = null
        private val bank = LiveSources.isJForex(id.instrument)
        private var gaps = if (bank) BankGapCheck(id) else null
        private var health: BankFeedHealth? = null
        private var checkGapNext = false
        private var late = 0
        var nextAtMs = Long.MIN_VALUE
        var problem: String? = null
            private set
        /** False after a failure. Then the pause of the failure counts, whoever looks. */
        private var well = false

        /** The owner looks at it from now on. */
        fun soon() { if (well) nextAtMs = minOf(nextAtMs, localNowMs() + if (wantsOlder) 0L else NEAR_MS) }

        /** Requests for older bars that may still be made. None is left when the source has no older ones, or after failures. */
        private var olderTries = OLDER_TRIES
        private var olderFromMs = Long.MIN_VALUE
        private val wantsOlder get() = well && id in near && olderTries > 0 && localNowMs() >= olderFromMs && repository.query(key).size in 1 until deepBars

        /** One page before the bars that are there. Without it the chart is shorter, but the newest price must not wait for it. */
        private fun older(): LiveSeriesState {
            val first = repository.query(key).first().openTimeEpochMs
            return when (val got = provider.bars(HistoryRequest(id.instrument, id.timeframe, limit = LiveSources.MAX_LIMIT, asOfEpochMs = first))) {
                is ProviderResult.Failure -> {
                    olderTries = if (got.isTransient) olderTries - 1 else 0
                    olderFromMs = localNowMs() + HEARTBEAT_MS
                    // A source that asks for a pause gets it.
                    if (got.code == BinanceSpotProvider.RATE_LIMITED) return fail(got)
                    nextAtMs = localNowMs()
                    stored()
                }
                is ProviderResult.Success -> {
                    val received = provider.exchangeNowMs()
                    val update = pipeline.ingestHistory(id.instrument.id, id.timeframe, got.value.closed.filter { it.openTimeEpochMs < first }, received)
                    olderTries = if (update.accepted == 0) 0 else OLDER_TRIES
                    schedule(received)
                    state(update)
                }
            }
        }

        // Each repair consumes its own rate-limited slot. Alternate with live polls even after long breaks.
        private fun checkGap(check: BankGapCheck, request: HistoryRequest): LiveSeriesState {
            checkGapNext = false
            val got = provider.bars(request)
            if (got is ProviderResult.Failure) return fail(got)
            val bars = (got as ProviderResult.Success).value.closed
            val range = request.sinceEpochMs!! until request.asOfEpochMs!!
            if (bars.size > request.limit || bars.any { it.openTimeEpochMs !in range || it.openTimeEpochMs % barMs != 0L }) {
                return fail(ProviderResult.Failure("INVALID_REPAIR", "Dukascopy returned candles outside the requested gap.", true))
            }
            val update = pipeline.ingestHistory(id.instrument.id, id.timeframe, bars, provider.exchangeNowMs())
            if (update.rejected == 0 && update.accepted == bars.size) check.confirmed(request, update.accepted)
            nextAtMs = localNowMs()
            return state(update)
        }

        fun refresh(): LiveSeriesState {
            val check = gaps
            if (checkGapNext && check != null) check.pending?.let { return checkGap(check, it) }
            if (wantsOlder && (check == null || check.pending == null && health?.issue(offer.first != null) == null)) return older()
            val now = provider.exchangeNowMs()
            var last = repository.latest(key)?.openTimeEpochMs
            if (last != null && now - (last + barMs) >= LiveSources.MAX_LIMIT * barMs) {
                repository.clear(key)
                if (bank) gaps = BankGapCheck(id)
                olderTries = OLDER_TRIES
                last = null
            }
            val request = HistoryRequest(
                id.instrument, id.timeframe,
                limit = if (last == null) historyBars else LiveSources.MAX_LIMIT,
                sinceEpochMs = last?.plus(barMs),
            )
            val started = System.nanoTime()
            return when (val got = provider.bars(request)) {
                is ProviderResult.Failure -> fail(got)
                is ProviderResult.Success -> {
                    val received = provider.exchangeNowMs()
                    if (bank) {
                        val took = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
                        health = BankFeedHealth(got.value.offerMs, received, took, 0, 0, 0, null)
                    }
                    pipeline.connectionManager.onConnected(provider.identity)
                    pipeline.connectionManager.onData(received)
                    val update = pipeline.ingestHistory(id.instrument.id, id.timeframe, got.value.closed, received)
                    lastPrice = got.value.open?.close ?: update.snapshot.lastOrNull()?.close
                    offer = got.value.bid to got.value.ask
                    forming = got.value.open
                    problem = null
                    well = true
                    val result = state(update)
                    schedule(received)
                    checkGapNext = gaps?.pending != null
                    if (checkGapNext) nextAtMs = localNowMs()
                    result
                }
            }
        }

        private fun schedule(exchangeNow: Long) {
            val runningOpen = Math.floorDiv(exchangeNow - BinanceSpotProvider.SETTLE_MS, barMs) * barMs
            val missing = (repository.latest(key)?.openTimeEpochMs ?: Long.MIN_VALUE) < runningOpen - barMs
            late = if (missing) late + 1 else 0
            val wait = when {
                // The exchange has not written the bar yet. A pair without trades can stay like this.
                missing && late <= LATE_TRIES -> LATE_RETRY_MS
                missing -> HEARTBEAT_MS
                else -> minOf(runningOpen + barMs + BinanceSpotProvider.SETTLE_MS + AFTER_BAR_MS - exchangeNow, if (id in near) minOf(provider.everyMs, NEAR_MS) else provider.everyMs)
            }
            val canDeepen = !missing && wantsOlder && (!bank || health?.issue(offer.first != null) == null)
            nextAtMs = localNowMs() + if (canDeepen) 0L else wait
        }

        fun fail(failure: ProviderResult.Failure): LiveSeriesState {
            val now = localNowMs()
            val connection = pipeline.connectionManager
            if (failure.isTransient) {
                connection.onError(provider.exchangeNowMs())
                nextAtMs = now + maxOf(connection.nextRetryDelayMs ?: HEARTBEAT_MS, failure.retryAfterMs ?: 0L)
                if (failure.code == BinanceSpotProvider.RATE_LIMITED) blockedUntilMs = maxOf(blockedUntilMs, now + (failure.retryAfterMs ?: HEARTBEAT_MS))
            } else {
                connection.onPermanentError(provider.exchangeNowMs())
                nextAtMs = Long.MAX_VALUE
                if (failure.code == BinanceSpotProvider.NOT_OFFERED) halt = failure
            }
            if (bank) {
                clockReadAtMs = null
                checkGapNext = false
                health = (health ?: BankFeedHealth(null, provider.exchangeNowMs(), 0, 0, 0, 0, null))
                    .copy(retryAtMs = nextAtMs.takeIf { it != Long.MAX_VALUE })
            }
            lastPrice = null
            problem = failure.message
            well = false
            offer = null to null
            forming = null
            return stored()
        }

        fun disconnect(): LiveSeriesState {
            pipeline.connectionManager.disconnect()
            health = null
            checkGapNext = false
            if (bank) clockReadAtMs = null
            lastPrice = null
            offer = null to null
            forming = null
            nextAtMs = Long.MIN_VALUE
            problem = null
            well = false
            return stored()
        }

        /** The bars there are, judged at this moment: without new bars they turn delayed and then stale. */
        private fun stored(): LiveSeriesState = state(
            PipelineUpdate(
                key = key,
                feed = provider.identity,
                snapshot = repository.query(key),
                quality = pipeline.currentQuality(id.instrument.id, id.timeframe),
                accepted = 0,
                rejected = 0,
                rejections = emptyList(),
                quarantined = emptyList(),
                connectionState = pipeline.connectionManager.state,
                error = problem,
            ),
        )

        private fun state(update: PipelineUpdate): LiveSeriesState {
            gaps?.let { check ->
                if (well) check.inspect(update.snapshot)
                health = health?.copy(pendingBars = check.pending?.limit ?: 0, repairedBars = check.repaired, noBarSlots = check.noBarSlots)
            }
            return LiveSeriesState(id, SeriesSnapshot.of(update, update.connectionState.label), lastPrice, problem,
                offer.first, offer.second, forming, health).checkedBankState()
        }
    }

    companion object {
        const val HEARTBEAT_MS = 60_000L
        const val NEAR_MS = 5_000L
        private const val CLOCK_VALID_MS = 60L * 60_000L
        private const val AFTER_BAR_MS = 1_000L
        private const val LATE_RETRY_MS = 5_000L
        private const val LATE_TRIES = 3
        private const val OLDER_TRIES = 3
    }
}

/** Runs a [LiveMarketFeed] on one thread of its own while the owner wants live data and sees the app. */
class LiveFeedRunner(
    private val feed: LiveMarketFeed,
    private val localNowMs: () -> Long = { System.currentTimeMillis() },
    private val publish: (List<LiveSeriesState>) -> Unit,
) {
    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private var wanted: Set<LiveSeriesId> = emptySet()
    private var near: Set<LiveSeriesId> = emptySet()
    private var running = false
    private var worker: Thread? = null

    /** The series to follow from now on, and [looked] at among them. Never waits for a request. */
    fun watch(ids: Set<LiveSeriesId>, looked: Set<LiveSeriesId> = emptySet()) = lock.withLock {
        if (wanted != ids || near != looked) {
            wanted = ids
            near = looked
            changed.signalAll()
        }
    }

    fun start() = lock.withLock {
        running = true
        changed.signalAll()
        if (worker == null) worker = thread(name = "fot-live", isDaemon = true) { loop() }
    }

    fun stop() = lock.withLock {
        running = false
        changed.signalAll()
    }

    private fun loop() {
        while (true) {
            val (ids, looked) = lock.withLock { (if (running) wanted else null) to near }
            if (ids == null) {
                publish(feed.disconnect())
                // Switched on again meanwhile: this thread goes on, so there is never a second one.
                if (lock.withLock { if (!running) worker = null; worker == null }) return
                continue
            }
            feed.near = looked
            val step = runCatching { feed.step(ids) { !lock.withLock { running } } }
                .getOrElse { LiveMarketFeed.Step(emptyList(), localNowMs() + LiveMarketFeed.HEARTBEAT_MS) }
            if (step.updates.isNotEmpty()) publish(step.updates)
            lock.withLock {
                // At most a minute, so a changed phone clock cannot stop the feed.
                val waitMs = step.nextAtMs?.let { (it - localNowMs()).coerceIn(0L, LiveMarketFeed.HEARTBEAT_MS) }
                if (running && wanted == ids && near == looked && waitMs != 0L) {
                    if (waitMs == null) changed.await() else changed.await(waitMs, TimeUnit.MILLISECONDS)
                }
            }
        }
    }
}

/** The owner's choices for live data. Nothing is requested before both switches are on. */
@Serializable
data class LiveFeedSettings(
    /** The owner accepted [BinanceSpotProvider.TERMS_URL]. */
    val termsAccepted: Boolean = false,
    val enabled: Boolean = false,
    val instruments: List<Instrument> = emptyList(),
    /** The owner switched the JForex bridge on. It has its own switch, because it is another source with other terms. */
    val bridge: Boolean = false,
    /** What the bridge shows at its start. It opens prices on this phone only and is no login of the bank. */
    val pairingCode: String? = null,
    /** The prices come from the SDK inside FOT instead of the Termux bridge. */
    val inApp: Boolean = false,
    /** FOT downloads the past bars that a test or a research mission needs by itself, from the source of each market ([AutoHistory]). */
    val autoHistory: Boolean = true,
) {
    /** The switch of the exchange. */
    val active: Boolean get() = termsAccepted && enabled
    val bridgeActive: Boolean get() = bridge && (inApp || pairingCode != null)
    val anyActive: Boolean get() = active || bridgeActive

    fun activeFor(instrument: Instrument): Boolean = if (LiveSources.isJForex(instrument)) bridgeActive else active
}

/** `live_feed.json`. An unreadable file leaves live data off. */
class LiveFeedStore(file: File?) {
    // Older callers supply the containing directory. Never replace it with a settings file.
    private val store = file?.let {
        P23JsonStore(if (it.isDirectory) File(it, FILE_NAME) else it, LiveFeedSettings.serializer())
    }

    fun load(): LiveFeedSettings {
        val loaded = (store?.load() as? StoreLoadResult.Loaded)?.value ?: return LiveFeedSettings()
        return loaded.copy(instruments = loaded.instruments.filter { !it.demoOnly && (if (LiveSources.isJForex(it)) JForexBridgeSource.SYMBOL.matches(it.id.value.removePrefix(JForexBridgeSource.PREFIX)) else BinanceSpotProvider.SYMBOL.matches(it.id.value)) }.take(MAX_INSTRUMENTS))
    }

    fun save(settings: LiveFeedSettings): Boolean = store?.save(settings) ?: true

    companion object {
        const val FILE_NAME = "live_feed.json"
        const val MAX_INSTRUMENTS = 20
    }
}
