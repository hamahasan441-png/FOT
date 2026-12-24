package com.fot.core.p23.agent.knowledge

import com.fot.core.autonomous.regime.RegimeLabel
import com.fot.core.model.AssetClass
import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.agent.ResearchMemoryEntry
import com.fot.core.p23.agent.ResearchMemoryStore
import com.fot.core.p23.marketdata.DataFeedMode
import com.fot.core.p23.marketdata.DataQualityState
import kotlin.math.ln

enum class KnowledgeOrigin(val label: String) { OWN_RESEARCH("Own research"), BUILT_IN("Built in"), IMPORTED("Imported") }

/** What a claim says about the thing it tested. */
enum class ClaimStance {
    ACCEPTED, REJECTED, INCONCLUSIVE;

    companion object {
        fun of(category: ResearchMemoryCategory): ClaimStance = when (category) {
            ResearchMemoryCategory.VERIFIED_FINDING, ResearchMemoryCategory.REGIME_SPECIFIC_FINDING -> ACCEPTED
            ResearchMemoryCategory.REJECTED_HYPOTHESIS, ResearchMemoryCategory.FAILED_EXPERIMENT -> REJECTED
            else -> INCONCLUSIVE
        }
    }
}

data class KnowledgeQuery(
    val text: String = "",
    val subjects: Set<KnowledgeSubject> = emptySet(),
    val instrument: String = "",
    val assetClass: AssetClass = AssetClass.UNKNOWN,
    val timeframe: String = "",
    val regime: RegimeLabel = RegimeLabel.UNKNOWN,
    /** Leaves out what could not be known at this time; null = now. */
    val asOfMs: Long? = null,
    val limit: Int = 10,
)

/** One result. [score] orders results; it is not a probability and not a chance of profit. */
data class KnowledgeHit(
    val ref: String,
    val origin: KnowledgeOrigin,
    val subject: KnowledgeSubject,
    val title: String,
    val text: String,
    val evidence: String,
    val score: Double,
    val sources: List<String>,
    val limits: String,
    val availableFromMs: Long,
    /** Entries with the opposite result. */
    val contradictedBy: List<String>,
    /** The same result again on the same data. It is not further evidence. */
    val repeats: Int,
    /** FOT's own results about what this item describes. */
    val ownResults: List<String>,
    val warnings: List<String>,
)

/** [hidden] counts what matched but was left out, by reason. */
data class KnowledgeSearchResult(val hits: List<KnowledgeHit>, val matching: Int, val hidden: Map<String, Int>)

data class KnowledgeBrief(val text: String, val refs: List<String>)

/** One thing that a pack or own research says. [repeats] counts further entries that say the same about the same data. */
class KnownThing(val ref: String, val title: String, val text: String, val evidence: String, /** It says that something does not hold. */ val negative: Boolean, val repeats: Int)

/**
 * One search over the claims of the knowledge ledger and the knowledge packs. It runs on the device
 * and trains nothing.
 *
 * score = relevance · (0.4 + 0.6 · evidence) · (0.5 + 0.5 · fit)
 * - relevance: BM25 of the words, divided by the best match;
 * - evidence: the weight of the tier or grade, 0.1 for synthetic data, half when the evidence is older than [MAX_AGE_MS];
 * - fit: instrument, timeframe and regime as in [ContextSimilarity]; for a pack 1 in its market, 0.75 in general, 0.25 elsewhere.
 */
class KnowledgeVault(
    private val memory: ResearchMemoryStore,
    val packs: KnowledgePackStore,
    private val nowMs: () -> Long,
) {
    private class Doc(
        val ref: String, val origin: KnowledgeOrigin, val subject: KnowledgeSubject, val title: String, val text: String, val evidence: String,
        val weight: Double, val sources: List<String>, val limits: String, val availableFromMs: Long, val expiresAtMs: Long?,
        /** Equal for entries that say the same. */
        val group: String,
        val claim: ResearchMemoryEntry? = null, val synthetic: Boolean = false, val item: KnowledgeItem? = null, val name: String = ref,
        extra: List<String> = emptyList(),
    ) {
        val terms: Map<String, Int> = (words(title) + words(title) + words(text) + words(limits) + sources.flatMap(::words) + extra.flatMap(::words)).groupingBy { it }.eachCount()
        val length = terms.values.sum()
        val stance = when {
            claim == null || synthetic -> ClaimStance.INCONCLUSIVE
            claim.tier == KnowledgeTier.T2_STATISTICAL_DISCOVERY && claim.category == ResearchMemoryCategory.UNTESTED_ASSUMPTION -> ClaimStance.ACCEPTED
            else -> ClaimStance.of(claim.category)
        }
        /** Claims with the same subject of test can support or contradict each other. */
        val tested = claim?.takeIf { it.strategyVersion.isNotBlank() }?.let { "${it.strategyVersion}|${it.symbol.uppercase()}|${it.timeframe}" }
    }

    private class Index(val key: Pair<Int, Int>, val docs: List<Doc>) {
        val averageLength = docs.map { it.length }.average().takeIf { it > 0 } ?: 1.0
        private val frequency = HashMap<String, Int>().also { f -> docs.forEach { d -> d.terms.keys.forEach { f.merge(it, 1, Int::plus) } } }
        fun idf(term: String): Double = (frequency[term] ?: 0).let { n -> ln(1 + (docs.size - n + 0.5) / (n + 0.5)) }
    }

    private var index: Index? = null

    private fun index(): Index {
        val key = memory.revision to packs.revision
        index?.takeIf { it.key == key }?.let { return it }
        val synthetic = memory.cards().filter { it.syntheticResearchOnly }.mapTo(HashSet()) { it.runId }
        val own = memory.all().map { ownDoc(it, it.runId in synthetic || it.ledgerNote.contains(KnowledgeLedger.SYNTHETIC_NOTE)) }
        val items = packs.active().flatMap { pack -> pack.items.map { packDoc(pack, it) } }
        return Index(key, own + items).also { index = it }
    }

    /** All of it, every thing once, the newest first. What was taken back is left out. */
    @Synchronized
    fun everything(): List<KnownThing> = index().docs.filter { it.claim?.isInvalidated != true }.groupBy { it.group }.values.map { same ->
        val d = same.maxBy { it.availableFromMs }
        d.availableFromMs to KnownThing(d.ref, d.title, d.text, d.evidence, d.subject == KnowledgeSubject.NEGATIVE || d.stance == ClaimStance.REJECTED, same.size - 1)
    }.sortedByDescending { it.first }.map { it.second }

    private fun ownDoc(e: ResearchMemoryEntry, synthetic: Boolean): Doc {
        val said = words(e.statement).filterNot { it.length >= 8 && it.any(Char::isDigit) }.joinToString(" ")
        val availableFrom = e.evidenceContext?.dataToMs ?: e.recordedAtMs
        return Doc(
            ref = "claim:${e.id}", origin = KnowledgeOrigin.OWN_RESEARCH, subject = subjectOf(e),
            title = listOf(e.category.label.lowercase().replaceFirstChar(Char::uppercase), e.symbol, e.timeframe).filter { it.isNotBlank() }.joinToString(" "),
            text = e.statement, evidence = e.tier?.displayName ?: "No tier", weight = if (synthetic) 0.1 else e.tier?.searchWeight ?: 0.3,
            sources = e.evidenceRefs, limits = e.limitations.joinToString(" "), availableFromMs = availableFrom, expiresAtMs = null,
            group = listOf(e.category.name, e.strategyVersion, e.symbol.uppercase(), e.timeframe, e.regime, e.datasetFingerprint, e.datasetIds.sorted().joinToString(","), said).joinToString("|"),
            claim = e, synthetic = synthetic, extra = listOf(e.regime, e.strategyVersion, e.symbol),
        )
    }

    private fun packDoc(pack: KnowledgePack, item: KnowledgeItem) = Doc(
        ref = pack.ref(item), origin = if (pack.id == packs.builtIn.id) KnowledgeOrigin.BUILT_IN else KnowledgeOrigin.IMPORTED, subject = item.subject,
        title = item.title, text = item.text, evidence = item.evidence.label, weight = item.evidence.weight, sources = item.references + "${pack.title} ${pack.version} (${pack.licence})",
        limits = item.limits, availableFromMs = checkNotNull(KnowledgePack.dayMs(item.availableFrom)), expiresAtMs = item.expires?.let { checkNotNull(KnowledgePack.dayMs(it)) + DAY_MS },
        group = words(item.text).joinToString(" "), item = item, name = "${pack.id}#${item.id}", extra = item.tags + item.about + item.subject.label,
    )

    @Synchronized
    fun search(query: KnowledgeQuery): KnowledgeSearchResult {
        val index = index()
        val asOf = query.asOfMs ?: nowMs()
        val hidden = LinkedHashMap<String, Int>()
        val words = words(query.text).distinct().map { w -> SYNONYMS[w] ?: setOf(w) }.distinct()
        fun relevance(d: Doc) = words.sumOf { alternatives ->
            alternatives.maxOf { w ->
                val n = d.terms[w] ?: 0
                if (n == 0) 0.0 else index.idf(w) * n * (K + 1) / (n + K * (1 - B + B * d.length / index.averageLength))
            }
        }
        val known = index.docs.filter { reasonToHide(it, query, asOf) == null }
        val scored = index.docs.mapNotNull { d ->
            if (query.subjects.isNotEmpty() && d.subject !in query.subjects) return@mapNotNull null
            val r = if (words.isEmpty()) 1.0 else relevance(d)
            if (r <= 0.0) return@mapNotNull null
            reasonToHide(d, query, asOf)?.let { hidden.merge(it, 1, Int::plus); return@mapNotNull null }
            d to r
        }
        val best = scored.maxOfOrNull { it.second } ?: 1.0
        val ranked = scored.map { (d, r) -> d to r / best * (0.4 + 0.6 * weight(d, asOf)) * (0.5 + 0.5 * fit(d, query)) }
            .groupBy { it.first.group }.values
            .map { same -> same.maxWith(compareBy({ it.second }, { it.first.availableFromMs }, { it.first.ref })) to same.size - 1 }
            .sortedWith(compareByDescending<Pair<Pair<Doc, Double>, Int>> { it.first.second }.thenByDescending { it.first.first.availableFromMs }.thenBy { it.first.first.ref })
        val hits = ranked.take(query.limit.coerceIn(1, 50)).map { (found, repeats) -> hit(found.first, found.second, repeats, known, query, asOf) }
        return KnowledgeSearchResult(hits, ranked.size, hidden)
    }

    private fun reasonToHide(d: Doc, query: KnowledgeQuery, asOf: Long): String? = when {
        d.availableFromMs > asOf -> LATER
        d.expiresAtMs != null && asOf >= d.expiresAtMs -> "expired"
        d.claim?.isInvalidated == true -> "invalidated"
        else -> null
    }

    private fun old(d: Doc, asOf: Long) = d.claim != null && d.claim.category !in LASTING && asOf - d.availableFromMs > MAX_AGE_MS

    private fun weight(d: Doc, asOf: Long) = if (old(d, asOf)) d.weight / 2 else d.weight

    /** Evidence of an item from another kind of market or timeframe is an idea to test, so it stays visible with a warning. */
    private fun otherMarket(item: KnowledgeItem, q: KnowledgeQuery) = q.assetClass != AssetClass.UNKNOWN && item.assetClasses.isNotEmpty() && q.assetClass !in item.assetClasses

    private fun otherTimeframe(item: KnowledgeItem, q: KnowledgeQuery) = q.timeframe.isNotBlank() && item.timeframes.isNotEmpty() && item.timeframes.none { it.equals(q.timeframe, true) }

    private fun fit(d: Doc, q: KnowledgeQuery): Double {
        if (d.claim == null) return when {
            otherMarket(d.item!!, q) || otherTimeframe(d.item, q) -> 0.25
            d.item.assetClasses.isEmpty() || q.assetClass == AssetClass.UNKNOWN -> 0.75
            else -> 1.0
        }
        val asked = buildSet {
            if (q.instrument.isNotBlank()) add("instrument")
            if (q.timeframe.isNotBlank()) add("timeframe")
            if (q.regime != RegimeLabel.UNKNOWN) add("regime")
        }
        if (asked.isEmpty()) return 0.75
        val context = MarketContextFingerprint(q.instrument, q.assetClass, q.timeframe, q.regime, null, null, DataQualityState.VALID, DataFeedMode.HISTORICAL, d.availableFromMs)
        val parts = ContextSimilarity.parts(context, ContextSimilarity.claimOf(d.claim))
        return asked.sumOf { ContextSimilarity.WEIGHTS.getValue(it) * parts.getValue(it) } / asked.sumOf { ContextSimilarity.WEIGHTS.getValue(it) }
    }

    private fun hit(d: Doc, score: Double, repeats: Int, known: List<Doc>, query: KnowledgeQuery, asOf: Long): KnowledgeHit {
        val opposite = known.filter { o ->
            o.group != d.group && when {
                d.item != null && o.item != null -> d.name in o.item.contradicts || o.name in d.item.contradicts
                d.tested != null && d.tested == o.tested -> setOf(d.stance, o.stance) == setOf(ClaimStance.ACCEPTED, ClaimStance.REJECTED)
                else -> false
            }
        }
        val own = if (d.item == null) emptyList() else known.filter { o ->
            o.claim != null && !o.synthetic && d.item.about.any { about ->
                val id = about.substringAfter(':')
                o.claim.strategyVersion == about || (about.startsWith("strategy:") && (o.claim.strategyVersion == id || o.claim.strategyVersion.startsWith("$id@")))
            }
        }.distinctBy { it.group }.sortedByDescending { it.availableFromMs }.take(3)
        val warnings = buildList {
            if (d.item != null && otherMarket(d.item, query)) add("The evidence is from another market: ${d.item.assetClasses.joinToString { it.name }}.")
            if (d.item != null && otherTimeframe(d.item, query)) add("The evidence is from another timeframe: ${d.item.timeframes.joinToString()}.")
            if (d.synthetic) add("Synthetic data: says nothing about a market.")
            if (old(d, asOf)) add("The evidence is older than a year.")
            if (opposite.isNotEmpty()) add("Contradicted by ${opposite.size} ${if (opposite.size == 1) "entry" else "entries"}.")
            d.claim?.observations?.let { seen ->
                val against = seen.count { it.effectiveOutcome == ObservationOutcome.CONTRADICTS }
                if (against > seen.count { it.effectiveOutcome == ObservationOutcome.SUPPORTS }) add("$against later observations contradict it.")
            }
        }
        return KnowledgeHit(
            ref = d.ref, origin = d.origin, subject = d.subject, title = d.title, text = d.text, evidence = d.evidence, score = score, sources = d.sources, limits = d.limits,
            availableFromMs = d.availableFromMs, contradictedBy = opposite.map { it.ref }.sorted().take(5), repeats = repeats,
            ownResults = own.map { "${it.ref}: ${it.stance.name.lowercase()}${listOf(it.claim!!.symbol, it.claim.timeframe).filter(String::isNotBlank).joinToString(" ", " on ").takeIf { s -> s != " on " }.orEmpty()}" },
            warnings = warnings,
        )
    }

    /**
     * Background for a language model: the pack of the app and the outcomes of own research. The text
     * of an imported pack stays on the device.
     */
    fun brief(query: KnowledgeQuery, maxChars: Int = BRIEF_CHARS): KnowledgeBrief {
        val lines = ArrayList<String>()
        val refs = ArrayList<String>()
        for (hit in search(query.copy(limit = 30)).hits) {
            val line = "- " + (shareable(hit) ?: continue)
            if (lines.sumOf { it.length + 1 } + line.length > maxChars) continue
            lines += line
            refs += hit.ref
        }
        return KnowledgeBrief(lines.joinToString("\n"), refs)
    }

    /** What of [hit] may be sent to an AI provider, or null. */
    fun shareable(hit: KnowledgeHit): String? = when (hit.origin) {
        KnowledgeOrigin.IMPORTED -> null
        KnowledgeOrigin.BUILT_IN -> "${hit.title}: ${hit.text} ${(listOf(hit.limits) + hit.warnings).filter { it.isNotBlank() }.joinToString(" ")}".trim()
        KnowledgeOrigin.OWN_RESEARCH -> memory.findById(hit.ref.removePrefix("claim:"))
            ?.takeIf { e -> hit.warnings.none { it.startsWith("Synthetic") } && e.strategyVersion.isNotBlank() }
            ?.let { e -> "Own result: ${e.strategyVersion.take(80)} on ${e.symbol} ${e.timeframe}: ${e.category.label.lowercase()}, ${hit.evidence.lowercase()}" }
    }

    companion object {
        const val BRIEF_CHARS = 900
        const val LATER = "not known at that time"
        private const val DAY_MS = 86_400_000L
        /** Own evidence about a market counts half after a year without a new test. */
        const val MAX_AGE_MS = 365 * DAY_MS
        private const val K = 1.2
        private const val B = 0.75
        private val LASTING = setOf(ResearchMemoryCategory.KNOWN_DATA_LIMITATION, ResearchMemoryCategory.STRATEGY_VERSION_HISTORY)

        fun subjectOf(e: ResearchMemoryEntry): KnowledgeSubject = e.subject ?: when (e.category) {
            ResearchMemoryCategory.REJECTED_HYPOTHESIS, ResearchMemoryCategory.FAILED_EXPERIMENT -> KnowledgeSubject.NEGATIVE
            ResearchMemoryCategory.VERIFIED_FINDING, ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT -> KnowledgeSubject.EVIDENCE
            ResearchMemoryCategory.REGIME_SPECIFIC_FINDING -> KnowledgeSubject.MARKET_BEHAVIOR
            ResearchMemoryCategory.KNOWN_DATA_LIMITATION -> KnowledgeSubject.MARKET
            ResearchMemoryCategory.UNTESTED_ASSUMPTION -> KnowledgeSubject.STRATEGY
            ResearchMemoryCategory.STRATEGY_VERSION_HISTORY -> KnowledgeSubject.EVOLUTION
        }

        /** Words with one meaning here, also as the owner writes them in Kurdish. */
        private val SYNONYMS: Map<String, Set<String>> = listOf(
            setOf("gold", "xauusd", "xau", "زێڕ"), setOf("silver", "xagusd", "xag", "زیو"), setOf("bitcoin", "btc", "btcusdt", "بیتکۆین"),
            setOf("volatility", "vol"), setOf("support", "پشتگیری"), setOf("resistance", "بەرگری"), setOf("volume", "قەبارە"), setOf("trend", "ڕەوت", "ترێند"),
            setOf("momentum", "مۆمێنتەم"), setOf("spread", "سپرێد"), setOf("break", "breakout", "شکاندن"), setOf("reversal", "reverse", "bounce", "گەڕانەوە"),
        ).flatMap { set -> set.map { it to set } }.toMap()

        private val SEPARATORS = Regex("[^\\p{L}\\p{N}]+")

        /** Lower-case words of at least two characters, with the plural s and Arabic letter variants removed. */
        internal fun words(text: String): List<String> = text.lowercase().replace("\u200c", "").replace('ي', 'ی').replace('ك', 'ک')
            .split(SEPARATORS).filter { it.length >= 2 }
            .map { if (it.length > 3 && it.endsWith("s") && !it.endsWith("ss") && !it.endsWith("us") && !it.endsWith("is")) it.dropLast(1) else it }
    }
}
