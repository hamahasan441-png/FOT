package com.fot.app

import com.fot.core.autonomous.execution.PointInTimeGuard
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * V5 H02 §11: the sampled look-ahead guard runs in debug builds and is a no-op in release builds.
 * Robolectric creates [FotApplication] before the test, so the flag reflects the variant under test:
 * `testDebugUnitTest` sees it on, `testReleaseUnitTest` sees it off.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PointInTimeGuardPolicyTest {
    @Test
    fun guardIsEnabledExactlyInDebugBuilds() {
        assertEquals(BuildConfig.DEBUG, PointInTimeGuard.enabled)
    }
}
