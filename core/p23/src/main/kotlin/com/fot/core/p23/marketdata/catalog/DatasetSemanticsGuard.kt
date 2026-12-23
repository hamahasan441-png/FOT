package com.fot.core.p23.marketdata.catalog

import com.fot.core.model.AssetClass
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Phase 04 instrument, venue and volume-meaning guard for dataset imports.
 *
 * The guard refuses metadata that would let two different instruments look like one dataset:
 * spot gold (XAU/USD) and COMEX gold futures (GC) are not the same instrument, and spot FX or
 * spot metals have no central exchange-reported volume. Only explicit rules are applied. Unknown
 * venues are never guessed, and no rule claims to be a complete exchange catalogue.
 */
object DatasetSemanticsGuard {
    const val MISSING_METADATA = "MISSING_METADATA"
    const val INVALID_TIMEZONE = "INVALID_TIMEZONE"
    const val INVALID_SOURCE_REVISION = "INVALID_SOURCE_REVISION"
    const val MAX_SOURCE_REVISION_CHARS = 128
    const val VENUE_INSTRUMENT_TYPE_CONFLICT = "VENUE_INSTRUMENT_TYPE_CONFLICT"
    const val SPOT_EXCHANGE_VOLUME = "SPOT_EXCHANGE_VOLUME"
    const val SYNTHETIC_EXCHANGE_VOLUME = "SYNTHETIC_EXCHANGE_VOLUME"
    const val SYNTHETIC_VOLUME_ON_REAL_DATA = "SYNTHETIC_VOLUME_ON_REAL_DATA"
    const val SYNTHETIC_CORPORATE_ACTION_STATUS = "SYNTHETIC_CORPORATE_ACTION_STATUS"
    const val CORPORATE_ACTION_STATUS_REQUIRED = "CORPORATE_ACTION_STATUS_REQUIRED"
    const val CALENDAR_TIMEZONE_MISMATCH = "CALENDAR_TIMEZONE_MISMATCH"
    const val SYNTHETIC_SESSION_CALENDAR = "SYNTHETIC_SESSION_CALENDAR"

    /**
     * Venue names (or first tokens of a venue name, for example "CME Globex") that are futures
     * exchanges. A dataset from one of these venues must declare [InstrumentType.FUTURES].
     */
    val FUTURES_VENUES: Set<String> = setOf(
        "COMEX", "CME", "NYMEX", "CBOT", "ICE", "EUREX", "LIFFE", "TOCOM",
        "SHFE", "DCE", "CZCE", "INE", "DGCX", "CBOE", "CFE",
    )

    sealed interface Check {
        data object Ok : Check
        data class Rejected(val code: String, val message: String) : Check
    }

    /** Checks request metadata before any file content is read. */
    fun validateRequest(request: CsvImportRequest): Check {
        if (request.instrument.isBlank() || request.source.isBlank() || request.venue.isBlank()) {
            return Check.Rejected(MISSING_METADATA, "Instrument, venue and source are required.")
        }
        if (!isValidSessionTimezone(request.timezoneOfSession)) {
            return Check.Rejected(
                INVALID_TIMEZONE,
                "Timezone of session '${request.timezoneOfSession.take(60)}' is not UTC and not an IANA region (for example Europe/London). Fixed offsets are not accepted.",
            )
        }
        request.sourceRevision?.let { raw ->
            val revision = raw.trim()
            if (revision.isEmpty() || revision.length > MAX_SOURCE_REVISION_CHARS || revision.any { it.isISOControl() }) {
                return Check.Rejected(
                    INVALID_SOURCE_REVISION,
                    "sourceRevision must be 1..$MAX_SOURCE_REVISION_CHARS characters without control characters, or null.",
                )
            }
        }
        if (isFuturesVenue(request.venue) && request.instrumentType != InstrumentType.FUTURES) {
            return Check.Rejected(
                VENUE_INSTRUMENT_TYPE_CONFLICT,
                "Venue '${request.venue.take(60)}' is a futures exchange; declare instrumentType = FUTURES. Spot and futures contracts of the same symbol are different instruments.",
            )
        }
        if (request.isSynthetic && request.volumeSemantics == DatasetVolumeSemantics.EXCHANGE) {
            return Check.Rejected(SYNTHETIC_EXCHANGE_VOLUME, "Synthetic data cannot claim exchange-reported volume.")
        }
        if (!request.isSynthetic && request.volumeSemantics == DatasetVolumeSemantics.SYNTHETIC) {
            return Check.Rejected(SYNTHETIC_VOLUME_ON_REAL_DATA, "A non-synthetic dataset cannot claim synthetic volume.")
        }
        val realTreatment = request.corporateActionAdjustment == CorporateActionAdjustment.ADJUSTED || request.corporateActionAdjustment == CorporateActionAdjustment.UNADJUSTED
        if (request.isSynthetic && realTreatment) {
            return Check.Rejected(SYNTHETIC_CORPORATE_ACTION_STATUS, "Synthetic data has no corporate actions; use NOT_APPLICABLE or UNKNOWN.")
        }
        val equityLike = request.assetClass == AssetClass.EQUITY || request.instrumentType == InstrumentType.EQUITY
        if (!request.isSynthetic && equityLike && !realTreatment) {
            return Check.Rejected(
                CORPORATE_ACTION_STATUS_REQUIRED,
                "Equity datasets must declare corporateActionAdjustment = ADJUSTED or UNADJUSTED; UNKNOWN and NOT_APPLICABLE are not accepted.",
            )
        }
        request.sessionCalendar?.let { calendar ->
            if (request.isSynthetic) {
                return Check.Rejected(SYNTHETIC_SESSION_CALENDAR, "Synthetic data has no exchange session; a session calendar applies to real data only.")
            }
            val declared = runCatching { ZoneId.of(request.timezoneOfSession.trim()) }.getOrNull()
            if (declared == null || declared.normalized() != calendar.timeZone.normalized()) {
                return Check.Rejected(
                    CALENDAR_TIMEZONE_MISMATCH,
                    "sessionCalendar time zone '${calendar.timeZone.id}' must match timezoneOfSession '${request.timezoneOfSession}'. Declare the exchange time zone.",
                )
            }
        }
        if (request.instrumentType == InstrumentType.CFD && request.volumeSemantics == DatasetVolumeSemantics.EXCHANGE) {
            return Check.Rejected(SPOT_EXCHANGE_VOLUME, "A CFD is a broker contract without exchange-reported volume. Use TICK_COUNT, QUOTED, UNKNOWN or ABSENT.")
        }
        val spotLike = request.assetClass == AssetClass.FX || request.assetClass == AssetClass.METAL
        if (spotLike && request.instrumentType != InstrumentType.FUTURES && request.volumeSemantics == DatasetVolumeSemantics.EXCHANGE) {
            return Check.Rejected(
                SPOT_EXCHANGE_VOLUME,
                "Spot FX and spot metals have no central exchange-reported volume. Use TICK_COUNT, QUOTED, UNKNOWN or ABSENT, or declare instrumentType = FUTURES for an exchange-traded contract.",
            )
        }
        return Check.Ok
    }

    /** True when the venue text names a known futures exchange. Matching is token-based, never guessed. */
    fun isFuturesVenue(venue: String): Boolean {
        val tokens = venue.uppercase().split(Regex("[^A-Z0-9]+")).filter { it.isNotEmpty() }
        return tokens.any { it in FUTURES_VENUES }
    }

    /** Accepts UTC/GMT/Etc/UTC or an IANA region such as Europe/London. Rejects fixed offsets and unknown names. */
    fun isValidSessionTimezone(timezone: String): Boolean {
        val tz = timezone.trim()
        if (tz.isEmpty() || tz != timezone) return false
        if (tz == "UTC" || tz == "GMT" || tz == "Z" || tz == "Etc/UTC") return true
        val zone = runCatching { ZoneId.of(tz) }.getOrNull() ?: return false
        if (zone is ZoneOffset) return false
        return '/' in tz
    }
}
