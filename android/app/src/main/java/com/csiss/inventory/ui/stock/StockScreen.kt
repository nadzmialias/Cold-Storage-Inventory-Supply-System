package com.csiss.inventory.ui.stock

import android.annotation.SuppressLint
import android.app.DatePickerDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.csiss.inventory.data.EnrichedBatch
import com.csiss.inventory.data.ProductItem
import com.csiss.inventory.data.StockTransaction
import com.csiss.inventory.data.StorageArea
import com.csiss.inventory.data.SupplierItem
import com.csiss.inventory.ui.components.CsissLightRefreshIndicator
import com.csiss.inventory.ui.components.SummaryStat
import com.csiss.inventory.ui.components.SummaryStatsCard
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val Navy = Color(0xFF132945)
private val Ink = Color(0xFF182B48)
private val Muted = Color(0xFF506583)
private val Background = Color(0xFFF1F6FB)
private val InputBorder = Color(0xFFD8E0EB)
private val CardShape = RoundedCornerShape(20.dp)
private val FieldShape = RoundedCornerShape(12.dp)
private val MalaysiaZone = ZoneId.of("Asia/Kuala_Lumpur")
private val TimeFormat = DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm", Locale.ENGLISH)
private val DateLabelFormat = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH)
private val BatchStampFormat = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm", Locale.ENGLISH)

@Composable
fun StockScreen(
    modifier: Modifier = Modifier,
    viewModel: StockViewModel = viewModel()
) {
    val uiState by viewModel.uiState.collectAsState()

    var showHistoryTab by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var batchFilter by rememberSaveable { mutableStateOf("ALL") } // ALL, LOW, EXPIRING

    var showStockInDialog by rememberSaveable { mutableStateOf(false) }
    var stockOutBatchId by rememberSaveable { mutableStateOf<Long?>(null) }

    LaunchedEffect(uiState.event) {
        when (uiState.event) {
            is StockEvent.StockInSaved -> {
                showStockInDialog = false
                viewModel.consumeEvent()
            }
            is StockEvent.MovementSaved -> {
                stockOutBatchId = null
                viewModel.consumeEvent()
            }
            null -> Unit
        }
    }

    val snapshot = uiState.snapshot
    val batches = snapshot?.batches.orEmpty()
    val transactions = snapshot?.transactions.orEmpty()
    val lowCount = batches.count { it.isLowStock }
    val expiringCount = batches.count { it.isExpiringSoon }
    val stockOutTarget = stockOutBatchId?.let { id -> batches.firstOrNull { it.batch.batchId == id } }
    val pullToRefreshState = rememberPullToRefreshState()

    LaunchedEffect(stockOutBatchId, batches) {
        if (stockOutBatchId != null && stockOutTarget == null && snapshot != null && !uiState.isSubmitting) {
            stockOutBatchId = null
        }
    }

    PullToRefreshBox(
        isRefreshing = uiState.isRefreshing,
        onRefresh = { if (!uiState.isRefreshing) viewModel.refresh() },
        modifier = modifier.fillMaxSize(),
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
            modifier = Modifier
                .fillMaxSize()
                .background(Background),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Header
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "COLD CHAIN OPERATIONS",
                        color = Muted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.sp
                    )
                    Text(
                        text = "Stock Management",
                        color = Ink,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            uiState.bannerMessage?.let { msg ->
                item {
                    Surface(
                        color = Color(0xFFE6F6EE),
                        shape = FieldShape,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = msg,
                                color = Color(0xFF135E3D),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { viewModel.dismissBanner() }) {
                                Text("Dismiss", color = Color(0xFF135E3D))
                            }
                        }
                    }
                }
            }

            uiState.loadError?.let { msg ->
                item {
                    Text(
                        text = msg,
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 13.sp
                    )
                }
            }

            // Summary Card (retains purple gradient)
            item {
                SummaryStatsCard(
                    stats = listOf(
                        SummaryStat("ACTIVE BATCHES", batches.size.toString()),
                        SummaryStat(
                            "LOW STOCK",
                            lowCount.toString(),
                            if (lowCount > 0) Color(0xFFFFB7C5) else Color.White
                        ),
                        SummaryStat(
                            "EXPIRING ≤7D",
                            expiringCount.toString(),
                            if (expiringCount > 0) Color(0xFFFDE68A) else Color(0xFF9BE8CA)
                        )
                    ),
                    showPlaceholders = uiState.isRefreshing && snapshot == null
                )
            }

            // Primary Action Buttons: + Stock In & - Stock Out
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = {
                            viewModel.clearSubmitError()
                            showStockInDialog = true
                        },
                        enabled = !uiState.isSubmitting && snapshot != null,
                        shape = FieldShape,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        Text("+ Stock In", fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(
                        onClick = {
                            if (batches.isNotEmpty()) {
                                viewModel.clearSubmitError()
                                stockOutBatchId = batches.first().batch.batchId
                            }
                        },
                        enabled = !uiState.isSubmitting && batches.isNotEmpty(),
                        shape = FieldShape,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        Text("- Stock Out", color = Navy, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            // Segmented Tab Bar: Active Batches | Movements
            item {
                StockTabs(
                    showHistory = showHistoryTab,
                    batchCount = batches.size,
                    historyCount = transactions.size,
                    onSelect = { showHistoryTab = it }
                )
            }

            if (!showHistoryTab) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            label = { Text("Search product, batch code, or storage") },
                            singleLine = true,
                            shape = FieldShape,
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = Color.White,
                                unfocusedContainerColor = Color.White,
                                focusedBorderColor = Navy,
                                unfocusedBorderColor = InputBorder
                            )
                        )
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(
                                "ALL" to "All (${batches.size})",
                                "LOW" to "Low Stock ($lowCount)",
                                "EXPIRING" to "Expiring ($expiringCount)"
                            ).forEach { (key, label) ->
                                FilterChip(
                                    selected = batchFilter == key,
                                    onClick = { batchFilter = key },
                                    label = { Text(label, fontSize = 12.sp) }
                                )
                            }
                        }
                    }
                }

                val q = searchQuery.trim()
                val filteredBatches = batches.filter { item ->
                    val matchesStatus = when (batchFilter) {
                        "LOW" -> item.isLowStock
                        "EXPIRING" -> item.isExpiringSoon
                        else -> true
                    }
                    val matchesQuery = q.isEmpty() ||
                        item.batch.batchCode.contains(q, ignoreCase = true) ||
                        (item.product?.productName?.contains(q, ignoreCase = true) == true) ||
                        (item.storage?.storageName?.contains(q, ignoreCase = true) == true)
                    matchesStatus && matchesQuery
                }

                if (filteredBatches.isEmpty() && !uiState.isRefreshing) {
                    item {
                        StockCard {
                            Text(
                                text = "No matching active batches found.",
                                color = Muted,
                                fontSize = 14.sp
                            )
                        }
                    }
                }

                items(filteredBatches, key = { it.batch.batchId }) { item ->
                    BatchCard(
                        item = item,
                        enabled = !uiState.isSubmitting,
                        onMoveClick = {
                            viewModel.clearSubmitError()
                            stockOutBatchId = item.batch.batchId
                        }
                    )
                }
            } else {
                val batchMap = batches.associateBy { it.batch.batchId }

                if (transactions.isEmpty() && !uiState.isRefreshing) {
                    item {
                        StockCard {
                            Text(
                                text = "No stock movements recorded yet.",
                                color = Muted,
                                fontSize = 14.sp
                            )
                        }
                    }
                }

                items(transactions, key = { it.movementId }) { tx ->
                    val linkedBatch = batchMap[tx.batchId]
                    TransactionCard(tx = tx, linkedBatch = linkedBatch)
                }
            }
        }
    }

    // Stock In Dialog
    if (showStockInDialog && snapshot != null) {
        StockInDialog(
            products = snapshot.products,
            storages = snapshot.storageAreas,
            suppliers = snapshot.suppliers,
            busy = uiState.isSubmitting,
            submitError = uiState.submitError,
            onDismiss = {
                viewModel.clearSubmitError()
                showStockInDialog = false
            },
            onSubmit = { productId, supplierId, storageId, batchCode, qty, expiry, ref, notes ->
                viewModel.receiveStockBatch(
                    productId = productId,
                    supplierId = supplierId,
                    storageId = storageId,
                    batchCode = batchCode,
                    quantity = qty,
                    expiryDate = expiry,
                    referenceCode = ref,
                    notes = notes
                )
            }
        )
    }

    // Stock Out / Disposal / Adjustment Dialog
    if (stockOutTarget != null) {
        StockOutDialog(
            batches = batches,
            initialBatch = stockOutTarget,
            busy = uiState.isSubmitting,
            submitError = uiState.submitError,
            onDismiss = {
                viewModel.clearSubmitError()
                stockOutBatchId = null
            },
            onSubmit = { selectedBatch, mode, reason, qty, ref, notes ->
                viewModel.recordStockMovement(
                    batchId = selectedBatch.batch.batchId,
                    currentRemaining = selectedBatch.batch.quantityRemaining,
                    mode = mode,
                    reason = reason,
                    quantity = qty,
                    referenceCode = ref,
                    notes = notes
                )
            }
        )
    }
}

@Composable
private fun StockTabs(
    showHistory: Boolean,
    batchCount: Int,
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
            false to "Active Batches ($batchCount)",
            true to "Movements ($historyCount)"
        ).forEach { (isHistory, label) ->
            val selected = showHistory == isHistory
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (selected) Navy else Color.Transparent)
                    .selectable(
                        selected = selected,
                        role = Role.Tab,
                        onClick = { onSelect(isHistory) }
                    )
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (selected) Color.White else Muted,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                )
            }
        }
    }
}

@Composable
private fun BatchCard(
    item: EnrichedBatch,
    enabled: Boolean,
    onMoveClick: () -> Unit
) {
    val unit = item.product?.unit ?: "units"
    val qtyText = item.batch.quantityRemaining.toBigDecimal().stripTrailingZeros().toPlainString()
    val expiryLabel = remember(item.batch.expiryDate) {
        runCatching { LocalDate.parse(item.batch.expiryDate.trim()).format(DateLabelFormat) }
            .getOrDefault(item.batch.expiryDate)
    }

    StockCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = item.product?.productName ?: "Product #${item.batch.productId}",
                    color = Ink,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Batch ${item.batch.batchCode} · ${item.storage?.storageName ?: "Cold Storage"}",
                    color = Muted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.width(8.dp))

            Surface(
                color = Color(0xFFE8EEF6),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = "$qtyText $unit",
                    color = Navy,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Expiry: $expiryLabel",
                    color = if (item.isExpiringSoon) Color(0xFF972D41) else Muted,
                    fontSize = 12.sp,
                    fontWeight = if (item.isExpiringSoon) FontWeight.SemiBold else FontWeight.Normal
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (item.isLowStock) {
                        StatusChip("Low Stock", Color(0xFFFBE7EC), Color(0xFF972D41))
                    }
                    if (item.isExpired) {
                        StatusChip("Expired", Color(0xFFFBE7EC), Color(0xFF972D41))
                    } else if (item.isExpiringSoon) {
                        StatusChip("Expiring Soon", Color(0xFFFEF3C7), Color(0xFF92400E))
                    }
                }
            }

            OutlinedButton(
                onClick = onMoveClick,
                enabled = enabled,
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text("Move / Out", color = Navy, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun TransactionCard(
    tx: StockTransaction,
    linkedBatch: EnrichedBatch?
) {
    val isIn = tx.transactionType == "IN"
    val badgeBg = if (isIn) Color(0xFFE6F6EE) else Color(0xFFFBE7EC)
    val badgeFg = if (isIn) Color(0xFF135E3D) else Color(0xFF972D41)
    val qtyText = tx.quantity.toBigDecimal().stripTrailingZeros().toPlainString()

    // Prefer embedded batch/product metadata so depleted batches keep their product name & unit.
    val productName = tx.batchInfo?.products?.productName
        ?: linkedBatch?.product?.productName
        ?: "Batch #${tx.batchId}"
    val batchCode = tx.batchInfo?.batchCode ?: linkedBatch?.batch?.batchCode
    val unit = tx.batchInfo?.products?.unit
        ?: linkedBatch?.product?.unit
        ?: "units"

    StockCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                StatusChip(tx.transactionType, badgeBg, badgeFg)
                Text(
                    text = "Movement #${tx.movementId}",
                    color = Navy,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                text = "${if (isIn) "+" else "-"}$qtyText $unit",
                color = badgeFg,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Text(
            text = if (!batchCode.isNullOrBlank()) "$productName · $batchCode" else productName,
            color = Ink,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        val reasonClean = tx.reason?.replace('_', ' ')?.lowercase()
            ?.replaceFirstChar { it.titlecase() } ?: "Stock movement"
        Text(
            text = "$reasonClean · ${formatMytTime(tx.recordedAt)}",
            color = Muted,
            fontSize = 12.sp
        )

        if (!tx.referenceCode.isNullOrBlank()) {
            Text(text = "Ref: ${tx.referenceCode}", color = Muted, fontSize = 12.sp)
        }
        if (!tx.notes.isNullOrBlank()) {
            Text(text = tx.notes, color = Muted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun StockInDialog(
    products: List<ProductItem>,
    storages: List<StorageArea>,
    suppliers: List<SupplierItem>,
    busy: Boolean,
    submitError: String?,
    onDismiss: () -> Unit,
    onSubmit: (Long, Long?, Long, String, Double, String, String?, String?) -> Unit
) {
    val context = LocalContext.current
    var selectedProductId by rememberSaveable { mutableStateOf(products.firstOrNull()?.productId) }
    var selectedStorageId by rememberSaveable { mutableStateOf(storages.firstOrNull()?.storageId) }
    var selectedSupplierId by rememberSaveable { mutableStateOf<Long?>(null) }
    var batchCode by rememberSaveable {
        mutableStateOf("BCH-${LocalDateTime.now(MalaysiaZone).format(BatchStampFormat)}")
    }
    var quantity by rememberSaveable { mutableStateOf("") }
    var expiryDate by rememberSaveable {
        mutableStateOf(LocalDate.now(MalaysiaZone).plusDays(30).toString())
    }
    var referenceCode by rememberSaveable { mutableStateOf("") }
    var notes by rememberSaveable { mutableStateOf("") }

    val selectedProduct = products.firstOrNull { it.productId == selectedProductId } ?: products.firstOrNull()
    val selectedStorage = storages.firstOrNull { it.storageId == selectedStorageId } ?: storages.firstOrNull()
    val selectedSupplier = selectedSupplierId?.let { id -> suppliers.firstOrNull { it.supplierId == id } }

    val parsedQty = quantity.trim().replace(',', '.').toDoubleOrNull()
    val qtyValid = parsedQty != null && parsedQty.isFinite() && parsedQty > 0.0
    val valid = selectedProduct != null && selectedStorage != null && batchCode.isNotBlank() && qtyValid

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = Color.White,
        shape = RoundedCornerShape(20.dp),
        title = { Text("Record Stock In", fontWeight = FontWeight.Bold, color = Ink) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (!submitError.isNullOrBlank()) {
                    Surface(
                        color = Color(0xFFFDECEF),
                        shape = FieldShape,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = submitError,
                            color = Color(0xFFB42332),
                            fontSize = 12.sp,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
                DropdownSelector(
                    label = "Product",
                    items = products,
                    selected = selectedProduct,
                    enabled = !busy,
                    itemLabel = { "${it.productName} (${it.unit})" },
                    onSelect = { selectedProductId = it.productId }
                )
                DropdownSelector(
                    label = "Storage Zone",
                    items = storages,
                    selected = selectedStorage,
                    enabled = !busy,
                    itemLabel = { it.storageName },
                    onSelect = { selectedStorageId = it.storageId }
                )
                DropdownSelector(
                    label = "Supplier (Optional)",
                    items = suppliers,
                    selected = selectedSupplier,
                    enabled = !busy,
                    allowClear = true,
                    clearLabel = "None (No Supplier)",
                    onClear = { selectedSupplierId = null },
                    itemLabel = { it.supplierName },
                    onSelect = { selectedSupplierId = it.supplierId }
                )
                OutlinedTextField(
                    value = batchCode,
                    onValueChange = { batchCode = it },
                    label = { Text("Batch Code") },
                    singleLine = true,
                    enabled = !busy,
                    shape = FieldShape,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = quantity,
                    onValueChange = { quantity = it },
                    label = { Text("Quantity (${selectedProduct?.unit ?: "units"})") },
                    singleLine = true,
                    enabled = !busy,
                    isError = quantity.isNotBlank() && !qtyValid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    shape = FieldShape,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(
                    onClick = {
                        val today = LocalDate.now(MalaysiaZone)
                        val init = runCatching { LocalDate.parse(expiryDate) }.getOrElse { today }
                        DatePickerDialog(
                            context,
                            { _, y, m, d -> expiryDate = LocalDate.of(y, m + 1, d).toString() },
                            init.year,
                            init.monthValue - 1,
                            init.dayOfMonth
                        ).apply {
                            datePicker.minDate = today.atStartOfDay(MalaysiaZone).toInstant().toEpochMilli()
                        }.show()
                    },
                    enabled = !busy,
                    shape = FieldShape,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val label = runCatching { LocalDate.parse(expiryDate).format(DateLabelFormat) }.getOrDefault(expiryDate)
                    Text("Expiry Date: $label", color = Ink)
                }
                OutlinedTextField(
                    value = referenceCode,
                    onValueChange = { referenceCode = it },
                    label = { Text("PO / Reorder Reference (Optional)") },
                    singleLine = true,
                    enabled = !busy,
                    shape = FieldShape,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Notes (Optional)") },
                    singleLine = true,
                    enabled = !busy,
                    shape = FieldShape,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                enabled = !busy && valid,
                onClick = {
                    val p = selectedProduct ?: return@Button
                    val s = selectedStorage ?: return@Button
                    val q = parsedQty ?: return@Button
                    onSubmit(
                        p.productId,
                        selectedSupplier?.supplierId,
                        s.storageId,
                        batchCode,
                        q,
                        expiryDate,
                        referenceCode,
                        notes
                    )
                }
            ) {
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = Color.White
                    )
                } else {
                    Text("Save Stock In")
                }
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@SuppressLint("AutoboxingStateCreation")
@Composable
private fun StockOutDialog(
    batches: List<EnrichedBatch>,
    initialBatch: EnrichedBatch,
    busy: Boolean,
    submitError: String?,
    onDismiss: () -> Unit,
    onSubmit: (EnrichedBatch, String, String, Double, String?, String?) -> Unit
) {
    var selectedBatchId by rememberSaveable(initialBatch.batch.batchId) {
        mutableStateOf(initialBatch.batch.batchId)
    }
    var mode by rememberSaveable(initialBatch.batch.batchId) { mutableStateOf("OUT") }
    var reason by rememberSaveable(initialBatch.batch.batchId) { mutableStateOf("SALE_DISPATCH") }
    var quantity by rememberSaveable(initialBatch.batch.batchId) { mutableStateOf("") }
    var referenceCode by rememberSaveable(initialBatch.batch.batchId) { mutableStateOf("") }
    var notes by rememberSaveable(initialBatch.batch.batchId) { mutableStateOf("") }

    val selectedBatch = batches.firstOrNull { it.batch.batchId == selectedBatchId } ?: initialBatch
    val currentRem = selectedBatch.batch.quantityRemaining
    val unit = selectedBatch.product?.unit ?: "units"

    val parsedQty = quantity.trim().replace(',', '.').toDoubleOrNull()
    val qtyValid = parsedQty != null && parsedQty.isFinite() && if (mode == "ADJUSTMENT") {
        parsedQty >= 0.0 && parsedQty != currentRem
    } else {
        parsedQty > 0.0 && parsedQty <= currentRem
    }
    val exceedsRemaining = mode != "ADJUSTMENT" && parsedQty != null && parsedQty > currentRem

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = Color.White,
        shape = RoundedCornerShape(20.dp),
        title = { Text("Record Stock Movement", fontWeight = FontWeight.Bold, color = Ink) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (!submitError.isNullOrBlank()) {
                    Surface(
                        color = Color(0xFFFDECEF),
                        shape = FieldShape,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = submitError,
                            color = Color(0xFFB42332),
                            fontSize = 12.sp,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
                DropdownSelector(
                    label = "Batch",
                    items = batches,
                    selected = selectedBatch,
                    enabled = !busy,
                    itemLabel = {
                        val remText = it.batch.quantityRemaining.toBigDecimal().stripTrailingZeros().toPlainString()
                        "${it.product?.productName ?: "Product"} · ${it.batch.batchCode} ($remText)"
                    },
                    onSelect = { selectedBatchId = it.batch.batchId }
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        "OUT" to "Stock Out",
                        "DISPOSAL" to "Disposal",
                        "ADJUSTMENT" to "Adjust"
                    ).forEach { (type, label) ->
                        FilterChip(
                            selected = mode == type,
                            enabled = !busy,
                            onClick = {
                                mode = type
                                reason = when (type) {
                                    "OUT" -> "SALE_DISPATCH"
                                    "DISPOSAL" -> "EXPIRED"
                                    else -> "INVENTORY_AUDIT"
                                }
                            },
                            label = { Text(label, fontSize = 12.sp) }
                        )
                    }
                }

                if (mode == "DISPOSAL") {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Reason:", color = Muted, fontSize = 12.sp)
                        listOf("EXPIRED" to "Expired", "SPOILED" to "Spoiled").forEach { (code, label) ->
                            FilterChip(
                                selected = reason == code,
                                enabled = !busy,
                                onClick = { reason = code },
                                label = { Text(label, fontSize = 12.sp) }
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = quantity,
                    onValueChange = { quantity = it },
                    label = {
                        val remText = currentRem.toBigDecimal().stripTrailingZeros().toPlainString()
                        Text(
                            if (mode == "ADJUSTMENT") {
                                "New Exact Quantity (Current: $remText $unit)"
                            } else {
                                "Quantity (Max: $remText $unit)"
                            }
                        )
                    },
                    singleLine = true,
                    enabled = !busy,
                    isError = quantity.isNotBlank() && !qtyValid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    shape = FieldShape,
                    modifier = Modifier.fillMaxWidth()
                )

                if (exceedsRemaining) {
                    Text(
                        text = "Exceeds available batch stock ($currentRem $unit).",
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 12.sp
                    )
                } else if (mode == "ADJUSTMENT" && parsedQty != null && parsedQty.isFinite() && parsedQty >= 0.0) {
                    val diff = parsedQty - currentRem
                    val deltaHint = when {
                        diff == 0.0 -> "Enter a quantity different from the current batch stock."
                        diff > 0.0 -> {
                            val d = diff.toBigDecimal().stripTrailingZeros().toPlainString()
                            "Audit adjustment will record +$d $unit (IN)."
                        }
                        else -> {
                            val d = kotlin.math.abs(diff).toBigDecimal().stripTrailingZeros().toPlainString()
                            "Audit adjustment will record -$d $unit (OUT)."
                        }
                    }
                    Text(
                        text = deltaHint,
                        color = if (diff == 0.0) MaterialTheme.colorScheme.error else Muted,
                        fontSize = 12.sp
                    )
                }

                OutlinedTextField(
                    value = referenceCode,
                    onValueChange = { referenceCode = it },
                    label = { Text("Reference Code (Optional)") },
                    singleLine = true,
                    enabled = !busy,
                    shape = FieldShape,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Notes (Optional)") },
                    singleLine = true,
                    enabled = !busy,
                    shape = FieldShape,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                enabled = !busy && qtyValid,
                onClick = {
                    val q = parsedQty ?: return@Button
                    onSubmit(selectedBatch, mode, reason, q, referenceCode, notes)
                }
            ) {
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = Color.White
                    )
                } else {
                    Text("Confirm")
                }
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun <T> DropdownSelector(
    label: String,
    items: List<T>,
    selected: T?,
    enabled: Boolean = true,
    allowClear: Boolean = false,
    clearLabel: String = "None",
    onClear: (() -> Unit)? = null,
    itemLabel: (T) -> String,
    onSelect: (T) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = maxWidth
        OutlinedButton(
            onClick = { expanded = true },
            enabled = enabled && (items.isNotEmpty() || allowClear),
            shape = FieldShape,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Column(Modifier.weight(1f)) {
                Text(label, color = Muted, fontSize = 10.sp)
                Text(
                    text = selected?.let(itemLabel) ?: if (allowClear) clearLabel else "Select $label",
                    color = Ink,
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
                .width(width)
                .heightIn(max = 260.dp)
        ) {
            if (allowClear && onClear != null) {
                DropdownMenuItem(
                    text = { Text(clearLabel, color = Muted) },
                    onClick = {
                        expanded = false
                        onClear()
                    }
                )
                if (items.isNotEmpty()) HorizontalDivider()
            }
            items.forEach { entry ->
                DropdownMenuItem(
                    text = { Text(itemLabel(entry)) },
                    onClick = {
                        expanded = false
                        onSelect(entry)
                    }
                )
            }
        }
    }
}

@Composable
private fun StatusChip(text: String, bg: Color, fg: Color) {
    Text(
        text = text,
        color = fg,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .background(bg, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp)
    )
}

@Composable
private fun StockCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = Color.White,
        shape = CardShape
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content
        )

    }
}

private fun formatMytTime(raw: String): String =
    runCatching {
        OffsetDateTime.parse(raw).toInstant().atZone(MalaysiaZone).format(TimeFormat) + " MYT"
    }.getOrElse {
        runCatching {
            Instant.parse(raw).atZone(MalaysiaZone).format(TimeFormat) + " MYT"
        }.getOrDefault(raw)
    }
