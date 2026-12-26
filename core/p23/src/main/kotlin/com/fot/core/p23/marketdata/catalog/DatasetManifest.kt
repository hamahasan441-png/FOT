package com.fot.core.p23.marketdata.catalog

import com.fot.core.model.AssetClass
import com.fot.core.model.FuturesState
import com.fot.core.model.OtherBar
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.CanonicalEventKind
import com.fot.core.p23.marketdata.SeriesQualityReport
import kotlinx.serialization.Serializable

/** Licence assertion recorded with every dataset. Stored as given; never interpreted as a permission. */
@Serializable
enum class DatasetLicence(val label: String) {
    USER_ASSERTED_LICENSED("Licensed (asserted by the owner)"),
    PUBLIC_TERMS("Public terms"),
    UNKNOWN("Licence unknown"),
}

/** What kind of instrument a dataset holds. Spot gold and COMEX gold futures are different instruments. */
@Serializable
enum class InstrumentType(val label: String) {
    SPOT("Spot"),
    FUTURES("Futures"),
    CFD("CFD"),
    PERPETUAL("Perpetual"),
    INDEX("Index"),
    EQUITY("Equity"),
    SYNTHETIC("Synthetic"),
    UNKNOWN("Unknown"),
}

/**
 * Corporate-action treatment of price data (Phase 04). Splits and dividends change the raw price;
 * a backtest must know whether the series was adjusted. NOT_APPLICABLE means the instrument has no
 * corporate actions (for example spot FX or crypto).
 */
@Serializable
enum class CorporateActionAdjustment(val label: String) {
    NOT_APPLICABLE("Not applicable (no corporate actions)"),
    UNADJUSTED("Unadjusted prices"),
    ADJUSTED("Adjusted prices"),
    UNKNOWN("Adjustment status unknown"),
}

/** What a dataset's volume column means (`07 §2.1`). */
@Serializable
enum class DatasetVolumeSemantics(val label: String) {
    EXCHANGE("Exchange-reported volume"),
    TICK_COUNT("Tick count (not traded volume)"),
    QUOTED("Quoted volume (offered, not traded)"),
    SYNTHETIC("Synthetic volume (not market volume)"),
    UNKNOWN("Volume of unknown meaning"),
    ABSENT("No volume in source"),
}

@Serializable
data class DatasetCapabilities(
    val hasVolume: Boolean,
    val hasAggressorSide: Boolean,
    val hasBookDepth: Boolean,
    val hasTradeIds: Boolean,
    val hasBidAskQuotes: Boolean,
)

/** Bar timeframe, or `null` for event-level (quote or trade) data. */
@Serializable
data class DatasetResolution(val timeframe: Timeframe?) {
    val label: String get() = timeframe?.label ?: "EVENT"
}

@Serializable
data class TimeRangeUtc(val firstEventMs: Long, val lastEventMs: Long)

/** One rejected input row; the first [DatasetManifest.MAX_ROW_ERRORS] are kept. */
@Serializable
data class RowError(val line: Long, val code: String, val message: String)

/** Provenance read from a Dukascopy `IngestManifest` sidecar, recorded as supplied (not re-verified). */
@Serializable
data class SourceManifestInfo(
    val provider: String,
    val licenseStatus: String,
    val status: String,
    val checksumSha256: String?,
    val rows: Long,
    val note: String = "Values copied from the ingestor manifest; the checksum covers the ingestor's normalized records and is not re-verified against this CSV.",
)

/** One session window in a recorded session calendar (minutes from exchange-local midnight). */
@Serializable
data class SessionWindowInfo(val openMinute: Int, val closeMinute: Int)

/** An early-close day recorded with a dataset's session calendar (`date` is ISO-8601 local date). */
@Serializable
data class SessionCalendarEarlyClose(val date: String, val sessions: List<SessionWindowInfo>)

/** Summary of the explicit exchange calendar that shaped a dataset's gap report (Phase 04). */
@Serializable
data class SessionCalendarInfo(
    val id: String,
    val timeZone: String,
    val sessions: List<SessionWindowInfo>,
    val tradingDays: List<String>,
    val holidaySource: String,
    val holidays: List<String> = emptyList(),
    val earlyCloses: List<SessionCalendarEarlyClose> = emptyList(),
)

/**
 * Immutable record of one imported dataset (V5 H01, `07 §2.1`). Content-addressed: the same
 * normalized records for the same instrument and resolution always get the same [datasetId].
 */
@Serializable
data class DatasetManifest(
    val datasetId: String,
    val fingerprint: String,
    val source: String,
    val licence: DatasetLicence,
    val licenceText: String,
    val instrument: String,
    val assetClass: AssetClass,
    val venue: String,
    val eventKinds: Set<CanonicalEventKind>,
    val resolution: DatasetResolution,
    val timeRangeUtc: TimeRangeUtc,
    val timezoneOfSession: String,
    val volumeSemantics: DatasetVolumeSemantics,
    val capabilities: DatasetCapabilities,
    val qualityReport: SeriesQualityReport,
    val recordCount: Long,
    val rejectedRowCount: Long,
    val rowErrorsSample: List<RowError>,
    val ignoredColumns: List<String>,
    val sourceManifest: SourceManifestInfo? = null,
    val ingestorVersion: String,
    val importedAtUtc: Long,
    val isSynthetic: Boolean,
    val schemaVersion: Int = SCHEMA_VERSION,
    /** Added in Phase 04 with a default so existing manifests decode unchanged. */
    val instrumentType: InstrumentType = InstrumentType.UNKNOWN,
    /** Source revision supplied by the owner (file revision, upstream commit, export id); null when unknown. */
    val sourceRevision: String? = null,
    /** Corporate-action treatment of the prices (Phase 04); additive field with a default. */
    val corporateActionAdjustment: CorporateActionAdjustment = CorporateActionAdjustment.UNKNOWN,
    /** Explicit exchange session calendar used for gap detection, or null when none was applied. */
    val sessionCalendar: SessionCalendarInfo? = null,
    /** When the records could be known; null when the source states no availability time. */
    val availability: DatasetAvailability? = null,
    /** Traded value and taker buy volume of the bars; null when the source gives neither. */
    val tradeDetail: DatasetTradeDetail? = null,
    /** Mean of ask minus bid over the quotes of the source, in price units; null when it states no quotes. */
    val averageSpread: Double? = null,
    /** Funding and positions of a perpetual future; null when the source states neither. */
    val futuresDetail: DatasetFuturesDetail? = null,
    /** The market that stands beside this one in every bar; null for a dataset of one market. */
    val other: DatasetOther? = null,
) {
    /** Visible flag for datasets whose licence is unknown (findings are capped at tier 4 by R03). */
    val licenceWarning: String?
        get() = if (licence == DatasetLicence.UNKNOWN) LICENCE_UNKNOWN_FLAG else null

    /** Where the prices come from, with the market beside them. */
    val from: String get() = source + other?.let { ", with ${it.instrument} beside it" }.orEmpty()

    /** [averageSpread] when it can be charged. */
    val spreadStep: Double? get() = averageSpread?.takeIf { it.isFinite() && it > 0.0 }

    companion object {
        const val SCHEMA_VERSION = 1
        const val MAX_ROW_ERRORS = 100
        const val INGESTOR_VERSION = "fot-csv-importer-1.1.0"
        const val LICENCE_UNKNOWN_FLAG = "Licence unknown: findings capped at tier 4"
        private val ID_PATTERN = Regex("^ds-[0-9a-f]{16,64}$")

        /** Dataset IDs are validated before any file access (no path traversal). */
        fun isValidId(id: String): Boolean = ID_PATTERN.matches(id)
    }
}

/** Result of an import. Failures write nothing to the catalog. */
sealed interface ImportResult {
    /**
     * [provenanceDifferences] is non-empty only when [deduplicated]: the stored dataset keeps its first
     * provenance, and every fact the new import states differently is listed here and in the catalog
     * audit log, so a second source revision is never absorbed silently.
     */
    data class Success(
        val manifest: DatasetManifest,
        val deduplicated: Boolean,
        val provenanceDifferences: List<ProvenanceDifference> = emptyList(),
    ) : ImportResult
    data class Rejected(val code: String, val message: String, val rowErrors: List<RowError> = emptyList()) : ImportResult
}

/** One normalized record. Missing fields stay null; nothing is filled in. */
data class DatasetRecord(
    val timestampMs: Long,
    val open: Double? = null,
    val high: Double? = null,
    val low: Double? = null,
    val close: Double? = null,
    val volume: Double? = null,
    val bid: Double? = null,
    val ask: Double? = null,
    val price: Double? = null,
    val size: Double? = null,
    val side: String? = null,
    /** Earliest time the record could be known to a decision (Phase 04); null when the source gives none. */
    val availableAtMs: Long? = null,
    /** Traded value of a bar in the quote currency. */
    val turnover: Double? = null,
    /** Part of the volume of a bar that was bought by the side that took liquidity. */
    val takerBuyVolume: Double? = null,
    /** Funding and positions of a perpetual future, as they were known at the close of the bar. */
    val futures: FuturesState? = null,
    /** The bar of the market beside this one, over the same time. */
    val other: OtherBar? = null,
) {
    val hasOhlc: Boolean get() = open != null && high != null && low != null && close != null
}
