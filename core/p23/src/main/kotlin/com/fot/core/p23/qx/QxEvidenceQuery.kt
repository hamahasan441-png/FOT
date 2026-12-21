package com.fot.core.p23.qx

/** A read-only local question about one audited snapshot. No network, chart writes or execution. */
object QxEvidenceQuery {
    private val topics = mapOf(
        listOf("why", "decision", "why wait", "بۆچی", "بڕیار") to listOf("B00", "B56", "B64", "B01", "B02"),
        listOf("levels", "snr", "support", "resistance", "سەپۆرت", "ئاستەکان") to listOf("B03", "B04", "B05"),
        listOf("trend", "mtf", "ئاڕاستە") to listOf("B01", "B02", "B06", "B07"),
        listOf("volatility", "risk", "ریسک", "مەترسی") to listOf("B56", "B08", "B23", "B29"),
        listOf("flow", "delta", "دێڵتا", "دەڵتا") to listOf("B13", "B14", "B15", "B18"),
        listOf("source", "data", "داتا") to listOf("B64", "B09"),
    )

    class Answer(val roles: List<QxRoleResult>, val notes: List<String>)

    fun ask(review: QxMasterReview, question: String): Answer {
        if (review.state == QxMasterAuditState.REJECTED)
            return Answer(emptyList(), listOf("Evidence rejected. Run a fresh analysis."))
        val query = question.trim().lowercase().trimEnd('?', '؟')
        val ids = when {
            query == "all" || query == "هەموو" -> review.expectedRoles
            QxBrainRegistry.get(query.uppercase()) != null -> listOf(query.uppercase())
            else -> topics.entries.firstOrNull { query in it.key }?.value
        } ?: return Answer(emptyList(), listOf("Unknown topic. Choose a listed topic or B00–B66."))
        val notes = mutableListOf<String>()
        val rows = ids.mapNotNull { id ->
            val row = review.report.results.singleOrNull { it.roleId == id }
            if (row == null) {
                val name = QxBrainRegistry.get(id)?.name.orEmpty()
                notes += "$id $name · " + if (id in review.notWiredRoles) "No QX adapter." else "Outside this snapshot."
            }
            row
        }
        if (ids.any { QxBrainRegistry.get(it)?.domain == QxDomain.FLOW })
            notes += "OHLC cannot identify aggressor trades, size at bid or ask, or order book updates."
        if (review.state == QxMasterAuditState.DATA_BLOCKED)
            notes += review.report.reasons
        return Answer(rows, notes.distinct())
    }
}
