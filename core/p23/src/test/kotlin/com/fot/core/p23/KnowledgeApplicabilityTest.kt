package com.fot.core.p23

import com.fot.core.autonomous.orchestration.AutonomousOrchestrator
import com.fot.core.autonomous.regime.RegimeLabel
import com.fot.core.autonomous.regime.RegimeModels
import com.fot.core.model.AssetClass
import com.fot.core.p23.agent.MasterTraderOrchestrator
import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.agent.ResearchMemoryEntry
import com.fot.core.p23.agent.ResearchMemoryFile
import com.fot.core.p23.agent.ResearchMemoryStore
import com.fot.core.p23.agent.knowledge.ApplicableKnowledge
import com.fot.core.p23.agent.knowledge.ClaimDraft
import com.fot.core.p23.agent.knowledge.ClaimEvidenceContext
import com.fot.core.p23.agent.knowledge.ClaimReviewFlag
import com.fot.core.p23.agent.knowledge.ContextSimilarity
import com.fot.core.p23.agent.knowledge.KnowledgeApplicabilityService
import com.fot.core.p23.agent.knowledge.KnowledgeChain
import com.fot.core.p23.agent.knowledge.KnowledgeLedger
import com.fot.core.p23.agent.knowledge.KnowledgeMigration
import com.fot.core.p23.agent.knowledge.KnowledgeTier
import com.fot.core.p23.agent.knowledge.LedgerKnowledgeApplicability
import com.fot.core.p23.agent.knowledge.LedgerResult
import com.fot.core.p23.agent.knowledge.MarketContextFingerprint
import com.fot.core.p23.agent.knowledge.MarketContextFingerprints
import com.fot.core.p23.agent.knowledge.ObservationOutcome
import com.fot.core.p23.agent.knowledge.ObservationReport
import com.fot.core.p23.agent.knowledge.ObservationResult
import com.fot.core.p23.agent.knowledge.OutOfDistribution
import com.fot.core.p23.marketdata.DataFeedMode
import com.fot.core.p23.marketdata.DataQualityState
import com.fot.core.p23.storage.P23JsonStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Locale

/** V5 R06: knowledge applicability between historical knowledge and live context (`fot-v5/07 §6`). */
class KnowledgeApplicabilityTest {
    private val now = 1_797_292_900_000L

    private fun tempDir(): File = Files.createTempDirectory("fot-r06-").toFile()

    private fun ctx(
        instrument: String = "EURUSD",
        assetClass: AssetClass = AssetClass.FX,
        timeframe: String = "1H",
        regime: RegimeLabel = RegimeLabel.TRENDING_UP,
        vol: Double? = 50.0,
        session: String? = "LONDON",
        quality: DataQualityState = DataQualityState.VALID,
        feed: DataFeedMode = DataFeedMode.HISTORICAL,
    ) = MarketContextFingerprint(instrument, assetClass, timeframe, regime, vol, session, quality, feed, now)

    private fun evidence(
        instrument: String = "EURUSD",
        assetClass: AssetClass = AssetClass.FX,
        timeframe: String = "1H",
        regimes: Map<RegimeLabel, Int> = mapOf(RegimeLabel.TRENDING_UP to 40, RegimeLabel.RANGE to 10),
        volMin: Double? = 20.0,
        volMax: Double? = 80.0,
        sessions: List<String> = listOf("LONDON"),
    ) = ClaimEvidenceContext(instrument, assetClass, timeframe, regimes, volMin, volMax, sessions)

    private class Fixture(val store: ResearchMemoryStore, val ledger: KnowledgeLedger, val service: LedgerKnowledgeApplicability)

    private fun fixture(file: File? = null): Fixture {
        val store = ResearchMemoryStore(file, { now })
        val ledger = KnowledgeLedger(store) { now }
        return Fixture(store, ledger, LedgerKnowledgeApplicability(ledger, store))
    }

    /** Records a claim at T3 or T4 and walks it up to [tier] with the evidence each tier needs. */
    private fun Fixture.claim(statement: String, tier: KnowledgeTier, ec: ClaimEvidenceContext?, symbol: String = "EURUSD", timeframe: String = "1H", regime: String = ""): ResearchMemoryEntry {
        val start = if (tier == KnowledgeTier.T3_RESEARCH_HYPOTHESIS) tier else KnowledgeTier.T4_BACKTEST_RESULT
        val draft = ClaimDraft(
            runId = "run-${statement.hashCode()}", statement = statement, category = ResearchMemoryCategory.REGIME_SPECIFIC_FINDING,
            datasetIds = listOf("ds-1"), synthetic = false, licenceUnknown = false, symbol = symbol, timeframe = timeframe, regime = regime, evidenceContext = ec,
        )
        var entry = (ledger.record(draft, start, listOf("experiment:e-${statement.hashCode()}", "runcard:rc-${statement.hashCode()}"), "test") as LedgerResult.Accepted).entry
        if (tier == KnowledgeTier.T5_OOS_VALIDATED) {
            entry = (ledger.propose(entry.id, KnowledgeTier.T5_OOS_VALIDATED, listOf("wfo:w-1", "r02:s-1"), "test") as LedgerResult.Accepted).entry
        }
        assertEquals(tier, entry.tier)
        return entry
    }

    @Test
    fun boundedRankingMatchesFullSortAtTiesAndLimitEdges() {
        val f = fixture()
        val claims = List(133) { i ->
            val tier = if (i % 3 == 0) KnowledgeTier.T5_OOS_VALIDATED else KnowledgeTier.T4_BACKTEST_RESULT
            f.claim("Rank $i", tier, evidence(volMax = (40 + i % 13).toDouble()))
        }
        val context = ctx()
        val sorted = claims.sortedWith(
            compareByDescending<ResearchMemoryEntry> { ContextSimilarity.of(context, it) }
                .thenByDescending { it.tier!!.level }.thenBy { it.id },
        )
        for (limit in listOf(-1, 1, 7, 23, 100, Int.MAX_VALUE)) {
            val result = f.service.applicable(context, limit)
            val expected = sorted.take(limit.coerceIn(1, f.service.policy.maxLimit))
            assertEquals(expected.map { it.id }, result.map { it.claimId })
            expected.zip(result).forEach { (entry, match) ->
                assertEquals(ContextSimilarity.parts(context, ContextSimilarity.claimOf(entry)), match.similarityParts)
                assertEquals(ContextSimilarity.of(context, entry), match.similarity, 0.0)
            }
        }
    }

    @Test
    fun similarityIsDeterministicDocumentedAndBounded() {
        val f = fixture()
        val full = f.claim("Full match", KnowledgeTier.T5_OOS_VALIDATED, evidence())
        val partial = f.claim("Partial", KnowledgeTier.T4_BACKTEST_RESULT, evidence(instrument = "GBPUSD", regimes = mapOf(RegimeLabel.RANGE to 30), volMin = 60.0, volMax = 70.0, sessions = emptyList()), symbol = "GBPUSD")
        val c = ctx()
        assertEquals(1.0, ContextSimilarity.of(c, full), 0.0)
        // instrument 0.5 (same FX class) × 0.30 + timeframe 0.15 + regime 0 + volatility (1 − 10/25) × 0.15 + session 0.
        assertEquals(0.39, ContextSimilarity.of(c, partial), 1e-9)
        repeat(5) { assertEquals(ContextSimilarity.of(c, partial), ContextSimilarity.of(c.copy(), partial.copy()), 0.0) }
        assertEquals(1.0, ContextSimilarity.WEIGHTS.values.sum(), 1e-12)
        listOf(ctx(regime = RegimeLabel.UNKNOWN, vol = null, session = null), ctx(instrument = "BTCUSD", assetClass = AssetClass.CRYPTO, timeframe = "1D"), c).forEach { q ->
            listOf(full, partial).forEach { e -> assertTrue(ContextSimilarity.of(q, e) in 0.0..1.0) }
        }
    }

    @Test
    fun outOfDistributionFollowsTheEvidenceRange() {
        val f = fixture()
        val inRange = f.claim("In range", KnowledgeTier.T5_OOS_VALIDATED, evidence())
        val noRange = f.claim("No recorded range", KnowledgeTier.T5_OOS_VALIDATED, null)
        assertFalse(OutOfDistribution.check(ctx(), inRange).outOfDistribution)
        assertTrue(OutOfDistribution.check(ctx(regime = RegimeLabel.HIGH_VOLATILITY), inRange).reasons.first().contains("not in the claim's evidence"))
        assertTrue(OutOfDistribution.check(ctx(vol = 95.0), inRange).reasons.first().contains("outside the evidence interval 20–80"))
        assertTrue(OutOfDistribution.check(ctx(vol = null), inRange).outOfDistribution)
        assertTrue(OutOfDistribution.check(ctx(instrument = "BTCUSD", assetClass = AssetClass.CRYPTO), inRange).reasons.first().contains("Instrument class CRYPTO"))
        assertTrue(OutOfDistribution.check(ctx(regime = RegimeLabel.UNKNOWN), inRange).outOfDistribution)
        val other = OutOfDistribution.check(ctx(instrument = "GBPUSD"), inRange)
        assertFalse(other.outOfDistribution)
        assertTrue(other.reasons.single().contains("Different instrument"))
        assertTrue(OutOfDistribution.check(ctx(), noRange).reasons.first().contains("Evidence range not recorded"))
    }

    @Test
    fun applicableReturnsRankedT4ToT6ClaimsWithoutInvalidatedOnes() {
        val f = fixture()
        val t3 = f.claim("Hypothesis only", KnowledgeTier.T3_RESEARCH_HYPOTHESIS, evidence())
        val t4 = f.claim("Backtest result", KnowledgeTier.T4_BACKTEST_RESULT, evidence(sessions = emptyList()))
        val t5 = f.claim("OOS validated", KnowledgeTier.T5_OOS_VALIDATED, evidence())
        val t5Other = f.claim("Other pair", KnowledgeTier.T5_OOS_VALIDATED, evidence(instrument = "GBPUSD"), symbol = "GBPUSD")
        val gone = f.claim("Invalidated", KnowledgeTier.T5_OOS_VALIDATED, evidence())
        f.ledger.invalidate(gone.id, "Data error found", listOf("audit:a-1"))
        val unrelated = f.claim("Crypto daily", KnowledgeTier.T5_OOS_VALIDATED, evidence(instrument = "BTCUSD", assetClass = AssetClass.CRYPTO, timeframe = "1D", regimes = mapOf(RegimeLabel.RANGE to 5), volMin = null, volMax = null, sessions = emptyList()), symbol = "BTCUSD", timeframe = "1D")

        val result = f.service.applicable(ctx(), limit = 10)
        val ids = result.map { it.claimId }
        // t4 = 0.90 (no session match); t5Other = 0.85 (same FX class, not the same symbol).
        assertEquals(listOf(t5.id, t4.id, t5Other.id), ids)
        assertFalse(t3.id in ids)
        assertFalse(gone.id in ids)
        assertFalse(unrelated.id in ids) // similarity 0: nothing in common
        assertTrue(result.zipWithNext().all { (a, b) -> a.similarity >= b.similarity })
        assertTrue(result.all { it.tier.level in 4..6 })
        assertEquals(40, result.first().sampleSizeInSimilarContexts)
        assertEquals(listOf(t5.id), f.service.applicable(ctx(), limit = 1).map { it.claimId })
        assertTrue(f.service.applicable(ctx(instrument = "USDJPY", assetClass = AssetClass.EQUITY, timeframe = "4H", regime = RegimeLabel.UNKNOWN, vol = null, session = null)).isEmpty())
    }

    @Test
    fun observationsAppendT7EvidenceAndNeverChangeTier() {
        val file = File(tempDir(), "research_memory.json")
        val f = fixture(file)
        val t5 = f.claim("London breakouts hold", KnowledgeTier.T5_OOS_VALIDATED, evidence())
        val t4 = f.claim("Backtest only", KnowledgeTier.T4_BACKTEST_RESULT, evidence())
        val transitions = t5.transitions
        listOf(ObservationOutcome.SUPPORTS, ObservationOutcome.CONTRADICTS, ObservationOutcome.NEUTRAL).forEachIndexed { i, o ->
            val r = f.service.recordObservation(t5.id, ObservationReport(ctx(), o, "replay:bar-$i", now + i))
            assertTrue(r is ObservationResult.Recorded)
        }
        val after = f.store.findById(t5.id)!!
        assertEquals(KnowledgeTier.T5_OOS_VALIDATED, after.tier)
        assertEquals(transitions, after.transitions)
        assertEquals(listOf(ObservationOutcome.SUPPORTS, ObservationOutcome.CONTRADICTS, ObservationOutcome.NEUTRAL), after.observations.map { it.effectiveOutcome })
        assertTrue(after.observations.all { it.contextHash == ctx().canonicalHash() && it.context == ctx() })
        assertTrue(KnowledgeChain.verify(after.id, after.transitions, after.invalidations, after.observations).isEmpty())

        val dup = f.service.recordObservation(t5.id, ObservationReport(ctx(), ObservationOutcome.SUPPORTS, "replay:bar-0", now + 99))
        assertTrue(dup is ObservationResult.Duplicate)
        assertEquals(3, f.store.findById(t5.id)!!.observations.size)
        assertEquals(KnowledgeLedger.OBSERVATION_REQUIRES_T5, (f.service.recordObservation(t4.id, ObservationReport(ctx(), ObservationOutcome.SUPPORTS, "replay:x", now)) as ObservationResult.Rejected).code)
        assertEquals(KnowledgeTier.T4_BACKTEST_RESULT, f.store.findById(t4.id)!!.tier)
        assertEquals(KnowledgeLedger.EVIDENCE_REQUIRED, (f.service.recordObservation(t5.id, ObservationReport(ctx(), ObservationOutcome.SUPPORTS, " ", now)) as ObservationResult.Rejected).code)

        // Persisted and reloaded: the schema-3 fields survive and the chain still verifies.
        val reloaded = ResearchMemoryStore(file, { now })
        assertNull(reloaded.lastLoadWarning)
        assertEquals(after.observations, reloaded.findById(t5.id)!!.observations)
        assertTrue(reloaded.verifyIntegrity().isEmpty())
    }

    @Test
    fun contradictionsSuggestRevalidationWithoutEditingTier() {
        val f = fixture()
        val t5 = f.claim("Range fades", KnowledgeTier.T5_OOS_VALIDATED, evidence())
        f.service.recordObservation(t5.id, ObservationReport(ctx(), ObservationOutcome.SUPPORTS, "replay:s", now))
        repeat(2) { f.service.recordObservation(t5.id, ObservationReport(ctx(), ObservationOutcome.CONTRADICTS, "replay:c$it", now + it)) }
        repeat(3) { f.service.recordObservation(t5.id, ObservationReport(ctx(), ObservationOutcome.NEUTRAL, "replay:n$it", now + it)) }
        assertEquals(ClaimReviewFlag.NONE, f.service.reviewFlag(t5.id))
        f.service.recordObservation(t5.id, ObservationReport(ctx(), ObservationOutcome.CONTRADICTS, "replay:c2", now + 9))
        assertEquals(ClaimReviewFlag.REVALIDATION_SUGGESTED, f.service.reviewFlag(t5.id))
        val e = f.store.findById(t5.id)!!
        assertEquals(KnowledgeTier.T5_OOS_VALIDATED, e.tier)
        assertEquals(t5.transitions, e.transitions)
        assertFalse(e.isInvalidated)
        val hit = f.service.applicable(ctx()).single()
        assertTrue(hit.revalidationSuggested)
        assertTrue(hit.reasons.any { it.startsWith("Revalidation suggested") })
    }

    @Test
    fun degradedQualityAndSyntheticFeedsAreFlaggedNotHidden() {
        val f = fixture()
        f.claim("Trend persistence", KnowledgeTier.T5_OOS_VALIDATED, evidence())
        val degraded = f.service.applicable(ctx(quality = DataQualityState.GAP_DETECTED)).single()
        assertTrue(degraded.dataQualityFlagged)
        assertEquals(1.0, degraded.similarity, 0.0)
        assertTrue(degraded.reasons.any { it.contains("GAP_DETECTED") && it.contains("flagged") })
        val synthetic = f.service.applicable(ctx(quality = DataQualityState.SYNTHETIC, feed = DataFeedMode.SYNTHETIC)).single()
        assertTrue(synthetic.syntheticContext)
        assertFalse(synthetic.dataQualityFlagged)
        assertTrue(synthetic.reasons.any { it.startsWith("Synthetic context") })
        // A streaming feed needs no code change on the knowledge side.
        assertEquals(1, f.service.applicable(ctx(feed = DataFeedMode.STREAMING)).size)
    }

    @Test
    fun schemaTwoFileMigratesWithoutChangingEntriesOrHashes() {
        val dir = tempDir()
        val built = fixture()
        val t5 = built.claim("Legacy observed claim", KnowledgeTier.T5_OOS_VALIDATED, null)
        built.ledger.attachObservation(t5.id, "Seen in replay", true, listOf("replay:legacy"))
        val legacy = built.store.all()
        assertNull(legacy.single().observations.single().outcome)
        val file = File(dir, "research_memory.json")
        P23JsonStore(file, ResearchMemoryFile.serializer(), schemaVersion = 1, nowMs = { now }).save(ResearchMemoryFile(legacy, emptyList(), 2))
        val original = file.readBytes()

        val store = ResearchMemoryStore(file, { now })
        val report = assertNotNullAnd(store.lastMigration)
        assertEquals(2, report.fromVersion)
        assertEquals(KnowledgeMigration.CURRENT_SCHEMA, report.toVersion)
        assertTrue(report.ok)
        assertEquals(legacy, store.all())
        assertEquals(ObservationOutcome.SUPPORTS, store.all().single().observations.single().effectiveOutcome)
        assertTrue(store.verifyIntegrity().isEmpty())
        assertTrue(original.contentEquals(File(dir, "research_memory.json.v2-before-v${KnowledgeMigration.CURRENT_SCHEMA}").readBytes()))
        assertTrue(file.readText().contains("\"schemaVersion\":${KnowledgeMigration.CURRENT_SCHEMA}"))
        assertNull(ResearchMemoryStore(file, { now + 1 }).lastMigration)
    }

    private fun <T> assertNotNullAnd(v: T?): T { assertNotNull(v); return v!! }

    @Test
    fun replayQueriesEveryBarPointInTimeAndRecordsObservations() {
        val series = P23TestFixtures.syntheticSeries(count = 400)
        val labels = RegimeModels.DEFAULT.classifyAll(series.candles)
        val evidenceRegimes = labels.subList(30, 200).filter { it != RegimeLabel.UNKNOWN }.groupingBy { it }.eachCount()
        val f = fixture()
        val claim = f.claim("Synthetic replay claim", KnowledgeTier.T5_OOS_VALIDATED, evidence(regimes = evidenceRegimes, volMin = 0.0, volMax = 100.0, sessions = emptyList()))
        var inDistribution = 0
        var recorded = 0
        for (i in 200 until 399 step 7) {
            val context = MarketContextFingerprints.forBar(series, i, DataQualityState.SYNTHETIC, AssetClass.FX)
            // Point-in-time: the fingerprint at bar i is the same when later bars do not exist.
            assertEquals(context, MarketContextFingerprints.forBar(series.copy(candles = series.candles.subList(0, i + 1)), i, DataQualityState.SYNTHETIC, AssetClass.FX))
            val hits: List<ApplicableKnowledge> = f.service.applicable(context)
            val hit = hits.single()
            assertEquals(claim.id, hit.claimId)
            assertTrue(hit.syntheticContext)
            assertEquals(context.regime !in evidenceRegimes.keys, hit.outOfDistribution)
            if (!hit.outOfDistribution) inDistribution++
            val next = series.candles[i + 1]
            val outcome = if (next.close > series.candles[i].close) ObservationOutcome.SUPPORTS else ObservationOutcome.CONTRADICTS
            if (f.service.recordObservation(claim.id, ObservationReport(context, outcome, "replay:${series.symbol}:$i", next.openTimeEpochMs)) is ObservationResult.Recorded) recorded++
        }
        assertTrue("some replayed bars fall inside the evidence regimes", inDistribution > 0)
        val e = f.store.findById(claim.id)!!
        assertEquals(recorded, e.observations.size)
        assertEquals(KnowledgeTier.T5_OOS_VALIDATED, e.tier)
        assertEquals(claim.transitions, e.transitions)
    }

    @Test
    fun riskVerdictIsIdenticalWithAndWithoutApplicableKnowledge() {
        val series = P23TestFixtures.syntheticSeries(count = 260)
        fun run(knowledge: KnowledgeApplicabilityService?) = run {
            val facade = P23Facade(filesDir = File(tempDir(), "f"), nowMs = { now }, persist = false, syntheticSeries = { _, tf, limit -> P23TestFixtures.syntheticSeries(timeframe = tf, count = limit).candles })
            facade.toolBackend.currentSeries = { series }
            MasterTraderOrchestrator(facade, AutonomousOrchestrator(clock = { now }), { now }, paperTradingEnabled = { true }, criticGateEnabled = false, knowledge = knowledge)
                .runCycle(series, "Risk invariance")
        }
        val f = fixture()
        f.claim("EURUSD hourly trend persistence", KnowledgeTier.T5_OOS_VALIDATED, null, symbol = "EURUSD", timeframe = "1H")
        val failing = object : KnowledgeApplicabilityService {
            override fun applicable(context: MarketContextFingerprint, limit: Int): List<ApplicableKnowledge> = error("store offline")
            override fun recordObservation(claimId: String, observation: ObservationReport): ObservationResult = error("store offline")
            override fun reviewFlag(claimId: String): ClaimReviewFlag = ClaimReviewFlag.NONE
        }
        val without = run(null)
        val with = run(f.service)
        val broken = run(failing)
        assertEquals("NOT_CONNECTED", without.knowledgeStatus)
        assertEquals("CITED", with.knowledgeStatus)
        assertEquals("UNAVAILABLE", broken.knowledgeStatus)
        assertTrue(with.knowledgeCitations.single().contains(ContextSimilarity.LABEL))
        assertTrue(with.knowledgeCitations.single().contains("OUT OF DISTRIBUTION")) // no evidence range recorded
        listOf(with, broken).forEach { r ->
            assertEquals(without.risk, r.risk)
            assertEquals(without.action, r.action)
            assertEquals(without.actionReason, r.actionReason)
        }
    }

    @Test
    fun similarityIsNeverPresentedAsAProbability() {
        val banned = Regex("probab|confidence of profit|chance of profit|win rate", RegexOption.IGNORE_CASE)
        val f = fixture()
        val t5 = f.claim("Trend persistence", KnowledgeTier.T5_OOS_VALIDATED, null)
        f.service.recordObservation(t5.id, ObservationReport(ctx(), ObservationOutcome.NEUTRAL, "replay:1", now))
        val texts = (f.service.applicable(ctx(quality = DataQualityState.STALE, feed = DataFeedMode.SYNTHETIC)).flatMap { it.reasons } + f.store.findById(t5.id)!!.observations.map { it.text })
        assertTrue(texts.isNotEmpty())
        texts.forEach { assertFalse(it, banned.containsMatchIn(it)) }

        // Source and resource strings: no literal that mentions similarity may call it a probability.
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() }
        val literal = Regex("\"([^\"\\\\]|\\\\.)*\"")
        val offenders = root.walkTopDown()
            .onEnter { it.name != "build" && it.name != ".git" && it.name != "test" && it.name != "androidTest" }
            .filter { it.isFile && (it.extension == "kt" || (it.extension == "xml" && it.path.contains("/res/values"))) }
            .flatMap { file -> file.readLines().mapIndexedNotNull { i, line -> "${file.relativeTo(root)}:${i + 1}".takeIf { _ ->
                val strings = if (file.extension == "kt") literal.findAll(line).map { it.value }.toList() else listOf(line)
                strings.any { s -> s.contains("similarity", ignoreCase = true) && banned.containsMatchIn(s) && !Regex("not a probab|never a probab", RegexOption.IGNORE_CASE).containsMatchIn(s) }
            } } }
            .toList()
        assertTrue(offenders.joinToString(), offenders.isEmpty())
    }

    @Test
    fun applicabilityBenchmarkTenThousandClaims() {
        assumeTrue("Opt-in benchmark: set FOT_BENCHMARK=1", System.getenv("FOT_BENCHMARK") == "1")
        val f = fixture()
        val regimes = RegimeLabel.entries.filter { it != RegimeLabel.UNKNOWN }
        val symbols = listOf("EURUSD", "GBPUSD", "USDJPY", "XAUUSD", "BTCUSD")
        repeat(10_000) { i ->
            val symbol = symbols[i % symbols.size]
            val ec = evidence(
                instrument = symbol, assetClass = if (symbol == "BTCUSD") AssetClass.CRYPTO else AssetClass.FX, timeframe = if (i % 3 == 0) "4H" else "1H",
                regimes = mapOf(regimes[i % regimes.size] to 10 + i % 40), volMin = (i % 50).toDouble(), volMax = (i % 50 + 30).toDouble(),
            )
            f.claim("Claim $i", if (i % 4 == 0) KnowledgeTier.T5_OOS_VALIDATED else KnowledgeTier.T4_BACKTEST_RESULT, ec, symbol = symbol)
        }
        val q = ctx()
        repeat(5) { f.service.applicable(q, 10) }
        val times = (1..21).map { val t = System.nanoTime(); f.service.applicable(q, 10); (System.nanoTime() - t) / 1_000_000.0 }.sorted()
        println("R06 applicable(limit = 10) over 10,000 claims (JVM): median ${"%.2f".format(Locale.ROOT, times[10])} ms, max ${"%.2f".format(Locale.ROOT, times.last())} ms")
        assertTrue("median ${times[10]} ms exceeds the 20 ms JVM budget", times[10] <= 20.0)
    }

    /** The strength of the moves is asked for every trade, so it reads only the bars that it compares. */
    @Test
    fun theStrengthOfTheMovesReadsNoBarBeforeItsHistory() {
        val candles = P23TestFixtures.syntheticSeries(count = 1_500).candles
        val reach = MarketContextFingerprints.VOLATILITY_LOOKBACK + MarketContextFingerprints.VOLATILITY_WINDOW
        for (i in reach + 1 until candles.size step 37) {
            val all = MarketContextFingerprints.volatilityPercentile(candles, i)
            assertNotNull(all)
            assertEquals(all, MarketContextFingerprints.volatilityPercentile(candles.subList(i - reach, i + 1), reach))
        }
        val early = 2 * MarketContextFingerprints.VOLATILITY_WINDOW
        assertNull(MarketContextFingerprints.volatilityPercentile(candles, early - 1))
        assertNotNull(MarketContextFingerprints.volatilityPercentile(candles, early))
    }
}
