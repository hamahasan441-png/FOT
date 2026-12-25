package com.fot.core.p23.qx.mission

import com.fot.core.model.AssetClass
import com.fot.core.p23.marketdata.catalog.InstrumentType
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.v4.OptimizationCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Long research waits for the phone and goes on by itself; market data keeps to its limit. */
class PhoneLoadTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun theBatteryHoldsAMissionUntilItIsClearlyBetter() {
        val rules = PowerRules(minBattery = 20)
        assertNull(rules.hold(PhoneState(batteryPercent = 20)))
        assertTrue(rules.hold(PhoneState(batteryPercent = 19))!!.contains("19 %"))
        assertNotNull("one percent more does not start it again", rules.hold(PhoneState(batteryPercent = 21), waiting = true))
        assertNull(rules.hold(PhoneState(batteryPercent = 25), waiting = true))
        assertNull("the charger is enough", rules.hold(PhoneState(batteryPercent = 5, charging = true), waiting = true))
        assertNull(PowerRules(minBattery = 0).hold(PhoneState(batteryPercent = 1), waiting = true))
        assertNotNull(PowerRules(onlyCharging = true).hold(PhoneState(batteryPercent = 100)))
    }

    @Test fun theProfileOfTheOwnerCountsUntilThePhoneIsWarm() {
        val rules = PowerRules(profile = ResourceProfile.OMEGA)
        assertEquals(ResourceProfile.OMEGA, rules.pace(PhoneState()))
        assertEquals(ResourceProfile.ECO, rules.pace(PhoneState(heat = PhoneHeat.WARM)))
        assertEquals(ResourceProfile.ECO, rules.pace(PhoneState(heat = PhoneHeat.HOT, charging = true)))
        // Rules that were saved before there were profiles still load, and the usual profile is not written.
        val json = kotlinx.serialization.json.Json { encodeDefaults = true }
        assertEquals(PowerRules(minBattery = 40), json.decodeFromString(PowerRules.serializer(), """{"minBattery":40}"""))
        assertFalse("profile" in json.encodeToString(PowerRules.serializer(), PowerRules()))
        assertEquals(rules, json.decodeFromString(PowerRules.serializer(), json.encodeToString(PowerRules.serializer(), rules)))
        // What a mission starts with is something that a mission may have.
        ResourceProfile.entries.forEach { assertNull(it.label, MissionBudget(maxMinutes = it.minutes, searchTrials = it.tries).problem()) }
    }

    @Test fun theScreenIsAskedForARateThatItHas() {
        val fast = listOf(60.000004f, 90f, 120.00001f)
        assertEquals(0f, ScreenRate.SYSTEM.of(fast), 0f)
        assertEquals(60.000004f, ScreenRate.SAVING.of(fast), 0f)
        assertEquals(120.00001f, ScreenRate.FASTEST.of(fast), 0f)
        assertEquals("a screen without 60 stays with Android", 0f, ScreenRate.SAVING.of(listOf(90f)), 0f)
        assertEquals(0f, ScreenRate.FASTEST.of(emptyList()), 0f)
    }

    @Test fun heatAndStorageHoldAlsoWhileThePhoneCharges() {
        val rules = PowerRules()
        assertNotNull(rules.hold(PhoneState(charging = true, heat = PhoneHeat.HOT)))
        assertNull(rules.hold(PhoneState(heat = PhoneHeat.WARM)))
        assertNotNull("it cools down before it goes on", rules.hold(PhoneState(heat = PhoneHeat.WARM), waiting = true))
        assertNotNull(rules.hold(PhoneState(charging = true, freeBytes = PowerRules.MIN_FREE_BYTES - 1)))
        assertNull(rules.hold(PhoneState()))
    }

    @Test fun aHeldMissionWaitsAndGivesTheSameResultLater() {
        val calm = TestPhone(tmp.newFolder()).apply { import(6_000, 0.0, 3) }
        val expected = calm.run(calm.create("Gold M5 support levels").id)

        val phone = TestPhone(tmp.newFolder()).apply { import(6_000, 0.0, 3) }
        val token = OptimizationCancellation()
        val held = phone.run(phone.create("Gold M5 support levels").id, token) { if (it.done(MissionStep.STUDY)) token.hold("The phone is hot.") }
        assertEquals(MissionState.WAITS, held.state)
        assertEquals("The phone is hot.", held.message)
        assertTrue(held.goesOn)
        val done = phone.open().run(held.id)
        assertEquals(done.message, MissionState.COMPLETE, done.state)
        assertEquals(expected.candidates.map { it.draft.recipe.configurationKey() to it.verdict }, done.candidates.map { it.draft.recipe.configurationKey() to it.verdict })
    }

    @Test fun theWishOfTheOwnerCountsMoreThanThePhone() {
        val phone = TestPhone(tmp.newFolder()).apply { import(6_000, 0.0, 3) }
        val token = OptimizationCancellation()
        token.hold("hot")
        token.cancel()
        token.hold("hot again")
        val m = phone.run(phone.create("Gold M5 support levels").id, token)
        assertEquals(MissionState.PAUSED, m.state)
        assertFalse(m.goesOn)
        val other = phone.run(phone.create("Gold M5 momentum").id, OptimizationCancellation().apply { hold("hot") })
        assertTrue(other.goesOn)
        assertEquals(MissionState.PAUSED, phone.runner.pause(other.id)!!.state)
    }

    @Test fun workThatEndsTheAppAgainAndAgainWaitsForTheOwner() {
        val phone = TestPhone(tmp.newFolder()).apply { import(6_000, 0.0, 7) }
        val id = phone.create("Gold M5 support levels", MissionBudget(maxCandidates = 1, aiProposals = 1), "vendor/model").id
        // The app dies whenever the mission reaches the study.
        repeat(4) { n ->
            runCatching { phone.open().run(id) { if (it.done(MissionStep.KNOWLEDGE)) throw OutOfMemoryError("killed") } }
            assertEquals("$n", n < 3, phone.missions.load(id)!!.goesOn)
        }
        val done = phone.open().run(id)
        assertEquals("the owner can still go on", MissionState.COMPLETE, done.state)
        assertEquals(0, done.restarts)
    }

    @Test fun aFullPhoneTakesNoMoreDataAndKeepsWhatItHas() {
        val dir = tmp.newFolder()
        fun import(catalog: FileDatasetCatalog, first: Int) = CsvDatasetImporter(catalog).import(("timestamp,open,high,low,close,volume\n" +
            (first until first + 500).joinToString("\n") { "${TestPhone.start + it * TestPhone.step},1,2,1,2,100" }).byteInputStream(),
            CsvImportRequest(instrument = "XAUUSD", assetClass = AssetClass.METAL, venue = "T", source = "test", licence = DatasetLicence.PUBLIC_TERMS, timeframe = Timeframe.M5,
                volumeSemantics = DatasetVolumeSemantics.TICK_COUNT, isSynthetic = false, instrumentType = InstrumentType.CFD))
        val before = import(FileDatasetCatalog(dir), 0) as ImportResult.Success
        val full = FileDatasetCatalog(dir, keepFreeBytes = dir.usableSpace * 2)
        val refused = import(full, 1_000) as ImportResult.Rejected
        assertEquals("STORAGE_LOW", refused.code)
        assertTrue(refused.toString(), "free storage" in refused.toString())
        assertEquals(listOf(before.manifest.datasetId), full.list().map { it.datasetId })
        assertTrue(full.baseDir.listFiles().orEmpty().none { it.name.startsWith(".staging") })
    }

    @Test fun marketDataKeepsToItsLimit() {
        val dir = tmp.newFolder()
        var limit = Long.MAX_VALUE
        val catalog = FileDatasetCatalog(dir, limitBytes = { limit })
        fun import(first: Int) = CsvDatasetImporter(catalog).import(("timestamp,open,high,low,close,volume\n" +
            (first until first + 500).joinToString("\n") { "${TestPhone.start + it * TestPhone.step},1,2,1,2,100" }).byteInputStream(),
            CsvImportRequest(instrument = "XAUUSD", assetClass = AssetClass.METAL, venue = "T", source = "test", licence = DatasetLicence.PUBLIC_TERMS, timeframe = Timeframe.M5,
                volumeSemantics = DatasetVolumeSemantics.TICK_COUNT, isSynthetic = false, instrumentType = InstrumentType.CFD))
        val first = import(0) as ImportResult.Success
        limit = catalog.sizeBytes() * 3 / 2
        val refused = import(1_000) as ImportResult.Rejected
        assertEquals("STORAGE_LIMIT", refused.code)
        assertEquals("nothing half written stays", 1, catalog.list().size)
        assertTrue(File(catalog.baseDir, "").listFiles().orEmpty().none { it.name.startsWith(".staging") })

        // A removed dataset takes storage until the owner deletes it for good.
        catalog.quarantine(first.manifest.datasetId, "owner")
        assertTrue(catalog.removedBytes() > 0)
        assertEquals("STORAGE_LIMIT", (import(1_000) as ImportResult.Rejected).code)
        assertTrue(catalog.deleteRemoved() > 0)
        assertEquals(0L, catalog.removedBytes())
        assertTrue(import(1_000) is ImportResult.Success)
        assertTrue(catalog.auditLines().any { it.contains("DELETE_REMOVED|${first.manifest.datasetId}|") })
    }
}
