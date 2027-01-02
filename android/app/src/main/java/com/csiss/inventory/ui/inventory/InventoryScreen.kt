package com.csiss.inventory.ui.inventory

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.csiss.inventory.ui.components.CsissErrorBanner
import java.time.LocalDate
import java.time.ZoneId

private val MalaysiaZone: ZoneId = ZoneId.of("Asia/Kuala_Lumpur")

@Composable
fun InventoryScreen(
    modifier: Modifier = Modifier,
    userRole: String? = null
) {
    val isAdmin = userRole == "ADMIN"
    val canEditProducts = isAdmin || userRole == "STAFF"
    val isPreview = LocalInspectionMode.current

    if (isPreview) {
        ProductList(
            products = emptyList(),
            today = LocalDate.now(MalaysiaZone),
            search = "",
            onSearch = {},
            onAdd = if (canEditProducts) ({}) else null,
            onSelect = {},
            onRefresh = {},
            isRefreshing = false,
            showArchived = false,
            onShowArchived = {}
        )
        return
    }

    val viewModel: InventoryViewModel = viewModel()
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val today = LocalDate.now(MalaysiaZone)

    LaunchedEffect(Unit) {
        viewModel.refreshOnScreenOpen()
    }

    var page by rememberSaveable { mutableStateOf("list") }
    var selectedId by rememberSaveable { mutableStateOf<Long?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    var pendingAction by rememberSaveable { mutableStateOf<String?>(null) }
    var showArchived by rememberSaveable { mutableStateOf(false) }

    val selected = uiState.products.firstOrNull { it.id == selectedId }

    val goBack: () -> Unit = {
        if (!uiState.actionSaving && !uiState.isSaving) {
            page = if (page == "edit" && selected != null) "details" else "list"
            viewModel.clearSaveError()
        }
    }

    BackHandler(enabled = page != "list", onBack = goBack)

    // Consume one-shot ViewModel events safely across screen rotations
    LaunchedEffect(uiState.event) {
        when (uiState.event) {
            InventoryEvent.ProductCreated -> {
                search = ""
                showArchived = false
                page = "list"
                viewModel.consumeEvent()
            }
            InventoryEvent.ProductUpdated -> {
                page = "details"
                viewModel.consumeEvent()
            }
            InventoryEvent.ActionCompleted -> {
                pendingAction = null
                selectedId = null
                page = "list"
                viewModel.consumeEvent()
            }
            null -> Unit
        }
    }

    // Guard against stale selection after refresh/deletion so Details isn't blank and Edit can't become Add
    LaunchedEffect(page, selected, uiState.hasLoadedOnce) {
        if (uiState.hasLoadedOnce && (page == "details" || page == "edit") && selected == null) {
            page = "list"
        }
    }

    Column(
        modifier
            .fillMaxSize()
            .background(Background)
    ) {
        if (uiState.loadError.isNotEmpty() && page == "list") {
            CsissErrorBanner(
                message = uiState.loadError,
                onRetry = { viewModel.refresh() },
                retryEnabled = !uiState.isRefreshing,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
            )
        }

        if ((page == "add" || page == "edit") && (uiState.isSaving || uiState.saveError.isNotEmpty())) {
            Text(
                text = if (uiState.isSaving) "Saving product…" else uiState.saveError,
                color = if (uiState.isSaving) Ink else Red,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }

        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            when (page) {
                "list" -> {
                    ProductList(
                        products = uiState.products,
                        today = today,
                        search = search,
                        onSearch = { search = it },
                        onAdd = if (canEditProducts) ({
                            viewModel.clearSaveError()
                            page = "add"
                        }) else null,
                        onSelect = {
                            selectedId = it
                            page = "details"
                        },
                        onRefresh = { viewModel.refresh() },
                        isRefreshing = uiState.isRefreshing,
                        hasLoadedOnce = uiState.hasLoadedOnce,
                        showArchived = showArchived,
                        onShowArchived = { showArchived = it }
                    )
                }

                "details" -> {
                    selected?.let { product ->
                        ProductDetails(
                            product = product,
                            today = today,
                            back = goBack,
                            edit = {
                                viewModel.clearSaveError()
                                page = "edit"
                            },
                            delete = {
                                viewModel.clearActionError()
                                pendingAction = "delete"
                            },
                            archive = {
                                viewModel.clearActionError()
                                pendingAction = "archive"
                            },
                            restore = {
                                viewModel.clearActionError()
                                pendingAction = "restore"
                            },
                            canEditProducts = canEditProducts,
                            isAdmin = isAdmin,
                            busy = uiState.actionSaving
                        )
                    }
                }

                "add" -> {
                    ProductForm(
                        product = null,
                        back = goBack,
                        isAdmin = isAdmin,
                        saving = uiState.isSaving
                    ) { name, category, unit, photo, minimum, description ->
                        if (!canEditProducts) return@ProductForm
                        viewModel.saveProduct(
                            editing = null,
                            isAdmin = isAdmin,
                            resolver = context.contentResolver,
                            name = name,
                            category = category,
                            unit = unit,
                            photo = photo,
                            minimum = minimum,
                            description = description
                        )
                    }
                }

                "edit" -> {
                    selected?.let { editing ->
                        ProductForm(
                            product = editing,
                            back = goBack,
                            isAdmin = isAdmin,
                            saving = uiState.isSaving
                        ) { name, category, unit, photo, minimum, description ->
                            if (!canEditProducts) return@ProductForm
                            viewModel.saveProduct(
                                editing = editing,
                                isAdmin = isAdmin,
                                resolver = context.contentResolver,
                                name = name,
                                category = category,
                                unit = unit,
                                photo = photo,
                                minimum = minimum,
                                description = description
                            )
                        }
                    }
                }
            }
        }
    }

    val action = pendingAction
    val actionProduct = selected
    if (isAdmin && action != null && actionProduct != null) {
        val label = when (action) {
            "archive" -> "Archive"
            "restore" -> "Restore"
            else -> "Delete"
        }
        InventoryDialog(
            onDismissRequest = { if (!uiState.actionSaving) pendingAction = null },
            title = { Text("$label this product?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(
                        when (action) {
                            "archive" -> "Hide ${actionProduct.name} from the active catalogue? Its batch and movement history will be preserved."
                            "restore" -> "Return ${actionProduct.name} to the active catalogue?"
                            else -> "Permanently delete ${actionProduct.name} and any automatic low-stock alerts for it? This action cannot be undone."
                        }
                    )
                    if (uiState.actionError.isNotEmpty()) {
                        Text(uiState.actionError, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !uiState.actionSaving,
                    onClick = { viewModel.performProductAction(actionProduct, action) }
                ) {
                    Text(if (uiState.actionSaving) "Saving…" else label)
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !uiState.actionSaving,
                    onClick = { pendingAction = null }
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Preview(
    showBackground = true,
    widthDp = 390,
    heightDp = 820
)
@Composable
private fun InventoryScreenPreview() {
    InventoryScreen(userRole = "ADMIN")
}
