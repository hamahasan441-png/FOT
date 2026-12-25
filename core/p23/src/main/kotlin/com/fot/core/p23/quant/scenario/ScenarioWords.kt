package com.fot.core.p23.quant.scenario

import java.util.Locale

/** Says what a reading means, the same way for a model, the chat and the screen. */
object ScenarioWords {
    const val SCORE = "nats of log loss saved for one forecast"
    const val NO_SIDE = "Which way it goes is close to a coin toss: in 84 tests on seven real markets that the model was not made with, its direction clearly beat the usual chances only twice, no more than luck does. What it can tell is whether a large move is more or less likely than usual."

    fun percent(p: Double): String = "%.0f %%".format(Locale.ROOT, 100 * p)
    fun price(x: Double): String = java.math.BigDecimal(x).round(java.math.MathContext(6)).stripTrailingZeros().toPlainString()
    private fun signed(x: Double) = "%+.3f".format(Locale.ROOT, x)
    private fun signed1(x: Double) = "%+.1f".format(Locale.ROOT, x)
    fun chances(c: ScenarioChances): String = "up first ${percent(c.up)}, down first ${percent(c.down)}, neither ${percent(c.neither)}"

    /** The answer in one sentence: whether a large move is likelier than usual, or that nobody knows. */
    fun answer(a: ScenarioAnswer): String = if (a.knows) move(a.reading) else "I don't know. " + when {
        a.reading.check.knows -> "The forecasts that FOT wrote down for later bars did not hold."
        a.reading.check.helps && a.reading.check.kept == null -> "Too few earlier cases show whether such chances mean what they say."
        a.reading.check.helps -> "On earlier bars here such chances did not mean what they said."
        else -> "On earlier bars here nothing was told better than by the usual chances."
    } + " These are the usual chances."

    fun kept(c: Boolean?): String = when (c) {
        null -> "too few cases to say whether 70 % means 70 %"
        true -> "what it said came as often as it said, within 5 points"
        false -> "what it said did not come as often as it said"
    }

    private fun move(r: ScenarioReading): String {
        val ratio = (1 - r.chances.neither) / (1 - r.usual.neither)
        return when {
            ratio > 1.1 -> "A large move is likelier than usual here."
            ratio < 0.9 -> "A large move is less likely than usual here."
            else -> "A large move is about as likely as usual here."
        }
    }

    fun held(c: ScenarioCheck): String = when {
        c.cases < ScenarioCheck.MIN_CASES -> "Only ${c.cases} earlier cases can test it here, too few to judge."
        c.helps -> "On ${c.cases} earlier cases here it said more than the usual chances (${signed(c.gain)} $SCORE, t ${signed1(c.t)})."
        else -> "On ${c.cases} earlier cases here it was not clearly better than the usual chances (${signed(c.gain)} $SCORE, t ${signed1(c.t)}), so the usual chances are as good."
    }

    fun side(c: ScenarioCheck): String = when {
        c.sideHelps -> "On this history the direction was told better than usual (t ${signed1(c.sideT)}). One history in twenty shows this by luck."
        else -> "On this history the direction was not told better than usual (t ${signed1(c.sideT)})."
    }

    fun track(t: TrackRecord): String = "${t.author}: ${t.settled - t.unclear} judged, ${t.open} open, ${t.verdict}" + if (t.stretches >= ScenarioCheck.MIN_CASES) " (${signed(t.gain)}, t ${signed1(t.t)}), ${kept(t.kept)}" else ""

    fun facts(a: ScenarioAnswer, tracks: List<TrackRecord>): Map<String, String> {
        val r = a.reading
        val q = r.question
        return linkedMapOf(
            "status" to "OK", "barsAhead" to q.ahead.toString(), "from" to price(q.from), "upPrice" to price(q.up), "downPrice" to price(q.down),
            "usualMove" to "%.2f %%".format(Locale.ROOT, 100 * (q.up / q.from - 1)),
            "answer" to answer(a), "chances" to chances(a.chances), "usualChances" to chances(r.usual),
            "up" to "Confirmed when the price reaches ${price(q.up)} before ${price(q.down)}. Wrong as soon as ${price(q.down)} comes first.",
            "down" to "Confirmed when the price reaches ${price(q.down)} before ${price(q.up)}. Wrong as soon as ${price(q.up)} comes first.",
            "neither" to "Holds while both prices stay untouched for ${q.ahead} bars.",
            "views" to if (!a.knows) "Not given, because nothing is known." else r.trust.entries.sortedByDescending { it.value }.joinToString("; ") { (v, w) -> "${v.label}: ${chances(r.views.getValue(v))}, trusted ${percent(w)}" },
            "test" to held(r.check) + " " + side(r.check) + " What it said missed what happened by ${"%.1f".format(Locale.ROOT, 100 * r.check.misfit)} points on average; ${kept(r.check.kept)}.",
            "recorded" to if (a.filed) "The forecast of FOT is in the record. Its bars will answer it." else "NOT_RECORDED: ${a.notFiled}",
        ).apply {
            a.estimate?.let { put("yourEstimate", it) }
            if (tracks.isNotEmpty()) put("record", tracks.joinToString("; ", transform = ::track))
            put("note", "$NO_SIDE No costs, no trade signal.")
        }
    }
}
