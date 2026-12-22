package com.csiss.inventory.ui.inventory

import android.content.ContentResolver
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.csiss.inventory.data.CategoryOption
import com.csiss.inventory.data.UnitOption
import com.csiss.inventory.data.changeInventoryProductState
import com.csiss.inventory.data.friendlySupabaseError
import com.csiss.inventory.data.insertInventoryProduct
import com.csiss.inventory.data.loadInventoryProducts
import com.csiss.inventory.data.updateInventoryProduct
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal sealed interface InventoryEvent {
    data object ProductCreated : InventoryEvent
    data object ProductUpdated : InventoryEvent
    data object ActionCompleted : InventoryEvent
}

internal data class InventoryUiState(
    val products: List<Product> = emptyList(),
    val isRefreshing: Boolean = true,
    val hasLoadedOnce: Boolean = false,
    val loadError: String = "",
    val isSaving: Boolean = false,
    val saveError: String = "",
    val actionSaving: Boolean = false,
    val actionError: String = "",
    val event: InventoryEvent? = null
)

internal class InventoryViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(InventoryUiState())
    val uiState: StateFlow<InventoryUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null

    init {
        refresh()
    }

    fun refreshOnScreenOpen() {
        val state = _uiState.value
        if (state.isSaving || state.actionSaving || loadJob?.isActive == true) return
        refresh()
    }

    fun refresh() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isRefreshing = true, loadError = "") }
            try {
                val loaded = loadInventoryProducts(active = null)
                _uiState.update {
                    it.copy(
                        products = loaded,
                        isRefreshing = false,
                        hasLoadedOnce = true,
                        loadError = ""
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("InventoryViewModel", "Failed to load inventory", e)
                _uiState.update {
                    it.copy(
                        isRefreshing = false,
                        loadError = friendlySupabaseError(
                            e,
                            "Unable to load inventory. Check your connection and pull to refresh."
                        )
                    )
                }
            }
        }
    }

    fun saveProduct(
        editing: Product?,
        isAdmin: Boolean,
        resolver: ContentResolver,
        name: String,
        category: CategoryOption,
        unit: UnitOption,
        photo: Uri?,
        minimum: Double,
        description: String
    ) {
        if (_uiState.value.isSaving) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true, saveError = "") }
            try {
                if (editing == null) {
                    insertInventoryProduct(
                        resolver = resolver,
                        name = name,
                        category = category,
                        unit = unit,
                        photo = photo,
                        minimum = minimum,
                        description = description
                    )
                    _uiState.update {
                        it.copy(
                            isSaving = false,
                            saveError = "",
                            event = InventoryEvent.ProductCreated
                        )
                    }
                    refresh()
                } else {
                    val savedImagePath = updateInventoryProduct(
                        productId = editing.id,
                        name = name,
                        category = category,
                        unit = unit,
                        minimum = minimum.takeIf { isAdmin },
                        description = description,
                        resolver = resolver,
                        photo = photo,
                        previousImagePath = editing.imagePath
                    )

                    _uiState.update { state ->
                        val updatedList = state.products.map { item ->
                            if (item.id == editing.id) {
                                item.copy(
                                    name = name,
                                    category = category.name,
                                    unit = unit.name,
                                    photo = null,
                                    imagePath = savedImagePath ?: item.imagePath,
                                    minimum = if (isAdmin) minimum else item.minimum,
                                    description = description
                                )
                            } else {
                                item
                            }
                        }
                        state.copy(
                            products = updatedList,
                            isSaving = false,
                            saveError = "",
                            event = InventoryEvent.ProductUpdated
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("InventoryViewModel", "Failed to save product: ${e.javaClass.simpleName}", e)
                val fallback = if (editing == null) {
                    "Couldn't save product. Please check your details and try again."
                } else {
                    "Couldn't update product. Please check your details and try again."
                }
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        saveError = friendlyError(e, fallback)
                    )
                }
            }
        }
    }

    fun performProductAction(product: Product, action: String) {
        if (_uiState.value.actionSaving) return
        viewModelScope.launch {
            _uiState.update { it.copy(actionSaving = true, actionError = "") }
            try {
                changeInventoryProductState(
                    productId = product.id,
                    action = action,
                    imagePath = product.imagePath
                )
                _uiState.update { state ->
                    val updatedList = if (action == "delete") {
                        state.products.filterNot { it.id == product.id }
                    } else {
                        state.products.map { item ->
                            if (item.id == product.id) {
                                item.copy(isActive = action == "restore")
                            } else {
                                item
                            }
                        }
                    }
                    state.copy(
                        products = updatedList,
                        actionSaving = false,
                        actionError = "",
                        event = InventoryEvent.ActionCompleted
                    )
                }
                refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("InventoryViewModel", "Failed to $action product", e)
                _uiState.update {
                    it.copy(
                        actionSaving = false,
                        actionError = friendlySupabaseError(
                            e,
                            "Couldn't ${action.lowercase()} this product. Refresh and try again."
                        )
                    )
                }
            }
        }
    }

    fun clearSaveError() {
        _uiState.update { it.copy(saveError = "") }
    }

    fun clearActionError() {
        _uiState.update { it.copy(actionError = "") }
    }

    fun consumeEvent() {
        _uiState.update { it.copy(event = null) }
    }

    private fun friendlyError(e: Exception, fallback: String): String =
        friendlySupabaseError(e, fallback)
}
