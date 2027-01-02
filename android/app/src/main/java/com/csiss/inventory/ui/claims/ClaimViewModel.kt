package com.csiss.inventory.ui.claims

import android.content.ContentResolver
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.csiss.inventory.data.ClaimHistory
import com.csiss.inventory.data.ClaimOptions
import com.csiss.inventory.data.ClaimRepository
import com.csiss.inventory.data.PickedRefundReceiptInfo
import com.csiss.inventory.data.SupabaseClientProvider
import com.csiss.inventory.data.SupplierClaim
import com.csiss.inventory.data.friendlySupabaseError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal object ClaimStatusBuckets {
    val pendingStatuses: Set<String> = setOf("PENDING")
    val supplierActiveStatuses: Set<String> = setOf("APPROVED", "PROCESSING", "DISPATCHED")
    val supplierDoneStatuses: Set<String> = setOf("DELIVERED", "REFUND_ISSUED", "CLOSED", "REJECTED", "CANCELLED")
    val staffActiveStatuses: Set<String> = setOf("APPROVED", "PROCESSING", "DISPATCHED", "DELIVERED", "REFUND_ISSUED")
    val staffDoneStatuses: Set<String> = setOf("CLOSED", "REJECTED", "CANCELLED")

    fun activeStatuses(isSupplier: Boolean): Set<String> =
        if (isSupplier) supplierActiveStatuses else staffActiveStatuses

    fun doneStatuses(isSupplier: Boolean): Set<String> =
        if (isSupplier) supplierDoneStatuses else staffDoneStatuses

    fun filterClaims(
        claims: List<SupplierClaim>,
        options: ClaimOptions?,
        filterStatus: String,
        isSupplier: Boolean,
        searchQuery: String
    ): List<SupplierClaim> {
        val active = activeStatuses(isSupplier)
        val done = doneStatuses(isSupplier)
        val statusFiltered = when (filterStatus) {
            "ALL" -> claims
            "ACTIVE" -> claims.filter { it.status in active }
            "DONE" -> claims.filter { it.status in done }
            else -> claims.filter { it.status == filterStatus }
        }
        val query = searchQuery.trim()
        if (query.isEmpty()) return statusFiltered

        val productsById = options?.products.orEmpty().associateBy { it.id }
        val suppliersById = options?.suppliers.orEmpty().associateBy { it.id }
        val batchesById = options?.batches.orEmpty().associateBy { it.id }

        return statusFiltered.filter { claim ->
            val product = productsById[claim.productId]
            val supplier = suppliersById[claim.supplierId]
            val batch = claim.batchId?.let { batchesById[it] }
            claim.claimCode.orEmpty().contains(query, ignoreCase = true) ||
                product?.name.orEmpty().contains(query, ignoreCase = true) ||
                product?.code.orEmpty().contains(query, ignoreCase = true) ||
                supplier?.name.orEmpty().contains(query, ignoreCase = true) ||
                batch?.batchCode.orEmpty().contains(query, ignoreCase = true) ||
                claim.reasonDescription.contains(query, ignoreCase = true)
        }
    }
}

sealed interface ClaimEvent {
    data class ClaimSaved(val claimId: Long, val isNew: Boolean) : ClaimEvent
    data class ClaimTransitioned(val newStatus: String) : ClaimEvent
}

data class ClaimDetailState(
    val claimId: Long? = null,
    val history: List<ClaimHistory> = emptyList(),
    val requesterName: String? = null,
    val isLoading: Boolean = false,
    val error: String? = null
)

data class ClaimUiState(
    val options: ClaimOptions? = null,
    val claims: List<SupplierClaim> = emptyList(),
    val isLoading: Boolean = false,
    val hasLoaded: Boolean = false,
    val isSubmitting: Boolean = false,
    val loadError: String? = null,
    val formError: String? = null,
    val actionError: String? = null,
    val message: String? = null,
    val detail: ClaimDetailState = ClaimDetailState(),
    val event: ClaimEvent? = null
) {
    val pendingCount: Int
        get() = claims.count { it.status in ClaimStatusBuckets.pendingStatuses }

    fun activeCount(isSupplierView: Boolean): Int {
        val active = ClaimStatusBuckets.activeStatuses(isSupplierView)
        return claims.count { it.status in active }
    }

    fun doneCount(isSupplierView: Boolean): Int {
        val done = ClaimStatusBuckets.doneStatuses(isSupplierView)
        return claims.count { it.status in done }
    }

    val isSupplier: Boolean get() = options?.role == "SUPPLIER"
    val isAdmin: Boolean get() = options?.role == "ADMIN"
    val isStaffOrAdmin: Boolean get() = options?.role in setOf("STAFF", "ADMIN")

    fun canEditOrCancel(claim: SupplierClaim): Boolean {
        if (claim.status != "PENDING") return false
        if (isAdmin) return true
        return isStaffOrAdmin && options?.userId != null && claim.createdBy == options.userId
    }
}

class ClaimViewModel(
    private val repo: ClaimRepository = ClaimRepository(SupabaseClientProvider.client)
) : ViewModel() {

    private val _uiState = MutableStateFlow(ClaimUiState())
    val uiState: StateFlow<ClaimUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null
    private var detailJob: Job? = null
    private var initialLoadTriggered = false

    fun loadIfNeeded() {
        if (!initialLoadTriggered) {
            initialLoadTriggered = true
            load()
        }
    }

    fun refreshOnScreenOpen() {
        if (_uiState.value.isSubmitting || loadJob?.isActive == true) return
        initialLoadTriggered = true
        load()
    }

    fun load() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, loadError = null) }
            try {
                val (loadedOptions, loadedClaims) = coroutineScope {
                    val optionsDeferred = async { repo.options() }
                    val claimsDeferred = async { repo.claims() }
                    optionsDeferred.await() to claimsDeferred.await()
                }
                _uiState.update {
                    it.copy(
                        options = loadedOptions,
                        claims = loadedClaims,
                        isLoading = false,
                        hasLoaded = true,
                        loadError = null
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("ClaimLoad", "Failed to load claims", e)
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        loadError = friendlyError(
                            e,
                            "Couldn't load supplier claims. Check your connection and pull to refresh."
                        )
                    )
                }
            }
        }
    }

    fun loadClaimDetail(claimId: Long) {
        detailJob?.cancel()
        _uiState.update {
            it.copy(
                detail = ClaimDetailState(
                    claimId = claimId,
                    isLoading = true
                )
            )
        }
        detailJob = viewModelScope.launch {
            try {
                val (historyList, requester) = coroutineScope {
                    val historyDeferred = async { repo.history(claimId) }
                    val requesterDeferred = async {
                        try {
                            repo.requesterName(claimId)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w("ClaimDetail", "Failed to fetch requester name", e)
                            null
                        }
                    }
                    historyDeferred.await() to requesterDeferred.await()
                }
                _uiState.update { state ->
                    if (state.detail.claimId != claimId) {
                        state
                    } else {
                        state.copy(
                            detail = ClaimDetailState(
                                claimId = claimId,
                                history = historyList,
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
                Log.e("ClaimDetail", "Failed to load claim history", e)
                _uiState.update { state ->
                    if (state.detail.claimId != claimId) {
                        state
                    } else {
                        state.copy(
                            detail = state.detail.copy(
                                isLoading = false,
                                error = friendlyError(e, "Unable to load status history.")
                            )
                        )
                    }
                }
            }
        }
    }

    fun clearDetail() {
        detailJob?.cancel()
        _uiState.update { it.copy(detail = ClaimDetailState()) }
    }

    fun save(
        claimId: Long?,
        productId: Long,
        supplierId: Long,
        batchId: Long?,
        qty: Double,
        claimType: String,
        reasonCat: String,
        reasonDesc: String,
        existingEvidenceUrl: String?,
        evidenceUri: Uri?,
        resolver: ContentResolver?,
        evidenceNote: String?,
        priority: String
    ) {
        if (_uiState.value.isSubmitting) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSubmitting = true, formError = null) }
            var uploadedEvidencePath: String? = null
            try {
                val finalEvidence = when {
                    evidenceUri != null && resolver != null -> {
                        repo.uploadEvidenceImage(resolver, evidenceUri).also {
                            uploadedEvidencePath = it
                        }
                    }
                    else -> existingEvidenceUrl?.takeIf { it.isNotBlank() }
                }

                val savedId = repo.save(
                    claimId = claimId,
                    productId = productId,
                    supplierId = supplierId,
                    batchId = batchId,
                    affectedQuantity = qty,
                    claimType = claimType,
                    reasonCategory = reasonCat,
                    reasonDescription = reasonDesc,
                    evidenceUrl = finalEvidence,
                    evidenceNote = evidenceNote?.trim()?.takeIf { it.isNotBlank() },
                    priority = priority
                )
                val isNew = claimId == null
                _uiState.update {
                    it.copy(
                        isSubmitting = false,
                        formError = null,
                        message = if (isNew) "Claim submitted." else "Claim updated.",
                        event = ClaimEvent.ClaimSaved(savedId, isNew)
                    )
                }
                load()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                repo.deleteQrImageQuietly(uploadedEvidencePath)
                Log.e("ClaimSave", "Failed to save claim", e)
                val msg = e.message.orEmpty()
                val detailedError = when {
                    msg.contains("row-level security", ignoreCase = true) ||
                        msg.contains("403", ignoreCase = true) ||
                        msg.contains("Unauthorized", ignoreCase = true) ->
                        "Permission denied while uploading the evidence photo. Ensure the claim-evidence storage policy migration is applied."
                    msg.contains("p_evidence_note", ignoreCase = true) ||
                        msg.contains("supplier_claim_save", ignoreCase = true) ->
                        "Unable to save claim evidence. Ensure the latest claim evidence migration is applied."
                    else -> friendlyError(
                        e,
                        "Unable to save claim. Check your details and try again."
                    )
                }
                _uiState.update {
                    it.copy(
                        isSubmitting = false,
                        formError = detailedError
                    )
                }
            }
        }
    }

    fun transition(
        claimId: Long,
        newStatus: String,
        note: String? = null,
        reference: String? = null,
        receiptId: Long? = null,
        refundReceiptUri: Uri? = null,
        resolver: ContentResolver? = null
    ) {
        if (_uiState.value.isSubmitting) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSubmitting = true, actionError = null) }
            var uploadedReceiptPath: String? = null
            try {
                val receiptPath = if (newStatus == "REFUND_ISSUED" && refundReceiptUri != null && resolver != null) {
                    repo.uploadRefundReceipt(resolver, refundReceiptUri, claimId).also {
                        uploadedReceiptPath = it
                    }
                } else {
                    null
                }
                repo.transition(
                    claimId = claimId,
                    newStatus = newStatus,
                    note = note,
                    reference = reference,
                    receiptId = receiptId,
                    refundReceiptUrl = receiptPath
                )
                val friendlyStatus = newStatus.replace('_', ' ').lowercase()
                    .replaceFirstChar { it.uppercase() }
                if (newStatus == "DISPATCHED") {
                    loadJob?.cancel()
                    detailJob?.cancel()
                    val (refreshedClaims, refreshedHistory) = coroutineScope {
                        val claimsDeferred = async {
                            try {
                                repo.claims()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Log.w("ClaimLoad", "Failed to refresh claims after dispatch", e)
                                null
                            }
                        }
                        val historyDeferred = async {
                            try {
                                repo.history(claimId)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Log.w("ClaimDetail", "Failed to refresh history after dispatch", e)
                                null
                            }
                        }
                        claimsDeferred.await() to historyDeferred.await()
                    }
                    _uiState.update { state ->
                        val updatedDetail = if (refreshedHistory != null && state.detail.claimId == claimId) {
                            state.detail.copy(
                                history = refreshedHistory,
                                isLoading = false,
                                error = null
                            )
                        } else {
                            state.detail
                        }
                        state.copy(
                            claims = refreshedClaims ?: state.claims,
                            hasLoaded = if (refreshedClaims != null) true else state.hasLoaded,
                            isLoading = false,
                            loadError = if (refreshedClaims != null) null else state.loadError,
                            detail = updatedDetail,
                            isSubmitting = false,
                            actionError = null,
                            message = "Replacement dispatched. Tracking barcode generated.",
                            event = ClaimEvent.ClaimTransitioned(newStatus)
                        )
                    }
                    if (refreshedClaims == null) {
                        load()
                    }
                    if (refreshedHistory == null) {
                        loadClaimDetail(claimId)
                    }
                } else {
                    val msg = if (newStatus == "REFUND_ISSUED" && uploadedReceiptPath != null) {
                        "Refund receipt uploaded and marked as Refund Issued."
                    } else {
                        "Claim updated to $friendlyStatus."
                    }
                    _uiState.update {
                        it.copy(
                            isSubmitting = false,
                            actionError = null,
                            message = msg,
                            event = ClaimEvent.ClaimTransitioned(newStatus)
                        )
                    }
                    load()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                repo.deleteQrImageQuietly(uploadedReceiptPath)
                Log.e("ClaimTransition", "Failed to transition claim $claimId -> $newStatus", e)
                val rawMsg = e.message.orEmpty()
                val detailedError = when {
                    uploadedReceiptPath != null && (
                        rawMsg.contains("row-level security", ignoreCase = true) ||
                            rawMsg.contains("403", ignoreCase = true) ||
                            rawMsg.contains("Unauthorized", ignoreCase = true)
                        ) ->
                        "Permission denied while uploading the refund receipt. Ensure the claim refund receipt migration is applied."
                    rawMsg.contains("p_refund_receipt_url", ignoreCase = true) ->
                        "Unable to save refund receipt. Ensure the latest claim refund receipt migration is applied."
                    else -> friendlyError(
                        e,
                        "Unable to update claim status. Please try again."
                    )
                }
                _uiState.update {
                    it.copy(
                        isSubmitting = false,
                        actionError = detailedError
                    )
                }
            }
        }
    }

    fun selectResolution(
        claimId: Long,
        claimType: String,
        qrUri: Uri?,
        resolver: ContentResolver?,
        existingQrPath: String?,
        note: String? = null
    ) {
        if (_uiState.value.isSubmitting) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSubmitting = true, actionError = null) }
            var uploadedPath: String? = null
            try {
                val normalizedType = claimType.trim().uppercase()
                val qrPath = if (normalizedType == "REFUND") {
                    when {
                        qrUri != null && resolver != null -> {
                            repo.uploadRefundQrImage(resolver, qrUri).also { uploadedPath = it }
                        }
                        !existingQrPath.isNullOrBlank() -> existingQrPath
                        else -> error("Please provide a payment QR code image when claiming money back.")
                    }
                } else {
                    null
                }

                repo.selectResolution(
                    claimId = claimId,
                    claimType = normalizedType,
                    refundQrUrl = qrPath,
                    note = note
                )

                val summary = if (normalizedType == "REFUND") {
                    "Resolution selected: Claim Money Back with QR code."
                } else {
                    "Resolution selected: Receive New Supply."
                }
                _uiState.update {
                    it.copy(
                        isSubmitting = false,
                        actionError = null,
                        message = summary,
                        event = ClaimEvent.ClaimTransitioned("APPROVED")
                    )
                }
                load()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                repo.deleteQrImageQuietly(uploadedPath)
                Log.e("ClaimResolution", "Failed to save resolution for claim $claimId", e)
                val msg = e.message.orEmpty()
                val detailedError = when {
                    msg.contains("row-level security", ignoreCase = true) ||
                        msg.contains("403", ignoreCase = true) ||
                        msg.contains("Unauthorized", ignoreCase = true) ->
                        "Permission denied while uploading the QR image. Please sign in with an active Admin account and try again."
                    msg.contains("supplier_claim_select_resolution", ignoreCase = true) ->
                        "Resolution service is temporarily unavailable. Please try again later or contact your administrator."
                    else -> friendlyError(
                        e,
                        "Unable to save resolution selection. Please check the QR image and try again."
                    )
                }
                _uiState.update {
                    it.copy(
                        isSubmitting = false,
                        actionError = detailedError
                    )
                }
            }
        }
    }

    suspend fun downloadQrBitmap(path: String): Bitmap? =
        repo.downloadQrBitmap(path)

    suspend fun downloadStorageBytes(path: String): ByteArray =
        repo.downloadStorageBytes(path)

    suspend fun decodeQrBitmapFromUri(resolver: ContentResolver, uri: Uri): Bitmap? =
        repo.decodeQrBitmapFromUri(resolver, uri)

    suspend fun inspectPickedRefundReceipt(resolver: ContentResolver, uri: Uri): PickedRefundReceiptInfo =
        repo.inspectPickedRefundReceipt(resolver, uri)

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

    private fun friendlyError(e: Exception, fallback: String): String =
        friendlySupabaseError(e, fallback)
}
