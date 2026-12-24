package com.fot.core.autonomous

import com.fot.core.autonomous.ai.RiskEngine
import com.fot.core.autonomous.ai.RiskInput
import com.fot.core.autonomous.ai.RiskState
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.PositionManagement
import com.fot.core.autonomous.paper.PaperRiskPolicy
import com.fot.core.model.Direction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class HardeningRiskTest {
    private fun validInput(): RiskInput = RiskInput(
        symbol = "EURUSD",
        direction = Direction.LONG,
        entry = 100.0,
        stopLoss = 98.0,
        takeProfit = 104.0,
        accountEquity = 100_000.0,
        maxRiskPerTradePct = 1.0,
        maxDailyLossPct = 2.0,
        maxDrawdownPct = 10.0,
        maxExposurePct = 1_000.0,
        minRiskReward = 1.5,
        feedStatus = "SYNTHETIC",
        dataFresh = true,
    )

    @Test fun invalid_policy_thresholds_never_pass() {
        val base = validInput()
        assertEquals(RiskState.PASS, RiskEngine.evaluate(base).state)

        val invalidInputs = listOf(
            "maxExposurePct NaN" to base.copy(maxExposurePct = Double.NaN),
            "maxExposurePct Infinity" to base.copy(maxExposurePct = Double.POSITIVE_INFINITY),
            "maxExposurePct zero" to base.copy(maxExposurePct = 0.0),
            "maxExposurePct negative" to base.copy(maxExposurePct = -5.0),
            "minRiskReward NaN" to base.copy(minRiskReward = Double.NaN),
            "minRiskReward Infinity" to base.copy(minRiskReward = Double.POSITIVE_INFINITY),
            "minRiskReward zero" to base.copy(minRiskReward = 0.0),
            "minRiskReward negative" to base.copy(minRiskReward = -1.0),
            "maxDailyLossPct above 100" to base.copy(maxDailyLossPct = 101.0),
            "maxDailyLossPct NaN" to base.copy(maxDailyLossPct = Double.NaN),
            "maxDrawdownPct above 100" to base.copy(maxDrawdownPct = 101.0),
            "maxDrawdownPct NaN" to base.copy(maxDrawdownPct = Double.NaN),
            "spread cost NaN" to base.copy(spreadCostEstimate = Double.NaN),
            "spread cost negative" to base.copy(spreadCostEstimate = -1.0),
            "swap cost Infinity" to base.copy(swapCostEstimate = Double.POSITIVE_INFINITY),
            "commission cost NaN" to base.copy(commissionCostEstimate = Double.NaN),
            "commission cost negative" to base.copy(commissionCostEstimate = -0.01),
            "slippage cost Infinity" to base.copy(slippageCostEstimate = Double.POSITIVE_INFINITY),
            "negative drawdown input" to base.copy(currentDrawdownPct = -1.0),
        )
        invalidInputs.forEach { (label, input) ->
            val eval = RiskEngine.evaluate(input)
            assertEquals("$label must be UNKNOWN", RiskState.UNKNOWN, eval.state)
            assertFalse("$label must not pass", eval.isPass)
            assertFalse("$label must not be approved for paper", eval.approvedForSimulatedPaper)
            assertFalse("$label must not treat UNKNOWN as PASS", eval.unknownTreatedAsPass)
            assertTrue("$label must explain the unknown state", eval.reasons.isNotEmpty())
        }
    }

    @Test fun warning_is_not_approved_by_default_and_valid_input_still_passes() {
        val base = validInput()
        val pass = RiskEngine.evaluate(base)
        assertEquals(RiskState.PASS, pass.state)
        assertTrue(pass.approvedForSimulatedPaper)
        assertEquals("fot-risk-engine-2.3.0", pass.policyVersion)

        // 50% exposure against a 55% limit is above 80% of the limit -> WARNING, not PASS.
        val warning = RiskEngine.evaluate(base.copy(maxExposurePct = 55.0))
        assertEquals(RiskState.WARNING, warning.state)
        assertFalse(warning.isPass)
        assertFalse("WARNING must not be approved by default", warning.approvedForSimulatedPaper)
        assertTrue(warning.warnings.any { it.contains("MAX_EXPOSURE") })
    }

    @Test fun commission_and_slippage_costs_are_checked_against_expected_reward() {
        val base = validInput()
        // Expected reward = (104 - 100) * 500 = 2000.
        val blocked = RiskEngine.evaluate(base.copy(commissionCostEstimate = 2000.0))
        assertEquals(RiskState.BLOCKED, blocked.state)
        assertTrue(blocked.reasons.any { it.contains("COST_RATIO") })

        val warning = RiskEngine.evaluate(base.copy(slippageCostEstimate = 600.0))
        assertEquals(RiskState.WARNING, warning.state)
        assertTrue(warning.warnings.any { it.contains("COST_RATIO") })

        val small = RiskEngine.evaluate(base.copy(commissionCostEstimate = 50.0, slippageCostEstimate = 50.0))
        assertEquals(RiskState.PASS, small.state)
    }

    @Test fun execution_cost_and_position_management_models_reject_non_finite_values() {
        assertThrows(IllegalArgumentException::class.java) { ExecutionCosts(spreadTicks = Double.NaN) }
        assertThrows(IllegalArgumentException::class.java) { ExecutionCosts(tickSize = Double.POSITIVE_INFINITY) }
        assertThrows(IllegalArgumentException::class.java) { ExecutionCosts(slippagePct = Double.NaN) }
        assertThrows(IllegalArgumentException::class.java) { ExecutionCosts(commissionPerTrade = Double.POSITIVE_INFINITY) }
        assertThrows(IllegalArgumentException::class.java) { ExecutionCosts(swapPerBar = Double.NaN) }
        assertThrows(IllegalArgumentException::class.java) { ExecutionCosts(partialFillVolumeThreshold = Double.NaN) }
        assertThrows(IllegalArgumentException::class.java) { ExecutionCosts(maxFillFraction = 0.0) }
        assertThrows(IllegalArgumentException::class.java) { ExecutionCosts(maxFillFraction = 1.5) }
        assertThrows(IllegalArgumentException::class.java) { PositionManagement(breakevenAtR = Double.NaN) }
        assertThrows(IllegalArgumentException::class.java) { PositionManagement(partialExitFraction = Double.NaN) }
        assertThrows(IllegalArgumentException::class.java) { PositionManagement(trailingStopAtrMultiple = Double.POSITIVE_INFINITY) }
    }

    @Test fun paper_risk_policy_validates_thresholds_and_defaults_to_strict_warning_handling() {
        val defaults = PaperRiskPolicy()
        assertFalse("WARNING entries must be opt-in", defaults.allowWarningEntries)
        assertEquals("fot-paper-risk-policy-2.3.0", defaults.version)
        assertEquals(100.0, defaults.maxExposurePct, 1e-9)
        assertEquals(100.0, RiskInput().maxExposurePct, 1e-9)

        assertThrows(IllegalArgumentException::class.java) { PaperRiskPolicy(maxRiskPerTradePctCap = 0.0) }
        assertThrows(IllegalArgumentException::class.java) { PaperRiskPolicy(maxRiskPerTradePctCap = 101.0) }
        assertThrows(IllegalArgumentException::class.java) { PaperRiskPolicy(maxDailyLossPct = 101.0) }
        assertThrows(IllegalArgumentException::class.java) { PaperRiskPolicy(maxDrawdownPct = Double.NaN) }
        assertThrows(IllegalArgumentException::class.java) { PaperRiskPolicy(maxExposurePct = Double.POSITIVE_INFINITY) }
        assertThrows(IllegalArgumentException::class.java) { PaperRiskPolicy(minRiskReward = 0.0) }
        assertThrows(IllegalArgumentException::class.java) { PaperRiskPolicy(version = " ") }
        assertThrows("custom policies cannot claim a different policy version", IllegalArgumentException::class.java) {
            PaperRiskPolicy(version = "fot-paper-risk-policy-1.0.0")
        }
    }

    @Test fun recommended_quantity_is_capped_to_fit_exposure_policy_while_explicit_quantity_keeps_strict_checks() {
        val base = validInput().copy(
            maxExposurePct = RiskInput().maxExposurePct,
            stopLoss = 99.5,
            takeProfit = 102.0,
            requestedQuantity = null,
        )
        // Risk-budget size would be 2000 units = 200,000 notional (2000% exposure) under the 100% default.
        val sized = RiskEngine.evaluate(base)
        assertEquals(RiskState.PASS, sized.state)
        assertTrue(sized.recommendedQuantity!! > 0.0)
        assertTrue(sized.notionalExposure!! <= 100_000.0)
        assertTrue(sized.exposurePct!! <= 80.0 + 1e-6)
        assertEquals(sized.recommendedQuantity!! * 0.5, sized.riskAmount!!, 1e-9)
        assertTrue(sized.riskAmount!! < 1000.0)

        // Explicit requested quantities are not resized: 90% is WARNING, 120% is BLOCKED.
        val warning = RiskEngine.evaluate(base.copy(requestedQuantity = 900.0))
        assertEquals(RiskState.WARNING, warning.state)
        val blocked = RiskEngine.evaluate(base.copy(requestedQuantity = 1200.0))
        assertEquals(RiskState.BLOCKED, blocked.state)
    }

    @Test fun explicit_requested_quantity_reports_actual_risk_amount_not_full_budget() {
        val pass = RiskEngine.evaluate(validInput().copy(requestedQuantity = 100.0))
        assertEquals(RiskState.PASS, pass.state)
        assertEquals(200.0, pass.riskAmount!!, 1e-9)

        val blocked = RiskEngine.evaluate(validInput().copy(requestedQuantity = 600.0))
        assertEquals(RiskState.BLOCKED, blocked.state)
        assertEquals(1_200.0, blocked.riskAmount!!, 1e-9)
        assertTrue(blocked.reasons.any { it.contains("MAX_RISK_PER_TRADE") })
    }

    @Test fun new_session_defaults_to_100_percent_exposure_and_legacy_policy_migrates_explicitly() {
        val base = validInput().copy(
            maxExposurePct = RiskInput().maxExposurePct,
            stopLoss = 99.5,
            takeProfit = 102.0,
        )
        val warning = RiskEngine.evaluate(base.copy(requestedQuantity = 900.0))
        assertEquals(RiskState.WARNING, warning.state)
        assertFalse("90% exposure is WARNING under the 100% default and is not approved by default", warning.approvedForSimulatedPaper)
        assertTrue(warning.warnings.any { it.contains("MAX_EXPOSURE") })

        val blocked = RiskEngine.evaluate(base.copy(requestedQuantity = 1_200.0))
        assertEquals(RiskState.BLOCKED, blocked.state)
        assertTrue(blocked.reasons.any { it.contains("MAX_EXPOSURE") })

        val legacyDefault = PaperRiskPolicy(maxExposurePct = 1_000.0, version = PaperRiskPolicy.LEGACY_VERSION)
        val migrated = PaperRiskPolicy.migrate(legacyDefault)
        assertTrue(migrated.migrated)
        assertEquals(PaperRiskPolicy.CURRENT_VERSION, migrated.policy.version)
        assertEquals(100.0, migrated.policy.maxExposurePct, 1e-9)
        assertTrue(migrated.note!!.contains("1000.0% -> 100.0%"))

        val customLegacy = PaperRiskPolicy(maxExposurePct = 500.0, version = PaperRiskPolicy.LEGACY_VERSION)
        val preserved = PaperRiskPolicy.migrate(customLegacy)
        assertTrue(preserved.migrated)
        assertEquals(PaperRiskPolicy.CURRENT_VERSION, preserved.policy.version)
        assertEquals(500.0, preserved.policy.maxExposurePct, 1e-9)
        assertTrue(preserved.note!!.contains("custom thresholds preserved"))
    }

    @Test
    fun weekly_loss_limit_blocks_warns_and_is_added_to_saved_policies() {
        fun weekly(pct: Double?) = RiskEngine.evaluate(validInput().copy(weeklyPnlPct = pct))
        assertEquals(RiskState.PASS, weekly(-3.9).state)
        assertEquals(RiskState.WARNING, weekly(-4.0).state)
        assertEquals(RiskState.BLOCKED, weekly(-5.0).state)
        assertTrue(weekly(-5.0).reasons.any { "MAX_WEEKLY_LOSS" in it })
        assertEquals("a week that is not a number is unknown", RiskState.UNKNOWN, weekly(Double.NaN).state)
        assertTrue("without a week nothing is claimed about it", weekly(null).checks.none { "WEEKLY" in it.name })
        assertEquals(RiskState.UNKNOWN, RiskEngine.evaluate(validInput().copy(maxWeeklyLossPct = 0.0)).state)
        assertThrows(IllegalArgumentException::class.java) { PaperRiskPolicy(maxWeeklyLossPct = 0.0) }

        val saved = PaperRiskPolicy.migrate(PaperRiskPolicy(maxExposurePct = 40.0, version = PaperRiskPolicy.DAILY_ONLY_VERSION))
        assertTrue(saved.migrated && saved.note!!.contains("weekly loss limit of 5.0%"))
        assertEquals(PaperRiskPolicy(maxExposurePct = 40.0), saved.policy)
        assertEquals("a wide daily limit is not cut", 20.0, PaperRiskPolicy.migrate(PaperRiskPolicy(maxDailyLossPct = 20.0, version = PaperRiskPolicy.DAILY_ONLY_VERSION)).policy.maxWeeklyLossPct, 0.0)
    }
}
