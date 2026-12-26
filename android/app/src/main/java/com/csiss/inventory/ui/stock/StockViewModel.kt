package com.csiss.inventory.ui.stock

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.csiss.inventory.data.EnrichedBatch
import com.csiss.inventory.data.StockInSource
import com.csiss.inventory.data.StockInSourceType
import com.csiss.inventory.data.StockRepository
import com.csiss.inventory.data.StockSnapshot
import com.csiss.inventory.data.friendlySupabaseError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface StockEvent {
    data class StockInSaved(val movementId: Long) : StockEvent
    data class MovementSaved(val label: String) : StockEvent
    data class StockInReceived(val label: EnrichedBatch) : StockEvent
}

data class StockUiState(
    val snapshot: StockSnapshot? = null,
    val isRefreshing: Boolean = true,
    val isSubmitting: Boolean = false,
    val loadError: String? = null,
    val submitError: String? = null,
    val bannerMessage: String? = null,
    val event: StockEvent? = null
)

class StockViewModel(
    private val repository: StockRepository = StockRepository()
) : ViewModel() {

    private val _uiState = MutableStateFlow(StockUiState())
    val uiState: StateFlow<StockUiState> = _uiState.asStateFlow()

    private var refreshJob: Job? = null

    init {
        refresh()
    }

    fun refreshOnScreenOpen() {
        if (_uiState.value.isSubmitting || refreshJob?.isActive == true) return
        refresh()
    }

    fun refresh() {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            _uiState.update { it.copy(isRefreshing = true, loadError = null) }
            try {
                val loaded = repository.loadLive()
                _uiState.update {
                    it.copy(
                        snapshot = loaded,
                        isRefreshing = false,
                        loadError = null
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isRefreshing = false,
                        loadError = friendlyError(e, "Unable to load stock data. Check your connection and pull to refresh.")
                    )
                }
            }
        }
    }

    internal suspend fun stockInSources(type: StockInSourceType, snapshot: StockSnapshot): List<StockInSource> =
        repository.stockInSources(type, snapshot)

    internal fun receiveStockBatch(
        source: StockInSource?,
        productId: Long,
        supplierId: Long?,
        storageId: Long,
        batchCode: String,
        quantity: Double,
        expiryDate: String,
        referenceCode: String?,
        notes: String?
    ) {
        if (_uiState.value.isSubmitting) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSubmitting = true, submitError = null) }
            try {
                if (source == null) {
                    val createdTx = repository.receiveStockBatch(
                        productId = productId,
                        supplierId = supplierId,
                        storageId = storageId,
                        batchCode = batchCode,
                        quantity = quantity,
                        expiryDate = expiryDate,
                        referenceCode = referenceCode,
                        notes = notes
                    )
                    _uiState.update {
                        it.copy(
                            isSubmitting = false,
                            submitError = null,
                            bannerMessage = "Stock In saved (Movement ID #${createdTx.movementId})",
                            event = StockEvent.StockInSaved(createdTx.movementId)
                        )
                    }
                } else {
                    val batch = repository.receiveStockFromSource(source, storageId, batchCode, quantity, expiryDate, notes)
                    _uiState.update {
                        val label = EnrichedBatch(
                            batch = batch,
                            product = source.product,
                            supplier = source.supplier,
                            storage = it.snapshot?.storageAreas?.firstOrNull { zone -> zone.storageId == batch.storageId }
                        )
                        it.copy(
                            isSubmitting = false,
                            bannerMessage = "Stock In saved for ${source.reference}.",
                            event = StockEvent.StockInReceived(label)
                        )
                    }
                }
                refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isSubmitting = false,
                        submitError = friendlyError(e, "Couldn't save Stock In. Check your details and try again.")
                    )
                }
            }
        }
    }

    fun recordStockMovement(
        batchId: Long,
        currentRemaining: Double,
        mode: String,
        reason: String,
        quantity: Double,
        referenceCode: String?,
        notes: String?
    ) {
        if (_uiState.value.isSubmitting) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSubmitting = true, submitError = null) }
            try {
                val savedTx = repository.recordStockMovement(
                    batchId = batchId,
                    currentRemaining = currentRemaining,
                    mode = mode,
                    reason = reason,
                    quantity = quantity,
                    referenceCode = referenceCode,
                    notes = notes
                )
                val label = when (mode) {
                    "DISPOSAL" -> "Disposal"
                    "ADJUSTMENT" -> "Adjustment (${savedTx.transactionType})"
                    else -> "Stock Out"
                }
                _uiState.update {
                    it.copy(
                        isSubmitting = false,
                        submitError = null,
                        bannerMessage = "$label recorded (Movement #${savedTx.movementId}).",
                        event = StockEvent.MovementSaved(label)
                    )
                }
                refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isSubmitting = false,
                        submitError = friendlyError(e, "Couldn't record stock movement. Please try again.")
                    )
                }
            }
        }
    }

    fun clearSubmitError() {
        _uiState.update { it.copy(submitError = null) }
    }

    fun dismissBanner() {
        _uiState.update { it.copy(bannerMessage = null) }
    }

    fun consumeEvent() {
        _uiState.update { it.copy(event = null) }
    }

    private fun friendlyError(e: Exception, fallback: String): String =
        friendlySupabaseError(e, fallback)
}
