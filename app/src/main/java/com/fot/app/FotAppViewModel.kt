package com.fot.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.fot.core.common.ServiceState
import com.fot.core.database.OutboxState
import com.fot.core.database.preferences.UserPreferences
import com.fot.core.database.preferences.WorkspaceLayoutPreference
import com.fot.core.designsystem.theme.FotAppearance
import com.fot.core.model.Instrument
import com.fot.core.model.Timeframe
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class FotUiState(
    val preferences: UserPreferences = UserPreferences(),
    val identityState: InstallIdentityUiState = InstallIdentityUiState.NotInitialised,
    val backendState: ServiceState = ServiceState.NOT_CONFIGURED,
    val backendDetail: String = "",
    val outboxPending: Int = 0,
    val outboxFailed: Int = 0,
)

/**
 * App-level state holder: DataStore preferences, installation identity state, backend health
 * (NOT_CONFIGURED) and outbox counts. All writes go through repository interfaces.
 */
class FotAppViewModel(private val container: AppContainer) : ViewModel() {
    private val _uiState = MutableStateFlow(
        FotUiState(
            identityState = container.identityState,
            backendState = container.backendHealth.state,
            backendDetail = container.backendHealth.detail,
        ),
    )
    val uiState: StateFlow<FotUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            container.preferencesRepository.preferences.collect { prefs ->
                _uiState.update { it.copy(preferences = prefs) }
            }
        }
        viewModelScope.launch {
            while (true) {
                val counts = runCatching { container.outboxRepository.counts() }.getOrNull()
                if (counts != null) {
                    _uiState.update {
                        it.copy(
                            outboxPending = counts[OutboxState.PENDING] ?: 0,
                            outboxFailed = counts[OutboxState.FAILED] ?: 0,
                        )
                    }
                }
                delay(3_000)
            }
        }
    }

    fun setAppearance(appearance: FotAppearance) {
        viewModelScope.launch { container.preferencesRepository.setAppearance(appearance.name) }
    }

    fun setReduceMotion(enabled: Boolean) {
        viewModelScope.launch { container.preferencesRepository.setReduceMotion(enabled) }
    }

    fun setWorkspaceLayout(value: String) {
        val layout = WorkspaceLayoutPreference.entries.firstOrNull { it.name == value } ?: WorkspaceLayoutPreference.AUTO
        viewModelScope.launch { container.preferencesRepository.setWorkspaceLayout(layout) }
    }

    fun setDefaultInstrument(instrument: Instrument) {
        viewModelScope.launch { container.preferencesRepository.setDefaultInstrument(instrument.symbol) }
    }

    fun setDefaultTimeframe(timeframe: Timeframe) {
        viewModelScope.launch { container.preferencesRepository.setDefaultTimeframe(timeframe.label) }
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory = viewModelFactory {
            initializer { FotAppViewModel(container) }
        }
    }
}
