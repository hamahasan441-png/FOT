package com.fot.core.autonomous.research

import com.fot.core.model.Hypothesis as ScenarioCard

/**
 * V5 R01: [Hypothesis] in this package is the single canonical research hypothesis.
 *
 * `core:model` `Hypothesis` is a scenario display card (title, scenario, probability label), not a
 * research hypothesis, so it is only ever derived from the canonical record, never the reverse.
 * No probability is invented: the label is "—" and the card is never marked calibrated.
 */
fun Hypothesis.toScenarioCard(): ScenarioCard = ScenarioCard(
    title = researchQuestion,
    scenario = proposedExplanation,
    probabilityLabel = "—",
    isCalibrated = false,
    noTrade = false,
)
