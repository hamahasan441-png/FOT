package com.fot.core.autonomous

import com.fot.core.autonomous.data.DatasetFingerprint
import com.fot.core.model.Candle
import com.fot.core.model.FuturesState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** The expected values were calculated outside of this code, from the description of the format. */
class DatasetFingerprintTest {
    private val bars = listOf(Candle(1_700_000_000_000, 100.0, 102.5, 99.0, 101.25, 10.0), Candle(1_700_003_600_000, 101.25, 101.5, 98.0, 98.5, 0.0))
    private val state = FuturesState(0.0, 0.0001, 0.0001, 5_000.5, 1.25, null)

    /** Stored results name the fingerprint of their data, so bars without such values must keep the one that they had. */
    @Test fun barsWithoutFundingKeepTheirFingerprint() {
        assertEquals("fp2:e89a0b6d2d60734ffef1a27f88e77f95529c2b44c89927994a1e13c236437c21", DatasetFingerprint.v2(bars, 60))
    }

    @Test fun whatAPerpetualStatesIsAPartOfTheData() {
        val funded = listOf(bars[0].copy(futures = state), bars[1])
        assertEquals("fp2:32c67f3bc20903ea6ebdb1ff3da677d48c4857d0ac6215cfdd8cb1074c37d3da", DatasetFingerprint.v2(funded, 60))
        // A funding of zero is known. No funding is not.
        val unknown = listOf(bars[0].copy(futures = state.copy(fundingInside = null)), bars[1])
        assertNotEquals(DatasetFingerprint.v2(funded, 60), DatasetFingerprint.v2(unknown, 60))
    }
}
