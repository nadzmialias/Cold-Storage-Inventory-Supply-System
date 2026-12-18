package com.csiss.inventory.ui.reorder

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.csiss.inventory.data.Reorder
import com.csiss.inventory.data.ReorderHistory
import com.csiss.inventory.data.ReorderOptions
import com.csiss.inventory.data.ReorderRepository
import com.csiss.inventory.data.loadInventoryProducts
import com.csiss.inventory.ui.inventory.Product
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.math.BigDecimal

internal sealed interface ReorderEvent {
    data class Saved(val reorderId: Long, val isNew: Boolean) : ReorderEvent
    data class Transitioned(val status: String) : ReorderEvent
}

internal data class ReorderDetailState(
    val reorderId: Long? = null,
    val history: List<ReorderHistory> = emptyList(),
    val requesterName: String? = null,
    val isLoading: Boolean = false,
    val error: String? = null
)

internal data class ReorderUiState(
    val options: ReorderOptions? = null,
    val rows: List<Reorder> = emptyList(),
    val inventoryProducts: List<Product>? = null,
    val isRefreshing: Boolean = false,
    val hasLoaded: Boolean = false,
    val isSubmitting: Boolean = false,
    val loadError: String? = null,
    val formError: String? = null,
    val actionError: String? = null,
    val message: String? = null,
    val detail: ReorderDetailState = ReorderDetailState(),
    val event: ReorderEvent? = null
) {
    val isSupplier: Boolean get() = options?.role == "SUPPLIER"
    val isAdmin: Boolean get() = options?.role == "ADMIN"
    val isStaffOrAdmin: Boolean get() = options?.role in setOf("ADMIN", "STAFF")

    fun canEditOrCancel(reorder: Reorder): Boolean {
        val opts = options ?: return false
        return when (opts.role) {
            "ADMIN" -> reorder.status in setOf("PENDING_APPROVAL", "PENDING")
            "STAFF" -> reorder.status == "PENDING_APPROVAL" && reorder.createdBy == opts.userId
            else -> false
        }
    }
}

class ReorderViewModel : ViewModel() {

    private val repository = ReorderRepository()

    private val _uiState = MutableStateFlow(ReorderUiState())
    internal val uiState: StateFlow<ReorderUiState> = _uiState.asStateFlow()

    private var refreshJob: Job? = null
    private var detailJob: Job? = null
    private var initialLoadTriggered = false

    fun loadIfNeeded() {
        if (!initialLoadTriggered) {
            initialLoadTriggered = true
            reload()
        }
    }

    fun refreshOnScreenOpen(selectedReorderId: Long? = null) {
        if (_uiState.value.isSubmitting || refreshJob?.isActive == true) return
        initialLoadTriggered = true
        reload(selectedReorderId = selectedReorderId)
    }

    fun reload(selectedReorderId: Long? = null) {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            _uiState.update { it.copy(isRefreshing = true, loadError = null) }
            try {
                val (loadedOptions, loadedRows) = coroutineScope {
                    val optionsDeferred = async { repository.options() }
                    val rowsDeferred = async { repository.requests() }
                    optionsDeferred.await() to rowsDeferred.await()
                }
                val loadedProducts = if (loadedOptions.role in setOf("ADMIN", "STAFF")) {
                    try {
                        loadInventoryProducts(active = true)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w("ReorderLoad", "Failed to load active inventory products", e)
                        _uiState.value.inventoryProducts
                    }
                } else {
                    null
                }
                _uiState.update {
                    it.copy(
                        options = loadedOptions,
                        rows = loadedRows,
                        inventoryProducts = loadedProducts,
                        isRefreshing = false,
                        hasLoaded = true,
                        loadError = null
                    )
                }
                val detailId = selectedReorderId ?: _uiState.value.detail.reorderId
                if (detailId != null && loadedRows.any { it.id == detailId }) {
                    loadDetails(detailId, loadedOptions.role)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("ReorderLoad", "Failed to load reorders", e)
                _uiState.update {
                    it.copy(
                        isRefreshing = false,
                        loadError = friendlyError(
                            e,
                            "Couldn't load reorder data. Check your connection and pull to refresh."
                        )
                    )
                }
            }
        }
    }

    fun loadDetails(id: Long, roleOverride: String? = null) {
        detailJob?.cancel()
        _uiState.update {
            it.copy(
                detail = ReorderDetailState(
                    reorderId = id,
                    isLoading = true
                )
            )
        }
        val role = roleOverride ?: _uiState.value.options?.role
        detailJob = viewModelScope.launch {
            try {
                val (events, requester) = coroutineScope {
                    val historyDeferred = async { repository.history(id) }
                    val requesterDeferred = async {
                        if (role in setOf("ADMIN", "STAFF")) {
                            try {
                                repository.requesterName(id)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Log.w("ReorderDetail", "Failed to fetch requester name", e)
                                null
                            }
                        } else {
                            null
                        }
                    }
                    historyDeferred.await() to requesterDeferred.await()
                }
                _uiState.update { state ->
                    if (state.detail.reorderId != id) {
                        state
                    } else {
                        state.copy(
                            detail = ReorderDetailState(
                                reorderId = id,
                                history = events,
                                requesterName = requester,
                                isLoading = false,
                                error = null
                            )
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("ReorderDetail", "Failed to load reorder history", e)
                _uiState.update { state ->
                    if (state.detail.reorderId != id) {
                        state
                    } else {
                        state.copy(
                            detail = state.detail.copy(
                                isLoading = false,
                                error = "Unable to load status history."
                            )
                        )
                    }
                }
            }
        }
    }

    fun clearDetails() {
        detailJob?.cancel()
        _uiState.update { it.copy(detail = ReorderDetailState()) }
    }

    fun save(
        requestId: Long?,
        productId: Long,
        supplierId: Long,
        quantity: BigDecimal,
        priority: String,
        additionalReason: String,
        expectedDelivery: String?,
        reference: String,
        notes: String
    ) {
        if (_uiState.value.isSubmitting) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSubmitting = true, formError = null) }
            try {
                val savedId = repository.save(
                    requestId = requestId,
                    product = productId,
                    supplier = supplierId,
                    quantity = quantity,
                    priority = priority,
                    additionalReason = additionalReason,
                    expectedDelivery = expectedDelivery,
                    reference = reference,
                    notes = notes
                )
                val isNew = requestId == null
                _uiState.update {
                    it.copy(
                        isSubmitting = false,
                        formError = null,
                        message = if (isNew) "Reorder RO-$savedId submitted." else "Reorder RO-$savedId updated.",
                        event = ReorderEvent.Saved(savedId, isNew)
                    )
                }
                reload(selectedReorderId = if (isNew) null else savedId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("ReorderSave", "Failed to save reorder", e)
                _uiState.update {
                    it.copy(
                        isSubmitting = false,
                        formError = friendlyError(
                            e,
                            "Couldn't save reorder request. Check your details and try again."
                        )
                    )
                }
            }
        }
    }

    fun transition(
        id: Long,
        status: String,
        note: String,
        receiptId: Long?
    ) {
        if (_uiState.value.isSubmitting) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSubmitting = true, actionError = null) }
            try {
                repository.transition(id, status, note, receiptId)
                _uiState.update {
                    it.copy(
                        isSubmitting = false,
                        actionError = null,
                        message = "Reorder RO-$id updated.",
                        event = ReorderEvent.Transitioned(status)
                    )
                }
                reload(selectedReorderId = id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("ReorderTransition", "Failed to transition RO-$id -> $status", e)
                _uiState.update {
                    it.copy(
                        isSubmitting = false,
                        actionError = friendlyError(
                            e,
                            "Couldn't update reorder status. Please try again."
                        )
                    )
                }
            }
        }
    }

    fun clearFormError() {
        _uiState.update { it.copy(formError = null) }
    }

    fun clearActionError() {
        _uiState.update { it.copy(actionError = null) }
    }

    fun clearMessage() {
        _uiState.update { it.copy(message = null) }
    }

    fun consumeEvent() {
        _uiState.update { it.copy(event = null) }
    }

    private fun friendlyError(e: Exception, fallback: String): String {
        val raw = e.message.orEmpty()
            .substringBefore("URL:")
            .substringBefore("Headers:")
            .substringBefore("Code:")
            .substringBefore("\n")
            .trim()
        return if (
            raw.isNotEmpty() &&
            raw.length <= 240 &&
            !raw.contains("http://", ignoreCase = true) &&
            !raw.contains("https://", ignoreCase = true) &&
            !raw.contains("Exception")
        ) {
            raw
        } else {
            fallback
        }
    }
}
