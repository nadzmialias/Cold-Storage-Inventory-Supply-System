package com.csiss.inventory.ui.stock

import android.annotation.SuppressLint
import android.app.DatePickerDialog
import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.csiss.inventory.data.EnrichedBatch
import com.csiss.inventory.data.ProductItem
import com.csiss.inventory.data.SupplierItem
import com.csiss.inventory.data.StockInSource
import com.csiss.inventory.data.StockInSourceType
import com.csiss.inventory.data.StockTransaction
import com.csiss.inventory.data.StorageArea
import com.csiss.inventory.ui.components.CsissErrorBanner
import com.csiss.inventory.ui.components.CsissLightRefreshIndicator
import com.csiss.inventory.ui.components.SummaryStat
import com.csiss.inventory.ui.components.SummaryStatsCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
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

private fun stockReasonsForMode(mode: String): List<Pair<String, String>> = when (mode) {
    "DISPOSAL" -> listOf(
        "EXPIRED" to "Expired",
        "SPOILED" to "Spoiled"
    )
    "ADJUSTMENT" -> listOf(
        "INVENTORY_AUDIT" to "Inventory Audit",
        "ADJUSTMENT" to "Stock Adjustment"
    )
    else -> listOf(
        "SALE_DISPATCH" to "Sale Dispatch",
        "STOCK_OUT" to "Stock Out"
    )
}

@Composable
fun StockScreen(
    modifier: Modifier = Modifier,
    viewModel: StockViewModel = viewModel()
) {
    val isPreview = LocalInspectionMode.current
    val uiState by viewModel.uiState.collectAsState()

    LaunchedEffect(isPreview) {
        if (!isPreview) {
            viewModel.refreshOnScreenOpen()
        }
    }

    var showHistoryTab by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var batchFilter by rememberSaveable { mutableStateOf("ALL") }

    var showStockInDialog by rememberSaveable { mutableStateOf(false) }
    var stockOutBatchId by rememberSaveable { mutableStateOf<Long?>(null) }
    var qrPreviewBatchId by rememberSaveable { mutableStateOf<Long?>(null) }
    var scanError by rememberSaveable { mutableStateOf<String?>(null) }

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
            is StockEvent.StockInReceived -> showStockInDialog = false
            null -> Unit
        }
    }

    val snapshot = uiState.snapshot
    val batches = snapshot?.batches.orEmpty()
    val transactions = snapshot?.transactions.orEmpty()
    val lowCount = batches.count { it.isLowStock }
    val expiringCount = batches.count { it.isExpiringSoon }
    val stockOutTarget = stockOutBatchId?.let { id -> batches.firstOrNull { it.batch.batchId == id } }
    val qrPreviewTarget = qrPreviewBatchId?.let { id -> batches.firstOrNull { it.batch.batchId == id } }
    val pullToRefreshState = rememberPullToRefreshState()

    LaunchedEffect(stockOutBatchId, batches) {
        if (stockOutBatchId != null && stockOutTarget == null && snapshot != null && !uiState.isSubmitting) {
            stockOutBatchId = null
        }
    }

    LaunchedEffect(qrPreviewBatchId, batches) {
        if (qrPreviewBatchId != null && qrPreviewTarget == null && snapshot != null) {
            qrPreviewBatchId = null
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

            scanError?.let { msg ->
                item {
                    Surface(
                        color = Color(0xFFFDECEF),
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
                                color = Color(0xFFB42332),
                                fontSize = 13.sp,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { scanError = null }) {
                                Text("Dismiss", color = Color(0xFFB42332))
                            }
                        }
                    }
                }
            }

            uiState.loadError?.let { msg ->
                item {
                    CsissErrorBanner(
                        message = msg,
                        onRetry = { viewModel.refresh() },
                        retryEnabled = !uiState.isRefreshing
                    )
                }
            }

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
                    showPlaceholders = snapshot == null
                )
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = {
                            scanError = null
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
                            val defaultTarget = batches.firstOrNull { !it.isExpired } ?: batches.firstOrNull()
                            if (defaultTarget != null) {
                                scanError = null
                                viewModel.clearSubmitError()
                                stockOutBatchId = defaultTarget.batch.batchId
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
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                label = { Text("Search product, batch code, or storage") },
                                singleLine = true,
                                shape = FieldShape,
                                modifier = Modifier.weight(1f),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = Color.White,
                                    unfocusedContainerColor = Color.White,
                                    focusedBorderColor = Navy,
                                    unfocusedBorderColor = InputBorder
                                )
                            )
                            ScanQrButton(
                                label = "Scan QR",
                                onBatchCodeScanned = { scannedCode ->
                                    scanError = null
                                    val clean = scannedCode.trim()
                                    val matched = batches.firstOrNull {
                                        it.batch.batchCode.equals(clean, ignoreCase = true)
                                    }
                                    if (matched != null) {
                                        viewModel.clearSubmitError()
                                        stockOutBatchId = matched.batch.batchId
                                    } else {
                                        searchQuery = clean
                                    }
                                },
                                onScanError = { err -> scanError = err },
                                modifier = Modifier.heightIn(min = 56.dp)
                            )
                        }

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

                if (snapshot != null && filteredBatches.isEmpty() && !uiState.isRefreshing) {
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
                        onQrClick = { qrPreviewBatchId = item.batch.batchId },
                        onMoveClick = {
                            viewModel.clearSubmitError()
                            stockOutBatchId = item.batch.batchId
                        }
                    )
                }
            } else {
                val batchMap = batches.associateBy { it.batch.batchId }

                if (snapshot != null && transactions.isEmpty() && !uiState.isRefreshing) {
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

    val receivedStock = uiState.event as? StockEvent.StockInReceived
    if (receivedStock != null) {
        BatchQrPreviewDialog(item = receivedStock.label, onDismiss = viewModel::consumeEvent)
    } else if (qrPreviewTarget != null) {
        BatchQrPreviewDialog(
            item = qrPreviewTarget,
            onDismiss = { qrPreviewBatchId = null }
        )
    }

    if (showStockInDialog && snapshot != null && receivedStock == null) {
        StockInDialog(
            products = snapshot.products,
            storages = snapshot.storageAreas,
            suppliers = snapshot.suppliers,
            busy = uiState.isSubmitting,
            submitError = uiState.submitError,
            loadSources = { type -> viewModel.stockInSources(type, snapshot) },
            onSourceChanged = viewModel::clearSubmitError,
            onDismiss = {
                viewModel.clearSubmitError()
                showStockInDialog = false
            },
            onSubmit = viewModel::receiveStockBatch
        )
    }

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
    onQrClick: () -> Unit,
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

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    onClick = onQrClick,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text("QR", color = Navy, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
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
}

@Composable
private fun BatchQrPreviewDialog(
    item: EnrichedBatch,
    onDismiss: () -> Unit
) {
    val qrState by produceState<Pair<Boolean, Bitmap?>>(
        initialValue = false to null,
        item.batch.batchCode
    ) {
        val generated = withContext(Dispatchers.Default) {
            BatchQrCodec.generateQrBitmap(item.batch.batchCode, sizePx = 512)
        }
        value = true to generated
    }
    val (qrLoaded, qrBitmap) = qrState
    val unit = item.product?.unit ?: "units"
    val qtyText = item.batch.quantityRemaining.toBigDecimal().stripTrailingZeros().toPlainString()
    val expiryLabel = remember(item.batch.expiryDate) {
        runCatching { LocalDate.parse(item.batch.expiryDate.trim()).format(DateLabelFormat) }
            .getOrDefault(item.batch.expiryDate)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color.White,
        shape = CardShape,
        title = { Text("Batch QR Label", fontWeight = FontWeight.Bold, color = Ink) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                when {
                    !qrLoaded -> {
                        Box(
                            modifier = Modifier.size(200.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(strokeWidth = 2.5.dp, color = Navy)
                        }
                    }
                    qrBitmap != null -> {
                        Surface(
                            shape = FieldShape,
                            border = BorderStroke(1.dp, InputBorder),
                            color = Color.White
                        ) {
                            Image(
                                bitmap = qrBitmap.asImageBitmap(),
                                contentDescription = "QR code for ${item.batch.batchCode}",
                                modifier = Modifier
                                    .size(200.dp)
                                    .padding(12.dp)
                            )
                        }
                    }
                    else -> {
                        Text(
                            text = "Unable to generate QR code.",
                            color = MaterialTheme.colorScheme.error,
                            fontSize = 13.sp
                        )
                    }
                }

                Text(
                    text = item.batch.batchCode,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = Navy
                )
                Text(
                    text = "${item.product?.productName ?: "Product #${item.batch.productId}"} · $qtyText $unit",
                    color = Ink,
                    fontSize = 13.sp
                )
                Text(
                    text = "Zone: ${item.storage?.storageName ?: "Cold Storage"} · Exp: $expiryLabel",
                    color = Muted,
                    fontSize = 12.sp
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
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
    loadSources: suspend (StockInSourceType) -> List<StockInSource>,
    onSourceChanged: () -> Unit,
    onDismiss: () -> Unit,
    onSubmit: (StockInSource?, Long, Long?, Long, String, Double, String, String?, String?) -> Unit
) {
    val context = LocalContext.current
    var sourceType by rememberSaveable { mutableStateOf<StockInSourceType?>(null) }
    val selectedType = sourceType
    val isManual = selectedType == null
    val sourceTypes = listOf(null to "Manual Stock In") + StockInSourceType.entries.map { it to it.label }
    var selectedProductId by rememberSaveable { mutableStateOf(products.firstOrNull()?.productId) }
    var selectedSupplierId by rememberSaveable { mutableStateOf<Long?>(null) }
    var referenceCode by rememberSaveable { mutableStateOf("") }
    var selectedSourceId by rememberSaveable { mutableStateOf<Long?>(null) }
    val sourceOptions by key(selectedType) {
        produceState<Result<List<StockInSource>>?>(null) {
            if (selectedType == null) return@produceState
            value = try {
                Result.success(loadSources(selectedType))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }
    val sources = sourceOptions?.getOrNull().orEmpty()
    val source = sources.firstOrNull { it.id == selectedSourceId }
    var selectedStorageId by rememberSaveable { mutableStateOf(storages.firstOrNull()?.storageId) }
    var batchCode by rememberSaveable {
        mutableStateOf("BCH-${LocalDateTime.now(MalaysiaZone).format(BatchStampFormat)}")
    }
    var quantity by rememberSaveable { mutableStateOf("") }
    var expiryDate by rememberSaveable {
        mutableStateOf(LocalDate.now(MalaysiaZone).plusDays(30).toString())
    }
    var notes by rememberSaveable { mutableStateOf("") }
    var localScanError by rememberSaveable { mutableStateOf<String?>(null) }

    val selectedProduct = if (isManual) {
        products.firstOrNull { it.productId == selectedProductId } ?: products.firstOrNull()
    } else source?.product
    val selectedSupplier = if (isManual) {
        suppliers.firstOrNull { it.supplierId == selectedSupplierId }
    } else source?.supplier
    val selectedStorage = storages.firstOrNull { it.storageId == selectedStorageId } ?: storages.firstOrNull()
    val blockingError = when {
        selectedStorage == null -> "No active storage zones are available."
        source == null -> null
        selectedProduct?.isActive != true -> "The selected product is unavailable or inactive."
        selectedSupplier?.isActive != true -> "The selected supplier is unavailable or inactive."
        else -> null
    }

    val parsedQty = quantity.trim().replace(',', '.').toDoubleOrNull()
    val qtyValid = parsedQty != null && parsedQty.isFinite() && parsedQty > 0.0 &&
        (isManual || source?.acceptsQuantity(parsedQty) == true)
    val trimmedBatchCode = batchCode.trim()
    val batchCodeValid = trimmedBatchCode.isNotEmpty() && trimmedBatchCode.length <= 50
    val valid = (isManual || source != null) && selectedProduct != null && selectedStorage != null &&
        blockingError == null && batchCodeValid && qtyValid
    val quantityHint = source?.let {
        val label = when (it.type) {
            StockInSourceType.REORDER -> "Ordered quantity"
            StockInSourceType.CLAIM -> "Minimum replacement quantity"
        }
        val required = it.quantity.toBigDecimal().stripTrailingZeros().toPlainString()
        "$label: $required ${selectedProduct?.unit.orEmpty()}"
    }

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
                DropdownSelector(
                    label = "Stock In Source",
                    items = sourceTypes,
                    selected = sourceTypes.first { it.first == selectedType },
                    enabled = !busy,
                    itemLabel = { it.second },
                    onSelect = { (type, _) ->
                        if (sourceType != type) {
                            sourceType = type
                            selectedSourceId = null
                            quantity = ""
                            onSourceChanged()
                        }
                    }
                )
                if (selectedType != null) {
                    DropdownSelector(
                        label = selectedType.label,
                        items = sources,
                        selected = source,
                        enabled = !busy && sources.isNotEmpty(),
                        itemLabel = { "${it.reference} · ${it.product?.productName.orEmpty()}" },
                        onSelect = {
                            if (selectedSourceId != it.id) quantity = ""
                            selectedSourceId = it.id
                            onSourceChanged()
                        }
                    )
                    val sourceMessage = when {
                        sourceOptions == null -> "Loading ${selectedType.label.lowercase()} options…"
                        sourceOptions?.isFailure == true -> "Couldn't load options. Reopen Stock In to retry."
                        sources.isEmpty() -> when (selectedType) {
                            StockInSourceType.REORDER -> "No delivered reorders to receive."
                            StockInSourceType.CLAIM -> "No delivered claim replacements to receive."
                        }
                        else -> null
                    }
                    if (sourceMessage != null) Text(sourceMessage, fontSize = 12.sp, color = Muted)
                }
                val activeError = blockingError ?: submitError ?: localScanError
                if (!activeError.isNullOrBlank()) {
                    Surface(
                        color = Color(0xFFFDECEF),
                        shape = FieldShape,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = activeError,
                            color = Color(0xFFB42332),
                            fontSize = 12.sp,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
                if (isManual) {
                    DropdownSelector(
                        label = "Product",
                        items = products,
                        selected = selectedProduct,
                        enabled = !busy && products.isNotEmpty(),
                        itemLabel = { "${it.productName} (${it.unit})" },
                        onSelect = { selectedProductId = it.productId }
                    )
                    DropdownSelector(
                        label = "Supplier (Optional)",
                        items = suppliers,
                        selected = selectedSupplier,
                        enabled = !busy && suppliers.isNotEmpty(),
                        allowClear = true,
                        clearLabel = "None (No Supplier)",
                        onClear = { selectedSupplierId = null },
                        itemLabel = { it.supplierName },
                        onSelect = { selectedSupplierId = it.supplierId }
                    )
                } else {
                    OutlinedTextField(
                        value = selectedProduct?.let { "${it.productName} (${it.unit})" }.orEmpty(),
                        onValueChange = {},
                        label = { Text("Product") },
                        readOnly = true,
                        singleLine = true,
                        shape = FieldShape,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = selectedSupplier?.supplierName.orEmpty(),
                        onValueChange = {},
                        label = { Text("Supplier") },
                        readOnly = true,
                        singleLine = true,
                        shape = FieldShape,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = source?.reference.orEmpty(),
                        onValueChange = {},
                        label = { Text(if (sourceType == StockInSourceType.CLAIM) "Claim Reference" else "Reorder Reference") },
                        singleLine = true,
                        readOnly = true,
                        shape = FieldShape,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                DropdownSelector(
                    label = "Storage Zone",
                    items = storages,
                    selected = selectedStorage,
                    enabled = !busy && storages.isNotEmpty(),
                    itemLabel = { it.storageName },
                    onSelect = { selectedStorageId = it.storageId }
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = batchCode,
                        onValueChange = { if (it.length <= 50) batchCode = it },
                        label = { Text("Batch Code") },
                        singleLine = true,
                        enabled = !busy,
                        isError = batchCode.isNotBlank() && !batchCodeValid,
                        shape = FieldShape,
                        modifier = Modifier.weight(1f)
                    )
                    ScanQrButton(
                        label = "Scan",
                        enabled = !busy,
                        onBatchCodeScanned = { scanned ->
                            val trimmed = scanned.trim()
                            if (trimmed.length > 50) {
                                localScanError = "Scanned code is longer than 50 characters."
                            } else {
                                localScanError = null
                                batchCode = trimmed
                            }
                        },
                        onScanError = { localScanError = it },
                        modifier = Modifier.heightIn(min = 54.dp)
                    )
                }
                OutlinedTextField(
                    value = quantity,
                    onValueChange = { quantity = it },
                    label = { Text("Quantity (${selectedProduct?.unit ?: "units"})") },
                    singleLine = true,
                    enabled = !busy,
                    isError = quantity.isNotBlank() && !qtyValid,
                    supportingText = quantityHint?.let { hint -> { Text(hint) } },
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
                if (isManual) {
                    OutlinedTextField(
                        value = referenceCode,
                        onValueChange = { if (it.length <= 50) referenceCode = it },
                        label = { Text("PO / Reorder Reference (Optional)") },
                        singleLine = true,
                        enabled = !busy,
                        shape = FieldShape,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                OutlinedTextField(
                    value = notes,
                    onValueChange = { if (it.length <= 255) notes = it },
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
                    if (!isManual && source == null) return@Button
                    val product = selectedProduct ?: return@Button
                    val storage = selectedStorage ?: return@Button
                    val amount = parsedQty ?: return@Button
                    onSubmit(
                        source,
                        product.productId,
                        selectedSupplier?.supplierId,
                        storage.storageId,
                        trimmedBatchCode,
                        amount,
                        expiryDate,
                        referenceCode.trim().ifBlank { null },
                        notes.trim().ifBlank { null }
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
    var mode by rememberSaveable(initialBatch.batch.batchId) {
        mutableStateOf(if (initialBatch.isExpired) "DISPOSAL" else "OUT")
    }
    var reason by rememberSaveable(initialBatch.batch.batchId) {
        mutableStateOf(if (initialBatch.isExpired) "EXPIRED" else "SALE_DISPATCH")
    }
    var quantity by rememberSaveable(initialBatch.batch.batchId) { mutableStateOf("") }
    var referenceCode by rememberSaveable(initialBatch.batch.batchId) { mutableStateOf("") }
    var notes by rememberSaveable(initialBatch.batch.batchId) { mutableStateOf("") }

    val selectedEnriched = batches.firstOrNull { it.batch.batchId == selectedBatchId } ?: initialBatch
    val reasonOptions = remember(mode) { stockReasonsForMode(mode) }
    val selectedReasonOption = reasonOptions.firstOrNull { it.first == reason } ?: reasonOptions.first()

    val mappedItems = remember(batches) {
        batches.map { eb ->
            val parsedExp = runCatching { LocalDate.parse(eb.batch.expiryDate.trim()) }.getOrNull()
            StockBatchItem(
                batchId = eb.batch.batchId.toString(),
                productId = eb.batch.productId.toString(),
                productName = eb.product?.productName ?: "Product #${eb.batch.productId}",
                batchCode = eb.batch.batchCode,
                expiryDate = parsedExp,
                quantityRemaining = eb.batch.quantityRemaining,
                storageZone = eb.storage?.storageName.orEmpty()
            )
        }
    }

    val selectedMapped = mappedItems.firstOrNull { it.batchId == selectedEnriched.batch.batchId.toString() }
    val fefoWarning = remember(selectedMapped, mappedItems, mode) {
        selectedMapped?.let { FefoEvaluator.checkFefo(it, mappedItems, mode) }
    }

    val isAdjustment = mode == "ADJUSTMENT"
    val parsedQty = quantity.trim().replace(',', '.').toDoubleOrNull()
    val isAdjustmentUnchanged =
        isAdjustment && parsedQty != null && parsedQty == selectedEnriched.batch.quantityRemaining
    val qtyValid = parsedQty != null && parsedQty.isFinite() && if (isAdjustment) {
        parsedQty >= 0.0 && parsedQty != selectedEnriched.batch.quantityRemaining
    } else {
        parsedQty > 0.0 && parsedQty <= selectedEnriched.batch.quantityRemaining
    }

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
                    label = "Target Batch",
                    items = batches,
                    selected = selectedEnriched,
                    enabled = !busy,
                    itemLabel = {
                        val pName = it.product?.productName ?: "Product #${it.batch.productId}"
                        "${it.batch.batchCode} · $pName (${it.batch.quantityRemaining})"
                    },
                    onSelect = { selectedBatchId = it.batch.batchId }
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        "OUT" to "Stock Out",
                        "DISPOSAL" to "Disposal",
                        "ADJUSTMENT" to "Adjustment"
                    ).forEach { (m, label) ->
                        FilterChip(
                            selected = mode == m,
                            onClick = {
                                if (!busy) {
                                    mode = m
                                    reason = stockReasonsForMode(m).first().first
                                }
                            },
                            label = { Text(label, fontSize = 12.sp) }
                        )
                    }
                }

                fefoWarning?.let { warning ->
                    FefoWarningBanner(
                        warning = warning,
                        onSwitchToEarlierBatch = { earlier ->
                            earlier.batchId.toLongOrNull()?.let { selectedBatchId = it }
                        }
                    )
                }

                DropdownSelector(
                    label = "Reason",
                    items = reasonOptions,
                    selected = selectedReasonOption,
                    enabled = !busy,
                    itemLabel = { it.second },
                    onSelect = { reason = it.first }
                )

                val unit = selectedEnriched.product?.unit ?: "units"
                val availText = selectedEnriched.batch.quantityRemaining.toBigDecimal().stripTrailingZeros().toPlainString()
                OutlinedTextField(
                    value = quantity,
                    onValueChange = { quantity = it },
                    label = {
                        Text(
                            if (isAdjustment) {
                                "New Remaining Qty ($unit · Current: $availText)"
                            } else {
                                "Quantity ($unit · Avail: $availText)"
                            }
                        )
                    },
                    supportingText = if (isAdjustment) {
                        {
                            Text(
                                text = if (isAdjustmentUnchanged) {
                                    "Enter a value different from current $availText $unit."
                                } else {
                                    "Enter the exact new remaining quantity (0 to clear batch)."
                                },
                                fontSize = 11.sp
                            )
                        }
                    } else {
                        null
                    },
                    singleLine = true,
                    enabled = !busy,
                    isError = quantity.isNotBlank() && !qtyValid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    shape = FieldShape,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = referenceCode,
                    onValueChange = { if (it.length <= 50) referenceCode = it },
                    label = { Text("Reference Code (Optional)") },
                    singleLine = true,
                    enabled = !busy,
                    shape = FieldShape,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = notes,
                    onValueChange = { if (it.length <= 255) notes = it },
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
                    onSubmit(
                        selectedEnriched,
                        mode,
                        selectedReasonOption.first,
                        q,
                        referenceCode.trim().ifBlank { null },
                        notes.trim().ifBlank { null }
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
                    Text("Save Movement")
                }
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun StockCard(
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        color = Color.White,
        shape = CardShape,
        border = BorderStroke(1.dp, InputBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content
        )
    }
}

@Composable
private fun StatusChip(
    label: String,
    bg: Color,
    fg: Color
) {
    Surface(
        color = bg,
        shape = RoundedCornerShape(8.dp)
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun <T> DropdownSelector(
    label: String,
    items: List<T>,
    selected: T?,
    enabled: Boolean,
    itemLabel: (T) -> String,
    onSelect: (T) -> Unit,
    allowClear: Boolean = false,
    clearLabel: String = "None",
    onClear: () -> Unit = {}
) {
    var expanded by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxWidth()) {
        Surface(
            shape = FieldShape,
            border = BorderStroke(1.dp, InputBorder),
            color = if (enabled) Color.White else Color(0xFFF4F6FA),
            modifier = Modifier
                .fillMaxWidth()
                .clip(FieldShape)
                .clickable(enabled = enabled) { expanded = true }
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = label, color = Muted, fontSize = 11.sp)
                    Text(
                        text = selected?.let(itemLabel) ?: if (allowClear) clearLabel else "Select...",
                        color = Ink,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(text = if (expanded) "▲" else "▼", color = Muted, fontSize = 12.sp)
            }
        }

        DropdownMenu(
            expanded = expanded && enabled,
            onDismissRequest = { expanded = false }
        ) {
            if (allowClear) {
                DropdownMenuItem(
                    text = { Text(clearLabel) },
                    onClick = {
                        onClear()
                        expanded = false
                    }
                )
            }
            items.forEach { item ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = itemLabel(item),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    onClick = {
                        onSelect(item)
                        expanded = false
                    }
                )
            }
        }
    }
}

private fun formatMytTime(raw: String): String {
    return runCatching {
        OffsetDateTime.parse(raw.trim()).atZoneSameInstant(MalaysiaZone).format(TimeFormat)
    }.recoverCatching {
        Instant.parse(raw.trim()).atZone(MalaysiaZone).format(TimeFormat)
    }.getOrDefault(raw)
}
