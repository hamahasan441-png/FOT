package com.fot.core.charts.drawing

import kotlinx.serialization.Serializable

/** V5 C03: the research items an annotation may cite. */
@Serializable
enum class EvidenceKind(val label: String) {
    RUN_CARD("Run card"),
    EXPERIMENT("Experiment"),
    HYPOTHESIS("Hypothesis"),
    LEDGER_CLAIM("Ledger claim"),
}

/**
 * V5 C03: a link from a drawing to a research item.
 *
 * The annotation is bound to a dataset and to timestamps, never to bar indices. The anchors of the
 * drawing carry the timestamps. [datasetId] names the series the annotation was drawn on.
 * [datasetFingerprint] is the fingerprint of that series up to the anchor at the time of linking.
 * If the series is re-imported and its fingerprint no longer matches, the UI shows "dataset changed"
 * instead of silently moving the note onto different data.
 */
@Serializable
data class EvidenceRef(
    val kind: EvidenceKind,
    val id: String,
    val datasetId: String? = null,
    val datasetFingerprint: String? = null,
) {
    companion object {
        const val MAX_ID_LENGTH = 160
        const val MAX_DATASET_LENGTH = 200

        fun validate(ref: EvidenceRef): List<String> {
            val errors = ArrayList<String>()
            if (ref.id.isBlank()) errors += "Evidence id must not be blank"
            if (ref.id.length > MAX_ID_LENGTH) errors += "Evidence id exceeds $MAX_ID_LENGTH characters"
            if (ref.id.any { it.isISOControl() }) errors += "Evidence id must not contain control characters"
            if ((ref.datasetId?.length ?: 0) > MAX_DATASET_LENGTH) errors += "Evidence dataset id exceeds $MAX_DATASET_LENGTH characters"
            if ((ref.datasetFingerprint?.length ?: 0) > MAX_DATASET_LENGTH) errors += "Evidence fingerprint exceeds $MAX_DATASET_LENGTH characters"
            return errors
        }
    }
}

/** Read-only view of a resolved research item, shown in the evidence sheet or side panel. */
data class EvidenceDetail(
    val kind: EvidenceKind,
    val id: String,
    val title: String,
    val rows: List<Pair<String, String>>,
    /** The dataset fingerprint the research item itself recorded, when it has one. */
    val datasetFingerprint: String? = null,
)

/** Looks research items up by kind and id. Implementations only read; they never create or change items. */
fun interface EvidenceResolver {
    fun resolve(kind: EvidenceKind, id: String): EvidenceDetail?

    companion object {
        /** No research stores are wired: every reference renders as "Reference not found". */
        val NONE: EvidenceResolver = EvidenceResolver { _, _ -> null }
    }
}

/** The outcome of opening an annotation's evidence. It never throws. */
sealed interface EvidenceResolution {
    val ref: EvidenceRef

    data class Found(override val ref: EvidenceRef, val detail: EvidenceDetail, val datasetChanged: Boolean) : EvidenceResolution {
        val notice: String? get() = if (datasetChanged) DATASET_CHANGED else null
    }

    data class NotFound(override val ref: EvidenceRef, val message: String = REFERENCE_NOT_FOUND) : EvidenceResolution

    companion object {
        const val REFERENCE_NOT_FOUND = "Reference not found"
        const val DATASET_CHANGED = "Dataset changed: the series this note was drawn on no longer matches its recorded fingerprint."

        /**
         * Resolves [ref] through [resolver]. A missing item, an invalid reference or a resolver that
         * throws becomes [NotFound]. [currentFingerprint] is the fingerprint of the annotation's
         * dataset as it is now, over the same span used at linking. A mismatch flags `datasetChanged`.
         */
        fun resolve(ref: EvidenceRef, resolver: EvidenceResolver, currentFingerprint: String?): EvidenceResolution {
            if (EvidenceRef.validate(ref).isNotEmpty()) return NotFound(ref)
            val detail = runCatching { resolver.resolve(ref.kind, ref.id) }.getOrNull() ?: return NotFound(ref)
            val changed = ref.datasetFingerprint != null && currentFingerprint != null && ref.datasetFingerprint != currentFingerprint
            return Found(ref, detail, changed)
        }
    }
}
