package com.fot.app

import android.content.ComponentName
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Looper
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.test.core.app.ApplicationProvider
import com.fot.core.designsystem.perf.FotFrames
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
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

    /** A new language or font size makes Android build the activity again. The research and the chart belong to the app and stay. */
    @Test
    fun anActivityThatIsBuiltAgainFindsTheSameResearch() {
        val held = Robolectric.buildActivity(MainActivity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        val before = FotControllers.shared(held.get())
        val first = held.get()
        held.recreate()
        shadowOf(Looper.getMainLooper()).idle()
        assertNotSame(first, held.get())
        assertFalse(held.get().isFinishing)
        assertSame(before, FotControllers.shared(held.get()))
        held.pause().stop().destroy()
        letComposeFinish()
        FotFrames.meter.clear()
    }

    /** The manifest takes these changes itself, so the chart is not built again while the phone turns. */
    @Test
    @Suppress("DEPRECATION")
    fun aTurnedPhoneKeepsTheActivity() {
        val turned = ActivityInfo.CONFIG_ORIENTATION or ActivityInfo.CONFIG_SCREEN_SIZE or ActivityInfo.CONFIG_SCREEN_LAYOUT or ActivityInfo.CONFIG_SMALLEST_SCREEN_SIZE
        val app = ApplicationProvider.getApplicationContext<Context>()
        val taken = app.packageManager.getActivityInfo(ComponentName(app, MainActivity::class.java), 0).configChanges
        assertEquals(turned, taken and turned)
        val held = Robolectric.buildActivity(MainActivity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        val first = held.get()
        for (wide in listOf(true, false)) {
            held.configurationChange(Configuration(first.resources.configuration).apply {
                orientation = if (wide) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
                screenWidthDp = if (wide) 915 else 412
                screenHeightDp = if (wide) 412 else 915
            })
            shadowOf(Looper.getMainLooper()).idle()
            assertSame(first, held.get())
            assertFalse(first.isFinishing)
        }
        held.pause().stop().destroy()
        letComposeFinish()
        FotFrames.meter.clear()
    }

    /** False when an earlier test in this process has already broken it. Then these tests cannot break it again. */
    private var heardBefore = false

    /**
     * Compose starts to listen with the first screen of the process, so an empty one opens and closes first. It must be closed
     * when Compose is asked: an open screen gives the notice with every frame, also when the message is lost.
     */
    @Before
    fun askComposeFirst() {
        val empty = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        empty.get().setContent {}
        shadowOf(Looper.getMainLooper()).idle()
        empty.pause().stop().destroy()
        settle()
        heardBefore = composeHears()
    }

    /**
     * This test has no Compose rule, so Compose uses the messages of the main thread as on a phone. Robolectric throws the
     * messages away that still wait at the end of a test, and then Compose hears of no change in the tests after it.
     */
    private fun letComposeFinish() {
        settle()
        if (heardBefore) assertTrue("Compose hears of changes", composeHears())
    }

    private fun settle() {
        val until = SystemClock.uptimeMillis() + QUIET_MS
        while (SystemClock.uptimeMillis() < until) { shadowOf(Looper.getMainLooper()).idleFor(20, TimeUnit.MILLISECONDS); Thread.sleep(20) }
    }

    /** Whether Compose tells about a changed state without being asked. */
    private fun composeHears(): Boolean {
        val probe = mutableIntStateOf(0)
        var heard = false
        val watch = Snapshot.registerApplyObserver { changed, _ -> if (probe in changed) heard = true }
        probe.intValue++
        shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS)
        watch.dispose()
        return heard
    }

    private companion object { const val QUIET_MS = 1_000L }
}
