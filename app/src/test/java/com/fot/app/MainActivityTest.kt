package com.fot.app

import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshots.Snapshot
import com.fot.core.designsystem.perf.FotFrames
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The real activity with the real application: it opens, goes away and comes back. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class MainActivityTest {
    @Test
    fun theAppOpensGoesAwayAndComesBack() {
        val held = Robolectric.buildActivity(MainActivity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        val a = held.get()
        assertFalse(a.isFinishing)
        assertEquals("Android chooses the rate until the owner does", 0f, a.window.attributes.preferredRefreshRate, 0f)
        held.pause().stop().restart().start().resume()
        shadowOf(Looper.getMainLooper()).idle()
        held.pause().stop().destroy()
        letComposeFinish()
        FotFrames.meter.clear()
    }

    /**
     * This test has no Compose rule, so Compose uses the messages of the main thread as on a phone. Robolectric throws the
     * messages away that still wait at the end of a test, and then Compose hears of no change in the tests after it.
     */
    private fun letComposeFinish() {
        val until = SystemClock.uptimeMillis() + QUIET_MS
        while (SystemClock.uptimeMillis() < until) { shadowOf(Looper.getMainLooper()).idleFor(20, TimeUnit.MILLISECONDS); Thread.sleep(20) }
        val probe = mutableIntStateOf(0)
        var heard = false
        val watch = Snapshot.registerApplyObserver { changed, _ -> if (probe in changed) heard = true }
        probe.intValue++
        shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS)
        watch.dispose()
        assertTrue("Compose hears of changes", heard)
    }

    private companion object { const val QUIET_MS = 1_000L }
}
