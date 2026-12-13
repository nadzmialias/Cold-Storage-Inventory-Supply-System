package com.csiss.inventory.ui.supplier

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.csiss.inventory.ui.components.CsissLightRefreshIndicator

private enum class SupplierPage {
    List, Details, Add, Edit
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SupplierScreen(
    modifier: Modifier = Modifier,
    userRole: String = "STAFF",
    viewModel: SupplierViewModel = viewModel()
) {
    val isAdmin = userRole == "ADMIN"
    val isPreview = LocalInspectionMode.current
    val uiState by viewModel.uiState.collectAsState()
    val pullToRefreshState = rememberPullToRefreshState()

    LaunchedEffect(isPreview) {
        if (!isPreview) {
            viewModel.loadIfNeeded()
        }
    }

    var page by rememberSaveable { mutableStateOf(SupplierPage.List) }
    var selectedId by rememberSaveable { mutableStateOf<Long?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    var deleteDialog by rememberSaveable { mutableStateOf(false) }
    var toggleDialog by rememberSaveable { mutableStateOf(false) }
    var noticeTitle by rememberSaveable { mutableStateOf<String?>(null) }
    var noticeMessage by rememberSaveable { mutableStateOf<String?>(null) }

    val selected = remember(uiState.suppliers, selectedId) {
        uiState.suppliers.firstOrNull { it.id == selectedId }
    }

    // Enforce Admin-only access to Add/Edit routes outside composition
    LaunchedEffect(page, isAdmin) {
        if (!isAdmin && (page == SupplierPage.Add || page == SupplierPage.Edit)) {
            page = SupplierPage.List
            deleteDialog = false
            toggleDialog = false
        }
    }

    // Return safely to List if the selected supplier is no longer present after a refresh
    LaunchedEffect(page, selected, uiState.hasLoadedData) {
        if ((page == SupplierPage.Details || page == SupplierPage.Edit) &&
            uiState.hasLoadedData &&
            selected == null
        ) {
            page = SupplierPage.List
            selectedId = null
            deleteDialog = false
            toggleDialog = false
        }
    }

    // Handle one-shot ViewModel events
    LaunchedEffect(uiState.event) {
        when (val event = uiState.event) {
            is SupplierEvent.Invited -> {
                page = SupplierPage.List
                noticeTitle = event.title
                noticeMessage = event.message
                viewModel.consumeEvent()
            }
            SupplierEvent.Updated -> {
                page = SupplierPage.Details
                viewModel.consumeEvent()
            }
            SupplierEvent.StatusUpdated -> {
                toggleDialog = false
                viewModel.consumeEvent()
            }
            SupplierEvent.Deleted -> {
                deleteDialog = false
                selectedId = null
                page = SupplierPage.List
                viewModel.consumeEvent()
            }
            null -> Unit
        }
    }

    val isBusy = uiState.isSaving || uiState.isDeleting || uiState.isToggling

    val goBack: () -> Unit = {
        if (!isBusy) {
            viewModel.clearSaveError()
            page = when (page) {
                SupplierPage.Edit -> SupplierPage.Details
                SupplierPage.Details -> SupplierPage.List
                SupplierPage.Add -> SupplierPage.List
                SupplierPage.List -> SupplierPage.List
            }
        }
    }

    BackHandler(enabled = page != SupplierPage.List, onBack = goBack)

    Column(
        modifier
            .fillMaxSize()
            .background(Background)
    ) {
        if (!isPreview && !uiState.loadError.isNullOrBlank() && page == SupplierPage.List) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = uiState.loadError.orEmpty(),
                    color = Red,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = { viewModel.refresh() },
                    enabled = !uiState.isRefreshing
                ) {
                    Text("Retry", color = Blue)
                }
            }
        }

        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            when (page) {
                SupplierPage.List -> {
                    PullToRefreshBox(
                        isRefreshing = uiState.isRefreshing,
                        onRefresh = { if (!isPreview) viewModel.refresh() },
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Background),
                        state = pullToRefreshState,
                        indicator = {
                            CsissLightRefreshIndicator(
                                state = pullToRefreshState,
                                isRefreshing = uiState.isRefreshing,
                                modifier = Modifier.align(Alignment.TopCenter)
                            )
                        }
                    ) {
                        SupplierList(
                            hasLoadedData = uiState.hasLoadedData || isPreview,
                            suppliers = uiState.suppliers,
                            search = search,
                            onSearch = { search = it },
                            onAdd = if (isAdmin) {
                                {
                                    viewModel.clearSaveError()
                                    page = SupplierPage.Add
                                }
                            } else null,
                            onSelect = { id ->
                                selectedId = id
                                page = SupplierPage.Details
                            },
                            isRefreshing = uiState.isRefreshing
                        )
                    }
                }

                SupplierPage.Details -> {
                    selected?.let { current ->
                        SupplierDetails(
                            supplier = current,
                            isAdmin = isAdmin,
                            back = { page = SupplierPage.List },
                            edit = {
                                if (isAdmin) {
                                    viewModel.clearSaveError()
                                    page = SupplierPage.Edit
                                }
                            },
                            toggleActive = {
                                if (isAdmin) {
                                    viewModel.clearToggleError()
                                    toggleDialog = true
                                }
                            },
                            delete = {
                                if (isAdmin) {
                                    viewModel.clearDeleteError()
                                    deleteDialog = true
                                }
                            }
                        )
                    }
                }

                SupplierPage.Add -> {
                    if (isAdmin) {
                        SupplierForm(
                            supplier = null,
                            isSaving = uiState.isSaving,
                            serverError = uiState.saveError,
                            onClearServerError = { viewModel.clearSaveError() },
                            back = goBack,
                            save = { name, contactPerson, phone, email, address, username ->
                                viewModel.inviteSupplier(
                                    name = name,
                                    contactPerson = contactPerson,
                                    phone = phone,
                                    email = email,
                                    address = address,
                                    username = username
                                )
                            }
                        )
                    }
                }

                SupplierPage.Edit -> {
                    val current = selected
                    if (isAdmin && current != null) {
                        SupplierForm(
                            supplier = current,
                            isSaving = uiState.isSaving,
                            serverError = uiState.saveError,
                            onClearServerError = { viewModel.clearSaveError() },
                            back = goBack,
                            save = { name, contactPerson, phone, email, address, _ ->
                                viewModel.updateSupplier(
                                    supplierId = current.id,
                                    name = name,
                                    contactPerson = contactPerson,
                                    phone = phone,
                                    email = email,
                                    address = address
                                )
                            },
                            delete = {
                                viewModel.clearDeleteError()
                                deleteDialog = true
                            }
                        )
                    }
                }
            }
        }
    }

    if (deleteDialog && isAdmin && selected != null) {
        AlertDialog(
            onDismissRequest = {
                if (!uiState.isDeleting) {
                    deleteDialog = false
                    viewModel.clearDeleteError()
                }
            },
            containerColor = White,
            title = { Text("Delete Supplier", color = Ink) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Are you sure you want to permanently delete \"${selected.name}\"? Any linked supplier portal account will also be removed.",
                        color = Muted
                    )
                    if (!uiState.deleteError.isNullOrBlank()) {
                        Text(
                            text = uiState.deleteError.orEmpty(),
                            color = Red,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !uiState.isDeleting,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Red,
                        contentColor = White
                    ),
                    onClick = { viewModel.deleteSupplier(selected.id) }
                ) {
                    if (uiState.isDeleting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = White
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Deleting…")
                    } else {
                        Text("Delete")
                    }
                }
            },
            dismissButton = {
                OutlinedButton(
                    enabled = !uiState.isDeleting,
                    onClick = {
                        deleteDialog = false
                        viewModel.clearDeleteError()
                    }
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    if (toggleDialog && isAdmin && selected != null) {
        val targetStatus = !selected.isActive
        AlertDialog(
            onDismissRequest = {
                if (!uiState.isToggling) {
                    toggleDialog = false
                    viewModel.clearToggleError()
                }
            },
            containerColor = White,
            title = {
                Text(
                    text = if (targetStatus) "Activate Supplier" else "Deactivate Supplier",
                    color = Ink
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (targetStatus) {
                            "Are you sure you want to activate \"${selected.name}\"? Their supplier portal account will also be re-enabled."
                        } else {
                            "Are you sure you want to deactivate \"${selected.name}\"? Their supplier portal account will also be suspended."
                        },
                        color = Muted
                    )
                    if (!uiState.toggleError.isNullOrBlank()) {
                        Text(
                            text = uiState.toggleError.orEmpty(),
                            color = Red,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !uiState.isToggling,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (targetStatus) Green else Color(0xFFF59E0B),
                        contentColor = White
                    ),
                    onClick = { viewModel.setSupplierActive(selected.id, targetStatus) }
                ) {
                    if (uiState.isToggling) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = White
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Updating…")
                    } else {
                        Text("Confirm")
                    }
                }
            },
            dismissButton = {
                OutlinedButton(
                    enabled = !uiState.isToggling,
                    onClick = {
                        toggleDialog = false
                        viewModel.clearToggleError()
                    }
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    if (noticeTitle != null && noticeMessage != null) {
        AlertDialog(
            onDismissRequest = {
                noticeTitle = null
                noticeMessage = null
            },
            containerColor = White,
            title = {
                Text(
                    text = noticeTitle.orEmpty(),
                    color = Ink
                )
            },
            text = {
                Text(
                    text = noticeMessage.orEmpty(),
                    color = Muted
                )
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Blue,
                        contentColor = White
                    ),
                    onClick = {
                        noticeTitle = null
                        noticeMessage = null
                    }
                ) {
                    Text("OK")
                }
            }
        )
    }
}
