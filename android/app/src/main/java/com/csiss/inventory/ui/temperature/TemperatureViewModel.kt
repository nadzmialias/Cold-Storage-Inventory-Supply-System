package com.csiss.inventory.ui.temperature

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.csiss.inventory.data.TemperatureRepository
import com.csiss.inventory.data.TemperatureSnapshot
import com.csiss.inventory.data.friendlySupabaseError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant

sealed interface TemperatureEvent {
    data class LimitsSaved(val storageName: String) : TemperatureEvent
}

data class TemperatureUiState(
    val snapshot: TemperatureSnapshot? = null,
    val selectedStorageId: Long? = null,
    val isLoading: Boolean = true,
    val isInitialLoadComplete: Boolean = false,
    val manualRefreshPending: Boolean = false,
    val error: String? = null,
    val savingLimits: Boolean = false,
    val limitSaveError: String? = null,
    val clockOffsetMillis: Long = 0L,
    val currentTime: Instant = Instant.now(),
    val event: TemperatureEvent? = null
) {
    val effectiveServerNow: Instant
        get() = currentTime.plusMillis(clockOffsetMillis)
}

class TemperatureViewModel(
    private val repository: TemperatureRepository = TemperatureRepository()
) : ViewModel() {

    private val _uiState = MutableStateFlow(TemperatureUiState())
    val uiState: StateFlow<TemperatureUiState> = _uiState.asStateFlow()

    private var fetchJob: Job? = null
    private var pollingJob: Job? = null
    private var timeUpdaterJob: Job? = null
    private var fetchGeneration: Long = 0L
    private var hasPaused: Boolean = false
    private var initialLoadStarted: Boolean = false

    fun loadIfNeeded() {
        if (!initialLoadStarted) {
            initialLoadStarted = true
            refreshData()
        }
    }

    fun setPollingActive(active: Boolean) {
        if (active) {
            _uiState.update { it.copy(currentTime = Instant.now()) }
            if (hasPaused) {
                hasPaused = false
                val state = _uiState.value
                if (!state.savingLimits && !state.isLoading && !state.manualRefreshPending) {
                    fetchTemperatureData(storageId = state.selectedStorageId, showSpinner = false)
                }
            }

            if (timeUpdaterJob?.isActive != true) {
                timeUpdaterJob = viewModelScope.launch {
                    while (true) {
                        delay(15_000L)
                        _uiState.update { it.copy(currentTime = Instant.now()) }
                    }
                }
            }
            if (pollingJob?.isActive != true) {
                pollingJob = viewModelScope.launch {
                    while (true) {
                        delay(20_000L)
                        val state = _uiState.value
                        if (!state.isLoading && !state.manualRefreshPending && !state.savingLimits) {
                            fetchTemperatureData(storageId = state.selectedStorageId, showSpinner = false)
                        }
                    }
                }
            }
        } else {
            hasPaused = true
            pollingJob?.cancel()
            pollingJob = null
            timeUpdaterJob?.cancel()
            timeUpdaterJob = null
        }
    }

    fun selectStorage(storageId: Long) {
        val state = _uiState.value
        if (state.savingLimits) return
        if (state.selectedStorageId == storageId && state.snapshot?.storage?.storageId == storageId) return
        _uiState.update {
            it.copy(
                selectedStorageId = storageId,
                isLoading = true,
                manualRefreshPending = true,
                error = null
            )
        }
        fetchTemperatureData(storageId = storageId, showSpinner = true)
    }

    fun requestManualRefresh() {
        val state = _uiState.value
        if (!state.isLoading && !state.manualRefreshPending && !state.savingLimits) {
            _uiState.update { it.copy(manualRefreshPending = true, isLoading = true) }
            fetchTemperatureData(storageId = state.selectedStorageId, showSpinner = true)
        }
    }

    private fun refreshData() {
        _uiState.update { it.copy(isLoading = true, error = null) }
        fetchTemperatureData(storageId = _uiState.value.selectedStorageId, showSpinner = true)
    }

    private fun fetchTemperatureData(storageId: Long?, showSpinner: Boolean) {
        fetchJob?.cancel()
        val generation = ++fetchGeneration
        fetchJob = viewModelScope.launch {
            try {
                val data = repository.loadLive(storageId = storageId)
                if (generation != fetchGeneration) return@launch
                val now = Instant.now()
                val offset = data.serverNow?.let { it.toEpochMilli() - now.toEpochMilli() }
                    ?: _uiState.value.clockOffsetMillis
                _uiState.update {
                    it.copy(
                        snapshot = data,
                        selectedStorageId = data.storage.storageId,
                        error = null,
                        isLoading = false,
                        manualRefreshPending = false,
                        isInitialLoadComplete = true,
                        clockOffsetMillis = offset,
                        currentTime = now
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (generation != fetchGeneration) return@launch
                Log.e("TempLoad", "Failed to load temperature dashboard", e)
                _uiState.update {
                    it.copy(
                        error = friendlySupabaseError(
                            e,
                            if (showSpinner || it.snapshot == null) {
                                "Unable to retrieve temperature data. Check your connection and try again."
                            } else {
                                "Unable to reach server for latest readings."
                            }
                        ),
                        isLoading = false,
                        manualRefreshPending = false,
                        currentTime = Instant.now()
                    )
                }
            }
        }
    }

    fun updateLimits(storageId: Long, minimum: Double, maximum: Double) {
        if (_uiState.value.savingLimits) return
        // Cancel any in-flight poll so it cannot overwrite the freshly saved limits
        fetchJob?.cancel()
        val generation = ++fetchGeneration

        viewModelScope.launch {
            _uiState.update { it.copy(savingLimits = true, limitSaveError = null) }
            try {
                val updatedStorage = repository.updateLimits(
                    storageId = storageId,
                    minimum = minimum,
                    maximum = maximum
                )
                val refreshed = try {
                    repository.loadLive(storageId = updatedStorage.storageId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("TempLimits", "Saved limits but quiet refresh failed", e)
                    null
                }
                if (generation != fetchGeneration) {
                    _uiState.update { it.copy(savingLimits = false) }
                    return@launch
                }
                val now = Instant.now()
                val offset = refreshed?.serverNow?.let { it.toEpochMilli() - now.toEpochMilli() }
                    ?: _uiState.value.clockOffsetMillis

                _uiState.update { currentState ->
                    val updatedSnapshot = refreshed ?: currentState.snapshot?.copy(
                        storage = updatedStorage,
                        storageAreas = currentState.snapshot.storageAreas.map { zone ->
                            if (zone.storageId == updatedStorage.storageId) updatedStorage else zone
                        }
                    )
                    currentState.copy(
                        snapshot = updatedSnapshot,
                        selectedStorageId = updatedStorage.storageId,
                        savingLimits = false,
                        limitSaveError = null,
                        clockOffsetMillis = offset,
                        currentTime = now,
                        event = TemperatureEvent.LimitsSaved(updatedStorage.storageName)
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                _uiState.update {
                    it.copy(
                        limitSaveError = e.message ?: "Enter valid temperature limits (-55°C to 125°C).",
                        savingLimits = false
                    )
                }
            } catch (e: Exception) {
                Log.e("TempLimits", "Failed to save temperature limits", e)
                val msg = e.message.orEmpty()
                val friendly = when {
                    msg.contains("numeric field overflow", ignoreCase = true) ->
                        "Temperature value is out of allowed range (-55°C to 125°C)."
                    msg.contains("permission", ignoreCase = true) ||
                        msg.contains("row-level security", ignoreCase = true) ||
                        msg.contains("403") ->
                        "Only active administrators can update temperature limits."
                    else ->
                        friendlySupabaseError(
                            e,
                            "Unable to save limits. Check your connection and Admin permissions."
                        )
                }
                _uiState.update {
                    it.copy(
                        limitSaveError = friendly,
                        savingLimits = false
                    )
                }
            }
        }
    }

    fun clearLimitSaveError() {
        _uiState.update { it.copy(limitSaveError = null) }
    }

    fun consumeEvent() {
        _uiState.update { it.copy(event = null) }
    }
}
