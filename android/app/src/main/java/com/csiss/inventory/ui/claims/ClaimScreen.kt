package com.csiss.inventory.ui.claims

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.core.content.FileProvider
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.viewmodel.compose.viewModel
import com.csiss.inventory.BuildConfig
import com.csiss.inventory.data.ClaimHistory
import com.csiss.inventory.data.ClaimOptions
import com.csiss.inventory.data.PickedRefundReceiptInfo
import com.csiss.inventory.data.SupplierClaim
import com.csiss.inventory.ui.components.CsissLightRefreshIndicator
import com.csiss.inventory.ui.components.SummaryStat
import com.csiss.inventory.ui.components.SummaryStatsCard
import com.csiss.inventory.ui.stock.BatchQrCodec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigDecimal
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val Navy = Color(0xFF132945)
private val Ink = Color(0xFF182B48)
private val Muted = Color(0xFF506583)
private val Background = Color(0xFFF1F6FB)
private val Danger = Color(0xFFC62828)
private val DangerBg = Color(0xFFFFF1F2)
private val DangerBorder = Color(0xFFFDA4AF)
private val Success = Color(0xFF117A5C)
private val AmberBg = Color(0xFFFFFBEB)
private val AmberText = Color(0xFFB45309)
private val AmberBorder = Color(0xFFFCD34D)

private val MalaysiaZone: ZoneId = ZoneId.of("Asia/Kuala_Lumpur")
private val ClaimTimestampFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm 'MYT'", Locale.ENGLISH)

private const val MAX_EVIDENCE_IMAGE_BYTES = 5 * 1024 * 1024
private const val MAX_EVIDENCE_IMAGE_DIM = 1024

private object ClaimEvidenceImageCache {
    private val cache = object : LruCache<String, Bitmap>(8 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    fun get(key: String): Bitmap? = cache.get(key)
    fun put(key: String, bitmap: Bitmap) {
        cache.put(key, bitmap)
    }
    fun clear() {
        cache.evictAll()
    }
}

internal fun clearClaimEvidenceImageCache() {
    ClaimEvidenceImageCache.clear()
}

private fun launchGalleryOrFilePicker(
    context: android.content.Context,
    launchPhotoPicker: () -> Unit,
    launchFilePicker: () -> Unit
): String? {
    val launched = runCatching {
        if (ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(context)) {
            launchPhotoPicker()
        } else {
            launchFilePicker()
        }
    }.isSuccess
    if (!launched) {
        val fallbackLaunched = runCatching { launchFilePicker() }.isSuccess
        if (!fallbackLaunched) {
            return "No photo picker or file browser app is available on this device."
        }
    }
    return null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClaimScreen(
    modifier: Modifier = Modifier,
    isSupplierRole: Boolean = false,
    onPendingCountChanged: (Int) -> Unit = {},
    vm: ClaimViewModel = viewModel()
) {
    val isPreview = LocalInspectionMode.current
    val uiState by vm.uiState.collectAsState()

    LaunchedEffect(isPreview) {
        if (!isPreview) {
            vm.refreshOnScreenOpen()
        }
    }

    // Only notify parent badge once live data has loaded (avoids initial flicker to 0)
    LaunchedEffect(uiState.hasLoaded, uiState.pendingCount) {
        if (uiState.hasLoaded) {
            onPendingCountChanged(uiState.pendingCount)
        }
    }

    // Rotation-safe UI state using IDs rather than full objects
    var selectedClaimId by rememberSaveable { mutableStateOf<Long?>(null) }
    var showDetail by rememberSaveable { mutableStateOf(false) }
    var showForm by rememberSaveable { mutableStateOf(false) }
    var editClaimId by rememberSaveable { mutableStateOf<Long?>(null) }
    var showActionDialog by rememberSaveable { mutableStateOf<String?>(null) }
    var resolutionDialogInitialOption by rememberSaveable { mutableStateOf<String?>(null) }
    var pickedQrUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var qrPickError by rememberSaveable { mutableStateOf<String?>(null) }
    var pickedEvidenceUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var evidencePickError by rememberSaveable { mutableStateOf<String?>(null) }
    var pickedRefundReceiptUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var refundReceiptPickError by rememberSaveable { mutableStateOf<String?>(null) }
    var sheetBannerMessage by rememberSaveable { mutableStateOf<String?>(null) }

    val qrPhotoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            pickedQrUriString = uri.toString()
            qrPickError = null
            vm.clearActionError()
        }
    }

    val qrFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            pickedQrUriString = uri.toString()
            qrPickError = null
            vm.clearActionError()
        }
    }

    val evidencePhotoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            pickedEvidenceUriString = uri.toString()
            evidencePickError = null
            vm.clearFormError()
        }
    }

    val evidenceFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            pickedEvidenceUriString = uri.toString()
            evidencePickError = null
            vm.clearFormError()
        }
    }

    val refundReceiptPhotoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            pickedRefundReceiptUriString = uri.toString()
            refundReceiptPickError = null
            vm.clearActionError()
        }
    }

    val refundReceiptDocPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            pickedRefundReceiptUriString = uri.toString()
            refundReceiptPickError = null
            vm.clearActionError()
        }
    }

    val selectedClaim = remember(uiState.claims, selectedClaimId) {
        selectedClaimId?.let { id -> uiState.claims.firstOrNull { it.id == id } }
    }
    val editClaim = remember(uiState.claims, editClaimId) {
        editClaimId?.let { id -> uiState.claims.firstOrNull { it.id == id } }
    }

    // Re-load detail history & requester if detail sheet stays open across rotation
    LaunchedEffect(showDetail, selectedClaimId) {
        val id = selectedClaimId
        if (showDetail && id != null && uiState.detail.claimId != id) {
            vm.loadClaimDetail(id)
        }
    }

    // Close detail sheet cleanly if claim disappears after refresh
    LaunchedEffect(showDetail, selectedClaim, uiState.hasLoaded) {
        if (showDetail && uiState.hasLoaded && selectedClaim == null) {
            showDetail = false
            showActionDialog = null
            resolutionDialogInitialOption = null
            pickedQrUriString = null
            qrPickError = null
            pickedRefundReceiptUriString = null
            refundReceiptPickError = null
            sheetBannerMessage = null
            selectedClaimId = null
            vm.clearDetail()
        }
    }

    // Handle one-shot ViewModel events (dialogs only close on actual success!)
    LaunchedEffect(uiState.event) {
        when (val ev = uiState.event) {
            is ClaimEvent.ClaimSaved -> {
                showForm = false
                editClaimId = null
                pickedEvidenceUriString = null
                evidencePickError = null
                vm.consumeEvent()
            }
            is ClaimEvent.ClaimTransitioned -> {
                showActionDialog = null
                resolutionDialogInitialOption = null
                pickedQrUriString = null
                qrPickError = null
                pickedRefundReceiptUriString = null
                refundReceiptPickError = null
                if (ev.newStatus == "DISPATCHED" && showDetail) {
                    sheetBannerMessage = uiState.message ?: "Replacement dispatched. Tracking barcode generated."
                    vm.clearMessage()
                } else {
                    sheetBannerMessage = null
                    showDetail = false
                    selectedClaimId = null
                    vm.clearDetail()
                }
                vm.consumeEvent()
            }
            null -> Unit
        }
    }

    val snackState = remember { SnackbarHostState() }
    LaunchedEffect(uiState.message, showDetail) {
        val msg = uiState.message
        if (msg != null && !showDetail) {
            snackState.showSnackbar(msg)
            vm.clearMessage()
        }
    }

    val supplierMode = isSupplierRole || uiState.isSupplier

    var filterStatus by rememberSaveable(supplierMode) {
        mutableStateOf("ALL")
    }
    var searchQuery by rememberSaveable { mutableStateOf("") }

    val statuses = remember {
        listOf("ALL", "PENDING", "ACTIVE", "DONE")
    }

    val displayClaims = remember(
        uiState.claims,
        uiState.options,
        filterStatus,
        supplierMode,
        searchQuery
    ) {
        ClaimStatusBuckets.filterClaims(
            claims = uiState.claims,
            options = uiState.options,
            filterStatus = filterStatus,
            isSupplier = supplierMode,
            searchQuery = searchQuery
        )
    }

    val pullToRefreshState = rememberPullToRefreshState()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Background)
    ) {
        PullToRefreshBox(
            isRefreshing = uiState.isLoading,
            onRefresh = { if (!isPreview && !uiState.isSubmitting) vm.load() },
            modifier = Modifier.fillMaxSize(),
            state = pullToRefreshState,
            indicator = {
                CsissLightRefreshIndicator(
                    state = pullToRefreshState,
                    isRefreshing = uiState.isLoading,
                    modifier = Modifier.align(Alignment.TopCenter)
                )
            }
        ) {
            LazyColumn(
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = if (supplierMode) "SUPPLIER PORTAL" else "QUALITY & CLAIMS",
                            color = Color(0xFF506583),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 1.sp
                        )
                        Text(
                            text = "Supplier Claims",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 26.sp,
                            color = Ink
                        )
                    }
                }

                item {
                    val pendingCount = uiState.pendingCount
                    val activeCount = uiState.activeCount(supplierMode)
                    val doneCount = uiState.doneCount(supplierMode)
                    SummaryStatsCard(
                        stats = listOf(
                            SummaryStat(
                                "PENDING",
                                pendingCount.toString(),
                                if (pendingCount > 0) Color(0xFFFFB7C5) else Color.White
                            ),
                            SummaryStat(
                                "ACTIVE",
                                activeCount.toString(),
                                if (activeCount > 0) Color(0xFFFDE68A) else Color.White
                            ),
                            SummaryStat(
                                "DONE",
                                doneCount.toString(),
                                Color(0xFF9BE8CA)
                            )
                        ),
                        showPlaceholders = !uiState.hasLoaded && !isPreview
                    )
                }

                if (!uiState.loadError.isNullOrBlank()) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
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
                                    onClick = { vm.load() },
                                    enabled = !uiState.isLoading
                                ) {
                                    Text("Retry", color = Navy)
                                }
                            }
                        }
                    }
                }

                item {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = Color.White,
                            unfocusedContainerColor = Color.White,
                            focusedBorderColor = Navy,
                            unfocusedBorderColor = Color(0xFFD8E0EB)
                        ),
                        placeholder = {
                            Text(
                                text = if (supplierMode) {
                                    "Search stock or claim code…"
                                } else {
                                    "Search stock, supplier, or claim code…"
                                },
                                color = Muted,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        trailingIcon = if (searchQuery.isNotEmpty()) {
                            {
                                TextButton(onClick = { searchQuery = "" }) {
                                    Text("Clear", color = Navy, fontSize = 12.sp)
                                }
                            }
                        } else null,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                item {
                    ClaimFilterTabs(
                        statuses = statuses,
                        selectedStatus = filterStatus,
                        pendingCount = uiState.pendingCount,
                        activeCount = uiState.activeCount(supplierMode),
                        doneCount = uiState.doneCount(supplierMode),
                        onSelect = { filterStatus = it }
                    )
                }

                if (displayClaims.isEmpty() && !uiState.isLoading && uiState.hasLoaded) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color.White,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = if (searchQuery.isNotBlank()) {
                                    "No claims matching \"${searchQuery.trim()}\"."
                                } else {
                                    "No claims found for this filter."
                                },
                                color = Muted,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(24.dp)
                            )
                        }
                    }
                }

                items(displayClaims, key = { it.id }) { claim ->
                    ClaimCard(
                        claim = claim,
                        options = uiState.options,
                        showSupplier = !supplierMode,
                        onClick = {
                            selectedClaimId = claim.id
                            sheetBannerMessage = null
                            showDetail = true
                            vm.loadClaimDetail(claim.id)
                        }
                    )
                }

                if (uiState.isStaffOrAdmin) {
                    item { Spacer(Modifier.height(76.dp)) }
                }
            }
        }

        if (uiState.isStaffOrAdmin) {
            FloatingActionButton(
                onClick = {
                    editClaimId = null
                    pickedEvidenceUriString = null
                    evidencePickError = null
                    vm.clearFormError()
                    showForm = true
                },
                containerColor = Navy,
                contentColor = Color.White,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp)
                    .semantics { contentDescription = "Create new supplier claim" }
            ) {
                Text("+", fontSize = 24.sp, fontWeight = FontWeight.Medium)
            }
        }

        SnackbarHost(
            hostState = snackState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        )
    }

    if (showDetail && selectedClaim != null) {
        ClaimDetailSheet(
            claim = selectedClaim,
            options = uiState.options,
            detailState = uiState.detail,
            isAdmin = uiState.isAdmin,
            isStaffOrAdmin = uiState.isStaffOrAdmin,
            isSupplier = supplierMode,
            canEditOrCancel = uiState.canEditOrCancel(selectedClaim),
            actionsEnabled = !uiState.isSubmitting && !uiState.isLoading,
            bannerMessage = sheetBannerMessage,
            onDismissBanner = { sheetBannerMessage = null },
            onEdit = { target ->
                editClaimId = target.id
                pickedEvidenceUriString = null
                evidencePickError = null
                sheetBannerMessage = null
                vm.clearFormError()
                showDetail = false
                showForm = true
            },
            onDismiss = {
                sheetBannerMessage = null
                showDetail = false
                vm.clearDetail()
            },
            onAction = { action ->
                sheetBannerMessage = null
                pickedRefundReceiptUriString = null
                refundReceiptPickError = null
                vm.clearActionError()
                showActionDialog = action
            },
            onSelectResolution = { initialOption ->
                vm.clearActionError()
                pickedQrUriString = null
                qrPickError = null
                resolutionDialogInitialOption = initialOption
            },
            onLoadQrBitmap = { path -> vm.downloadQrBitmap(path) },
            onLoadStorageBytes = { path -> vm.downloadStorageBytes(path) }
        )
    }

    if (showForm && uiState.isStaffOrAdmin) {
        val context = LocalContext.current
        ClaimFormDialog(
            existing = editClaim,
            options = uiState.options,
            pickedEvidenceUriString = pickedEvidenceUriString,
            evidencePickError = evidencePickError,
            isSubmitting = uiState.isSubmitting,
            serverError = uiState.formError,
            onClearServerError = { vm.clearFormError() },
            onPickFromGallery = {
                evidencePickError = null
                vm.clearFormError()
                evidencePickError = launchGalleryOrFilePicker(
                    context = context,
                    launchPhotoPicker = {
                        evidencePhotoPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    launchFilePicker = { evidenceFilePicker.launch("image/*") }
                )
            },
            onPickFromFiles = {
                evidencePickError = null
                vm.clearFormError()
                val launched = runCatching { evidenceFilePicker.launch("image/*") }.isSuccess
                if (!launched) {
                    evidencePickError = "No file browser app is available on this device."
                }
            },
            onClearPickedEvidence = {
                pickedEvidenceUriString = null
                evidencePickError = null
                vm.clearFormError()
            },
            onDecodeUriBitmap = { uri -> vm.decodeQrBitmapFromUri(context.contentResolver, uri) },
            onLoadStorageBitmap = { path -> vm.downloadQrBitmap(path) },
            onDismiss = {
                if (!uiState.isSubmitting) {
                    showForm = false
                    editClaimId = null
                    pickedEvidenceUriString = null
                    evidencePickError = null
                    vm.clearFormError()
                }
            },
            onSave = { pId, sId, bId, qty, type, cat, desc, existingEv, evUri, evNote, pri ->
                vm.save(
                    claimId = editClaim?.id,
                    productId = pId,
                    supplierId = sId,
                    batchId = bId,
                    qty = qty,
                    claimType = type,
                    reasonCat = cat,
                    reasonDesc = desc,
                    existingEvidenceUrl = existingEv,
                    evidenceUri = evUri,
                    resolver = if (evUri != null) context.contentResolver else null,
                    evidenceNote = evNote,
                    priority = pri
                )
            }
        )
    }

    val activeAction = showActionDialog
    if (activeAction != null && selectedClaim != null) {
        val context = LocalContext.current
        ClaimActionDialog(
            action = activeAction,
            claim = selectedClaim,
            pickedRefundReceiptUriString = pickedRefundReceiptUriString,
            refundReceiptPickError = refundReceiptPickError,
            isSubmitting = uiState.isSubmitting,
            serverError = uiState.actionError,
            onClearServerError = { vm.clearActionError() },
            onPickRefundReceiptPhoto = {
                refundReceiptPickError = null
                vm.clearActionError()
                refundReceiptPickError = launchGalleryOrFilePicker(
                    context = context,
                    launchPhotoPicker = {
                        refundReceiptPhotoPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    launchFilePicker = {
                        refundReceiptDocPicker.launch(arrayOf("image/*", "application/pdf"))
                    }
                )
            },
            onPickRefundReceiptFile = {
                refundReceiptPickError = null
                vm.clearActionError()
                val launched = runCatching {
                    refundReceiptDocPicker.launch(arrayOf("application/pdf", "image/*"))
                }.isSuccess
                if (!launched) {
                    refundReceiptPickError = "No file browser app is available on this device."
                }
            },
            onClearRefundReceipt = {
                pickedRefundReceiptUriString = null
                refundReceiptPickError = null
                vm.clearActionError()
            },
            onInspectRefundReceipt = { uri ->
                vm.inspectPickedRefundReceipt(context.contentResolver, uri)
            },
            onDismiss = {
                if (!uiState.isSubmitting) {
                    showActionDialog = null
                    pickedRefundReceiptUriString = null
                    refundReceiptPickError = null
                    vm.clearActionError()
                }
            },
            onConfirm = { status, note, ref, receiptId, receiptUri ->
                vm.transition(
                    claimId = selectedClaim.id,
                    newStatus = status,
                    note = note,
                    reference = ref,
                    receiptId = receiptId,
                    refundReceiptUri = receiptUri,
                    resolver = if (receiptUri != null) context.contentResolver else null
                )
            }
        )
    }

    val initialResolutionOption = resolutionDialogInitialOption
    if (initialResolutionOption != null && selectedClaim != null && uiState.isAdmin) {
        val context = LocalContext.current
        AdminResolutionDialog(
            claim = selectedClaim,
            initialOption = initialResolutionOption,
            pickedQrUriString = pickedQrUriString,
            qrPickError = qrPickError,
            isSubmitting = uiState.isSubmitting,
            serverError = uiState.actionError,
            onClearServerError = { vm.clearActionError() },
            onPickFromGallery = {
                qrPickError = null
                vm.clearActionError()
                qrPickError = launchGalleryOrFilePicker(
                    context = context,
                    launchPhotoPicker = {
                        qrPhotoPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    launchFilePicker = { qrFilePicker.launch("image/*") }
                )
            },
            onPickFromFiles = {
                qrPickError = null
                vm.clearActionError()
                val launched = runCatching { qrFilePicker.launch("image/*") }.isSuccess
                if (!launched) {
                    qrPickError = "No file browser app is available on this device."
                }
            },
            onDecodeUriBitmap = { uri -> vm.decodeQrBitmapFromUri(context.contentResolver, uri) },
            onLoadQrBitmap = { path -> vm.downloadQrBitmap(path) },
            onDismiss = {
                if (!uiState.isSubmitting) {
                    resolutionDialogInitialOption = null
                    pickedQrUriString = null
                    qrPickError = null
                    vm.clearActionError()
                }
            },
            onConfirm = { chosenType, qrUri, note ->
                vm.selectResolution(
                    claimId = selectedClaim.id,
                    claimType = chosenType,
                    qrUri = qrUri,
                    resolver = context.contentResolver,
                    existingQrPath = selectedClaim.refundQrUrl,
                    note = note
                )
            }
        )
    }
}

@Composable
private fun ClaimFilterTabs(
    statuses: List<String>,
    selectedStatus: String,
    pendingCount: Int,
    activeCount: Int,
    doneCount: Int,
    onSelect: (String) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color.White, RoundedCornerShape(12.dp))
            .padding(4.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        statuses.forEach { status ->
            val selected = selectedStatus == status
            val label = when (status) {
                "PENDING" -> "Pending ($pendingCount)"
                "ACTIVE" -> "Active ($activeCount)"
                "DONE" -> "Done ($doneCount)"
                else -> "All"
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (selected) Navy else Color.Transparent)
                    .selectable(
                        selected = selected,
                        role = Role.Tab,
                        onClick = { onSelect(status) }
                    )
                    .padding(horizontal = 4.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    fontSize = 12.sp,
                    color = if (selected) Color.White else Color(0xFF506583),
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ClaimCard(
    claim: SupplierClaim,
    options: ClaimOptions?,
    showSupplier: Boolean = true,
    onClick: () -> Unit
) {
    val product = options?.products?.firstOrNull { it.id == claim.productId }
    val productName = product?.name ?: "Product #${claim.productId}"
    val productUnit = product?.unit.orEmpty()
    val supplierName = options?.suppliers?.firstOrNull { it.id == claim.supplierId }?.name
        ?: "Supplier #${claim.supplierId}"

    Card(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        modifier = Modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = claim.claimCode ?: "CLM-#${claim.id}",
                    fontWeight = FontWeight.Bold,
                    color = Navy,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                StatusBadge(claim.status)
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = productName,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (showSupplier) {
                Text(
                    text = supplierName,
                    fontSize = 12.sp,
                    color = Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = claim.reasonDescription,
                fontSize = 12.sp,
                color = Muted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(8.dp))
            val showResolvedType = !claim.resolutionSelectedAt.isNullOrBlank() ||
                claim.status !in setOf("PENDING", "APPROVED")
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (showResolvedType) {
                    TypeChip(claim.claimType)
                }
                PriorityChip(claim.priority)
                Text(
                    text = "Qty: ${formatClaimQuantity(claim.affectedQuantity, productUnit)}",
                    fontSize = 11.sp,
                    color = Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ClaimDetailSheet(
    claim: SupplierClaim,
    options: ClaimOptions?,
    detailState: ClaimDetailState,
    isAdmin: Boolean,
    isStaffOrAdmin: Boolean,
    isSupplier: Boolean,
    canEditOrCancel: Boolean,
    actionsEnabled: Boolean,
    bannerMessage: String?,
    onDismissBanner: () -> Unit,
    onEdit: (SupplierClaim) -> Unit,
    onDismiss: () -> Unit,
    onAction: (String) -> Unit,
    onSelectResolution: (String) -> Unit,
    onLoadQrBitmap: suspend (String) -> Bitmap?,
    onLoadStorageBytes: suspend (String) -> ByteArray
) {
    val product = options?.products?.firstOrNull { it.id == claim.productId }
    val productName = product?.let { p ->
        if (p.code.isNotBlank()) "${p.name} (${p.code})" else p.name
    } ?: "Product #${claim.productId}"
    val productUnit = product?.unit.orEmpty()
    val supplierName = options?.suppliers?.firstOrNull { it.id == claim.supplierId }?.name
        ?: "Supplier #${claim.supplierId}"
    val batch = options?.batches?.firstOrNull { it.id == claim.batchId }
    val batchLabel = when {
        batch != null -> batch.batchCode
        claim.batchId != null -> "Batch #${claim.batchId}"
        else -> "—"
    }
    val resolutionSelected = !claim.resolutionSelectedAt.isNullOrBlank()
    val showResolvedType = resolutionSelected || claim.status !in setOf("PENDING", "APPROVED")
    val resolutionLabel = when {
        resolutionSelected && claim.claimType == "REFUND" -> "Claim Money Back (Refund)"
        resolutionSelected && claim.claimType == "REPLACEMENT" -> "Receive New Supply (Replacement)"
        claim.status == "APPROVED" -> "Awaiting Admin Selection"
        claim.status == "PENDING" -> "Selected by Admin after approval"
        else -> formatStatusLabel(claim.claimType)
    }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Color.White) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = claim.claimCode ?: "Claim #${claim.id}",
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        color = Navy
                    )
                    Text(
                        text = if (showResolvedType) {
                            "${claim.claimType} · ${claim.reasonCategory.replace('_', ' ')}"
                        } else {
                            claim.reasonCategory.replace('_', ' ')
                        },
                        fontSize = 13.sp,
                        color = Muted
                    )
                }
                Spacer(Modifier.width(8.dp))
                StatusBadge(claim.status)
            }

            if (!bannerMessage.isNullOrBlank()) {
                Spacer(Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFFE6F6EE),
                    border = BorderStroke(1.dp, Color(0xFFA7F3D0)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = bannerMessage,
                            color = Color(0xFF135E3D),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onDismissBanner) {
                            Text("Dismiss", color = Color(0xFF135E3D), fontSize = 12.sp)
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider()
            Spacer(Modifier.height(12.dp))

            DetailRow("Product", productName)
            DetailRow("Supplier", supplierName)
            DetailRow("Batch", batchLabel)
            DetailRow("Affected Qty", formatClaimQuantity(claim.affectedQuantity, productUnit))
            DetailRow("Priority", claim.priority)
            DetailRow("Resolution", resolutionLabel)
            if (!isSupplier) {
                detailState.requesterName?.takeIf { it.isNotBlank() }?.let { requester ->
                    val roleSuffix = claim.createdByRole?.let { " (${formatStatusLabel(it)})" }.orEmpty()
                    DetailRow("Filed By", "$requester$roleSuffix")
                }
            }
            if (claim.createdAt.isNotBlank()) {
                DetailRow("Filed On", formatClaimTimestamp(claim.createdAt))
            }
            DetailRow("Reason", claim.reasonDescription)
            claim.receiptId?.let { DetailRow("Linked Stock-In", "Movement #$it") }
            claim.resolutionReference?.takeIf { it.isNotBlank() }?.let {
                DetailRow(
                    label = if (claim.claimType == "REPLACEMENT" && !it.trim().startsWith("MOV-", ignoreCase = true)) {
                        "Tracking No"
                    } else {
                        "Reference"
                    },
                    value = it
                )
            }
            claim.resolutionNotes?.takeIf { it.isNotBlank() }?.let { DetailRow("Notes", it) }

            claim.resolutionReference?.trim()
                ?.takeIf {
                    it.isNotBlank() &&
                        claim.claimType == "REPLACEMENT" &&
                        !it.startsWith("MOV-", ignoreCase = true)
                }
                ?.let { trackingRef ->
                    Spacer(Modifier.height(10.dp))
                    ClaimTrackingBarcodeSection(trackingReference = trackingRef)
                }

            claim.refundQrUrl?.takeIf { it.isNotBlank() }?.let { qrUrl ->
                Spacer(Modifier.height(10.dp))
                ClaimRefundQrSection(
                    qrUrl = qrUrl,
                    onLoadQrBitmap = onLoadQrBitmap
                )
            }

            claim.refundReceiptUrl?.takeIf { it.isNotBlank() }?.let { receiptUrl ->
                Spacer(Modifier.height(10.dp))
                ClaimRefundReceiptSection(
                    receiptUrl = receiptUrl,
                    onLoadStorageBitmap = onLoadQrBitmap,
                    onLoadStorageBytes = onLoadStorageBytes
                )
            }

            if (!claim.evidenceUrl.isNullOrBlank() || !claim.evidenceNote.isNullOrBlank()) {
                Spacer(Modifier.height(10.dp))
                ClaimEvidenceSection(
                    evidenceUrl = claim.evidenceUrl.orEmpty(),
                    evidenceNote = claim.evidenceNote,
                    onLoadStorageBitmap = onLoadQrBitmap
                )
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider()
            Spacer(Modifier.height(12.dp))

            ActionButtons(
                claim = claim,
                isAdmin = isAdmin,
                isStaffOrAdmin = isStaffOrAdmin,
                isSupplier = isSupplier,
                canEditOrCancel = canEditOrCancel,
                enabled = actionsEnabled,
                onEdit = { onEdit(claim) },
                onAction = onAction,
                onSelectResolution = onSelectResolution
            )

            Spacer(Modifier.height(14.dp))
            Text(
                text = "Status History",
                fontWeight = FontWeight.SemiBold,
                color = Navy,
                fontSize = 14.sp
            )
            Spacer(Modifier.height(6.dp))

            when {
                detailState.isLoading -> {
                    Row(
                        modifier = Modifier.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = Navy
                        )
                        Text("Loading history…", fontSize = 12.sp, color = Muted)
                    }
                }
                !detailState.error.isNullOrBlank() -> {
                    Text(
                        text = detailState.error.orEmpty(),
                        fontSize = 12.sp,
                        color = Danger
                    )
                }
                detailState.history.isEmpty() -> {
                    Text(
                        text = "No status history recorded yet.",
                        fontSize = 12.sp,
                        color = Muted
                    )
                }
                else -> {
                    detailState.history.forEach { h -> HistoryItem(h) }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun ActionButtons(
    claim: SupplierClaim,
    isAdmin: Boolean,
    isStaffOrAdmin: Boolean,
    isSupplier: Boolean,
    canEditOrCancel: Boolean,
    enabled: Boolean,
    onEdit: () -> Unit,
    onAction: (String) -> Unit,
    onSelectResolution: (String) -> Unit
) {
    val status = claim.status
    val hasSelectedResolution = !claim.resolutionSelectedAt.isNullOrBlank()

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (canEditOrCancel) {
            OutlinedButton(
                enabled = enabled,
                onClick = onEdit,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
            ) {
                Text("Edit Claim")
            }
            OutlinedButton(
                enabled = enabled,
                onClick = { onAction("CANCEL") },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Danger)
            ) {
                Text("Cancel Claim")
            }
        } else if (isStaffOrAdmin && status == "PENDING") {
            Text(
                text = "Only an administrator or the staff member who filed this claim can edit or cancel it.",
                fontSize = 12.sp,
                color = Muted
            )
        }

        if (isSupplier && status == "PENDING") {
            Button(
                enabled = enabled,
                onClick = { onAction("APPROVE") },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Success)
            ) {
                Text("Approve Claim")
            }
            OutlinedButton(
                enabled = enabled,
                onClick = { onAction("REJECT") },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Danger)
            ) {
                Text("Reject Claim")
            }
        }

        if (status == "APPROVED") {
            if (!hasSelectedResolution) {
                if (isAdmin) {
                    Text(
                        text = "Choose how to resolve this approved claim:",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Navy
                    )
                    Button(
                        enabled = enabled,
                        onClick = { onSelectResolution("REPLACEMENT") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Navy)
                    ) {
                        Text("Receive New Supply")
                    }
                    Button(
                        enabled = enabled,
                        onClick = { onSelectResolution("REFUND") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Success)
                    ) {
                        Text("Claim Money Back (Upload QR)")
                    }
                } else if (isStaffOrAdmin) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = AmberBg,
                        border = BorderStroke(1.dp, AmberBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Claim approved by supplier. Waiting for an Administrator to choose New Supply or Money Back.",
                            color = AmberText,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                } else if (isSupplier) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = AmberBg,
                        border = BorderStroke(1.dp, AmberBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Waiting for Administrator to choose whether to receive New Supply or Money Back before you can mark this claim as Processing.",
                            color = AmberText,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            } else {
                if (isSupplier) {
                    Button(
                        enabled = enabled,
                        onClick = { onAction("PROCESSING") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Navy)
                    ) {
                        Text("Mark as Processing")
                    }
                }
                if (isAdmin) {
                    OutlinedButton(
                        enabled = enabled,
                        onClick = { onSelectResolution(claim.claimType) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text("Change Resolution Option")
                    }
                }
            }
        }

        if (isSupplier && status == "PROCESSING") {
            if (claim.claimType == "REPLACEMENT") {
                Button(
                    enabled = enabled,
                    onClick = { onAction("DISPATCHED") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Navy)
                ) {
                    Text("Mark as Dispatched")
                }
            } else {
                Button(
                    enabled = enabled,
                    onClick = { onAction("REFUND_ISSUED") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Success)
                ) {
                    Text("Upload Receipt & Issue Refund")
                }
            }
        }

        if (isSupplier && status == "DISPATCHED") {
            Button(
                enabled = enabled,
                onClick = { onAction("DELIVERED") },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Success)
            ) {
                Text("Confirm Delivery")
            }
        }

        if (isStaffOrAdmin && status == "DELIVERED" && claim.claimType == "REPLACEMENT") {
            Button(
                enabled = enabled,
                onClick = { onAction("CLOSE_REPLACEMENT") },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Navy)
            ) {
                Text("Mark as Done")
            }
        }

        if (isStaffOrAdmin && status == "REFUND_ISSUED" && claim.claimType == "REFUND") {
            Button(
                enabled = enabled,
                onClick = { onAction("CLOSE_REFUND") },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Navy)
            ) {
                Text("Mark as Done")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ClaimFormDialog(
    existing: SupplierClaim?,
    options: ClaimOptions?,
    pickedEvidenceUriString: String?,
    evidencePickError: String?,
    isSubmitting: Boolean,
    serverError: String?,
    onClearServerError: () -> Unit,
    onPickFromGallery: () -> Unit,
    onPickFromFiles: () -> Unit,
    onClearPickedEvidence: () -> Unit,
    onDecodeUriBitmap: suspend (Uri) -> Bitmap?,
    onLoadStorageBitmap: suspend (String) -> Bitmap?,
    onDismiss: () -> Unit,
    onSave: (
        productId: Long,
        supplierId: Long,
        batchId: Long?,
        qty: Double,
        claimType: String,
        reasonCategory: String,
        reasonDescription: String,
        existingEvidenceUrl: String?,
        evidenceUri: Uri?,
        evidenceNote: String?,
        priority: String
    ) -> Unit
) {
    val key = existing?.id ?: -1L
    var selectedProductId by rememberSaveable(key) { mutableStateOf(existing?.productId ?: 0L) }
    var selectedSupplierId by rememberSaveable(key) { mutableStateOf(existing?.supplierId ?: 0L) }
    var selectedBatchId by rememberSaveable(key) { mutableStateOf(existing?.batchId) }
    var quantity by rememberSaveable(key) {
        mutableStateOf(existing?.affectedQuantity?.let { formatClaimQuantity(it) } ?: "")
    }
    val defaultClaimType = existing?.claimType ?: "REPLACEMENT"
    var reasonCategory by rememberSaveable(key) { mutableStateOf(existing?.reasonCategory ?: "") }
    var reasonDescription by rememberSaveable(key) { mutableStateOf(existing?.reasonDescription ?: "") }
    var retainedEvidenceUrl by rememberSaveable(key) { mutableStateOf(existing?.evidenceUrl ?: "") }
    var evidenceNote by rememberSaveable(key) { mutableStateOf(existing?.evidenceNote ?: "") }
    var priority by rememberSaveable(key) { mutableStateOf(existing?.priority ?: "NORMAL") }

    val pickedEvidenceUri = remember(pickedEvidenceUriString) {
        pickedEvidenceUriString?.let { runCatching { Uri.parse(it) }.getOrNull() }
    }
    val existingEvidencePath = retainedEvidenceUrl.trim().takeIf {
        it.startsWith("claim-evidence/", ignoreCase = true) ||
            it.startsWith("claim-qr/", ignoreCase = true)
    }
    val legacyEvidenceText = retainedEvidenceUrl.trim().takeIf {
        it.isNotBlank() && existingEvidencePath == null
    }

    var isDecodingEvidence by remember(pickedEvidenceUriString, existingEvidencePath) {
        mutableStateOf(false)
    }
    var evidenceDecodeError by remember(pickedEvidenceUriString, existingEvidencePath) {
        mutableStateOf<String?>(null)
    }
    val evidenceBitmap by produceState<Bitmap?>(
        initialValue = null,
        key1 = pickedEvidenceUriString,
        key2 = existingEvidencePath
    ) {
        when {
            pickedEvidenceUri != null -> {
                isDecodingEvidence = true
                evidenceDecodeError = null
                val decoded = try {
                    onDecodeUriBitmap(pickedEvidenceUri)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    evidenceDecodeError = e.message
                        ?.takeIf { it.isNotBlank() }
                        ?: "Could not read the selected evidence photo."
                    null
                }
                value = decoded
                if (decoded == null && evidenceDecodeError == null) {
                    evidenceDecodeError = "Could not read the selected evidence photo."
                }
                isDecodingEvidence = false
            }
            existingEvidencePath != null -> {
                val cached = ClaimEvidenceImageCache.get("ev:$existingEvidencePath")
                if (cached != null) {
                    value = cached
                    isDecodingEvidence = false
                    evidenceDecodeError = null
                } else {
                    isDecodingEvidence = true
                    evidenceDecodeError = null
                    val loaded = try {
                        onLoadStorageBitmap(existingEvidencePath)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    if (loaded != null) {
                        ClaimEvidenceImageCache.put("ev:$existingEvidencePath", loaded)
                    }
                    value = loaded
                    isDecodingEvidence = false
                }
            }
            else -> {
                value = null
                isDecodingEvidence = false
                evidenceDecodeError = null
            }
        }
    }

    var productExpanded by remember { mutableStateOf(false) }
    var supplierExpanded by remember { mutableStateOf(false) }
    var batchExpanded by remember { mutableStateOf(false) }
    var categoryExpanded by remember { mutableStateOf(false) }
    var priorityExpanded by remember { mutableStateOf(false) }
    var attemptedSubmit by rememberSaveable(key) { mutableStateOf(false) }

    val reasonCategories = listOf(
        "DAMAGED_PACKAGING",
        "TEMPERATURE_ABUSE",
        "EXPIRED_ON_ARRIVAL",
        "WRONG_ITEM",
        "SHORTAGE",
        "QUALITY_DEFECT",
        "OTHER"
    )
    val priorities = listOf("LOW", "NORMAL", "HIGH", "URGENT")

    val selectableProducts = remember(options?.products, existing?.productId) {
        options?.products.orEmpty().filter { it.active || it.id == existing?.productId }
    }
    val selectableSuppliers = remember(options?.suppliers, existing?.supplierId) {
        options?.suppliers.orEmpty().filter { it.active || it.id == existing?.supplierId }
    }
    val selectedProduct = remember(selectableProducts, selectedProductId) {
        selectableProducts.firstOrNull { it.id == selectedProductId }
    }
    val productUnit = selectedProduct?.unit.orEmpty()

    val filteredBatches = remember(options?.batches, selectedProductId, selectedSupplierId, existing?.batchId) {
        options?.batches.orEmpty().filter { b ->
            val matchesProd = selectedProductId == 0L || b.productId == selectedProductId
            val matchesSupp = selectedSupplierId == 0L || b.supplierId == null || b.supplierId == selectedSupplierId
            val isSelectable = b.quantityRemaining > 0.0 || b.id == existing?.batchId
            matchesProd && matchesSupp && isSelectable
        }
    }
    val selectedBatch = remember(filteredBatches, selectedBatchId) {
        filteredBatches.firstOrNull { it.id == selectedBatchId }
    }

    val parsedQty = quantity.trim().replace(',', '.').toDoubleOrNull()
    val productError = if (attemptedSubmit && selectedProductId == 0L) "Please select a product." else null
    val supplierError = if (attemptedSubmit && selectedSupplierId == 0L) "Please select a supplier." else null
    val quantityError = if (attemptedSubmit) {
        when {
            parsedQty == null || !parsedQty.isFinite() || parsedQty <= 0.0 ->
                "Enter a valid quantity greater than 0."
            selectedBatch?.quantityReceived != null && parsedQty > selectedBatch.quantityReceived ->
                "Cannot exceed batch received quantity (${formatClaimQuantity(selectedBatch.quantityReceived, productUnit)})."
            else -> null
        }
    } else null
    val categoryError = if (attemptedSubmit && reasonCategory.isBlank()) "Please select a reason category." else null
    val descriptionError = if (attemptedSubmit) {
        when {
            reasonDescription.isBlank() -> "Please enter a reason description."
            reasonDescription.trim().length > 2000 -> "Description must be 2000 characters or fewer."
            else -> null
        }
    } else null
    val trimmedEvidenceNote = evidenceNote.trim()
    val evidenceError = when {
        !evidencePickError.isNullOrBlank() -> evidencePickError
        !evidenceDecodeError.isNullOrBlank() -> evidenceDecodeError
        attemptedSubmit && trimmedEvidenceNote.length > 2000 ->
            "Evidence explanation must be 2000 characters or fewer."
        else -> null
    }

    val hasErrors = listOf(
        productError, supplierError, quantityError, categoryError, descriptionError, evidenceError
    ).any { it != null }

    AlertDialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        containerColor = Color.White,
        title = {
            Text(
                text = if (existing == null) "New Supplier Claim" else "Edit Claim",
                fontWeight = FontWeight.Bold,
                color = Navy
            )
        },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (!serverError.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = DangerBg,
                        border = BorderStroke(1.dp, DangerBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = serverError,
                            color = Danger,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                ExposedDropdownMenuBox(
                    expanded = productExpanded,
                    onExpandedChange = { if (!isSubmitting) productExpanded = it }
                ) {
                    OutlinedTextField(
                        value = selectedProduct?.name ?: "Select Product",
                        onValueChange = {},
                        readOnly = true,
                        enabled = !isSubmitting,
                        label = { Text("Product *") },
                        isError = productError != null,
                        supportingText = productError?.let { msg -> { Text(msg) } },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(productExpanded) },
                        modifier = Modifier
                            .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                            .fillMaxWidth()
                    )
                    ExposedDropdownMenu(
                        expanded = productExpanded,
                        onDismissRequest = { productExpanded = false }
                    ) {
                        selectableProducts.forEach { p ->
                            DropdownMenuItem(
                                text = {
                                    Text(if (p.code.isNotBlank()) "${p.name} (${p.code})" else p.name)
                                },
                                onClick = {
                                    selectedProductId = p.id
                                    selectedBatchId = null
                                    productExpanded = false
                                    if (serverError != null) onClearServerError()
                                }
                            )
                        }
                    }
                }

                ExposedDropdownMenuBox(
                    expanded = supplierExpanded,
                    onExpandedChange = { if (!isSubmitting) supplierExpanded = it }
                ) {
                    OutlinedTextField(
                        value = selectableSuppliers.firstOrNull { it.id == selectedSupplierId }?.name
                            ?: "Select Supplier",
                        onValueChange = {},
                        readOnly = true,
                        enabled = !isSubmitting,
                        label = { Text("Supplier *") },
                        isError = supplierError != null,
                        supportingText = supplierError?.let { msg -> { Text(msg) } },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(supplierExpanded) },
                        modifier = Modifier
                            .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                            .fillMaxWidth()
                    )
                    ExposedDropdownMenu(
                        expanded = supplierExpanded,
                        onDismissRequest = { supplierExpanded = false }
                    ) {
                        selectableSuppliers.forEach { s ->
                            DropdownMenuItem(
                                text = { Text(s.name) },
                                onClick = {
                                    selectedSupplierId = s.id
                                    selectedBatchId = null
                                    supplierExpanded = false
                                    if (serverError != null) onClearServerError()
                                }
                            )
                        }
                    }
                }

                ExposedDropdownMenuBox(
                    expanded = batchExpanded,
                    onExpandedChange = { if (!isSubmitting) batchExpanded = it }
                ) {
                    OutlinedTextField(
                        value = selectedBatch?.batchCode ?: "None (optional)",
                        onValueChange = {},
                        readOnly = true,
                        enabled = !isSubmitting,
                        label = { Text("Batch / Lot") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(batchExpanded) },
                        modifier = Modifier
                            .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                            .fillMaxWidth()
                    )
                    ExposedDropdownMenu(
                        expanded = batchExpanded,
                        onDismissRequest = { batchExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("None") },
                            onClick = {
                                selectedBatchId = null
                                batchExpanded = false
                                if (serverError != null) onClearServerError()
                            }
                        )
                        filteredBatches.forEach { b ->
                            val qtyInfo = if (b.quantityRemaining > 0.0) {
                                "Rem: ${formatClaimQuantity(b.quantityRemaining, productUnit)}"
                            } else {
                                "Depleted" + (b.quantityReceived?.let {
                                    " (Recv: ${formatClaimQuantity(it, productUnit)})"
                                }.orEmpty())
                            }
                            DropdownMenuItem(
                                text = { Text("${b.batchCode} · $qtyInfo") },
                                onClick = {
                                    selectedBatchId = b.id
                                    batchExpanded = false
                                    if (serverError != null) onClearServerError()
                                }
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = quantity,
                    onValueChange = {
                        quantity = it
                        if (serverError != null) onClearServerError()
                    },
                    enabled = !isSubmitting,
                    label = {
                        Text(
                            if (productUnit.isNotBlank()) "Affected Quantity ($productUnit) *"
                            else "Affected Quantity *"
                        )
                    },
                    isError = quantityError != null,
                    supportingText = quantityError?.let { msg -> { Text(msg) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                ExposedDropdownMenuBox(
                    expanded = categoryExpanded,
                    onExpandedChange = { if (!isSubmitting) categoryExpanded = it }
                ) {
                    OutlinedTextField(
                        value = if (reasonCategory.isEmpty()) "Select Category" else formatStatusLabel(reasonCategory),
                        onValueChange = {},
                        readOnly = true,
                        enabled = !isSubmitting,
                        label = { Text("Reason Category *") },
                        isError = categoryError != null,
                        supportingText = categoryError?.let { msg -> { Text(msg) } },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(categoryExpanded) },
                        modifier = Modifier
                            .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                            .fillMaxWidth()
                    )
                    ExposedDropdownMenu(
                        expanded = categoryExpanded,
                        onDismissRequest = { categoryExpanded = false }
                    ) {
                        reasonCategories.forEach { cat ->
                            DropdownMenuItem(
                                text = { Text(formatStatusLabel(cat)) },
                                onClick = {
                                    reasonCategory = cat
                                    categoryExpanded = false
                                    if (serverError != null) onClearServerError()
                                }
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = reasonDescription,
                    onValueChange = {
                        reasonDescription = it
                        if (serverError != null) onClearServerError()
                    },
                    enabled = !isSubmitting,
                    label = { Text("Reason Description *") },
                    isError = descriptionError != null,
                    supportingText = descriptionError?.let { msg -> { Text(msg) } },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )

                ExposedDropdownMenuBox(
                    expanded = priorityExpanded,
                    onExpandedChange = { if (!isSubmitting) priorityExpanded = it }
                ) {
                    OutlinedTextField(
                        value = formatStatusLabel(priority),
                        onValueChange = {},
                        readOnly = true,
                        enabled = !isSubmitting,
                        label = { Text("Priority") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(priorityExpanded) },
                        modifier = Modifier
                            .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                            .fillMaxWidth()
                    )
                    ExposedDropdownMenu(
                        expanded = priorityExpanded,
                        onDismissRequest = { priorityExpanded = false }
                    ) {
                        priorities.forEach { p ->
                            DropdownMenuItem(
                                text = { Text(formatStatusLabel(p)) },
                                onClick = {
                                    priority = p
                                    priorityExpanded = false
                                    if (serverError != null) onClearServerError()
                                }
                            )
                        }
                    }
                }

                Text(
                    text = "Evidence (optional)",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = Navy
                )

                val hasPickedPhoto = pickedEvidenceUri != null && evidenceDecodeError == null && evidencePickError == null
                val hasStoredPhoto = pickedEvidenceUri == null && existingEvidencePath != null
                val hasEvidencePhoto = hasPickedPhoto || hasStoredPhoto

                if (isDecodingEvidence) {
                    Row(
                        modifier = Modifier.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = Navy
                        )
                        Text("Loading evidence photo…", fontSize = 12.sp, color = Muted)
                    }
                } else {
                    evidenceBitmap?.let { bmp ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, Color(0xFFD8E0EB)),
                            color = Color(0xFFF8FAFC),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "Selected evidence photo preview",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(170.dp)
                                    .clip(RoundedCornerShape(12.dp))
                            )
                        }
                    }
                }

                if (legacyEvidenceText != null && pickedEvidenceUri == null) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFFF8FAFC),
                        border = BorderStroke(1.dp, Color(0xFFD8E0EB)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Existing reference: $legacyEvidenceText",
                            fontSize = 12.sp,
                            color = Muted,
                            modifier = Modifier.padding(10.dp),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                OutlinedButton(
                    enabled = !isSubmitting,
                    onClick = onPickFromGallery,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                ) {
                    Text(if (hasEvidencePhoto) "Change Evidence Picture" else "Upload Evidence Picture")
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        enabled = !isSubmitting,
                        onClick = onPickFromFiles
                    ) {
                        Text(
                            text = "Or browse device files",
                            color = Navy,
                            fontSize = 12.sp
                        )
                    }
                    if (hasEvidencePhoto || legacyEvidenceText != null) {
                        Text("·", color = Muted, fontSize = 12.sp)
                        TextButton(
                            enabled = !isSubmitting,
                            onClick = {
                                retainedEvidenceUrl = ""
                                onClearPickedEvidence()
                            }
                        ) {
                            Text(
                                text = "Remove Evidence",
                                color = Danger,
                                fontSize = 12.sp
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = evidenceNote,
                    onValueChange = {
                        evidenceNote = it
                        if (serverError != null) onClearServerError()
                    },
                    enabled = !isSubmitting,
                    label = { Text("Evidence Explanation (optional)") },
                    placeholder = { Text("Describe what is shown in the photo (optional)") },
                    isError = evidenceError != null,
                    supportingText = evidenceError?.let { msg -> { Text(msg) } },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )

                if (hasErrors) {
                    Text(
                        text = "Please resolve the highlighted fields above.",
                        color = Danger,
                        fontSize = 12.sp
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !isSubmitting && !isDecodingEvidence,
                colors = ButtonDefaults.buttonColors(containerColor = Navy),
                onClick = {
                    if (isSubmitting || isDecodingEvidence) return@Button
                    attemptedSubmit = true
                    val qty = parsedQty
                    val exceedsBatch = selectedBatch?.quantityReceived != null &&
                        qty != null && qty > selectedBatch.quantityReceived
                    val badPickedPhoto = !evidencePickError.isNullOrBlank() ||
                        (pickedEvidenceUri != null && !evidenceDecodeError.isNullOrBlank())
                    if (qty == null || !qty.isFinite() || qty <= 0.0 ||
                        exceedsBatch ||
                        selectedProductId == 0L ||
                        selectedSupplierId == 0L ||
                        reasonCategory.isBlank() ||
                        reasonDescription.isBlank() ||
                        reasonDescription.trim().length > 2000 ||
                        trimmedEvidenceNote.length > 2000 ||
                        badPickedPhoto
                    ) return@Button
                    onSave(
                        selectedProductId,
                        selectedSupplierId,
                        selectedBatchId,
                        qty,
                        defaultClaimType,
                        reasonCategory,
                        reasonDescription.trim(),
                        retainedEvidenceUrl.trim().takeIf { it.isNotBlank() },
                        if (!badPickedPhoto) pickedEvidenceUri else null,
                        trimmedEvidenceNote.takeIf { it.isNotBlank() },
                        priority
                    )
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
                    Text(if (existing == null) "Submit Claim" else "Save Changes")
                }
            }
        },
        dismissButton = {
            TextButton(
                enabled = !isSubmitting,
                onClick = onDismiss
            ) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun ClaimActionDialog(
    action: String,
    claim: SupplierClaim,
    pickedRefundReceiptUriString: String? = null,
    refundReceiptPickError: String? = null,
    isSubmitting: Boolean,
    serverError: String?,
    onClearServerError: () -> Unit,
    onPickRefundReceiptPhoto: () -> Unit = {},
    onPickRefundReceiptFile: () -> Unit = {},
    onClearRefundReceipt: () -> Unit = {},
    onInspectRefundReceipt: suspend (Uri) -> PickedRefundReceiptInfo? = { null },
    onDismiss: () -> Unit,
    onConfirm: (status: String, note: String?, reference: String?, receiptId: Long?, refundReceiptUri: Uri?) -> Unit
) {
    val stateKey = "${action}_${claim.id}"
    var note by rememberSaveable(stateKey) { mutableStateOf("") }
    var reference by rememberSaveable(stateKey) { mutableStateOf("") }
    var attemptedConfirm by rememberSaveable(stateKey) { mutableStateOf(false) }

    val isRefundIssue = action == "REFUND_ISSUED"
    val pickedReceiptUri = remember(pickedRefundReceiptUriString) {
        pickedRefundReceiptUriString?.let { runCatching { Uri.parse(it) }.getOrNull() }
    }
    var inspectingReceipt by remember(pickedReceiptUri) { mutableStateOf(false) }
    var inspectReceiptError by remember(pickedReceiptUri) { mutableStateOf<String?>(null) }
    val pickedReceiptInfo by produceState<PickedRefundReceiptInfo?>(
        initialValue = null,
        key1 = pickedReceiptUri,
        key2 = isRefundIssue
    ) {
        if (!isRefundIssue || pickedReceiptUri == null) {
            inspectingReceipt = false
            inspectReceiptError = null
            value = null
            return@produceState
        }
        inspectingReceipt = true
        inspectReceiptError = null
        value = runCatching { onInspectRefundReceipt(pickedReceiptUri) }.getOrElse { e ->
            if (e is CancellationException) throw e
            inspectReceiptError = e.message?.takeIf { it.isNotBlank() }
                ?: "Unable to read the selected receipt file."
            null
        }
        inspectingReceipt = false
    }

    val (title, targetStatus, needsNote, needsRef) = when (action) {
        "APPROVE" -> Quad("Confirm Claim Acceptance", "APPROVED", false, false)
        "REJECT" -> Quad("Reject Claim", "REJECTED", true, false)
        "CANCEL" -> Quad("Cancel Claim", "CANCELLED", false, false)
        "PROCESSING" -> Quad("Mark as Processing", "PROCESSING", false, false)
        "DISPATCHED" -> Quad("Confirm Dispatch", "DISPATCHED", false, false)
        "DELIVERED" -> Quad("Confirm Delivery", "DELIVERED", false, false)
        "REFUND_ISSUED" -> Quad("Upload Refund Receipt", "REFUND_ISSUED", false, false)
        "CLOSE_REPLACEMENT" -> Quad("Mark as Done", "CLOSED", false, false)
        "CLOSE_REFUND" -> Quad("Mark as Done", "CLOSED", false, false)
        else -> Quad(action, action, false, false)
    }

    val hasValidReceipt = pickedReceiptUri != null &&
        pickedReceiptInfo != null &&
        refundReceiptPickError.isNullOrBlank() &&
        inspectReceiptError.isNullOrBlank()
    val receiptError = when {
        !isRefundIssue -> null
        !refundReceiptPickError.isNullOrBlank() -> refundReceiptPickError
        !inspectReceiptError.isNullOrBlank() -> inspectReceiptError
        attemptedConfirm && !hasValidReceipt ->
            "Please upload a payment receipt (PDF or picture) to proceed."
        else -> null
    }

    val noteError = if (attemptedConfirm && needsNote && note.isBlank()) {
        if (action == "REJECT") "Please enter a rejection reason." else "This field is required."
    } else null
    val refError = if (attemptedConfirm && needsRef && reference.isBlank()) {
        "This field is required."
    } else null

    val isDestructive = action == "REJECT" || action == "CANCEL"

    AlertDialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        containerColor = Color.White,
        title = { Text(title, fontWeight = FontWeight.Bold, color = Navy) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (!serverError.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = DangerBg,
                        border = BorderStroke(1.dp, DangerBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = serverError,
                            color = Danger,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                when (action) {
                    "APPROVE" -> Text("Confirm acceptance of this claim? Status will update to Approved.")
                    "REJECT" -> Text("Provide a mandatory rejection reason for the cold storage team.")
                    "CANCEL" -> Text("Are you sure you want to cancel this pending claim?")
                    "PROCESSING" -> Text("Mark this approved claim as Processing?")
                    "DELIVERED" -> Text("Confirm that the replacement delivery has been completed?")
                    "CLOSE_REPLACEMENT" -> Text(
                        "Confirm that the replacement stock has been received and mark this claim as Done?"
                    )
                    "CLOSE_REFUND" -> Text(
                        "Confirm that the refunded money has been received and mark this claim as Done?"
                    )
                    "REFUND_ISSUED" -> Text(
                        "Pay using the administrator's QR code, upload the transfer receipt (PDF or picture), then proceed."
                    )
                    "DISPATCHED" -> Text(
                        "Mark this replacement as dispatched? A unique tracking number and barcode will be generated automatically."
                    )
                }

                if (isRefundIssue) {
                    Text(
                        text = "Payment Receipt (PDF or Picture) *",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Navy
                    )

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFFF8FAFC),
                        border = BorderStroke(
                            1.dp,
                            if (receiptError != null) Danger else Color(0xFFD8E0EB)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            when {
                                inspectingReceipt -> {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp,
                                            color = Navy
                                        )
                                        Text("Reading receipt file…", fontSize = 12.sp, color = Muted)
                                    }
                                }
                                pickedReceiptInfo?.isPdf == true -> {
                                    val info = pickedReceiptInfo
                                    if (info != null) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = Color(0xFFFEE2E2)
                                            ) {
                                                Text(
                                                    text = "PDF",
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Danger,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                                                )
                                            }
                                            Column(Modifier.weight(1f)) {
                                                Text(
                                                    text = info.displayName,
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = Navy,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = "${formatReceiptSize(info.sizeBytes)} · PDF ready to upload",
                                                    fontSize = 11.sp,
                                                    color = Success
                                                )
                                            }
                                        }
                                    }
                                }
                                pickedReceiptInfo?.previewBitmap != null -> {
                                    val info = pickedReceiptInfo
                                    val preview = info?.previewBitmap
                                    if (info != null && preview != null) {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Image(
                                                bitmap = preview.asImageBitmap(),
                                                contentDescription = "Selected refund receipt preview",
                                                contentScale = ContentScale.Fit,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(150.dp)
                                                    .clip(RoundedCornerShape(8.dp))
                                            )
                                            Text(
                                                text = "${info.displayName} (${formatReceiptSize(info.sizeBytes)})",
                                                fontSize = 11.sp,
                                                color = Muted,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                                else -> {
                                    Text(
                                        text = "No receipt selected yet. Upload a transfer receipt PDF or picture.",
                                        fontSize = 12.sp,
                                        color = Muted,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            enabled = !isSubmitting,
                            onClick = onPickRefundReceiptPhoto,
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text("Picture", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            enabled = !isSubmitting,
                            onClick = onPickRefundReceiptFile,
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text("PDF / File", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }

                    if (pickedReceiptUri != null) {
                        TextButton(
                            enabled = !isSubmitting,
                            onClick = onClearRefundReceipt,
                            modifier = Modifier.align(Alignment.End)
                        ) {
                            Text("Remove Selected Receipt", color = Danger)
                        }
                    }

                    receiptError?.let { err ->
                        Text(err, fontSize = 12.sp, color = Danger)
                    }
                }

                if (needsRef || isRefundIssue) {
                    OutlinedTextField(
                        value = reference,
                        onValueChange = {
                            reference = it
                            if (serverError != null) onClearServerError()
                        },
                        enabled = !isSubmitting,
                        isError = refError != null,
                        supportingText = refError?.let { msg -> { Text(msg) } },
                        singleLine = true,
                        label = {
                            Text(
                                when {
                                    isRefundIssue -> "Credit Note / Bank Ref (optional)"
                                    else -> "Reference *"
                                }
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                if (needsNote || action == "CANCEL") {
                    OutlinedTextField(
                        value = note,
                        onValueChange = {
                            note = it
                            if (serverError != null) onClearServerError()
                        },
                        enabled = !isSubmitting,
                        label = {
                            Text(
                                when (action) {
                                    "REJECT" -> "Rejection Reason *"
                                    "CANCEL" -> "Cancellation Note (optional)"
                                    else -> "Note"
                                }
                            )
                        },
                        isError = noteError != null,
                        supportingText = noteError?.let { msg -> { Text(msg) } },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !isSubmitting && !(isRefundIssue && inspectingReceipt),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isDestructive) Danger else Navy
                ),
                onClick = {
                    if (isSubmitting) return@Button
                    attemptedConfirm = true
                    if (needsNote && note.isBlank()) return@Button
                    if (needsRef && reference.isBlank()) return@Button
                    if (isRefundIssue && !hasValidReceipt) return@Button
                    onConfirm(
                        targetStatus,
                        note.trim().takeIf { it.isNotBlank() },
                        reference.trim().takeIf { it.isNotBlank() },
                        null,
                        if (isRefundIssue) pickedReceiptUri else null
                    )
                }
            ) {
                if (isSubmitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = Color.White
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(if (isRefundIssue) "Uploading…" else "Updating…")
                } else {
                    Text(if (isRefundIssue) "Upload & Proceed" else "Confirm")
                }
            }
        },
        dismissButton = {
            TextButton(
                enabled = !isSubmitting,
                onClick = onDismiss
            ) {
                Text("Cancel")
            }
        }
    )
}

private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

@Composable
private fun AdminResolutionDialog(
    claim: SupplierClaim,
    initialOption: String,
    pickedQrUriString: String?,
    qrPickError: String?,
    isSubmitting: Boolean,
    serverError: String?,
    onClearServerError: () -> Unit,
    onPickFromGallery: () -> Unit,
    onPickFromFiles: () -> Unit,
    onDecodeUriBitmap: suspend (Uri) -> Bitmap?,
    onLoadQrBitmap: suspend (String) -> Bitmap?,
    onDismiss: () -> Unit,
    onConfirm: (chosenType: String, qrUri: Uri?, note: String?) -> Unit
) {
    val stateKey = "res_${claim.id}"
    var selectedType by rememberSaveable(stateKey) {
        mutableStateOf(
            if (initialOption.uppercase(Locale.US) == "REFUND") "REFUND" else "REPLACEMENT"
        )
    }
    var note by rememberSaveable(stateKey) { mutableStateOf("") }
    var attemptedConfirm by rememberSaveable(stateKey) { mutableStateOf(false) }

    val pickedQrUri = remember(pickedQrUriString) {
        pickedQrUriString?.let { runCatching { Uri.parse(it) }.getOrNull() }
    }
    val existingQrPath = claim.refundQrUrl?.takeIf { it.isNotBlank() }

    var isDecodingPreview by remember(pickedQrUriString, existingQrPath, selectedType) {
        mutableStateOf(false)
    }
    var previewDecodeError by remember(pickedQrUriString, existingQrPath, selectedType) {
        mutableStateOf<String?>(null)
    }

    val previewBitmap by produceState<Bitmap?>(
        initialValue = null,
        key1 = pickedQrUriString,
        key2 = existingQrPath,
        key3 = selectedType
    ) {
        if (selectedType != "REFUND") {
            value = null
            isDecodingPreview = false
            previewDecodeError = null
            return@produceState
        }
        when {
            pickedQrUri != null -> {
                isDecodingPreview = true
                previewDecodeError = null
                val decoded = try {
                    onDecodeUriBitmap(pickedQrUri)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    previewDecodeError = e.message
                        ?.takeIf { it.isNotBlank() }
                        ?: "Could not read the selected image. Choose a PNG, JPG, WebP, or HEIC picture."
                    null
                }
                value = decoded
                if (decoded == null && previewDecodeError == null) {
                    previewDecodeError =
                        "Could not read the selected image. Choose a PNG, JPG, WebP, or HEIC picture."
                }
                isDecodingPreview = false
            }
            existingQrPath != null -> {
                val cached = ClaimEvidenceImageCache.get("qr:$existingQrPath")
                if (cached != null) {
                    value = cached
                    isDecodingPreview = false
                    previewDecodeError = null
                } else {
                    isDecodingPreview = true
                    previewDecodeError = null
                    val loaded = try {
                        onLoadQrBitmap(existingQrPath)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    if (loaded != null) {
                        ClaimEvidenceImageCache.put("qr:$existingQrPath", loaded)
                    } else {
                        previewDecodeError =
                            "Could not load the current payment QR preview. You can upload a new QR picture."
                    }
                    value = loaded
                    isDecodingPreview = false
                }
            }
            else -> {
                value = null
                isDecodingPreview = false
                previewDecodeError = null
            }
        }
    }

    val needsQr = selectedType == "REFUND"
    val hasValidPickedQr = pickedQrUri != null && previewDecodeError == null && qrPickError == null
    val hasUsableExistingQr = pickedQrUri == null && existingQrPath != null && qrPickError == null
    val hasQr = hasValidPickedQr || hasUsableExistingQr
    val qrError = when {
        !qrPickError.isNullOrBlank() -> qrPickError
        !previewDecodeError.isNullOrBlank() -> previewDecodeError
        attemptedConfirm && needsQr && !hasQr ->
            "Please upload a payment QR code picture when claiming money back."
        else -> null
    }

    AlertDialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        containerColor = Color.White,
        title = {
            Text(
                text = "Select Resolution Option",
                fontWeight = FontWeight.Bold,
                color = Navy
            )
        },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (!serverError.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = DangerBg,
                        border = BorderStroke(1.dp, DangerBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = serverError,
                            color = Danger,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                Text(
                    text = "Choose whether the supplier should send new supply or refund money for this approved claim:",
                    fontSize = 13.sp,
                    color = Ink
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = selectedType == "REPLACEMENT",
                        enabled = !isSubmitting,
                        onClick = {
                            selectedType = "REPLACEMENT"
                            if (serverError != null) onClearServerError()
                        },
                        label = { Text("New Supply") }
                    )
                    FilterChip(
                        selected = selectedType == "REFUND",
                        enabled = !isSubmitting,
                        onClick = {
                            selectedType = "REFUND"
                            if (serverError != null) onClearServerError()
                        },
                        label = { Text("Money Back (QR)") }
                    )
                }

                if (selectedType == "REFUND") {
                    Text(
                        text = "Payment QR Code Picture *",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = Navy
                    )

                    if (isDecodingPreview) {
                        Row(
                            modifier = Modifier.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = Navy
                            )
                            Text("Loading QR preview…", fontSize = 12.sp, color = Muted)
                        }
                    } else {
                        previewBitmap?.let { bmp ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, Color(0xFFD8E0EB)),
                                color = Color(0xFFF8FAFC),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = "Selected payment QR code preview",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(190.dp)
                                        .padding(8.dp)
                                )
                            }
                        }
                    }

                    OutlinedButton(
                        enabled = !isSubmitting,
                        onClick = onPickFromGallery,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text(
                            if (hasQr) "Change QR Picture" else "Upload QR Picture"
                        )
                    }

                    TextButton(
                        enabled = !isSubmitting,
                        onClick = onPickFromFiles,
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    ) {
                        Text(
                            text = "Or browse device files",
                            color = Navy,
                            fontSize = 12.sp
                        )
                    }

                    qrError?.let { err ->
                        Text(
                            text = err,
                            color = Danger,
                            fontSize = 12.sp
                        )
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFFF1F6FB),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "The supplier will mark this claim as Processing, dispatch replacement stock, and confirm delivery.",
                            fontSize = 12.sp,
                            color = Muted,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                OutlinedTextField(
                    value = note,
                    onValueChange = {
                        note = it
                        if (serverError != null) onClearServerError()
                    },
                    enabled = !isSubmitting,
                    label = { Text("Note for Supplier (optional)") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                enabled = !isSubmitting && !isDecodingPreview,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (selectedType == "REFUND") Success else Navy
                ),
                onClick = {
                    if (isSubmitting || isDecodingPreview) return@Button
                    attemptedConfirm = true
                    if (selectedType == "REFUND" && !hasQr) return@Button
                    onConfirm(
                        selectedType,
                        if (selectedType == "REFUND") pickedQrUri else null,
                        note.trim().takeIf { it.isNotBlank() }
                    )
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
                    Text("Confirm Option")
                }
            }
        },
        dismissButton = {
            TextButton(
                enabled = !isSubmitting,
                onClick = onDismiss
            ) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun ClaimTrackingBarcodeSection(trackingReference: String) {
    val cleanRef = trackingReference.trim()
    val barcodeBitmap = remember(cleanRef) {
        BatchQrCodec.generateCode128Bitmap(cleanRef, widthPx = 900, heightPx = 220)
    }
    var showFullScreenBarcode by remember(cleanRef) { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "Dispatch Tracking Barcode",
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = Navy
        )

        Surface(
            shape = RoundedCornerShape(12.dp),
            color = Color.White,
            border = BorderStroke(1.dp, Color(0xFFD8E0EB)),
            modifier = Modifier
                .fillMaxWidth()
                .let { mod ->
                    if (barcodeBitmap != null) mod.clickable { showFullScreenBarcode = true } else mod
                }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                barcodeBitmap?.let { bmp ->
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Tracking barcode for $cleanRef, tap to enlarge",
                        contentScale = ContentScale.FillWidth,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(84.dp)
                    )
                }
                Text(
                    text = cleanRef,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    color = Ink,
                    textAlign = TextAlign.Center
                )
                if (barcodeBitmap != null) {
                    Text(
                        text = "Tap barcode to enlarge",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = Navy
                    )
                }
            }
        }
    }

    if (showFullScreenBarcode && barcodeBitmap != null) {
        FullScreenImageDialog(
            title = "Tracking Barcode",
            subtitle = cleanRef,
            bitmap = barcodeBitmap,
            lightBackground = true,
            onDismiss = { showFullScreenBarcode = false }
        )
    }
}

@Composable
private fun ClaimRefundQrSection(
    qrUrl: String,
    onLoadQrBitmap: suspend (String) -> Bitmap?
) {
    val trimmed = qrUrl.trim()
    val cacheKey = "qr:$trimmed"
    var loading by remember(trimmed) { mutableStateOf(false) }
    var loadFailed by remember(trimmed) { mutableStateOf(false) }
    var showFullScreenQr by remember(trimmed) { mutableStateOf(false) }

    val bitmap by produceState<Bitmap?>(
        initialValue = ClaimEvidenceImageCache.get(cacheKey),
        key1 = trimmed
    ) {
        val cached = ClaimEvidenceImageCache.get(cacheKey)
        if (cached != null) {
            value = cached
            loading = false
            return@produceState
        }
        loading = true
        loadFailed = false
        val decoded = runCatching {
            if (trimmed.startsWith("https://", ignoreCase = true)) {
                withContext(Dispatchers.IO) { fetchBoundedImageBitmap(trimmed) }
            } else {
                onLoadQrBitmap(trimmed)
            }
        }.getOrElse { e ->
            if (e is CancellationException) throw e
            null
        }
        if (decoded != null) {
            ClaimEvidenceImageCache.put(cacheKey, decoded)
            value = decoded
        } else {
            loadFailed = true
            value = null
        }
        loading = false
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "Payment QR Code (Money Back)",
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = Navy
        )

        Surface(
            shape = RoundedCornerShape(12.dp),
            color = Color(0xFFF8FAFC),
            border = BorderStroke(1.dp, Color(0xFFD8E0EB)),
            modifier = Modifier
                .fillMaxWidth()
                .let { mod ->
                    if (bitmap != null) mod.clickable { showFullScreenQr = true } else mod
                }
        ) {
            when {
                loading -> {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = Navy
                        )
                        Text("Loading payment QR code…", fontSize = 12.sp, color = Muted)
                    }
                }
                bitmap != null -> {
                    bitmap?.let { bmp ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "Administrator payment QR code, tap to enlarge",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(220.dp)
                            )
                            Text(
                                text = "Tap QR code to enlarge for scanning",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = Navy
                            )
                        }
                    }
                }
                loadFailed -> {
                    Text(
                        text = "Unable to load payment QR image. Pull to refresh and reopen the claim.",
                        fontSize = 12.sp,
                        color = Danger,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }
    }

    val currentBitmap = bitmap
    if (showFullScreenQr && currentBitmap != null) {
        FullScreenImageDialog(
            title = "Payment QR Code",
            subtitle = "Pinch to zoom or scan directly from screen",
            bitmap = currentBitmap,
            lightBackground = true,
            onDismiss = { showFullScreenQr = false }
        )
    }
}

private data class RenderedClaimPdf(
    val file: File,
    val pageCount: Int,
    val pages: List<Bitmap>
)

private fun formatReceiptSize(bytes: Int): String = when {
    bytes >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB", bytes / (1024f * 1024f))
    bytes >= 1024 -> "${(bytes + 512) / 1024} KB"
    else -> "$bytes B"
}

private fun cacheAndRenderClaimPdf(
    context: android.content.Context,
    storagePath: String,
    pdfBytes: ByteArray
): RenderedClaimPdf {
    val dir = File(context.cacheDir, "claim_receipts").apply { mkdirs() }
    val safeName = storagePath.substringAfterLast('/')
        .replace(Regex("[^A-Za-z0-9._-]"), "_")
        .ifBlank { "refund_receipt.pdf" }
    val outFile = File(dir, safeName)
    outFile.writeBytes(pdfBytes)

    val pfd = ParcelFileDescriptor.open(outFile, ParcelFileDescriptor.MODE_READ_ONLY)
    val renderer = PdfRenderer(pfd)
    return try {
        val total = renderer.pageCount
        val limit = minOf(total, 12)
        val renderedPages = ArrayList<Bitmap>(limit)
        for (i in 0 until limit) {
            val page = renderer.openPage(i)
            try {
                val targetWidth = 1080
                val scale = (targetWidth.toFloat() / page.width.coerceAtLeast(1)).coerceIn(1f, 3f)
                val w = (page.width * scale).toInt().coerceAtLeast(1)
                val h = (page.height * scale).toInt().coerceAtLeast(1)
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                bmp.eraseColor(android.graphics.Color.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                renderedPages.add(bmp)
            } finally {
                page.close()
            }
        }
        RenderedClaimPdf(file = outFile, pageCount = total, pages = renderedPages)
    } finally {
        runCatching { renderer.close() }
        runCatching { pfd.close() }
    }
}

private fun openCachedPdfExternally(
    context: android.content.Context,
    file: File
): Boolean = runCatching {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "application/pdf")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(intent)
}.isSuccess

@Composable
private fun ClaimRefundReceiptSection(
    receiptUrl: String,
    onLoadStorageBitmap: suspend (String) -> Bitmap?,
    onLoadStorageBytes: suspend (String) -> ByteArray
) {
    val context = LocalContext.current
    val trimmed = receiptUrl.trim()
    val isPdf = trimmed.endsWith(".pdf", ignoreCase = true)
    val fileLabel = remember(trimmed) { trimmed.substringAfterLast('/').ifBlank { "refund_receipt" } }

    var loading by remember(trimmed) { mutableStateOf(false) }
    var loadFailed by remember(trimmed) { mutableStateOf(false) }
    var openError by remember(trimmed) { mutableStateOf<String?>(null) }
    var showFullScreenImage by remember(trimmed) { mutableStateOf(false) }
    var showFullScreenPdf by remember(trimmed) { mutableStateOf(false) }

    val imageCacheKey = "rcpt:$trimmed"
    val bitmap by produceState<Bitmap?>(
        initialValue = if (!isPdf) ClaimEvidenceImageCache.get(imageCacheKey) else null,
        key1 = trimmed,
        key2 = isPdf
    ) {
        if (isPdf) {
            value = null
            return@produceState
        }
        val cached = ClaimEvidenceImageCache.get(imageCacheKey)
        if (cached != null) {
            value = cached
            loading = false
            return@produceState
        }
        loading = true
        loadFailed = false
        val decoded = runCatching { onLoadStorageBitmap(trimmed) }.getOrElse { e ->
            if (e is CancellationException) throw e
            null
        }
        if (decoded != null) {
            ClaimEvidenceImageCache.put(imageCacheKey, decoded)
            value = decoded
        } else {
            loadFailed = true
            value = null
        }
        loading = false
    }

    val renderedPdf by produceState<RenderedClaimPdf?>(
        initialValue = null,
        key1 = trimmed,
        key2 = isPdf
    ) {
        if (!isPdf) {
            value = null
            return@produceState
        }
        loading = true
        loadFailed = false
        val parsed = runCatching {
            val bytes = onLoadStorageBytes(trimmed)
            withContext(Dispatchers.IO) {
                cacheAndRenderClaimPdf(context, trimmed, bytes)
            }
        }.getOrElse { e ->
            if (e is CancellationException) throw e
            null
        }
        if (parsed != null && parsed.pages.isNotEmpty()) {
            value = parsed
        } else {
            loadFailed = true
            value = null
        }
        loading = false
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "Refund Payment Receipt",
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = Navy
        )

        Surface(
            shape = RoundedCornerShape(12.dp),
            color = Color(0xFFF8FAFC),
            border = BorderStroke(1.dp, Color(0xFFD8E0EB)),
            modifier = Modifier
                .fillMaxWidth()
                .let { mod ->
                    when {
                        !isPdf && bitmap != null -> mod.clickable { showFullScreenImage = true }
                        isPdf && renderedPdf != null -> mod.clickable { showFullScreenPdf = true }
                        else -> mod
                    }
                }
        ) {
            when {
                loading -> {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = Navy
                        )
                        Text(
                            text = if (isPdf) "Loading PDF receipt…" else "Loading payment receipt…",
                            fontSize = 12.sp,
                            color = Muted
                        )
                    }
                }
                isPdf && renderedPdf != null -> {
                    val pdf = renderedPdf
                    if (pdf != null) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = Color(0xFFFEE2E2)
                                ) {
                                    Text(
                                        text = "PDF",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Danger,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = fileLabel,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Navy,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${pdf.pageCount} page${if (pdf.pageCount == 1) "" else "s"} · Tap to view full PDF",
                                        fontSize = 11.sp,
                                        color = Muted
                                    )
                                }
                            }
                            Image(
                                bitmap = pdf.pages.first().asImageBitmap(),
                                contentDescription = "Refund receipt PDF page 1 preview, tap to open",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(210.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color.White)
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { showFullScreenPdf = true },
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 44.dp)
                                ) {
                                    Text("View PDF", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                OutlinedButton(
                                    onClick = {
                                        openError = if (openCachedPdfExternally(context, pdf.file)) {
                                            null
                                        } else {
                                            "No external PDF app found — use View PDF to read inside the app."
                                        }
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 44.dp)
                                ) {
                                    Text("Open App", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            openError?.let { err ->
                                Text(err, fontSize = 12.sp, color = Muted)
                            }
                        }
                    }
                }
                !isPdf && bitmap != null -> {
                    bitmap?.let { img ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Image(
                                bitmap = img.asImageBitmap(),
                                contentDescription = "Refund payment receipt picture, tap to enlarge",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(210.dp)
                                    .clip(RoundedCornerShape(8.dp))
                            )
                            Text(
                                text = "Tap receipt picture to enlarge",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = Navy
                            )
                        }
                    }
                }
                loadFailed -> {
                    Text(
                        text = "Unable to load refund receipt. Pull to refresh and reopen the claim.",
                        fontSize = 12.sp,
                        color = Danger,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }
    }

    val currentBitmap = bitmap
    if (!isPdf && showFullScreenImage && currentBitmap != null) {
        FullScreenImageDialog(
            title = "Refund Payment Receipt",
            subtitle = "Pinch to zoom",
            bitmap = currentBitmap,
            lightBackground = false,
            onDismiss = { showFullScreenImage = false }
        )
    }

    val currentPdf = renderedPdf
    if (isPdf && showFullScreenPdf && currentPdf != null) {
        FullScreenPdfDialog(
            title = "Refund Payment Receipt",
            pdf = currentPdf,
            onOpenExternal = {
                openError = if (openCachedPdfExternally(context, currentPdf.file)) {
                    null
                } else {
                    "No external PDF app found on this device."
                }
            },
            onDismiss = { showFullScreenPdf = false }
        )
    }
}

@Composable
private fun FullScreenPdfDialog(
    title: String,
    pdf: RenderedClaimPdf,
    onOpenExternal: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color(0xFF0F172A)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .systemBarsPadding()
                    .padding(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = title,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        val note = if (pdf.pageCount > pdf.pages.size) {
                            "Showing first ${pdf.pages.size} of ${pdf.pageCount} pages · Use Open App for full PDF"
                        } else {
                            "${pdf.pageCount} page${if (pdf.pageCount == 1) "" else "s"}"
                        }
                        Text(
                            text = note,
                            fontSize = 12.sp,
                            color = Color(0xFFCBD5E1)
                        )
                    }
                    TextButton(onClick = onOpenExternal) {
                        Text("Open App", color = Color.White)
                    }
                    TextButton(onClick = onDismiss) {
                        Text("Close", fontWeight = FontWeight.SemiBold, color = Color.White)
                    }
                }

                Spacer(Modifier.height(12.dp))

                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(pdf.pages.size) { index ->
                        val pageBitmap = pdf.pages[index]
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Image(
                                bitmap = pageBitmap.asImageBitmap(),
                                contentDescription = "$title page ${index + 1}",
                                contentScale = ContentScale.FillWidth,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color.White)
                            )
                            Text(
                                text = "Page ${index + 1} of ${pdf.pageCount}",
                                fontSize = 11.sp,
                                color = Color(0xFFCBD5E1)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ClaimEvidenceSection(
    evidenceUrl: String,
    evidenceNote: String?,
    onLoadStorageBitmap: suspend (String) -> Bitmap?
) {
    val context = LocalContext.current
    val trimmed = evidenceUrl.trim()
    val cleanNote = evidenceNote?.trim().orEmpty()
    val isPrivateStoragePath = trimmed.startsWith("claim-evidence/", ignoreCase = true) ||
        trimmed.startsWith("claim-qr/", ignoreCase = true)
    val parsedUri = remember(trimmed) { runCatching { Uri.parse(trimmed) }.getOrNull() }
    val scheme = parsedUri?.scheme?.lowercase(Locale.US)
    val isSafeHttp = (scheme == "https" || scheme == "http") && !parsedUri?.host.isNullOrBlank()
    val isTrustedSupabaseHost = remember(parsedUri) {
        val supabaseHost = runCatching { Uri.parse(BuildConfig.SUPABASE_URL).host }.getOrNull()
        scheme == "https" && !supabaseHost.isNullOrBlank() &&
            parsedUri?.host.equals(supabaseHost, ignoreCase = true)
    }

    // Auto-preview private claim storage photos and trusted Supabase HTTPS images; external HTTPS requires opt-in
    var userRequestedPreview by remember(trimmed) { mutableStateOf(false) }
    val shouldLoadImage = trimmed.isNotBlank() &&
        (isPrivateStoragePath || isTrustedSupabaseHost || (scheme == "https" && userRequestedPreview))

    var loadingPreview by remember(trimmed, shouldLoadImage) { mutableStateOf(false) }
    var previewFailed by remember(trimmed, shouldLoadImage) { mutableStateOf(false) }
    var openError by remember(trimmed) { mutableStateOf<String?>(null) }
    var showFullScreenEvidence by remember(trimmed) { mutableStateOf(false) }

    val cacheKey = if (isPrivateStoragePath) "ev:$trimmed" else trimmed
    val bitmap by produceState<Bitmap?>(
        initialValue = if (trimmed.isNotBlank()) ClaimEvidenceImageCache.get(cacheKey) else null,
        key1 = trimmed,
        key2 = shouldLoadImage
    ) {
        if (!shouldLoadImage) {
            value = if (trimmed.isNotBlank()) ClaimEvidenceImageCache.get(cacheKey) else null
            loadingPreview = false
            return@produceState
        }
        val cached = ClaimEvidenceImageCache.get(cacheKey)
        if (cached != null) {
            value = cached
            loadingPreview = false
            return@produceState
        }
        loadingPreview = true
        previewFailed = false
        val decoded = runCatching {
            if (isPrivateStoragePath) {
                onLoadStorageBitmap(trimmed)
            } else {
                withContext(Dispatchers.IO) { fetchBoundedImageBitmap(trimmed) }
            }
        }.getOrElse { e ->
            if (e is CancellationException) throw e
            null
        }
        if (decoded != null) {
            ClaimEvidenceImageCache.put(cacheKey, decoded)
            value = decoded
        } else {
            previewFailed = true
            value = null
        }
        loadingPreview = false
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "Evidence",
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = Navy
        )

        if (loadingPreview) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = Navy
                )
                Text("Loading evidence photo…", fontSize = 12.sp, color = Muted)
            }
        }

        bitmap?.let { img ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color(0xFFF8FAFC),
                border = BorderStroke(1.dp, Color(0xFFD8E0EB)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showFullScreenEvidence = true }
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Image(
                        bitmap = img.asImageBitmap(),
                        contentDescription = "Claim evidence photo, tap to enlarge",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(190.dp)
                            .clip(RoundedCornerShape(8.dp))
                    )
                    Text(
                        text = "Tap photo to enlarge",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = Navy
                    )
                }
            }
        }

        if (previewFailed) {
            Text(
                text = if (isPrivateStoragePath) {
                    "Unable to load evidence photo. Pull to refresh and reopen the claim."
                } else {
                    "Inline image preview unavailable. You can still open the link below."
                },
                fontSize = 12.sp,
                color = if (isPrivateStoragePath) Danger else Muted
            )
        }

        if (isSafeHttp) {
            val hostLabel = parsedUri?.host.orEmpty()
            if (scheme == "https" && !isTrustedSupabaseHost && bitmap == null && !loadingPreview && !previewFailed) {
                OutlinedButton(
                    onClick = { userRequestedPreview = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                ) {
                    Text("Load Image Preview ($hostLabel)", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            OutlinedButton(
                onClick = {
                    val opened = runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, parsedUri).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                        )
                    }.isSuccess
                    openError = if (opened) null else "No browser app found to open this link."
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
            ) {
                Text(
                    text = if (hostLabel.isNotBlank()) "Open Evidence Link ($hostLabel)" else "Open Evidence Link",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            openError?.let { err ->
                Text(err, fontSize = 12.sp, color = Danger)
            }
        } else if (trimmed.isNotBlank() && !isPrivateStoragePath) {
            Text(
                text = trimmed,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = Navy
            )
        }

        if (cleanNote.isNotBlank()) {
            DetailRow("Explanation", cleanNote)
        }
    }

    val currentEvidenceBitmap = bitmap
    if (showFullScreenEvidence && currentEvidenceBitmap != null) {
        FullScreenImageDialog(
            title = "Claim Evidence",
            subtitle = cleanNote.takeIf { it.isNotBlank() } ?: "Pinch to zoom",
            bitmap = currentEvidenceBitmap,
            lightBackground = false,
            onDismiss = { showFullScreenEvidence = false }
        )
    }
}

@Composable
private fun FullScreenImageDialog(
    title: String,
    subtitle: String,
    bitmap: Bitmap,
    lightBackground: Boolean,
    onDismiss: () -> Unit
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        val bg = if (lightBackground) Color.White else Color(0xFF0F172A)
        val fg = if (lightBackground) Navy else Color.White
        val subFg = if (lightBackground) Muted else Color(0xFFCBD5E1)

        Surface(
            modifier = Modifier.fillMaxSize(),
            color = bg
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .systemBarsPadding()
                    .padding(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = title,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = fg
                        )
                        Text(
                            text = subtitle,
                            fontSize = 12.sp,
                            color = subFg,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (scale > 1.05f) {
                        TextButton(
                            onClick = {
                                scale = 1f
                                offsetX = 0f
                                offsetY = 0f
                            }
                        ) {
                            Text("Reset", color = fg)
                        }
                    }
                    TextButton(onClick = onDismiss) {
                        Text("Close", fontWeight = FontWeight.SemiBold, color = fg)
                    }
                }

                Spacer(Modifier.height(12.dp))

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (lightBackground) Color.White else Color.Black.copy(alpha = 0.3f))
                        .pointerInput(bitmap) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val newScale = (scale * zoom).coerceIn(1f, 4f)
                                scale = newScale
                                if (newScale > 1f) {
                                    val maxX = size.width * (newScale - 1f) / 2f
                                    val maxY = size.height * (newScale - 1f) / 2f
                                    offsetX = (offsetX + pan.x).coerceIn(-maxX, maxX)
                                    offsetY = (offsetY + pan.y).coerceIn(-maxY, maxY)
                                } else {
                                    offsetX = 0f
                                    offsetY = 0f
                                }
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = title,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(12.dp)
                            .graphicsLayer(
                                scaleX = scale,
                                scaleY = scale,
                                translationX = offsetX,
                                translationY = offsetY
                            )
                    )
                }
            }
        }
    }
}

private fun fetchBoundedImageBitmap(urlString: String): Bitmap? {
    var conn: HttpURLConnection? = null
    return try {
        val url = URL(urlString)
        if (!url.protocol.equals("https", ignoreCase = true)) return null
        conn = (url.openConnection() as? HttpURLConnection) ?: return null
        conn.connectTimeout = 8_000
        conn.readTimeout = 10_000
        conn.instanceFollowRedirects = false
        conn.requestMethod = "GET"
        conn.connect()

        if (conn.responseCode !in 200..299) return null
        val contentType = conn.contentType.orEmpty().lowercase(Locale.US)
        if (contentType.isNotBlank() && !contentType.startsWith("image/")) return null

        val contentLength = conn.contentLengthLong
        if (contentLength > MAX_EVIDENCE_IMAGE_BYTES) return null

        val bytes = conn.inputStream.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                total += read
                if (total > MAX_EVIDENCE_IMAGE_BYTES) return null
                out.write(buf, 0, read)
            }
            out.toByteArray()
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (
            (bounds.outWidth / sample) > MAX_EVIDENCE_IMAGE_DIM ||
            (bounds.outHeight / sample) > MAX_EVIDENCE_IMAGE_DIM
        ) {
            sample *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
    } catch (e: CancellationException) {
        throw e
    } catch (_: OutOfMemoryError) {
        null
    } catch (_: Exception) {
        null
    } finally {
        conn?.disconnect()
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(
            text = "$label:",
            modifier = Modifier.width(124.dp),
            fontSize = 13.sp,
            color = Muted
        )
        Text(
            text = value,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = Ink,
            modifier = Modifier.weight(1f),
            maxLines = 6,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun StatusBadge(status: String) {
    val (bg, fg) = when (status) {
        "PENDING" -> Color(0xFFFFF8E1) to Color(0xFFE65100)
        "APPROVED" -> Color(0xFFE8F5E9) to Color(0xFF2E7D32)
        "PROCESSING" -> Color(0xFFE3F2FD) to Color(0xFF1565C0)
        "DISPATCHED" -> Color(0xFFEDE7F6) to Color(0xFF4527A0)
        "DELIVERED" -> Color(0xFFE0F7FA) to Color(0xFF00695C)
        "REFUND_ISSUED" -> Color(0xFFF3E5F5) to Color(0xFF6A1B9A)
        "CLOSED" -> Color(0xFFF5F5F5) to Color(0xFF4B5563)
        "REJECTED" -> Color(0xFFFFEBEE) to Color(0xFFC62828)
        "CANCELLED" -> Color(0xFFFFEBEE) to Color(0xFFB71C1C)
        else -> Color(0xFFF5F5F5) to Color(0xFF4B5563)
    }
    Surface(shape = RoundedCornerShape(50), color = bg) {
        Text(
            text = status.replace('_', ' '),
            color = fg,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun TypeChip(type: String) {
    val color = if (type == "REPLACEMENT") Color(0xFF1565C0) else Success
    Surface(shape = RoundedCornerShape(50), color = color.copy(alpha = 0.1f)) {
        Text(
            text = type,
            color = color,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun PriorityChip(priority: String) {
    val color = when (priority) {
        "URGENT" -> Color(0xFFC62828)
        "HIGH" -> Color(0xFFE65100)
        "LOW" -> Color(0xFF4B5563)
        else -> Color(0xFF1565C0)
    }
    Surface(shape = RoundedCornerShape(50), color = color.copy(alpha = 0.1f)) {
        Text(
            text = priority,
            color = color,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun HistoryItem(h: ClaimHistory) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            Modifier
                .padding(top = 5.dp)
                .size(8.dp)
                .clip(CircleShape)
                .background(Navy)
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = formatStatusLabel(h.status),
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                color = Navy
            )
            h.note?.takeIf { it.isNotBlank() }?.let { note ->
                Text(note, fontSize = 12.sp, color = Ink)
            }
            val rolePart = h.changedByRole?.takeIf { it.isNotBlank() }?.let { formatStatusLabel(it) }.orEmpty()
            val timePart = formatClaimTimestamp(h.changedAt)
            val meta = listOf(rolePart, timePart).filter { it.isNotBlank() }.joinToString(" · ")
            if (meta.isNotBlank()) {
                Text(meta, fontSize = 11.sp, color = Muted)
            }
        }
    }
}

private fun formatClaimQuantity(qty: Double, unit: String = ""): String {
    val formatted = runCatching {
        BigDecimal.valueOf(qty).stripTrailingZeros().toPlainString()
    }.getOrElse { qty.toString() }
    return if (unit.isNotBlank()) "$formatted $unit" else formatted
}

private fun formatStatusLabel(raw: String): String =
    raw.split('_')
        .filter { it.isNotBlank() }
        .joinToString(" ") { part ->
            part.lowercase(Locale.ENGLISH).replaceFirstChar { it.uppercase(Locale.ENGLISH) }
        }

private fun formatClaimTimestamp(raw: String): String {
    if (raw.isBlank()) return ""
    val instant = runCatching { OffsetDateTime.parse(raw).toInstant() }
        .recoverCatching { Instant.parse(raw) }
        .getOrNull()
    return if (instant != null) {
        ClaimTimestampFormatter.format(instant.atZone(MalaysiaZone))
    } else {
        raw.take(16).replace('T', ' ')
    }
}
