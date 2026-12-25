package com.csiss.inventory.ui.reorder

import android.app.DatePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.csiss.inventory.data.Reorder
import com.csiss.inventory.data.ReorderOption
import com.csiss.inventory.data.ReorderOptions
import com.csiss.inventory.data.ReorderReceipt
import com.csiss.inventory.ui.components.CsissLightRefreshIndicator
import com.csiss.inventory.ui.components.SummaryStat
import com.csiss.inventory.ui.components.SummaryStatsCard
import com.csiss.inventory.ui.inventory.ProductCard
import com.csiss.inventory.ui.inventory.StockStatus
import com.csiss.inventory.ui.inventory.status
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

private val Navy = Color(0xFF132945)
private val Ink = Color(0xFF182B48)
private val Muted = Color(0xFF506583)
private val Background = Color(0xFFF1F6FB)
private val InputBorder = Color(0xFFD8E0EB)
private val Danger = Color(0xFFC62828)
private val DangerBg = Color(0xFFFFF1F2)
private val DangerBorder = Color(0xFFFDA4AF)
private val AmberBg = Color(0xFFFFFBEB)
private val AmberText = Color(0xFFB45309)
private val AmberBorder = Color(0xFFFCD34D)
private val CardShape = RoundedCornerShape(20.dp)
private val FieldShape = RoundedCornerShape(12.dp)

private val Finished = setOf("RECEIVED", "REJECTED", "CANCELLED", "ADMIN_REJECTED")
private val PendingStatuses = setOf("PENDING", "PENDING_APPROVAL")
private val ProgressStatuses = setOf("ACCEPTED", "PREPARING", "DISPATCHED")
private val Priorities = listOf("NORMAL", "URGENT")
private val StaffActiveStatuses = listOf(
    "PENDING_APPROVAL", "PENDING", "ACCEPTED", "PREPARING", "DISPATCHED", "DELIVERED"
)
private val SupplierActiveStatuses = listOf(
    "PENDING", "ACCEPTED", "PREPARING", "DISPATCHED", "DELIVERED"
)
private val StaffFinishedStatuses = listOf("RECEIVED", "REJECTED", "ADMIN_REJECTED", "CANCELLED")
private val SupplierFinishedStatuses = listOf("RECEIVED", "REJECTED", "CANCELLED")

private val MalaysiaZone = ZoneId.of("Asia/Kuala_Lumpur")
private val RequestTimeFormat = DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm", Locale.ENGLISH)
private val ReorderDateLabel = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReorderScreen(
    modifier: Modifier = Modifier,
    isSupplierRole: Boolean = false,
    viewModel: ReorderViewModel = viewModel()
) {
    val isPreview = LocalInspectionMode.current
    val uiState by viewModel.uiState.collectAsState()

    var selectedId by rememberSaveable { mutableStateOf<Long?>(null) }

    LaunchedEffect(isPreview) {
        if (!isPreview) {
            viewModel.refreshOnScreenOpen(selectedReorderId = selectedId)
        }
    }
    var showProducts by rememberSaveable(isSupplierRole) { mutableStateOf(!isSupplierRole) }
    var productSearch by rememberSaveable { mutableStateOf("") }
    var initialProductId by rememberSaveable { mutableStateOf<Long?>(null) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var historyOnly by rememberSaveable { mutableStateOf(false) }
    var statusFilter by rememberSaveable(historyOnly) { mutableStateOf<String?>(null) }
    var priorityFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var dateFrom by rememberSaveable { mutableStateOf("") }
    var dateTo by rememberSaveable { mutableStateOf("") }
    var action by rememberSaveable { mutableStateOf<String?>(null) }

    val productListState = rememberLazyListState()
    val requestListState = rememberLazyListState()
    val formState = rememberLazyListState()
    val detailsState = rememberLazyListState()

    val data = uiState.options
    val supplierView = isSupplierRole || uiState.isSupplier
    val selected = remember(uiState.rows, selectedId) {
        selectedId?.let { id -> uiState.rows.firstOrNull { it.id == id } }
    }
    val initialProduct = remember(data?.products, initialProductId) {
        initialProductId?.let { id -> data?.products?.firstOrNull { it.id == id } }
    }

    // Re-fetch details if restored across rotation with selectedId set
    LaunchedEffect(selectedId, uiState.hasLoaded) {
        val id = selectedId
        if (id != null && uiState.hasLoaded) {
            if (selected == null) {
                selectedId = null
                editing = false
                action = null
                viewModel.clearDetails()
            } else if (uiState.detail.reorderId != id) {
                viewModel.loadDetails(id)
            }
        }
    }

    // Enforce non-supplier guard on editing state
    LaunchedEffect(supplierView, editing) {
        if (supplierView && editing) {
            editing = false
            initialProductId = null
        }
    }

    // Handle one-shot ViewModel events (forms/dialogs only close on actual success)
    LaunchedEffect(uiState.event) {
        when (val ev = uiState.event) {
            is ReorderEvent.Saved -> {
                editing = false
                initialProductId = null
                showProducts = false
                historyOnly = false
                if (!ev.isNew) {
                    selectedId = ev.reorderId
                }
                viewModel.consumeEvent()
            }
            is ReorderEvent.Transitioned -> {
                action = null
                viewModel.consumeEvent()
            }
            null -> Unit
        }
    }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(uiState.message) {
        uiState.message?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearMessage()
        }
    }

    val allowedToEdit = selected != null && uiState.canEditOrCancel(selected)
    val canPopBack = editing || selected != null || (!supplierView && !showProducts)

    BackHandler(enabled = canPopBack) {
        if (uiState.isSubmitting) return@BackHandler
        when {
            editing -> {
                editing = false
                initialProductId = null
                viewModel.clearFormError()
            }
            selected != null -> {
                selectedId = null
                action = null
                viewModel.clearDetails()
            }
            !supplierView && !showProducts -> {
                showProducts = true
            }
        }
    }

    val pullToRefreshState = rememberPullToRefreshState()

    val today = remember { LocalDate.now(MalaysiaZone) }
    val catalogue = uiState.inventoryProducts.orEmpty()
    val optionsById = remember(data?.products) {
        data?.products.orEmpty().filter { it.active }.associateBy { it.id }
    }
    val filteredProducts = remember(catalogue, productSearch) {
        val query = productSearch.trim()
        if (query.isEmpty()) {
            catalogue
        } else {
            catalogue.filter {
                it.name.contains(query, ignoreCase = true) ||
                    it.category.contains(query, ignoreCase = true)
            }
        }
    }
    val tabRows = remember(uiState.rows, historyOnly) {
        uiState.rows.filter { (it.status in Finished) == historyOnly }
    }
    val from = remember(dateFrom) { parseDate(dateFrom) }
    val to = remember(dateTo) { parseDate(dateTo) }
    val validDates = (dateFrom.isBlank() || from != null) &&
        (dateTo.isBlank() || to != null) &&
        (from == null || to == null || !from.isAfter(to))
    val visibleRequests = remember(tabRows, statusFilter, priorityFilter, from, to, validDates, supplierView, historyOnly) {
        if (!validDates) {
            emptyList()
        } else {
            tabRows.filter { row ->
                val day = requestInstant(row.createdAt)?.atZone(MalaysiaZone)?.toLocalDate()
                (statusFilter == null || row.status == statusFilter) &&
                    (priorityFilter == null || row.priority == priorityFilter) &&
                    (from == null || (day != null && !day.isBefore(from))) &&
                    (to == null || (day != null && !day.isAfter(to)))
            }.sortedWith(
                compareByDescending<Reorder> { supplierView && !historyOnly && it.priority == "URGENT" }
                    .thenByDescending { requestInstant(it.createdAt) }
                    .thenByDescending { it.id }
            )
        }
    }
    val productsById = remember(data?.products) { data?.products.orEmpty().associateBy { it.id } }
    val suppliersById = remember(data?.suppliers) { data?.suppliers.orEmpty().associateBy { it.id } }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Background)
    ) {
        PullToRefreshBox(
            isRefreshing = uiState.isRefreshing,
            onRefresh = {
                if (!isPreview && action == null && !uiState.isSubmitting) {
                    viewModel.reload(selectedReorderId = selectedId)
                }
            },
            modifier = Modifier.fillMaxSize(),
            state = pullToRefreshState,
            indicator = {
                CsissLightRefreshIndicator(
                    state = pullToRefreshState,
                    isRefreshing = uiState.isRefreshing,
                    modifier = Modifier.align(Alignment.TopCenter)
                )
            }
        ) {
            LazyColumn(
                state = when {
                    editing -> formState
                    selected != null -> detailsState
                    showProducts && !supplierView -> productListState
                    else -> requestListState
                },
                modifier = Modifier
                    .fillMaxSize()
                    .background(Background),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                item {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = if (supplierView) "SUPPLIER PORTAL" else "PURCHASING",
                            color = Color(0xFF506583),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 1.sp
                        )
                        Text(
                            text = when {
                                editing && selected == null -> "Create reorder"
                                editing -> "Edit reorder"
                                selected != null -> "Reorder details"
                                supplierView -> "Reorder Requests"
                                else -> "Reorder Management"
                            },
                            color = Ink,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                if (!isPreview && !uiState.loadError.isNullOrBlank()) {
                    item {
                        Surface(
                            shape = FieldShape,
                            color = DangerBg,
                            border = BorderStroke(1.dp, DangerBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = uiState.loadError.orEmpty(),
                                    color = Danger,
                                    fontSize = 13.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(
                                    onClick = { viewModel.reload(selectedReorderId = selectedId) },
                                    enabled = !uiState.isRefreshing
                                ) {
                                    Text("Retry", color = Navy)
                                }
                            }
                        }
                    }
                }

                if (data != null && editing && !supplierView) {
                    item {
                        ReorderForm(
                            request = selected,
                            initialProduct = initialProduct,
                            data = data,
                            rows = uiState.rows,
                            isSubmitting = uiState.isSubmitting,
                            serverError = uiState.formError,
                            onClearServerError = { viewModel.clearFormError() },
                            onBack = {
                                if (!uiState.isSubmitting) {
                                    editing = false
                                    initialProductId = null
                                    viewModel.clearFormError()
                                }
                            },
                            onSave = { product, supplier, quantity, priority, reason, expectedDate, notes ->
                                viewModel.save(
                                    requestId = selected?.id,
                                    productId = product,
                                    supplierId = supplier,
                                    quantity = quantity,
                                    priority = priority,
                                    additionalReason = reason,
                                    expectedDelivery = expectedDate,
                                    reference = selected?.reference.orEmpty(),
                                    notes = notes
                                )
                            }
                        )
                    }
                } else if (data != null && selected != null) {
                    item {
                        TextButton(
                            enabled = !uiState.isSubmitting,
                            onClick = {
                                selectedId = null
                                viewModel.clearDetails()
                            },
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text("‹ Back to requests", color = Navy)
                        }
                        ReorderCard {
                            val productName = data.products
                                .firstOrNull { it.id == selected.productId }?.name
                                ?: "Product #${selected.productId}"
                            val supplierName = data.suppliers
                                .firstOrNull { it.id == selected.supplierId }?.name
                                ?: "Supplier #${selected.supplierId}"

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("RO-${selected.id}", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Ink)
                                if (allowedToEdit) {
                                    var menuOpen by remember(selected.id) { mutableStateOf(false) }
                                    Box {
                                        TextButton(
                                            enabled = !uiState.isSubmitting,
                                            onClick = { menuOpen = true },
                                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                        ) {
                                            Text("More actions", color = Navy)
                                        }
                                        DropdownMenu(
                                            expanded = menuOpen,
                                            onDismissRequest = { menuOpen = false }
                                        ) {
                                            DropdownMenuItem(
                                                text = { Text("Edit request") },
                                                enabled = !uiState.isSubmitting,
                                                onClick = {
                                                    menuOpen = false
                                                    viewModel.clearFormError()
                                                    editing = true
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Cancel request", color = Danger) },
                                                enabled = !uiState.isSubmitting,
                                                onClick = {
                                                    menuOpen = false
                                                    viewModel.clearActionError()
                                                    action = "CANCELLED"
                                                }
                                            )
                                        }
                                    }
                                }
                            }

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                StatusPill(selected.status)
                                PriorityBadge(selected.priority)
                            }

                            HorizontalDivider(color = Color(0xFFEAEFF5))

                            DetailLine("Requested", requestTime(selected.createdAt))
                            if (!supplierView) {
                                val role = selected.createdByRole?.let { statusLabel(it) }
                                val requesterName = uiState.detail.requesterName
                                val requestedBy = when {
                                    !requesterName.isNullOrBlank() && role != null -> "$requesterName ($role)"
                                    !requesterName.isNullOrBlank() -> requesterName
                                    role != null -> role
                                    else -> "Unavailable"
                                }
                                DetailLine("Requested by", requestedBy)
                            } else {
                                selected.createdByRole?.let { DetailLine("Requested by", statusLabel(it)) }
                            }
                            DetailLine("Product", productName)
                            DetailLine("Supplier", supplierName)
                            DetailLine("Quantity", quantityLabel(selected, data))
                            DetailLine(
                                "Expected delivery",
                                selected.date?.let { formatDateDisplay(it) } ?: "To be confirmed"
                            )
                            DetailLine("Reference", selected.reference.ifBlank { "RO-${selected.id}" })
                            if (selected.notes.isNotBlank()) {
                                DetailLine("Notes", selected.notes)
                            }
                            if (selected.additionalReason.isNotBlank()) {
                                DetailLine("Additional reason", selected.additionalReason)
                            }
                            selected.receiptId?.let { DetailLine("Stock In movement", "#$it") }
                        }
                    }

                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            val actions = when {
                                supplierView -> supplierReorderActions(selected.status)
                                data.role == "ADMIN" && selected.status == "PENDING_APPROVAL" ->
                                    listOf("APPROVED" to "Approve and send", "ADMIN_REJECTED" to "Reject request")
                                selected.status == "DELIVERED" ->
                                    listOf("RECEIVED" to "Link Stock In receipt")
                                else -> emptyList()
                            }

                            actions.forEach { (status, label) ->
                                val isReject = status == "ADMIN_REJECTED" || status == "REJECTED"
                                if (isReject) {
                                    OutlinedButton(
                                        enabled = !uiState.isSubmitting,
                                        onClick = {
                                            viewModel.clearActionError()
                                            action = status
                                        },
                                        shape = FieldShape,
                                        border = BorderStroke(1.dp, DangerBorder),
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Danger),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                    ) {
                                        Text(label, fontWeight = FontWeight.SemiBold)
                                    }
                                } else {
                                    ReorderButton(label, !uiState.isSubmitting) {
                                        viewModel.clearActionError()
                                        action = status
                                    }
                                }
                            }

                            Text("Status history", fontWeight = FontWeight.SemiBold, color = Ink)
                        }
                    }

                    when {
                        uiState.detail.isLoading -> {
                            item {
                                ReorderCard {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp,
                                            color = Navy
                                        )
                                        Text("Loading status history…", color = Muted, fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                        !uiState.detail.error.isNullOrBlank() -> {
                            item {
                                ReorderCard {
                                    Text(uiState.detail.error.orEmpty(), color = Danger, fontSize = 13.sp)
                                }
                            }
                        }
                        uiState.detail.history.isEmpty() -> {
                            item {
                                ReorderCard {
                                    Text("No status history recorded yet.", color = Muted, fontSize = 13.sp)
                                }
                            }
                        }
                        else -> {
                            items(uiState.detail.history, key = { it.id }) { event ->
                                ReorderCard {
                                    Text(statusLabel(event.status), fontWeight = FontWeight.SemiBold, color = Ink)
                                    Text(requestTime(event.changedAt), color = Muted, fontSize = 12.sp)
                                    if (event.note.isNotBlank()) {
                                        Text(event.note, color = Ink, fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                    }
                } else if (data != null && showProducts && !supplierView) {
                    item {
                        SummaryStatsCard(
                            stats = listOf(
                                SummaryStat(
                                    "NEED RESTOCK",
                                    uiState.inventoryProducts?.count {
                                        val s = it.status(today)
                                        s == StockStatus.Low || s == StockStatus.Out
                                    }?.toString() ?: "—",
                                    Color(0xFFFFB7C5)
                                ),
                                SummaryStat("PENDING", uiState.rows.count { it.status in PendingStatuses }.toString()),
                                SummaryStat(
                                    "IN PROGRESS",
                                    uiState.rows.count { it.status in ProgressStatuses }.toString(),
                                    Color(0xFF9BE8CA)
                                )
                            ),
                            showPlaceholders = !uiState.hasLoaded && !isPreview
                        )
                    }
                    item {
                        ReorderButton("View reorder requests (${uiState.rows.size})", !uiState.isSubmitting) {
                            showProducts = false
                        }
                        Spacer(Modifier.height(12.dp))
                        ReorderField(
                            value = productSearch,
                            onChange = { productSearch = it },
                            label = "Search products",
                            enabled = !uiState.isSubmitting
                        )
                    }

                    if (uiState.inventoryProducts == null && !uiState.isRefreshing) {
                        item {
                            ReorderCard {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        text = "Unable to load active products. Check your connection and retry.",
                                        color = Danger,
                                        fontSize = 13.sp
                                    )
                                    TextButton(
                                        onClick = { viewModel.reload() },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                    ) {
                                        Text("Retry", color = Navy, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                    } else if (uiState.inventoryProducts != null && filteredProducts.isEmpty()) {
                        item {
                            ReorderCard {
                                Text(
                                    text = if (productSearch.isNotBlank()) {
                                        "No active products match \"${productSearch.trim()}\"."
                                    } else {
                                        "No active products found."
                                    },
                                    color = Muted
                                )
                            }
                        }
                    }

                    items(filteredProducts, key = { it.id }) { product ->
                        val option = optionsById[product.id]
                        ProductCard(
                            product = product,
                            today = today,
                            onClick = if (uiState.isSubmitting || option == null) null else {
                                {
                                    initialProductId = option.id
                                    viewModel.clearFormError()
                                    editing = true
                                }
                            }
                        )
                    }
                } else if (data != null) {
                    val activeFilterStatuses = if (supplierView) SupplierActiveStatuses else StaffActiveStatuses
                    val finishedFilterStatuses = if (supplierView) SupplierFinishedStatuses else StaffFinishedStatuses

                    item {
                        ReorderSummary(
                            rows = uiState.rows,
                            showPlaceholders = !uiState.hasLoaded && !isPreview
                        )
                    }

                    item {
                        ReorderTabs(
                            historyOnly = historyOnly,
                            activeCount = uiState.rows.count { it.status !in Finished },
                            historyCount = uiState.rows.count { it.status in Finished },
                            onSelect = { historyOnly = it }
                        )
                    }

                    if (!supplierView) {
                        item {
                            ReorderButton("Browse products", !uiState.isSubmitting) {
                                showProducts = true
                            }
                        }
                    }

                    item {
                        ReorderFilters(
                            statuses = if (historyOnly) finishedFilterStatuses else activeFilterStatuses,
                            status = statusFilter,
                            priority = priorityFilter,
                            from = dateFrom,
                            to = dateTo,
                            validDates = validDates,
                            onStatus = { statusFilter = it },
                            onPriority = { priorityFilter = it },
                            onFrom = { dateFrom = it },
                            onTo = { dateTo = it },
                            onClear = {
                                statusFilter = null
                                priorityFilter = null
                                dateFrom = ""
                                dateTo = ""
                            }
                        )
                    }

                    item {
                        Text(
                            text = "Requests (${visibleRequests.size})",
                            color = Ink,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    if (visibleRequests.isEmpty() && !uiState.isRefreshing && uiState.hasLoaded) {
                        item {
                            ReorderCard {
                                Text(
                                    text = when {
                                        !validDates -> "Check the date range."
                                        tabRows.isNotEmpty() -> "No requests match these filters."
                                        historyOnly -> "No completed requests yet."
                                        else -> "No active requests yet."
                                    },
                                    color = Muted
                                )
                            }
                        }
                    }

                    items(visibleRequests, key = { it.id }) { request ->
                        val productName = productsById[request.productId]?.name ?: "Product #${request.productId}"
                        val supplierName = suppliersById[request.supplierId]?.name ?: "Supplier #${request.supplierId}"

                        Card(
                            onClick = {
                                selectedId = request.id
                                viewModel.loadDetails(request.id)
                            },
                            enabled = !uiState.isSubmitting,
                            shape = CardShape,
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = productName,
                                        color = Ink,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (supplierView) "RO-${request.id}" else "RO-${request.id} · $supplierName",
                                        color = Muted,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = requestTime(request.createdAt),
                                        color = Muted,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        PriorityBadge(request.priority)
                                        Text(
                                            text = quantityLabel(request, data),
                                            color = Muted,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }

                                StatusPill(request.status)
                            }
                        }
                    }
                } else if (!uiState.hasLoaded && !isPreview) {
                    item {
                        ReorderSummary(rows = emptyList(), showPlaceholders = true)
                    }
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        )
    }

    val activeAction = action
    if (activeAction != null && selected != null && data != null) {
        val productUnit = data.products.firstOrNull { it.id == selected.productId }?.unit.orEmpty()
        val matchingReceipts = remember(data.receipts, selected) {
            data.receipts.filter { r ->
                r.productId == selected.productId &&
                    r.supplierId == selected.supplierId &&
                    abs(r.quantity - selected.quantity) < 0.0001
            }
        }
        ReorderActionDialog(
            action = activeAction,
            reorder = selected,
            matchingReceipts = matchingReceipts,
            unit = productUnit,
            isSubmitting = uiState.isSubmitting,
            error = uiState.actionError,
            onClearError = { viewModel.clearActionError() },
            onDismiss = {
                if (!uiState.isSubmitting) {
                    action = null
                    viewModel.clearActionError()
                }
            },
            onConfirm = { noteInput, receiptId ->
                viewModel.transition(
                    id = selected.id,
                    status = activeAction,
                    note = noteInput,
                    receiptId = receiptId
                )
            }
        )
    }
}

@Composable
private fun ReorderSummary(rows: List<Reorder>, showPlaceholders: Boolean = false) {
    SummaryStatsCard(
        stats = listOf(
            SummaryStat("PENDING", rows.count { it.status in PendingStatuses }.toString()),
            SummaryStat(
                "IN PROGRESS",
                rows.count { it.status in ProgressStatuses }.toString(),
                Color(0xFFFFB7C5)
            ),
            SummaryStat(
                "DELIVERED",
                rows.count { it.status == "DELIVERED" }.toString(),
                Color(0xFF9BE8CA)
            )
        ),
        showPlaceholders = showPlaceholders
    )
}

@Composable
private fun ReorderTabs(
    historyOnly: Boolean,
    activeCount: Int,
    historyCount: Int,
    onSelect: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color.White, FieldShape)
            .padding(4.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        listOf(
            false to "Active ($activeCount)",
            true to "History ($historyCount)"
        ).forEach { (history, label) ->
            val selected = historyOnly == history
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (selected) Navy else Color.Transparent)
                    .selectable(
                        selected = selected,
                        role = Role.Tab,
                        onClick = { onSelect(history) }
                    )
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    fontSize = 14.sp,
                    color = if (selected) Color.White else Muted,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ReorderForm(
    request: Reorder?,
    initialProduct: ReorderOption?,
    data: ReorderOptions,
    rows: List<Reorder>,
    isSubmitting: Boolean,
    serverError: String?,
    onClearServerError: () -> Unit,
    onBack: () -> Unit,
    onSave: (Long, Long, BigDecimal, String, String, String?, String) -> Unit
) {
    val formKey = "${request?.id ?: -1L}_${initialProduct?.id ?: -1L}"
    val activeSuppliers = remember(data.suppliers, request?.supplierId) {
        data.suppliers.filter { it.active || it.id == request?.supplierId }
    }

    var product by rememberSaveable(formKey) {
        mutableStateOf(request?.productId ?: initialProduct?.id)
    }
    var supplier by rememberSaveable(formKey) {
        val knownSuppliers = initialProduct?.previousSupplierIds.orEmpty()
        val suggested = activeSuppliers.singleOrNull { it.id in knownSuppliers }
        mutableStateOf(request?.supplierId ?: suggested?.id)
    }
    var quantity by rememberSaveable(formKey) {
        mutableStateOf(
            request?.quantity?.toBigDecimal()?.stripTrailingZeros()?.toPlainString().orEmpty()
        )
    }
    var priority by rememberSaveable(formKey) { mutableStateOf(request?.priority ?: "NORMAL") }
    // Persisted independently of product/supplier switches so typed text is never wiped
    var reason by rememberSaveable(formKey) { mutableStateOf(request?.additionalReason.orEmpty()) }
    var expectedDate by rememberSaveable(formKey) { mutableStateOf(request?.date.orEmpty()) }
    var notes by rememberSaveable(formKey) { mutableStateOf(request?.notes.orEmpty()) }

    val openOrders = remember(rows, product, request?.id) {
        rows.filter {
            it.productId == product && it.id != request?.id && it.status !in Finished
        }
    }
    val requiresReason = openOrders.isNotEmpty() &&
        (request == null || product != request.productId || supplier != request.supplierId)

    val activeProducts = remember(data.products) { data.products.filter { it.active } }
    val currentProduct = remember(activeProducts, product) { activeProducts.firstOrNull { it.id == product } }
    val previousSupplierIds = remember(currentProduct) { currentProduct?.previousSupplierIds.orEmpty().toSet() }
    val supplierOptions = remember(activeSuppliers, previousSupplierIds) {
        activeSuppliers.sortedByDescending { it.id in previousSupplierIds }.map { s ->
            if (s.id in previousSupplierIds) {
                s.copy(name = "${s.name} (Previous)")
            } else {
                s
            }
        }
    }

    val parsedQuantity = quantity.trim().replace(',', '.').toBigDecimalOrNull()
    val validQuantity = parsedQuantity != null &&
        parsedQuantity.signum() > 0 &&
        parsedQuantity.toDouble().isFinite() &&
        parsedQuantity.toDouble() > 0.0
    val unit = currentProduct?.unit.orEmpty()
    val quantityLabel = if (unit.isBlank()) "Reorder quantity *" else "Reorder quantity ($unit) *"

    ReorderCard {
        TextButton(
            enabled = !isSubmitting,
            onClick = onBack,
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
        ) {
            Text("‹ Back", color = Navy)
        }

        if (!serverError.isNullOrBlank()) {
            Surface(
                shape = FieldShape,
                color = DangerBg,
                border = BorderStroke(1.dp, DangerBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = serverError,
                    color = Danger,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        if (request == null && initialProduct != null) {
            Text(initialProduct.name, color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        } else {
            ReorderPicker("Product *", activeProducts, product, !isSubmitting) { productId ->
                if (productId != product) {
                    product = productId
                    val previousIds = activeProducts
                        .firstOrNull { it.id == productId }?.previousSupplierIds.orEmpty()
                    supplier = activeSuppliers.filter { it.id in previousIds }.singleOrNull()?.id
                    if (serverError != null) onClearServerError()
                }
            }
        }

        ReorderPicker("Supplier *", supplierOptions, supplier, !isSubmitting && currentProduct != null) {
            supplier = it
            if (serverError != null) onClearServerError()
        }

        if (activeProducts.isEmpty()) {
            Text("Add an active product in Inventory first.", color = Muted, fontSize = 13.sp)
        }
        if (activeSuppliers.isEmpty()) {
            Text("Add an active supplier in Supplier Management first.", color = Muted, fontSize = 13.sp)
        }

        ReorderField(
            value = quantity,
            onChange = {
                quantity = it
                if (serverError != null) onClearServerError()
            },
            label = quantityLabel,
            enabled = !isSubmitting,
            keyboardType = KeyboardType.Decimal
        )

        ChoiceField("Priority", Priorities, priority, !isSubmitting, ::statusLabel) {
            priority = it ?: "NORMAL"
            if (serverError != null) onClearServerError()
        }

        ReorderDatePicker(
            label = "Expected delivery (optional)",
            value = expectedDate,
            enabled = !isSubmitting,
            minToday = true,
            onSelect = {
                expectedDate = it
                if (serverError != null) onClearServerError()
            }
        )

        ReorderField(
            value = notes,
            onChange = {
                if (it.length <= 1000) notes = it
                if (serverError != null) onClearServerError()
            },
            label = "Delivery notes (optional)",
            enabled = !isSubmitting,
            singleLine = false,
            minLines = 2
        )

        if (openOrders.isNotEmpty()) {
            Text("Active requests for this product", color = Navy, fontWeight = FontWeight.SemiBold)
            openOrders.forEach { order ->
                val supplierName = data.suppliers.firstOrNull { it.id == order.supplierId }?.name
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(Background, FieldShape)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text("RO-${order.id} · ${statusLabel(order.status)}", fontWeight = FontWeight.SemiBold, color = Ink)
                    Text("${quantityLabel(order, data)} · ${supplierName ?: "Supplier #${order.supplierId}"}", color = Ink)
                    Text(
                        listOfNotNull(order.createdByRole?.let { statusLabel(it) }, requestTime(order.createdAt))
                            .joinToString(" · "),
                        color = Muted,
                        fontSize = 12.sp
                    )
                }
            }
        }

        if (requiresReason) {
            ReorderField(
                value = reason,
                onChange = {
                    if (it.length <= 500) reason = it
                    if (serverError != null) onClearServerError()
                },
                label = "Reason for additional reorder *",
                enabled = !isSubmitting,
                singleLine = false,
                minLines = 2
            )
        }

        val canSubmit = !isSubmitting &&
            currentProduct != null &&
            activeSuppliers.any { it.id == supplier } &&
            validQuantity &&
            (!requiresReason || reason.isNotBlank())

        ReorderButton(
            label = when {
                isSubmitting -> "Saving…"
                request == null -> "Submit reorder request"
                else -> "Save changes"
            },
            enabled = canSubmit,
            loading = isSubmitting
        ) {
            val productId = currentProduct?.id ?: return@ReorderButton
            val supplierId = supplier ?: return@ReorderButton
            val amount = parsedQuantity ?: return@ReorderButton
            onSave(
                productId,
                supplierId,
                amount,
                priority,
                reason.trim(),
                expectedDate.trim().takeIf { it.isNotBlank() },
                notes.trim()
            )
        }
    }
}

@Composable
private fun ReorderPicker(
    label: String,
    options: List<ReorderOption>,
    selected: Long?,
    enabled: Boolean,
    onSelect: (Long) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val fieldWidth = maxWidth

        OutlinedButton(
            onClick = { expanded = true },
            enabled = enabled && options.isNotEmpty(),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp),
            shape = FieldShape,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Column(Modifier.weight(1f)) {
                Text(label, color = Muted, fontSize = 11.sp)
                Text(
                    text = options.firstOrNull { it.id == selected }?.name ?: "Select $label",
                    color = if (enabled) Ink else Muted,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(if (expanded) "▴" else "▾", color = Muted)
        }

        DropdownMenu(
            expanded = expanded && enabled,
            onDismissRequest = { expanded = false },
            modifier = Modifier
                .width(fieldWidth)
                .heightIn(max = 320.dp)
        ) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.name) },
                    onClick = {
                        expanded = false
                        onSelect(option.id)
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReorderActionDialog(
    action: String,
    reorder: Reorder,
    matchingReceipts: List<ReorderReceipt>,
    unit: String,
    isSubmitting: Boolean,
    error: String?,
    onClearError: () -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (note: String, receiptId: Long?) -> Unit
) {
    val stateKey = "${action}_${reorder.id}"
    var input by rememberSaveable(stateKey) {
        mutableStateOf(
            if (action == "RECEIVED") matchingReceipts.firstOrNull()?.movementId?.toString().orEmpty()
            else ""
        )
    }
    var receiptNote by rememberSaveable("${stateKey}_note") { mutableStateOf("") }
    var receiptPickerExpanded by remember { mutableStateOf(false) }

    val requiresReason = action in setOf("CANCELLED", "REJECTED", "ADMIN_REJECTED")
    val isDestructive = requiresReason
    val supplierNoteExample = when (action) {
        "ACCEPTED" -> "E.g. Delivery scheduled for tomorrow morning."
        "PREPARING" -> "E.g. Packed and ready for collection at 10 AM."
        "DISPATCHED" -> "E.g. Expected arrival at 11 AM."
        "DELIVERED" -> "E.g. Handed over to receiving staff at 10:55 AM."
        else -> null
    }
    var noteExpanded by rememberSaveable(stateKey) { mutableStateOf(false) }

    val label = when (action) {
        "CANCELLED" -> "Cancellation reason *"
        "REJECTED", "ADMIN_REJECTED" -> "Rejection reason *"
        "RECEIVED" -> "Stock In movement ID *"
        else -> "Notes (optional)"
    }
    val title = when (action) {
        "CANCELLED" -> "Cancel request?"
        "REJECTED" -> "Reject reorder request?"
        "ADMIN_REJECTED" -> "Reject Staff reorder?"
        "RECEIVED" -> "Confirm received products"
        "APPROVED" -> "Approve and send to supplier?"
        else -> "Mark as ${statusLabel(action).lowercase()}?"
    }
    val parsedReceiptId = input.trim().toLongOrNull()
    val valid = when {
        requiresReason -> input.isNotBlank()
        action == "RECEIVED" -> (parsedReceiptId ?: 0L) > 0L
        else -> true
    }

    AlertDialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        containerColor = Color.White,
        title = { Text(title, fontWeight = FontWeight.Bold, color = Ink) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (!error.isNullOrBlank()) {
                    Surface(
                        shape = FieldShape,
                        color = DangerBg,
                        border = BorderStroke(1.dp, DangerBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = error,
                            color = Danger,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                if (action == "RECEIVED") {
                    val qtyText = "${reorder.quantity.toBigDecimal().stripTrailingZeros().toPlainString()} $unit".trim()
                    Text(
                        text = "Link the Stock In Purchase Receipt recorded for this delivery (exact quantity: $qtyText).",
                        color = Muted,
                        fontSize = 13.sp
                    )

                    if (matchingReceipts.isNotEmpty()) {
                        val selectedReceipt = matchingReceipts.firstOrNull { it.movementId == parsedReceiptId }
                        ExposedDropdownMenuBox(
                            expanded = receiptPickerExpanded,
                            onExpandedChange = { if (!isSubmitting) receiptPickerExpanded = it }
                        ) {
                            OutlinedTextField(
                                value = selectedReceipt?.let { r ->
                                    "#${r.movementId} · ${r.batchCode} (${r.quantity.toBigDecimal().stripTrailingZeros().toPlainString()} $unit)".trim()
                                } ?: "Choose matching Stock In receipt",
                                onValueChange = {},
                                readOnly = true,
                                enabled = !isSubmitting,
                                label = { Text("Matching Stock In receipts") },
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(receiptPickerExpanded) },
                                modifier = Modifier
                                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                                    .fillMaxWidth()
                            )
                            ExposedDropdownMenu(
                                expanded = receiptPickerExpanded,
                                onDismissRequest = { receiptPickerExpanded = false }
                            ) {
                                matchingReceipts.forEach { r ->
                                    val datePart = r.recordedAt.takeIf { it.isNotBlank() }
                                        ?.let { " · ${requestTime(it)}" }
                                        .orEmpty()
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                "Movement #${r.movementId} · ${r.batchCode} · ${r.quantity.toBigDecimal().stripTrailingZeros().toPlainString()} $unit$datePart".trim()
                                            )
                                        },
                                        onClick = {
                                            input = r.movementId.toString()
                                            receiptPickerExpanded = false
                                            if (error != null) onClearError()
                                        }
                                    )
                                }
                            }
                        }
                    } else {
                        Surface(
                            shape = FieldShape,
                            color = AmberBg,
                            border = BorderStroke(1.dp, AmberBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "No matching unlinked Stock In Purchase Receipt found yet for this product, supplier, and exact quantity. Record the delivery in Stock Management first, or enter a valid Movement ID below.",
                                color = AmberText,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }

                if (supplierNoteExample != null && !noteExpanded) {
                    TextButton(
                        enabled = !isSubmitting,
                        onClick = { noteExpanded = true }
                    ) {
                        Text("Add a note (optional)")
                    }
                } else {
                    ReorderField(
                        value = input,
                        onChange = {
                            input = it
                            if (error != null) onClearError()
                        },
                        label = label,
                        enabled = !isSubmitting,
                        keyboardType = if (action == "RECEIVED") KeyboardType.Number else KeyboardType.Text,
                        singleLine = action == "RECEIVED",
                        minLines = if (action == "RECEIVED") 1 else 2,
                        example = supplierNoteExample
                    )
                }

                if (action == "RECEIVED") {
                    ReorderField(
                        value = receiptNote,
                        onChange = {
                            receiptNote = it
                            if (error != null) onClearError()
                        },
                        label = "Receiving notes (optional)",
                        enabled = !isSubmitting
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !isSubmitting && valid,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isDestructive) Danger else Navy,
                    contentColor = Color.White
                ),
                onClick = {
                    if (action == "RECEIVED") {
                        onConfirm(receiptNote.trim(), parsedReceiptId)
                    } else {
                        onConfirm(input.trim(), null)
                    }
                }
            ) {
                if (isSubmitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = Color.White
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Saving…")
                } else {
                    Text("Confirm")
                }
            }
        },
        dismissButton = {
            TextButton(enabled = !isSubmitting, onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun ReorderField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    enabled: Boolean,
    keyboardType: KeyboardType = KeyboardType.Text,
    singleLine: Boolean = true,
    minLines: Int = 1,
    example: String? = null
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        placeholder = { example?.let { Text(it) } },
        enabled = enabled,
        singleLine = singleLine,
        minLines = minLines,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        shape = FieldShape,
        modifier = Modifier.fillMaxWidth(),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = Color.White,
            unfocusedContainerColor = Color.White,
            disabledContainerColor = Color(0xFFF8FAFC),
            focusedBorderColor = Navy,
            unfocusedBorderColor = InputBorder,
            unfocusedLabelColor = Muted
        )
    )
}

@Composable
private fun ReorderButton(
    label: String,
    enabled: Boolean,
    loading: Boolean = false,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        shape = FieldShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = Navy,
            contentColor = Color.White
        ),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = Color.White
                )
            }
            Text(label, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun ReorderCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = Color.White,
        shape = CardShape
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content
        )
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(
            text = label,
            color = Muted,
            fontSize = 13.sp,
            modifier = Modifier.width(126.dp)
        )
        Text(
            text = value,
            color = Ink,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun StatusPill(status: String) {
    val (bg, fg) = when (status) {
        "PENDING_APPROVAL", "PENDING" -> Color(0xFFFFF8E1) to Color(0xFFB45309)
        "ACCEPTED", "PREPARING", "DISPATCHED" -> Color(0xFFE3F2FD) to Color(0xFF1565C0)
        "DELIVERED", "RECEIVED" -> Color(0xFFD1FAE5) to Color(0xFF047857)
        "REJECTED", "ADMIN_REJECTED", "CANCELLED" -> DangerBg to Danger
        else -> Color(0xFFE8EEF6) to Navy
    }
    Text(
        text = statusLabel(status),
        color = fg,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .background(bg, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 5.dp)
    )
}

private fun statusLabel(status: String): String =
    when (status) {
        "PENDING_APPROVAL" -> "Awaiting Admin approval"
        "PENDING" -> "Awaiting Supplier"
        "ADMIN_REJECTED" -> "Rejected by Admin"
        "APPROVED" -> "Approved"
        else -> status.lowercase(Locale.ENGLISH).replaceFirstChar { it.titlecase(Locale.ENGLISH) }
    }

private fun quantityLabel(request: Reorder, options: ReorderOptions): String {
    val quantity = request.quantity.toBigDecimal().stripTrailingZeros().toPlainString()
    val unit = options.products.firstOrNull { it.id == request.productId }?.unit.orEmpty()
    return "$quantity $unit".trim()
}

private fun requestInstant(value: String): Instant? =
    runCatching { OffsetDateTime.parse(value).toInstant() }
        .recoverCatching { Instant.parse(value) }
        .getOrNull()

private fun requestTime(value: String): String =
    requestInstant(value)?.atZone(MalaysiaZone)?.format(RequestTimeFormat)?.let { "$it MYT" } ?: value

private fun parseDate(value: String): LocalDate? =
    runCatching { LocalDate.parse(value.trim()) }.getOrNull()

private fun formatDateDisplay(value: String): String =
    parseDate(value)?.format(ReorderDateLabel) ?: value

@Composable
private fun PriorityBadge(priority: String) {
    val urgent = priority == "URGENT"
    Text(
        text = statusLabel(priority),
        color = if (urgent) Color(0xFF972D41) else Muted,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .background(
                if (urgent) Color(0xFFFBE7EC) else Color(0xFFE8EEF6),
                RoundedCornerShape(8.dp)
            )
            .padding(horizontal = 8.dp, vertical = 4.dp)
    )
}

@Composable
private fun ChoiceField(
    title: String,
    values: List<String>,
    selected: String?,
    enabled: Boolean,
    label: (String) -> String,
    onSelect: (String?) -> Unit
) {
    val choices = values.mapIndexed { index, value ->
        ReorderOption(index.toLong(), label(value))
    }
    val selectedId = selected?.let { values.indexOf(it).takeIf { index -> index >= 0 }?.toLong() }
    ReorderPicker(title, choices, selectedId, enabled) { id ->
        onSelect(values[id.toInt()].takeUnless { it == "ALL" })
    }
}

@Composable
private fun ReorderFilters(
    statuses: List<String>,
    status: String?,
    priority: String?,
    from: String,
    to: String,
    validDates: Boolean,
    onStatus: (String?) -> Unit,
    onPriority: (String?) -> Unit,
    onFrom: (String) -> Unit,
    onTo: (String) -> Unit,
    onClear: () -> Unit
) {
    var showDates by rememberSaveable { mutableStateOf(false) }
    ReorderCard {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) {
                ChoiceField("Status", listOf("ALL") + statuses, status ?: "ALL", true, ::statusLabel, onStatus)
            }
            Box(Modifier.weight(1f)) {
                ChoiceField("Priority", listOf("ALL") + Priorities, priority ?: "ALL", true, ::statusLabel, onPriority)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(
                onClick = { showDates = !showDates },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            ) {
                Text(if (showDates) "Hide dates" else "Filter by date", color = Navy)
            }
            if (status != null || priority != null || from.isNotBlank() || to.isNotBlank()) {
                TextButton(
                    onClick = onClear,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text("Clear filters", color = Danger)
                }
            }
        }
        if (showDates) {
            Text("Request date (MYT)", color = Muted, fontSize = 12.sp)
            ReorderDatePicker("From", from, onSelect = onFrom)
            ReorderDatePicker("To", to, onSelect = onTo)
        } else if (from.isNotBlank() || to.isNotBlank()) {
            val fromLabel = parseDate(from)?.format(ReorderDateLabel) ?: "Any date"
            val toLabel = parseDate(to)?.format(ReorderDateLabel) ?: "Any date"
            Text("Request date  $fromLabel to $toLabel", color = Muted, fontSize = 12.sp)
        }
        if (!validDates) {
            Text("The end date must be on or after the start date.", color = Danger, fontSize = 12.sp)
        }
    }
}

@Composable
private fun ReorderDatePicker(
    label: String,
    value: String,
    enabled: Boolean = true,
    minToday: Boolean = false,
    onSelect: (String) -> Unit
) {
    val context = LocalContext.current
    val selectedDate = parseDate(value)
    OutlinedButton(
        enabled = enabled,
        onClick = {
            val today = LocalDate.now(MalaysiaZone)
            val initialDate = selectedDate ?: today
            DatePickerDialog(
                context,
                { _, year, month, day ->
                    onSelect(LocalDate.of(year, month + 1, day).toString())
                },
                initialDate.year,
                initialDate.monthValue - 1,
                initialDate.dayOfMonth
            ).apply {
                if (minToday) {
                    val effectiveMin = if (selectedDate != null && selectedDate.isBefore(today)) selectedDate else today
                    val localMinCal = java.util.Calendar.getInstance().apply {
                        set(effectiveMin.year, effectiveMin.monthValue - 1, effectiveMin.dayOfMonth, 0, 0, 0)
                        set(java.util.Calendar.MILLISECOND, 0)
                    }
                    datePicker.minDate = localMinCal.timeInMillis
                }
                if (selectedDate != null) {
                    setButton(android.content.DialogInterface.BUTTON_NEUTRAL, "Clear") { _, _ ->
                        onSelect("")
                    }
                }
            }.show()
        },
        shape = FieldShape,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
    ) {
        Text(
            text = "$label: ${selectedDate?.format(ReorderDateLabel) ?: "Select date"}",
            color = if (enabled) Ink else Muted
        )
    }
}
