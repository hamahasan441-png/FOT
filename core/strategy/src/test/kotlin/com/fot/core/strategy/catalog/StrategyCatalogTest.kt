package com.fot.core.strategy.catalog

import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.strategy.builder.StrategyValidator
import com.fot.core.strategy.model.StrategyCategory
import com.fot.core.strategy.model.StrategyLifecycle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StrategyCatalogTest {
    private val examples = StrategyCatalog.examples()

    @Test
    fun catalogCoversAllCategoriesWithUniqueIds() {
        assertTrue(examples.size >= 12)
        assertEquals(examples.size, examples.map { it.id }.toSet().size)
        assertEquals(StrategyCategory.entries.toSet(), examples.map { it.category }.toSet())
        assertTrue(examples.all { it.lifecycle == StrategyLifecycle.DRAFT })
        assertTrue(examples.all { it.syntheticResearchOnly })
        assertTrue(examples.all { it.parentVersionId == null })
        assertTrue(examples.all { it.testReports.isEmpty() })
        assertTrue(examples.all { it.riskValidation == null })
        assertTrue(examples.all { it.ownerApproval == null })
    }

    @Test
    fun everyExamplePassesFullStrategyValidation() {
        examples.forEach { strategy ->
            val errors = StrategyValidator.validate(strategy)
            assertTrue("${strategy.id} failed validation: $errors", errors.isEmpty())
            assertTrue("${strategy.id} needs weaknesses", strategy.knownWeaknesses.isNotEmpty())
            assertTrue("${strategy.id} needs regime assumptions", strategy.regimeAssumptions.isNotEmpty())
            assertTrue("${strategy.id} needs entry dependency description", strategy.description.isNotBlank())
            assertTrue("${strategy.id} must support OHLC", com.fot.core.strategy.model.MarketDataNeed.OHLC in strategy.requiredMarketData)
        }
    }

    @Test
    fun examplesUseOnlyKnownTimeframesAssetClassesAndStopTargetRules() {
        examples.forEach { strategy ->
            assertTrue(strategy.supportedAssetClasses.isNotEmpty())
            assertTrue(strategy.supportedAssetClasses.all { it in setOf(AssetClass.FX, AssetClass.METAL, AssetClass.INDEX, AssetClass.CRYPTO) })
            assertTrue(strategy.supportedTimeframes.isNotEmpty())
            assertTrue(strategy.supportedTimeframes.all { it in setOf(Timeframe.M15, Timeframe.M30, Timeframe.H1, Timeframe.H4, Timeframe.D1) })
            assertTrue(strategy.indicatorDependencies.isNotEmpty())
        }
    }
}
