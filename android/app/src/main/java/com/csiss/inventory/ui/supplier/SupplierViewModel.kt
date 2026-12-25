package com.csiss.inventory.ui.supplier

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.csiss.inventory.data.SupplierActionException
import com.csiss.inventory.data.deleteSupplierData
import com.csiss.inventory.data.friendlySupabaseError
import com.csiss.inventory.data.inviteAndInsertSupplierData
import com.csiss.inventory.data.loadSuppliersData
import com.csiss.inventory.data.setSupplierActiveData
import com.csiss.inventory.data.updateSupplierData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface SupplierEvent {
    data class Invited(val title: String, val message: String) : SupplierEvent
    data object Updated : SupplierEvent
    data object StatusUpdated : SupplierEvent
    data object Deleted : SupplierEvent
}

data class SupplierUiState(
    val suppliers: List<Supplier> = emptyList(),
    val isRefreshing: Boolean = false,
    val hasLoadedData: Boolean = false,
    val loadError: String? = null,
    val isSaving: Boolean = false,
    val saveError: String? = null,
    val isToggling: Boolean = false,
    val toggleError: String? = null,
    val isDeleting: Boolean = false,
    val deleteError: String? = null,
    val event: SupplierEvent? = null
)

class SupplierViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(SupplierUiState())
    val uiState: StateFlow<SupplierUiState> = _uiState.asStateFlow()

    private var refreshJob: Job? = null
    private var initialLoadTriggered = false

    fun loadIfNeeded() {
        if (!initialLoadTriggered) {
            initialLoadTriggered = true
            refresh()
        }
    }

    fun refreshOnScreenOpen() {
        val state = _uiState.value
        if (state.isSaving || state.isToggling || state.isDeleting || refreshJob?.isActive == true) return
        initialLoadTriggered = true
        refresh()
    }

    fun refresh() {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            _uiState.update { it.copy(isRefreshing = true, loadError = null) }
            try {
                val list = loadSuppliersData()
                _uiState.update {
                    it.copy(
                        suppliers = list,
                        hasLoadedData = true,
                        isRefreshing = false,
                        loadError = null
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("SupplierRead", "Failed to load suppliers", e)
                _uiState.update {
                    it.copy(
                        isRefreshing = false,
                        loadError = friendlySupabaseError(
                            e,
                            "Couldn't load suppliers. Check your connection and pull to refresh."
                        )
                    )
                }
            }
        }
    }

    fun inviteSupplier(
        name: String,
        contactPerson: String,
        phone: String,
        email: String,
        address: String,
        username: String
    ) {
        if (_uiState.value.isSaving) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true, saveError = null) }
            try {
                val created = inviteAndInsertSupplierData(
                    name = name,
                    contactPerson = contactPerson,
                    phone = phone,
                    email = email,
                    address = address,
                    username = username
                )
                _uiState.update { state ->
                    val updatedList = (listOf(created) + state.suppliers.filterNot { it.id == created.id })
                        .sortedForDisplay()
                    state.copy(
                        suppliers = updatedList,
                        hasLoadedData = true,
                        isSaving = false,
                        saveError = null,
                        event = SupplierEvent.Invited(
                            title = "Supplier Invited",
                            message = "${created.name} has been added and an invitation email was sent to ${created.email}."
                        )
                    )
                }
                refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: SupplierActionException) {
                Log.w("SupplierInvite", "${e.code}: ${e.message}")
                val message = when (e.code) {
                    "EMAIL_ALREADY_REGISTERED" ->
                        "An account with this email already exists. Use a different representative email."
                    else ->
                        e.message.ifBlank { "Unable to invite supplier. Please try again." }
                }
                _uiState.update { it.copy(isSaving = false, saveError = message) }
            } catch (e: Exception) {
                Log.e("SupplierInvite", "Unexpected invite error", e)
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        saveError = "Unable to send supplier invitation. Check your connection and try again."
                    )
                }
            }
        }
    }

    fun updateSupplier(
        supplierId: Long,
        name: String,
        contactPerson: String,
        phone: String,
        email: String,
        address: String
    ) {
        if (_uiState.value.isSaving) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true, saveError = null) }
            try {
                val updated = updateSupplierData(
                    supplierId = supplierId,
                    name = name,
                    contactPerson = contactPerson,
                    phone = phone,
                    email = email,
                    address = address
                )
                _uiState.update { state ->
                    val updatedList = state.suppliers
                        .map { if (it.id == supplierId) updated else it }
                        .sortedForDisplay()
                    state.copy(
                        suppliers = updatedList,
                        isSaving = false,
                        saveError = null,
                        event = SupplierEvent.Updated
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SupplierActionException) {
                Log.w("SupplierUpdate", "${e.code}: ${e.message}")
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        saveError = e.message.ifBlank { "Failed to update supplier." }
                    )
                }
            } catch (e: Exception) {
                Log.e("SupplierUpdate", "Unexpected update error", e)
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        saveError = "Failed to save supplier changes. Check your connection and try again."
                    )
                }
            }
        }
    }

    fun setSupplierActive(supplierId: Long, isActive: Boolean) {
        if (_uiState.value.isToggling) return
        viewModelScope.launch {
            _uiState.update { it.copy(isToggling = true, toggleError = null) }
            try {
                val updated = setSupplierActiveData(supplierId, isActive)
                _uiState.update { state ->
                    val updatedList = state.suppliers
                        .map { if (it.id == supplierId) updated else it }
                        .sortedForDisplay()
                    state.copy(
                        suppliers = updatedList,
                        isToggling = false,
                        toggleError = null,
                        event = SupplierEvent.StatusUpdated
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SupplierActionException) {
                Log.w("SupplierToggle", "${e.code}: ${e.message}")
                _uiState.update {
                    it.copy(
                        isToggling = false,
                        toggleError = e.message.ifBlank { "Failed to update supplier status." }
                    )
                }
            } catch (e: Exception) {
                Log.e("SupplierToggle", "Unexpected status toggle error", e)
                _uiState.update {
                    it.copy(
                        isToggling = false,
                        toggleError = "Failed to update supplier status. Check your connection and try again."
                    )
                }
            }
        }
    }

    fun deleteSupplier(supplierId: Long) {
        if (_uiState.value.isDeleting) return
        viewModelScope.launch {
            _uiState.update { it.copy(isDeleting = true, deleteError = null) }
            try {
                deleteSupplierData(supplierId)
                _uiState.update { state ->
                    state.copy(
                        suppliers = state.suppliers.filterNot { it.id == supplierId },
                        isDeleting = false,
                        deleteError = null,
                        event = SupplierEvent.Deleted
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SupplierActionException) {
                Log.w("SupplierDelete", "${e.code}: ${e.message}")
                _uiState.update {
                    it.copy(
                        isDeleting = false,
                        deleteError = e.message.ifBlank {
                            "Unable to delete supplier. It may be linked to existing records."
                        }
                    )
                }
            } catch (e: Exception) {
                Log.e("SupplierDelete", "Unexpected delete error", e)
                _uiState.update {
                    it.copy(
                        isDeleting = false,
                        deleteError = "Unable to delete supplier right now. Check your connection and try again."
                    )
                }
            }
        }
    }

    fun clearSaveError() {
        _uiState.update { it.copy(saveError = null) }
    }

    fun clearToggleError() {
        _uiState.update { it.copy(toggleError = null) }
    }

    fun clearDeleteError() {
        _uiState.update { it.copy(deleteError = null) }
    }

    fun consumeEvent() {
        _uiState.update { it.copy(event = null) }
    }

    private fun List<Supplier>.sortedForDisplay(): List<Supplier> =
        sortedWith(compareByDescending<Supplier> { it.isActive }.thenBy { it.name.lowercase() })
}
