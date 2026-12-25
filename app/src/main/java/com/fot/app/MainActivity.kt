package com.fot.app

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.metrics.performance.JankStats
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
        }
    }

    override fun onResume() {
        super.onResume()
        if (BuildConfig.DEBUG) {
            // JankStats needs a non-null Window decorView, which exists from onResume on.
            val stats = jankStats ?: createDebugJankStats().also { jankStats = it }
            stats.isTrackingEnabled = true
        }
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

    /** V5 G02: debug-only JankStats reporting. Logcat tag `FotJankStats` is stable for filters. */
    private fun createDebugJankStats(): JankStats =
        JankStats.createAndTrack(window) { frameData ->
            if (frameData.isJank) {
                val uiMs = String.format(Locale.US, "%.2f", frameData.frameDurationUiNanos / 1_000_000.0)
                Log.d(FOT_JANK_STATS_TAG, "jank frameDurationUiMs=$uiMs states=${frameData.states}")
            }
        }

    companion object {
        const val FOT_JANK_STATS_TAG = "FotJankStats"
    }
}
