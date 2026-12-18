package com.csiss.inventory.ui.notification

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.csiss.inventory.data.AlertRepository
import com.csiss.inventory.data.SystemAlertRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AlertUiState(
    val alerts: List<SystemAlertRow> = emptyList(),
    val isInitialLoading: Boolean = false,
    val isInitialLoadComplete: Boolean = false,
    val isRefreshing: Boolean = false,
    val activeActionAlertId: Long? = null,
    val activeActionType: String? = null,
    val isAcknowledgingAll: Boolean = false,
    val loadError: String? = null,
    val actionError: String? = null
) {
    val activeAlerts: List<SystemAlertRow>
        get() = alerts.filter { !it.isResolved }

    val openUnacknowledgedCount: Int
        get() = alerts.count { it.isOpen }

    val openCount: Int
        get() = alerts.count { !it.isResolved }

    val isActionInFlight: Boolean
        get() = activeActionAlertId != null || isAcknowledgingAll
}

class AlertViewModel(
    private val repository: AlertRepository = AlertRepository()
) : ViewModel() {

    private val _uiState = MutableStateFlow(AlertUiState())
    val uiState: StateFlow<AlertUiState> = _uiState.asStateFlow()

    private var boundUserId: String? = null
    private var syncJob: Job? = null

    fun bindSession(userId: String, isSupplier: Boolean) {
        if (isSupplier) {
            syncJob?.cancel()
            boundUserId = userId
            _uiState.value = AlertUiState(isInitialLoadComplete = true)
            return
        }

        if (boundUserId != userId) {
            syncJob?.cancel()
            boundUserId = userId
            _uiState.value = AlertUiState(isInitialLoading = true)
            syncAlerts(manual = false)
        } else if (!_uiState.value.isInitialLoadComplete && !_uiState.value.isInitialLoading) {
            syncAlerts(manual = false)
        }
    }

    fun clearSession() {
        syncJob?.cancel()
        boundUserId = null
        _uiState.value = AlertUiState()
    }

    fun refresh() {
        syncAlerts(manual = true)
    }

    fun refreshOnScreenOpen() {
        if (_uiState.value.isActionInFlight) return
        if (syncJob?.isActive == true) {
            _uiState.update { it.copy(isRefreshing = true) }
            return
        }
        syncAlerts(manual = true)
    }

    fun retry() {
        syncAlerts(manual = false)
    }

    fun clearActionError() {
        _uiState.update { it.copy(actionError = null) }
    }

    private fun syncAlerts(manual: Boolean) {
        if (syncJob?.isActive == true) return
        val expectedUserId = boundUserId
        syncJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isInitialLoading = !manual && !it.isInitialLoadComplete,
                    isRefreshing = manual,
                    loadError = null,
                    actionError = null
                )
            }
            try {
                val loaded = repository.syncAndLoadAlerts()
                if (boundUserId != expectedUserId) return@launch
                _uiState.update {
                    it.copy(
                        alerts = loaded,
                        isInitialLoading = false,
                        isInitialLoadComplete = true,
                        isRefreshing = false,
                        loadError = null
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (boundUserId != expectedUserId) return@launch
                _uiState.update {
                    it.copy(
                        isInitialLoading = false,
                        isRefreshing = false,
                        loadError = formatAlertError(e, "Unable to load alerts. Check your connection and try again.")
                    )
                }
            }
        }
    }

    fun acknowledgeAlert(alertId: Long) {
        if (_uiState.value.isActionInFlight) return
        val expectedUserId = boundUserId
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    activeActionAlertId = alertId,
                    activeActionType = "ACKNOWLEDGE",
                    actionError = null
                )
            }
            try {
                val updated = repository.acknowledgeAlert(alertId)
                if (boundUserId != expectedUserId) return@launch
                _uiState.update { state ->
                    state.copy(
                        alerts = state.alerts.replaceAndSort(updated),
                        activeActionAlertId = null,
                        activeActionType = null
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (boundUserId != expectedUserId) return@launch
                _uiState.update {
                    it.copy(
                        activeActionAlertId = null,
                        activeActionType = null,
                        actionError = formatAlertError(e, "Unable to acknowledge alert.")
                    )
                }
            }
        }
    }

    fun resolveAlert(alertId: Long) {
        if (_uiState.value.isActionInFlight) return
        val expectedUserId = boundUserId
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    activeActionAlertId = alertId,
                    activeActionType = "RESOLVE",
                    actionError = null
                )
            }
            try {
                val updated = repository.resolveAlert(alertId)
                if (boundUserId != expectedUserId) return@launch
                _uiState.update { state ->
                    state.copy(
                        alerts = state.alerts.replaceAndSort(updated),
                        activeActionAlertId = null,
                        activeActionType = null
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (boundUserId != expectedUserId) return@launch
                _uiState.update {
                    it.copy(
                        activeActionAlertId = null,
                        activeActionType = null,
                        actionError = formatAlertError(e, "Unable to resolve alert.")
                    )
                }
            }
        }
    }

    fun acknowledgeAll() {
        if (_uiState.value.isActionInFlight) return
        val expectedUserId = boundUserId
        viewModelScope.launch {
            _uiState.update { it.copy(isAcknowledgingAll = true, actionError = null) }
            try {
                repository.acknowledgeAllOpenAlerts()
                val loaded = repository.syncAndLoadAlerts()
                if (boundUserId != expectedUserId) return@launch
                _uiState.update {
                    it.copy(
                        alerts = loaded,
                        isInitialLoadComplete = true,
                        isAcknowledgingAll = false,
                        loadError = null
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (boundUserId != expectedUserId) return@launch
                _uiState.update {
                    it.copy(
                        isAcknowledgingAll = false,
                        actionError = formatAlertError(e, "Unable to acknowledge open alerts.")
                    )
                }
            }
        }
    }

    private fun List<SystemAlertRow>.replaceAndSort(updated: SystemAlertRow): List<SystemAlertRow> {
        val replaced = map { if (it.alertId == updated.alertId) updated else it }
        return replaced.sortedWith(
            compareBy<SystemAlertRow>(
                {
                    when {
                        it.isOpen -> 0
                        it.isAcknowledged -> 1
                        else -> 2
                    }
                },
                { -it.alertId }
            )
        )
    }

    private fun formatAlertError(error: Exception, fallback: String): String {
        val raw = error.message
            ?.substringBefore("URL:")
            ?.substringBefore("Headers:")
            ?.trim()
            .orEmpty()
        return if (raw.isNotBlank()) raw.take(200) else fallback
    }
}
