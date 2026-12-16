package com.fot.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Single-activity Compose host. No login screen: the app opens directly into the synthetic
 * Dashboard shell while the Android Keystore installation identity is provisioned locally.
 */
class MainActivity : ComponentActivity() {
    private val viewModel: FotAppViewModel by viewModels {
        FotAppViewModel.factory((application as FotApplication).container)
    }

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
            )
        }
    }
}
