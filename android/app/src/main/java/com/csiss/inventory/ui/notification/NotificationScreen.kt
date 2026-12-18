package com.csiss.inventory.ui.notification

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.csiss.inventory.data.SystemAlertRow
import com.csiss.inventory.ui.components.CsissLightRefreshIndicator
import com.csiss.inventory.ui.components.SummaryStat
import com.csiss.inventory.ui.components.SummaryStatsCard
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val Navy = Color(0xFF132945)
private val Ink = Color(0xFF182B48)
private val Muted = Color(0xFF506583)
private val Background = Color(0xFFF1F6FB)
private val ErrorBg = Color(0xFFFDECEF)
private val ErrorBorder = Color(0xFFF7B8C0)
private val ErrorText = Color(0xFFB42332)
private val CardShape = RoundedCornerShape(20.dp)
private val FieldShape = RoundedCornerShape(12.dp)
private val MalaysiaZone = ZoneId.of("Asia/Kuala_Lumpur")
private val TimeFormat = DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm", Locale.ENGLISH)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationScreen(
    initialFilter: Int = 0,
    userRole: String = "STAFF",
    alertViewModel: AlertViewModel = viewModel(),
    modifier: Modifier = Modifier
) {
    val isPreview = LocalInspectionMode.current
    val uiState by alertViewModel.uiState.collectAsState()
    var selectedTab by rememberSaveable { mutableIntStateOf(initialFilter) }
    LaunchedEffect(initialFilter) {
        selectedTab = initialFilter
    }
    LaunchedEffect(isPreview) {
        if (!isPreview) {
            alertViewModel.refreshOnScreenOpen()
        }
    }

    val pullToRefreshState = rememberPullToRefreshState()
    val showRefreshIndicator =
        uiState.isRefreshing || (uiState.isInitialLoading && !uiState.isInitialLoadComplete)
    val canManage = userRole == "ADMIN" || userRole == "STAFF"

    val alerts = uiState.alerts
    val openAlerts = remember(alerts) { alerts.filter { !it.isResolved } }
    val unacknowledgedCount = remember(openAlerts) { openAlerts.count { it.isOpen } }
    val stockOpenCount = remember(openAlerts) { openAlerts.count { it.isStockRelated } }
    val tempOpenCount = remember(openAlerts) { openAlerts.count { it.isTempRelated } }
    val resolvedCount = remember(alerts) { alerts.count { it.isResolved } }

    val visibleAlerts = remember(alerts, openAlerts, selectedTab) {
        when (selectedTab) {
            1 -> openAlerts.filter { it.isStockRelated }
            2 -> openAlerts.filter { it.isTempRelated }
            3 -> alerts.filter { it.isResolved }
            else -> openAlerts
        }
    }

    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Navy,
            onPrimary = Color.White,
            surface = Color.White,
            onSurface = Ink
        )
    ) {
        PullToRefreshBox(
            isRefreshing = showRefreshIndicator,
            onRefresh = { alertViewModel.refresh() },
            state = pullToRefreshState,
            modifier = modifier
                .fillMaxSize()
                .background(Background),
            indicator = {
                CsissLightRefreshIndicator(
                    state = pullToRefreshState,
                    isRefreshing = showRefreshIndicator,
                    modifier = Modifier.align(Alignment.TopCenter)
                )
            }
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "MONITORING & WARNINGS",
                            color = Muted,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 1.sp
                        )
                        Text(
                            text = "System Notifications",
                            color = Ink,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                item {
                    val ready = uiState.isInitialLoadComplete
                    SummaryStatsCard(
                        stats = listOf(
                            SummaryStat(
                                "OPEN ALERTS",
                                if (ready) openAlerts.size.toString() else "—",
                                if (ready && openAlerts.isNotEmpty()) Color(0xFFFFB7C5) else Color.White
                            ),
                            SummaryStat(
                                "STOCK / EXPIRY",
                                if (ready) stockOpenCount.toString() else "—"
                            ),
                            SummaryStat(
                                "TEMP BREACH",
                                if (ready) tempOpenCount.toString() else "—",
                                if (ready && tempOpenCount > 0) Color(0xFFFDE68A) else Color(0xFF9BE8CA)
                            )
                        )
                    )
                }

                uiState.loadError?.let { msg ->
                    item {
                        AlertErrorBanner(
                            message = msg,
                            actionLabel = "Retry",
                            onAction = { alertViewModel.retry() }
                        )
                    }
                }

                uiState.actionError?.let { msg ->
                    item {
                        AlertErrorBanner(
                            message = msg,
                            actionLabel = "Dismiss",
                            onAction = { alertViewModel.clearActionError() }
                        )
                    }
                }

                item {
                    AlertCategoryTabs(
                        selectedTab = selectedTab,
                        openCount = openAlerts.size,
                        stockCount = stockOpenCount,
                        tempCount = tempOpenCount,
                        doneCount = resolvedCount,
                        onSelect = { selectedTab = it }
                    )
                }

                if (canManage && selectedTab == 0 && unacknowledgedCount > 1) {
                    item {
                        OutlinedButton(
                            onClick = { alertViewModel.acknowledgeAll() },
                            enabled = !uiState.isActionInFlight && !uiState.isRefreshing,
                            shape = FieldShape,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (uiState.isAcknowledgingAll) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = Navy
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "Acknowledging...",
                                    color = Navy,
                                    fontWeight = FontWeight.SemiBold
                                )
                            } else {
                                Text(
                                    text = "Acknowledge All ($unacknowledgedCount)",
                                    color = Navy,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }

                if (visibleAlerts.isEmpty() && uiState.isInitialLoadComplete && uiState.loadError == null) {
                    item {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            color = Color.White,
                            shape = CardShape
                        ) {
                            Text(
                                text = if (selectedTab == 3) {
                                    "No resolved notifications yet."
                                } else {
                                    "All clear — no active alerts in this category."
                                },
                                color = Muted,
                                fontSize = 14.sp,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    }
                }

                items(visibleAlerts, key = { it.alertId }) { alert ->
                    val isCardUpdating = uiState.activeActionAlertId == alert.alertId
                    AlertCard(
                        alert = alert,
                        enabled = !uiState.isActionInFlight && !uiState.isRefreshing,
                        updatingAction = if (isCardUpdating) uiState.activeActionType else null,
                        canManage = canManage,
                        onAcknowledge = { alertViewModel.acknowledgeAlert(alert.alertId) },
                        onResolve = { alertViewModel.resolveAlert(alert.alertId) }
                    )
                }
            }
        }
    }
}

@Composable
private fun AlertErrorBanner(
    message: String,
    actionLabel: String,
    onAction: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = ErrorBg,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, ErrorBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = message,
                color = ErrorText,
                fontSize = 13.sp,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onAction) {
                Text(
                    text = actionLabel,
                    color = Navy,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun AlertCategoryTabs(
    selectedTab: Int,
    openCount: Int,
    stockCount: Int,
    tempCount: Int,
    doneCount: Int,
    onSelect: (Int) -> Unit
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
            0 to "Open ($openCount)",
            1 to "Stock ($stockCount)",
            2 to "Temp ($tempCount)",
            3 to "Done ($doneCount)"
        ).forEach { (index, label) ->
            val selected = selectedTab == index
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 42.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (selected) Navy else Color.Transparent)
                    .selectable(
                        selected = selected,
                        role = Role.Tab,
                        onClick = { onSelect(index) }
                    )
                    .padding(horizontal = 4.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    fontSize = 12.sp,
                    color = if (selected) Color.White else Muted,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun AlertCard(
    alert: SystemAlertRow,
    enabled: Boolean,
    updatingAction: String?,
    canManage: Boolean,
    onAcknowledge: () -> Unit,
    onResolve: () -> Unit
) {
    val categoryLabel = when {
        alert.isTempRelated -> "TEMPERATURE"
        alert.isStockRelated -> "STOCK / EXPIRY"
        else -> "SYSTEM"
    }
    val statusBg = when {
        alert.isResolved -> Color(0xFFE6F6EE)
        alert.isAcknowledged -> Color(0xFFFEF3C7)
        else -> Color(0xFFFBE7EC)
    }
    val statusFg = when {
        alert.isResolved -> Color(0xFF135E3D)
        alert.isAcknowledged -> Color(0xFF92400E)
        else -> Color(0xFF972D41)
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = Color.White,
        shape = CardShape
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = categoryLabel,
                    color = Muted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp
                )
                Text(
                    text = alert.status.uppercase(Locale.ROOT),
                    color = statusFg,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .background(statusBg, RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }

            Text(
                text = alert.title,
                color = Ink,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )

            Text(
                text = alert.message,
                color = Muted,
                fontSize = 13.sp
            )

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Triggered: ${formatAlertTime(alert.createdAt)}",
                    color = Muted,
                    fontSize = 11.sp
                )
                alert.acknowledgedAt?.takeIf { it.isNotBlank() }?.let { ackAt ->
                    Text(
                        text = "Acknowledged: ${formatAlertTime(ackAt)}",
                        color = Muted,
                        fontSize = 11.sp
                    )
                }
                alert.resolvedAt?.takeIf { it.isNotBlank() }?.let { resAt ->
                    Text(
                        text = "Resolved: ${formatAlertTime(resAt)}",
                        color = Muted,
                        fontSize = 11.sp
                    )
                }
            }

            if (canManage && !alert.isResolved) {
                if (alert.requiresAckBeforeResolve) {
                    Text(
                        text = "Acknowledge this temperature breach first before marking it resolved.",
                        color = Muted,
                        fontSize = 11.sp
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (alert.isOpen) {
                        if (alert.requiresAckBeforeResolve) {
                            Button(
                                onClick = onAcknowledge,
                                enabled = enabled,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                if (updatingAction == "ACKNOWLEDGE") {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 2.dp,
                                        color = Color.White
                                    )
                                } else {
                                    Text(
                                        "Acknowledge",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        } else {
                            OutlinedButton(
                                onClick = onAcknowledge,
                                enabled = enabled,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                if (updatingAction == "ACKNOWLEDGE") {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 2.dp,
                                        color = Navy
                                    )
                                } else {
                                    Text(
                                        "Acknowledge",
                                        color = Navy,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }

                    if (!alert.requiresAckBeforeResolve) {
                        Button(
                            onClick = onResolve,
                            enabled = enabled,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            if (updatingAction == "RESOLVE") {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                    color = Color.White
                                )
                            } else {
                                Text(
                                    "Mark Resolved",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatAlertTime(raw: String): String =
    runCatching {
        OffsetDateTime.parse(raw).toInstant().atZone(MalaysiaZone).format(TimeFormat) + " MYT"
    }.getOrElse {
        runCatching {
            Instant.parse(raw).atZone(MalaysiaZone).format(TimeFormat) + " MYT"
        }.getOrDefault(raw)
    }
