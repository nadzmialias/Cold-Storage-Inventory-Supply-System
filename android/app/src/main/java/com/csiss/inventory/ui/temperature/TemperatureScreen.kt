package com.csiss.inventory.ui.temperature

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.csiss.inventory.data.MAX_SENSOR_TEMP_C
import com.csiss.inventory.data.MIN_SENSOR_TEMP_C
import com.csiss.inventory.data.StorageArea
import com.csiss.inventory.data.TemperatureLog
import com.csiss.inventory.data.TemperatureSnapshot
import com.csiss.inventory.ui.components.CsissLightRefreshIndicator
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

private val Navy = Color(0xFF132945)
private val Background = Color(0xFFF1F6FB)
private val TextDark = Color(0xFF182B48)
private val TextMuted = Color(0xFF718198)
private val CardBorder = Color(0xFFE0E6EF)
private val DividerColor = Color(0xFFEDF2F7)
private val AlertRed = Color(0xFFE45465)
private val AlertRedDark = Color(0xFFB42332)
private val AlertRedBg = Color(0xFFFDECEF)
private val AlertRedBorder = Color(0xFFF7B8C0)
private val NormalGreen = Color(0xFF159C76)

private val HeroGradientColors = listOf(
    Color(0xFF312E81),
    Color(0xFF4C1D95),
    Color(0xFF6D28D9)
)
private val HeroMutedText = Color(0xFFEDE9FE)
private val HeroDividerColor = Color(0xFF7C3AED)
private val HeroStatusNormal = Color(0xFF86EFAC)
private val HeroStatusAlert = Color(0xFFFECACA)
private val HeroStatusNeutral = Color(0xFFEDE9FE)
private val ChartAxisText = Color(0xFF526075)
private val ChartLineBlue = Color(0xFF0284C7)
private val ChartAlertRed = Color(0xFFDC2626)
private val TabularDigitsStyle = TextStyle(fontFeatureSettings = "tnum")
private val CardShape = RoundedCornerShape(18.dp)
private val HeroShape = RoundedCornerShape(20.dp)
private val FieldShape = RoundedCornerShape(12.dp)

private val MalaysiaZone: ZoneId = ZoneId.of("Asia/Kuala_Lumpur")
private val DateTimeFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("dd MMM, HH:mm", Locale.ENGLISH)
private val TimeOnlyFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TemperatureScreen(
    viewModel: TemperatureViewModel = viewModel(),
    canEditLimits: Boolean = false,
    onOpenAlerts: () -> Unit = {}
) {
    val isPreview = LocalInspectionMode.current
    val uiState by viewModel.uiState.collectAsState()
    var showLimitEditor by rememberSaveable { mutableStateOf(false) }
    val pullToRefreshState = rememberPullToRefreshState()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(isPreview) {
        if (!isPreview) {
            viewModel.loadIfNeeded()
        }
    }

    LaunchedEffect(uiState.event) {
        when (val ev = uiState.event) {
            is TemperatureEvent.LimitsSaved -> {
                showLimitEditor = false
                snackbarHostState.showSnackbar("Temperature limits updated for ${ev.storageName}.")
                viewModel.consumeEvent()
            }
            null -> Unit
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, isPreview) {
        if (isPreview) return@DisposableEffect onDispose {}
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> viewModel.setPollingActive(true)
                Lifecycle.Event.ON_STOP -> viewModel.setPollingActive(false)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.setPollingActive(false)
        }
    }

    val showRefreshIndicator =
        uiState.manualRefreshPending || (uiState.isLoading && !uiState.isInitialLoadComplete)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Background)
    ) {
        PullToRefreshBox(
            isRefreshing = showRefreshIndicator,
            onRefresh = { if (!isPreview) viewModel.requestManualRefresh() },
            modifier = Modifier.fillMaxSize(),
            state = pullToRefreshState,
            indicator = {
                CsissLightRefreshIndicator(
                    state = pullToRefreshState,
                    isRefreshing = showRefreshIndicator,
                    modifier = Modifier.align(Alignment.TopCenter)
                )
            }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "TEMPERATURE MONITORING",
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.sp
                    )
                    Text(
                        text = "Cold Storage",
                        color = TextDark,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                // Multi-zone switcher (appears automatically if >1 active storage zone is configured)
                val zones = uiState.snapshot?.storageAreas.orEmpty()
                if (zones.size > 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        zones.forEach { zone ->
                            FilterChip(
                                selected = zone.storageId == uiState.snapshot?.storage?.storageId,
                                onClick = { viewModel.selectStorage(zone.storageId) },
                                label = { Text(zone.storageName) }
                            )
                        }
                    }
                }

                // Includes both active TEMP_OUT_OF_RANGE and SENSOR_OFFLINE alerts
                val activeAlertCount = uiState.snapshot?.alerts?.count { alert ->
                    alert.status == "OPEN" || alert.status == "ACKNOWLEDGED"
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically
                ) {
                    SensorConnectionIndicator(
                        lastReadingAt = uiState.snapshot?.logs?.firstOrNull()?.recordedAt,
                        serverNow = uiState.effectiveServerNow,
                        serverReachable = uiState.error == null,
                        isLoading = showRefreshIndicator
                    )
                    AlertsStatusButton(
                        alertCount = activeAlertCount,
                        isLoading = showRefreshIndicator,
                        onClick = onOpenAlerts
                    )
                }

                uiState.error?.let { message ->
                    TemperatureErrorBanner(
                        message = message,
                        onRetry = { viewModel.requestManualRefresh() }
                    )
                }

                if (uiState.snapshot == null) {
                    TemperaturePlaceholderHero(isLoading = uiState.isLoading)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        MetricCard(
                            title = "MINIMUM",
                            value = "—",
                            modifier = Modifier.weight(1f)
                        )
                        MetricCard(
                            title = "MAXIMUM",
                            value = "—",
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                uiState.snapshot?.let { data ->
                    TemperatureHero(data = data)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        MetricCard(
                            title = "MINIMUM",
                            value = formatTemp(data.storage.minTemperature),
                            modifier = Modifier.weight(1f)
                        )
                        MetricCard(
                            title = "MAXIMUM",
                            value = formatTemp(data.storage.maxTemperature),
                            modifier = Modifier.weight(1f)
                        )
                    }

                    if (canEditLimits) {
                        Button(
                            onClick = {
                                viewModel.clearLimitSaveError()
                                showLimitEditor = true
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp),
                            shape = FieldShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Navy,
                                contentColor = Color.White
                            )
                        ) {
                            Text("Edit Limits", fontWeight = FontWeight.SemiBold)
                        }
                    }

                    SectionHeading("Temperature Trend")

                    TemperatureChart(
                        logs = data.logs,
                        storage = data.storage
                    )

                    SectionHeading("Recent Readings")

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = CardShape,
                        color = Color.White,
                        border = BorderStroke(1.dp, CardBorder)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (data.logs.isEmpty()) {
                                Text(
                                    text = "No readings available.",
                                    color = TextMuted,
                                    fontSize = 13.sp
                                )
                            }

                            val recent = data.logs.take(6)
                            recent.forEachIndexed { index, log ->
                                val limitsDifferFromCurrent =
                                    abs(log.minLimit - data.storage.minTemperature) > 0.005 ||
                                        abs(log.maxLimit - data.storage.maxTemperature) > 0.005
                                val subtitle = buildString {
                                    append(if (log.isAbnormal) "Abnormal" else "Normal")
                                    if (limitsDifferFromCurrent) {
                                        append(" · Limit then: ")
                                        append(formatTemp(log.minLimit))
                                        append("–")
                                        append(formatTemp(log.maxLimit))
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(10.dp)
                                                .background(
                                                    if (log.isAbnormal) AlertRed else NormalGreen,
                                                    CircleShape
                                                )
                                        )

                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                text = formatTime(log.recordedAt),
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = TextDark
                                            )
                                            Text(
                                                text = subtitle,
                                                fontSize = 11.sp,
                                                color = TextMuted,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }

                                    Spacer(Modifier.width(8.dp))

                                    Text(
                                        text = formatTemp(log.temperature),
                                        style = TabularDigitsStyle,
                                        color = if (log.isAbnormal) AlertRed else TextDark,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }

                                if (index < recent.size - 1) {
                                    HorizontalDivider(color = DividerColor)
                                }
                            }
                        }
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

        if (showLimitEditor && canEditLimits) {
            uiState.snapshot?.let { data ->
                EditTemperatureLimitsDialog(
                    storageId = data.storage.storageId,
                    storageName = data.storage.storageName,
                    currentMin = data.storage.minTemperature,
                    currentMax = data.storage.maxTemperature,
                    isSaving = uiState.savingLimits,
                    saveError = uiState.limitSaveError,
                    onClearSaveError = { viewModel.clearLimitSaveError() },
                    onDismiss = {
                        if (!uiState.savingLimits) {
                            showLimitEditor = false
                            viewModel.clearLimitSaveError()
                        }
                    },
                    onSave = { newMin, newMax ->
                        viewModel.updateLimits(
                            storageId = data.storage.storageId,
                            minimum = newMin,
                            maximum = newMax
                        )
                    }
                )
            }
        }
    }
}

@Composable
private fun TemperatureErrorBanner(
    message: String,
    onRetry: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = FieldShape,
        color = AlertRedBg,
        border = BorderStroke(1.dp, AlertRedBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = message,
                color = AlertRedDark,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = onRetry,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            ) {
                Text(
                    text = "Retry",
                    color = AlertRedDark,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun TemperatureHero(data: TemperatureSnapshot) {
    val latest = data.logs.firstOrNull()
    val minLimit = data.storage.minTemperature
    val maxLimit = data.storage.maxTemperature
    val abnormal = latest != null && (latest.temperature < minLimit || latest.temperature > maxLimit)

    val statusLabel = when {
        latest == null -> "No reading"
        abnormal -> "Out of range"
        else -> "Within range"
    }
    val statusColor = when {
        latest == null -> HeroStatusNeutral
        abnormal -> HeroStatusAlert
        else -> HeroStatusNormal
    }

    TemperatureHeroCard(
        title = data.storage.storageName,
        statusLabel = statusLabel,
        statusColor = statusColor,
        temperatureText = latest?.let { formatTemp(it.temperature) } ?: "--",
        footerText = latest?.let { "Recorded ${formatTime(it.recordedAt)} MYT" }
            ?: "Waiting for sensor readings"
    )
}

@Composable
private fun TemperaturePlaceholderHero(isLoading: Boolean) {
    TemperatureHeroCard(
        title = "Cold Storage",
        statusLabel = if (isLoading) "Loading" else "Unavailable",
        statusColor = HeroStatusNeutral,
        temperatureText = "--",
        footerText = if (isLoading) {
            "Loading sensor reading"
        } else {
            "Sensor data unavailable. Pull down to refresh"
        }
    )
}

@Composable
private fun TemperatureHeroCard(
    title: String,
    statusLabel: String,
    statusColor: Color,
    temperatureText: String,
    footerText: String
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                brush = Brush.linearGradient(colors = HeroGradientColors),
                shape = HeroShape
            )
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp,
                lineHeight = 22.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp)
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .background(statusColor, CircleShape)
                )
                Text(
                    text = statusLabel,
                    color = statusColor,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = "Latest reading",
                color = HeroMutedText,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
            Text(
                text = temperatureText,
                style = TabularDigitsStyle,
                color = Color.White,
                fontSize = 48.sp,
                lineHeight = 52.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }

        HorizontalDivider(color = HeroDividerColor.copy(alpha = 0.6f))

        Text(
            text = footerText,
            style = TabularDigitsStyle,
            color = HeroMutedText,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun MetricCard(
    title: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = CardShape,
        color = Color.White,
        border = BorderStroke(1.dp, CardBorder)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = title,
                color = TextMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.8.sp
            )
            Text(
                text = value,
                style = TabularDigitsStyle,
                color = TextDark,
                fontSize = 24.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

private data class ChartPoint(
    val log: TemperatureLog,
    val instant: Instant,
    val isOutsideCurrentLimits: Boolean
)

@Composable
private fun TemperatureChart(
    logs: List<TemperatureLog>,
    storage: StorageArea
) {
    val points = remember(logs, storage.minTemperature, storage.maxTemperature) {
        logs.map { log ->
            val ts = parseInstant(log.recordedAt) ?: Instant.EPOCH
            val outside = log.temperature < storage.minTemperature || log.temperature > storage.maxTemperature
            ChartPoint(log = log, instant = ts, isOutsideCurrentLimits = outside)
        }.sortedBy { it.instant }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = CardShape,
        color = Color.White,
        border = BorderStroke(1.dp, CardBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Temperature over time",
                    color = TextDark,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp
                )
                Text(
                    text = "Target: ${formatTemp(storage.minTemperature)} – ${formatTemp(storage.maxTemperature)}",
                    style = TabularDigitsStyle,
                    color = ChartLineBlue,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            if (points.size < 2) {
                Text(
                    text = "At least 2 readings are needed to plot a trend. Pull down to refresh",
                    color = ChartAxisText,
                    fontSize = 13.sp
                )
                return@Column
            }

            val minValue = minOf(
                points.minOf { it.log.temperature }.toFloat(),
                storage.minTemperature.toFloat()
            ) - 2f

            val maxValue = maxOf(
                points.maxOf { it.log.temperature }.toFloat(),
                storage.maxTemperature.toFloat()
            ) + 2f

            val firstEpoch = points.first().instant.toEpochMilli()
            val lastEpoch = points.last().instant.toEpochMilli()
            val spanMillis = (lastEpoch - firstEpoch).coerceAtLeast(0L)
            val gapThresholdMillis = 5L * 60L * 1000L // >5 min gap renders dashed segment to highlight outages

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "High ${formatTemp(maxValue.toDouble())}",
                    style = TabularDigitsStyle,
                    color = ChartAxisText,
                    fontSize = 11.sp
                )
                Text(
                    text = "Max limit ${formatTemp(storage.maxTemperature)}",
                    style = TabularDigitsStyle,
                    color = ChartLineBlue,
                    fontSize = 11.sp
                )
            }

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(200.dp)
                    .semantics {
                        contentDescription =
                            "Temperature trend chart with ${points.size} readings from ${formatTimeShort(points.first().log.recordedAt)} to ${formatTimeShort(points.last().log.recordedAt)}"
                    }
            ) {
                val pad = 8.dp.toPx()
                val plotWidth = size.width - pad * 2f
                val plotHeight = size.height - pad * 2f
                val tempSpan = (maxValue - minValue).coerceAtLeast(0.1f)

                fun xPosition(index: Int, pt: ChartPoint): Float {
                    return if (spanMillis > 0L) {
                        val ratio = (pt.instant.toEpochMilli() - firstEpoch).toFloat() / spanMillis.toFloat()
                        pad + ratio.coerceIn(0f, 1f) * plotWidth
                    } else {
                        pad + (index.toFloat() / (points.size - 1).toFloat()) * plotWidth
                    }
                }

                fun yPosition(temp: Float): Float =
                    size.height - pad - ((temp - minValue) / tempSpan) * plotHeight

                // Shaded allowed-range band between current min and max limits
                val yMaxLimit = yPosition(storage.maxTemperature.toFloat())
                val yMinLimit = yPosition(storage.minTemperature.toFloat())
                val bandTop = minOf(yMaxLimit, yMinLimit)
                val bandHeight = abs(yMinLimit - yMaxLimit)
                drawRect(
                    color = ChartLineBlue.copy(alpha = 0.09f),
                    topLeft = Offset(pad, bandTop),
                    size = Size(plotWidth, bandHeight)
                )

                for (i in 0..4) {
                    val y = pad + i * plotHeight / 4f
                    drawLine(
                        color = DividerColor,
                        start = Offset(pad, y),
                        end = Offset(size.width - pad, y),
                        strokeWidth = 1.dp.toPx()
                    )
                }

                val limitDash = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()), 0f)
                listOf(yMaxLimit, yMinLimit).forEach { y ->
                    drawLine(
                        color = ChartLineBlue.copy(alpha = 0.55f),
                        start = Offset(pad, y),
                        end = Offset(size.width - pad, y),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = limitDash
                    )
                }

                val coords = points.mapIndexed { index, pt ->
                    Offset(xPosition(index, pt), yPosition(pt.log.temperature.toFloat()))
                }

                // Draw solid segments for continuous readings, dashed across >5m sensor outage gaps
                val gapDash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 5.dp.toPx()), 0f)
                val solidStroke = Stroke(
                    width = 2.5.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )

                var segmentPath = Path().apply { moveTo(coords.first().x, coords.first().y) }
                for (i in 1 until coords.size) {
                    val dt = points[i].instant.toEpochMilli() - points[i - 1].instant.toEpochMilli()
                    if (dt > gapThresholdMillis) {
                        drawPath(path = segmentPath, color = ChartLineBlue, style = solidStroke)
                        drawLine(
                            color = ChartAxisText.copy(alpha = 0.45f),
                            start = coords[i - 1],
                            end = coords[i],
                            strokeWidth = 1.5.dp.toPx(),
                            pathEffect = gapDash
                        )
                        segmentPath = Path().apply { moveTo(coords[i].x, coords[i].y) }
                    } else {
                        segmentPath.lineTo(coords[i].x, coords[i].y)
                    }
                }
                drawPath(path = segmentPath, color = ChartLineBlue, style = solidStroke)

                coords.forEachIndexed { index, center ->
                    val abnormalNow = points[index].isOutsideCurrentLimits
                    drawCircle(
                        color = Color.White,
                        radius = 4.5.dp.toPx(),
                        center = center
                    )
                    drawCircle(
                        color = if (abnormalNow) ChartAlertRed else ChartLineBlue,
                        radius = if (abnormalNow) 3.5.dp.toPx() else 3.dp.toPx(),
                        center = center
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Low ${formatTemp(minValue.toDouble())}",
                    style = TabularDigitsStyle,
                    color = ChartAxisText,
                    fontSize = 11.sp
                )
                Text(
                    text = "Min limit ${formatTemp(storage.minTemperature)}",
                    style = TabularDigitsStyle,
                    color = ChartLineBlue,
                    fontSize = 11.sp
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = formatTime(points.first().log.recordedAt),
                    style = TabularDigitsStyle,
                    color = TextMuted,
                    fontSize = 11.sp
                )
                Text(
                    text = "${formatTime(points.last().log.recordedAt)} MYT",
                    style = TabularDigitsStyle,
                    color = TextMuted,
                    fontSize = 11.sp
                )
            }

            HorizontalDivider(color = DividerColor)

            Row(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .background(ChartLineBlue, CircleShape)
                    )
                    Text(
                        text = "Within current limits",
                        color = ChartAxisText,
                        fontSize = 11.sp
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .background(ChartAlertRed, CircleShape)
                    )
                    Text(
                        text = "Outside current limits",
                        color = ChartAxisText,
                        fontSize = 11.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionHeading(title: String) {
    Text(
        text = title,
        color = TextDark,
        fontSize = 17.sp,
        fontWeight = FontWeight.SemiBold
    )
}

private fun formatTemp(value: Double): String =
    String.format(Locale.US, "%.1f°C", value)

private fun parseInstant(value: String): Instant? =
    runCatching { OffsetDateTime.parse(value).toInstant() }
        .recoverCatching { Instant.parse(value) }
        .getOrNull()

private fun formatTime(value: String): String =
    parseInstant(value)?.atZone(MalaysiaZone)?.format(DateTimeFmt) ?: value

private fun formatTimeShort(value: String): String =
    parseInstant(value)?.atZone(MalaysiaZone)?.format(TimeOnlyFmt) ?: value

@Composable
private fun EditTemperatureLimitsDialog(
    storageId: Long,
    storageName: String,
    currentMin: Double,
    currentMax: Double,
    isSaving: Boolean,
    saveError: String?,
    onClearSaveError: () -> Unit,
    onDismiss: () -> Unit,
    onSave: (Double, Double) -> Unit
) {
    // Keyed only on storageId so 20s background polls never wipe what Admin is typing
    var minInput by rememberSaveable(storageId) { mutableStateOf(currentMin.toString()) }
    var maxInput by rememberSaveable(storageId) { mutableStateOf(currentMax.toString()) }

    val minValue = minInput.trim().replace(',', '.').toDoubleOrNull()
    val maxValue = maxInput.trim().replace(',', '.').toDoubleOrNull()

    val validationMessage = when {
        minValue == null || maxValue == null || !minValue.isFinite() || !maxValue.isFinite() ->
            "Enter valid numbers for both minimum and maximum."
        minValue < MIN_SENSOR_TEMP_C ->
            "Minimum temperature cannot be below -55°C (DS18B20 range)."
        maxValue > MAX_SENSOR_TEMP_C ->
            "Maximum temperature cannot exceed 125°C (DS18B20 range)."
        minValue >= maxValue ->
            "Minimum temperature must be lower than maximum temperature."
        else -> null
    }
    val isValid = validationMessage == null

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = Navy,
        unfocusedBorderColor = CardBorder,
        focusedLabelColor = Navy,
        unfocusedLabelColor = TextMuted,
        focusedContainerColor = Color.White,
        unfocusedContainerColor = Color.White,
        disabledContainerColor = Color(0xFFF8FAFC),
        cursorColor = Navy
    )

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        containerColor = Color.White,
        shape = RoundedCornerShape(20.dp),
        title = {
            Text(
                text = "Adjust Temperature Limits",
                color = TextDark,
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Set the allowed temperature range for $storageName (-55°C to 125°C). Negative values (e.g. -18) are supported.",
                    color = TextMuted,
                    fontSize = 13.sp
                )

                // KeyboardType.Text ensures minus (-) key is accessible on all Android keyboards
                OutlinedTextField(
                    value = minInput,
                    onValueChange = {
                        minInput = it
                        if (saveError != null) onClearSaveError()
                    },
                    label = { Text("Minimum Temperature (°C)") },
                    singleLine = true,
                    enabled = !isSaving,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                    shape = FieldShape,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = maxInput,
                    onValueChange = {
                        maxInput = it
                        if (saveError != null) onClearSaveError()
                    },
                    label = { Text("Maximum Temperature (°C)") },
                    singleLine = true,
                    enabled = !isSaving,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                    shape = FieldShape,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )

                if (validationMessage != null) {
                    Text(
                        text = validationMessage,
                        color = AlertRedDark,
                        fontSize = 12.sp
                    )
                }

                if (!saveError.isNullOrBlank()) {
                    Surface(
                        shape = FieldShape,
                        color = AlertRedBg,
                        border = BorderStroke(1.dp, AlertRedBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = saveError,
                            color = AlertRedDark,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = isValid && !isSaving,
                shape = FieldShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Navy,
                    contentColor = Color.White
                ),
                onClick = {
                    if (isValid && minValue != null && maxValue != null) {
                        onSave(minValue, maxValue)
                    }
                }
            ) {
                if (isSaving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = Color.White
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Saving…", fontWeight = FontWeight.SemiBold)
                } else {
                    Text("Save Limits", fontWeight = FontWeight.SemiBold)
                }
            }
        },
        dismissButton = {
            TextButton(
                enabled = !isSaving,
                onClick = onDismiss
            ) {
                Text("Cancel", color = TextMuted, fontWeight = FontWeight.SemiBold)
            }
        }
    )
}

@Composable
private fun SensorConnectionIndicator(
    lastReadingAt: String?,
    serverNow: Instant,
    serverReachable: Boolean,
    isLoading: Boolean = false
) {
    val lastReading = lastReadingAt?.let { parseInstant(it) }
    val secondsSinceReading = lastReading?.let {
        Duration.between(it, serverNow).seconds
    }
    val connected = serverReachable &&
        secondsSinceReading != null &&
        secondsSinceReading in -120L..180L
    val statusColor = when {
        isLoading || !serverReachable -> ChartAxisText
        connected -> NormalGreen
        else -> AlertRed
    }
    val statusLabel = when {
        isLoading -> "Checking sensor"
        !serverReachable -> "Can't reach server"
        connected -> "ESP32 Connected"
        else -> "ESP32 Offline"
    }

    Surface(
        modifier = Modifier.semantics {
            contentDescription = "Sensor status: $statusLabel"
        },
        color = statusColor.copy(alpha = 0.12f),
        shape = RoundedCornerShape(50.dp)
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 38.dp)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(statusColor, CircleShape)
            )
            Text(
                text = statusLabel,
                color = statusColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun AlertsStatusButton(
    alertCount: Int?,
    isLoading: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val showGrey = isLoading || alertCount == null
    val hasAlerts = (alertCount ?: 0) > 0
    val accent = when {
        showGrey -> ChartAxisText
        hasAlerts -> AlertRed
        else -> NormalGreen
    }
    val label = when {
        isLoading -> "Loading alerts"
        alertCount == null -> "Alerts"
        alertCount == 0 -> "No Alerts"
        alertCount == 1 -> "1 Alert"
        else -> "$alertCount Alerts"
    }

    Surface(
        onClick = onClick,
        modifier = modifier
            .heightIn(min = 44.dp)
            .semantics {
                contentDescription = "Open temperature alerts: $label"
            },
        color = accent.copy(alpha = 0.12f),
        shape = RoundedCornerShape(50.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(accent, CircleShape)
            )
            Text(
                text = label,
                color = accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
            Text(text = "→", color = accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
