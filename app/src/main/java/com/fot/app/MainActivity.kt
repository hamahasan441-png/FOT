package com.fot.app

import android.content.Intent
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.metrics.performance.FrameDataApi24
import androidx.metrics.performance.FrameDataApi31
import androidx.metrics.performance.JankStats
import com.fot.core.designsystem.perf.FotFrames
import java.util.Locale

/**
 * Single-activity Compose host. No login screen: the app opens on the chart, or asks for a market on a new phone,
 * while the Android Keystore installation identity is provisioned locally.
 */
class MainActivity : ComponentActivity() {
    private val viewModel: FotAppViewModel by viewModels {
        FotAppViewModel.factory((application as FotApplication).container)
    }
    private var jankStats: JankStats? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        measureStart(savedInstanceState)
        if (savedInstanceState == null && intent?.hasExtra(AlertPoster.KIND) == true) AlertPoster.tapped(intent, FotControllers.shared(applicationContext).autonomous.alerts)
        (application as FotApplication).container.startBackgroundFoundation()
        setContent {
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            FotApp(
                uiState = state,
                onAppearanceChange = viewModel::setAppearance,
                onReduceMotionChange = viewModel::setReduceMotion,
                onWorkspaceLayoutChange = viewModel::setWorkspaceLayout,
                onDefaultInstrumentChange = viewModel::setDefaultInstrument,
                onDefaultTimeframeChange = viewModel::setDefaultTimeframe,
                askForMarket = true,
            )
            ScreenRateEffect(FotControllers.shared(applicationContext).autonomous.power)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        AlertPoster.tapped(intent, FotControllers.shared(applicationContext).autonomous.alerts)
    }

    override fun onResume() {
        super.onResume()
        // JankStats needs a non-null Window decorView, which exists from onResume on.
        val stats = jankStats ?: createJankStats().also { jankStats = it }
        stats.isTrackingEnabled = true
    }

    override fun onPause() {
        jankStats?.isTrackingEnabled = false
        super.onPause()
    }

    override fun onDestroy() {
        jankStats?.isTrackingEnabled = false
        jankStats = null
        super.onDestroy()
    }

    /**
     * Counts the time of every frame for Settings, on this phone only. Debug builds also write late frames to the log;
     * the tag `FotJankStats` is stable for filters.
     */
    private fun createJankStats(): JankStats =
        JankStats.createAndTrack(window) { frameData ->
            FotFrames.meter.add(
                frameData.frameStartNanos,
                (frameData as? FrameDataApi24)?.frameDurationCpuNanos ?: frameData.frameDurationUiNanos,
                (frameData as? FrameDataApi31)?.frameOverrunNanos,
                frameData.isJank,
            )
            if (BuildConfig.DEBUG && frameData.isJank) {
                val uiMs = String.format(Locale.US, "%.2f", frameData.frameDurationUiNanos / 1_000_000.0)
                Log.d(FOT_JANK_STATS_TAG, "jank frameDurationUiMs=$uiMs states=${frameData.states}")
            }
        }

    /** The time from the start of the process to the first picture, when this screen is why the process was started. */
    private fun measureStart(saved: Bundle?) {
        val started = Process.getStartUptimeMillis()
        if (saved != null || FotFrames.meter.startMs != null || SystemClock.uptimeMillis() - started > SAME_START_MS) return
        val view = window.decorView
        view.viewTreeObserver.addOnDrawListener(object : ViewTreeObserver.OnDrawListener {
            private var seen = false
            override fun onDraw() {
                if (seen) return
                seen = true
                // The picture is ready after this frame. A listener cannot leave while it is called.
                view.post { FotFrames.meter.startMs = SystemClock.uptimeMillis() - started; view.viewTreeObserver.removeOnDrawListener(this) }
            }
        })
    }

    companion object {
        /** A process that is older was started for something else, for example for research in the background. */
        private const val SAME_START_MS = 5_000L
        const val FOT_JANK_STATS_TAG = "FotJankStats"
    }
}
