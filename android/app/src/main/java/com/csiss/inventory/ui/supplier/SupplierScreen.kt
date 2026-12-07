package com.csiss.inventory.ui.supplier

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.ExperimentalMaterial3Api
import com.csiss.inventory.ui.components.CsissLightRefreshIndicator
import androidx.compose.ui.Alignment
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import com.csiss.inventory.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class SupplierPage {
    List, Details, Add, Edit
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SupplierScreen(
    modifier: Modifier = Modifier,
    userRole: String = "STAFF",
    onHome: (() -> Unit)? = null,
    onAlerts: (() -> Unit)? = null,
    onProfile: (() -> Unit)? = null
) {
    val isAdmin = userRole == "ADMIN"
    val isPreview = LocalInspectionMode.current
    val scope = rememberCoroutineScope()

    var databaseStatus by remember { mutableStateOf("") }
    var isSaving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf("") }
    var noticeDialog by remember { mutableStateOf<Pair<String, String>?>(null) }
    var isRefreshing by remember { mutableStateOf(!isPreview) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var hasLoadedData by remember { mutableStateOf(isPreview) }
    var manualRefreshPending by remember { mutableStateOf(false) }
    val pullToRefreshState = rememberPullToRefreshState()

    val requestRefresh: () -> Unit = {
        if (!isPreview && !isRefreshing && !manualRefreshPending) {
            manualRefreshPending = true
            reloadKey++
        }
    }
    val suppliers = remember { mutableStateListOf<Supplier>() }

    // Fetch suppliers on launch and refresh
    LaunchedEffect(isPreview, reloadKey) {
        if (isPreview) return@LaunchedEffect

        isRefreshing = true
        try {
            val list = loadSuppliersData()
            suppliers.clear()
            suppliers.addAll(list)
            hasLoadedData = true
            databaseStatus = ""
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            android.util.Log.e("SupplierRead", "Failed to load suppliers", error)
            databaseStatus = "Couldn't load suppliers. Check network/Supabase."
        } finally {
            isRefreshing = false
            manualRefreshPending = false
        }
    }

    var page by remember { mutableStateOf(SupplierPage.List) }
    var selectedId by remember { mutableStateOf<Long?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    var deleteDialog by remember { mutableStateOf(false) }
    var toggleDialog by remember { mutableStateOf(false) }

    val selected = suppliers.firstOrNull { it.id == selectedId }

    val goBack: () -> Unit = {
        if (!isSaving) {
            saveError = ""
            page = when (page) {
                SupplierPage.Edit -> SupplierPage.Details
                SupplierPage.Details -> SupplierPage.List
                SupplierPage.Add -> SupplierPage.List
                SupplierPage.List -> SupplierPage.List
            }
        }
    }

    BackHandler(enabled = page != SupplierPage.List, onBack = goBack)

    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Blue,
            onPrimary = White,
            background = Background,
            surface = White,
            onSurface = Ink,
            error = Red
        )
    ) {
        Column(
            modifier
                .fillMaxSize()
                .background(Background)
        ) {
            if (!isPreview && databaseStatus.isNotEmpty()) {
                Text(
                    text = databaseStatus,
                    color = Red,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }

            if ((page == SupplierPage.Add || page == SupplierPage.Edit) &&
                (isSaving || saveError.isNotEmpty())
            ) {
                Text(
                    text = if (isSaving) "Saving supplier…" else saveError,
                    color = if (isSaving) Ink else Red,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }

            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                when (page) {
                    SupplierPage.List -> {
                        PullToRefreshBox(
                            isRefreshing = isRefreshing,
                            onRefresh = requestRefresh,
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Background),
                            state = pullToRefreshState,
                            indicator = {
                                CsissLightRefreshIndicator(
                                    state = pullToRefreshState,
                                    isRefreshing = isRefreshing,
                                    modifier = Modifier.align(Alignment.TopCenter)
                                )
                            }
                        ) {
                            SupplierList(
                                hasLoadedData = hasLoadedData,
                                suppliers = suppliers,
                                search = search,
                                onSearch = { search = it },
                                onAdd = if (isAdmin) {
                                    {
                                        saveError = ""
                                        page = SupplierPage.Add
                                    }
                                } else null,
                                onSelect = { id ->
                                    selectedId = id
                                    page = SupplierPage.Details
                                },
                                onRefresh = requestRefresh,
                                isRefreshing = isRefreshing
                            )
                        }
                    }

                    SupplierPage.Details -> {
                        if (selected != null) {
                            SupplierDetails(
                                supplier = selected,
                                back = { page = SupplierPage.List },
                                edit = {
                                    saveError = ""
                                    page = SupplierPage.Edit
                                },
                                toggleActive = { toggleDialog = true },
                                delete = { deleteDialog = true }
                            )
                        } else {
                            page = SupplierPage.List
                        }
                    }

                    SupplierPage.Add, SupplierPage.Edit -> {
                        if (page == SupplierPage.Add && !isAdmin) {
                            page = SupplierPage.List
                        } else {
                            SupplierForm(
                                supplier = if (page == SupplierPage.Edit) selected else null,
                                isSaving = isSaving,
                                back = goBack,
                                save = { name, contactPerson, phone, email, address, username ->
                                    isSaving = true
                                    saveError = ""
                                    scope.launch {
                                        try {
                                            if (selected == null || page == SupplierPage.Add) {
                                                val created = inviteAndInsertSupplierData(
                                                    name = name,
                                                    contactPerson = contactPerson,
                                                    phone = phone,
                                                    email = email,
                                                    address = address,
                                                    username = username
                                                )
                                                suppliers.add(0, created)
                                                reloadKey++
                                                page = SupplierPage.List
                                                noticeDialog = "Supplier Invited" to
                                                    "${created.name} has been added and an invitation email was sent to ${created.email}."
                                            } else {
                                                updateSupplierData(selected.id, name, contactPerson, phone, email, address)
                                                val index = suppliers.indexOfFirst { it.id == selected.id }
                                                if (index >= 0) {
                                                    suppliers[index] = selected.copy(
                                                        name = name,
                                                        contactPerson = contactPerson,
                                                        phone = phone,
                                                        email = email,
                                                        address = address
                                                    )
                                                }
                                                page = SupplierPage.Details
                                            }
                                        } catch (error: CancellationException) {
                                            throw error
                                        } catch (error: SupplierInviteException) {
                                            android.util.Log.w("SupplierInvite", "${error.code}: ${error.message}")
                                            when (error.code) {
                                                "EMAIL_ALREADY_REGISTERED" -> {
                                                    saveError = ""
                                                    page = SupplierPage.List
                                                    noticeDialog = "Account Already Created" to
                                                        "An account with this email has already been created. Supplier addition has been cancelled."
                                                }
                                                "USERNAME_EXISTS", "VALIDATION_ERROR" -> {
                                                    saveError = error.message
                                                }
                                                else -> {
                                                    saveError = ""
                                                    page = SupplierPage.List
                                                    noticeDialog = "Supplier Addition Failed" to
                                                        "Failed to invite supplier (${error.message}). Supplier addition has failed."
                                                }
                                            }
                                        } catch (error: Exception) {
                                            android.util.Log.e("SupplierSave", "Save error", error)
                                            if (page == SupplierPage.Add) {
                                                saveError = ""
                                                page = SupplierPage.List
                                                noticeDialog = "Supplier Addition Failed" to
                                                    "Failed to send supplier invitation. Supplier addition has failed."
                                            } else {
                                                saveError = "Failed to save supplier. Check network."
                                            }
                                        } finally {
                                            isSaving = false
                                        }
                                    }
                                },
                                delete = if (page == SupplierPage.Edit) {
                                    { deleteDialog = true }
                                } else null
                            )
                        }
                    }
                }
            }
        }

        // Delete Confirmation Dialog
        if (deleteDialog && selected != null) {
            AlertDialog(
                onDismissRequest = { deleteDialog = false },
                title = { Text("Delete Supplier") },
                text = {
                    Text("Are you sure you want to permanently delete \"${selected.name}\"?")
                },
                confirmButton = {
                    Button(
                        colors = ButtonDefaults.buttonColors(containerColor = Red),
                        onClick = {
                            scope.launch {
                                try {
                                    deleteSupplierData(selected.id)
                                    suppliers.removeAll { it.id == selected.id }
                                    selectedId = null
                                    deleteDialog = false
                                    page = SupplierPage.List
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    android.util.Log.e("SupplierDelete", "Error", e)
                                    deleteDialog = false
                                    noticeDialog = "Unable to Delete Supplier" to
                                        "This supplier may be linked to existing batches, reorders, or claims. Deactivate it instead."
                                }
                            }
                        }
                    ) {
                        Text("Delete")
                    }
                },
                dismissButton = {
                    OutlinedButton(onClick = { deleteDialog = false }) {
                        Text("Cancel")
                    }
                }
            )
        }

        // Toggle Status Confirmation Dialog
        if (toggleDialog && selected != null) {
            val targetStatus = !selected.isActive
            val actionName = if (targetStatus) "activate" else "deactivate"
            var isToggling by remember { mutableStateOf(false) }
            var toggleError by remember { mutableStateOf("") }

            AlertDialog(
                onDismissRequest = { if (!isToggling) toggleDialog = false },
                title = { Text(if (targetStatus) "Activate Supplier" else "Deactivate Supplier") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Are you sure you want to $actionName \"${selected.name}\"?")
                        if (toggleError.isNotEmpty()) {
                            Text(
                                text = toggleError,
                                color = Red,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                },
                confirmButton = {
                    Button(
                        enabled = !isToggling,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (targetStatus) Color(0xFF059669) else Color(0xFFF59E0B)
                        ),
                        onClick = {
                            isToggling = true
                            toggleError = ""
                            scope.launch {
                                try {
                                    setSupplierActiveData(selected.id, targetStatus)
                                    val index = suppliers.indexOfFirst { it.id == selected.id }
                                    if (index >= 0) {
                                        suppliers[index] = selected.copy(isActive = targetStatus)
                                    }
                                    toggleDialog = false
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    android.util.Log.e("SupplierToggle", "Error", e)
                                    toggleError = e.localizedMessage ?: "Failed to update status."
                                } finally {
                                    isToggling = false
                                }
                            }
                        }
                    ) {
                        Text(if (isToggling) "Updating..." else "Confirm")
                    }
                },
                dismissButton = {
                    OutlinedButton(
                        enabled = !isToggling,
                        onClick = { toggleDialog = false }
                    ) {
                        Text("Cancel")
                    }
                }
            )
        }

        noticeDialog?.let { (title, message) ->
            AlertDialog(
                onDismissRequest = { noticeDialog = null },
                containerColor = White,
                title = {
                    Text(
                        text = title,
                        color = Ink
                    )
                },
                text = {
                    Text(
                        text = message,
                        color = Muted
                    )
                },
                confirmButton = {
                    Button(
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Blue,
                            contentColor = White
                        ),
                        onClick = { noticeDialog = null }
                    ) {
                        Text("OK")
                    }
                }
            )
        }
    }
}
