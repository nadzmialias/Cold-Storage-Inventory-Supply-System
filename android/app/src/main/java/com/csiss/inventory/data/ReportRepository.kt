package com.csiss.inventory.data

import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class ReportType(
    val dbValue: String,
    val label: String,
    val shortLabel: String,
    val description: String,
    val supportsDateRange: Boolean
) {
    INVENTORY(
        dbValue = "INVENTORY",
        label = "Inventory Summary",
        shortLabel = "Inventory",
        description = "Current product catalogue, available quantities, and stock status",
        supportsDateRange = false
    ),
    STOCK_MOVEMENT(
        dbValue = "STOCK_MOVEMENT",
        label = "Stock Movement",
        shortLabel = "Stock",
        description = "Stock in and stock out transactions with reference codes and reasons",
        supportsDateRange = true
    ),
    EXPIRY(
        dbValue = "EXPIRY",
        label = "Expiry Tracking",
        shortLabel = "Expiry",
        description = "Active batches ordered by expiry date, highlighting near-expiry and expired stock",
        supportsDateRange = false
    ),
    SUPPLIER(
        dbValue = "SUPPLIER",
        label = "Supplier Directory",
        shortLabel = "Supplier",
        description = "Registered suppliers, contacts, and active or inactive status",
        supportsDateRange = false
    ),
    TEMPERATURE(
        dbValue = "TEMPERATURE",
        label = "Temperature Logs",
        shortLabel = "Temp",
        description = "Cold storage readings, min/max compliance, and out-of-range events",
        supportsDateRange = true
    );

    companion object {
        fun fromDb(value: String): ReportType =
            entries.firstOrNull { it.dbValue.equals(value, ignoreCase = true) } ?: INVENTORY
    }
}

enum class ReportFormat(
    val dbValue: String,
    val label: String,
    val mimeType: String,
    val extension: String
) {
    PDF("PDF", "PDF", "application/pdf", "pdf"),
    CSV("CSV", "CSV", "text/csv", "csv");

    companion object {
        fun fromDb(value: String): ReportFormat =
            entries.firstOrNull { it.dbValue.equals(value, ignoreCase = true) } ?: PDF
    }
}

@Serializable
data class ReportRecord(
    @SerialName("report_id") val reportId: Long,
    @SerialName("report_name") val reportName: String,
    @SerialName("report_type") val reportType: String,
    @SerialName("start_date") val startDate: String? = null,
    @SerialName("end_date") val endDate: String? = null,
    @SerialName("file_format") val fileFormat: String,
    @SerialName("generated_by") val generatedBy: String,
    @SerialName("generated_by_name") val generatedByName: String? = null,
    @SerialName("generated_at") val generatedAt: String
)

@Serializable
private data class NewReportInsert(
    @SerialName("report_name") val reportName: String,
    @SerialName("report_type") val reportType: String,
    @SerialName("start_date") val startDate: String? = null,
    @SerialName("end_date") val endDate: String? = null,
    @SerialName("file_format") val fileFormat: String,
    @SerialName("generated_by") val generatedBy: String
)

@Serializable
private data class ReportProductRow(
    @SerialName("product_id") val productId: Long,
    @SerialName("product_code") val productCode: String = "",
    @SerialName("product_name") val productName: String,
    val category: String = "",
    val unit: String = "",
    @SerialName("min_stock_level") val minStockLevel: Double = 0.0,
    @SerialName("is_active") val isActive: Boolean = true
)

@Serializable
private data class ReportBatchRow(
    @SerialName("batch_id") val batchId: Long,
    @SerialName("product_id") val productId: Long,
    @SerialName("storage_id") val storageId: Long,
    @SerialName("batch_code") val batchCode: String,
    @SerialName("quantity_remaining") val quantityRemaining: Double = 0.0,
    @SerialName("expiry_date") val expiryDate: String
)

@Serializable
private data class ReportMovementRow(
    @SerialName("movement_id") val movementId: Long,
    @SerialName("batch_id") val batchId: Long,
    @SerialName("transaction_type") val transactionType: String,
    val reason: String = "",
    val quantity: Double = 0.0,
    @SerialName("reference_code") val referenceCode: String? = null,
    @SerialName("recorded_at") val recordedAt: String
)

@Serializable
private data class ReportSupplierRow(
    @SerialName("supplier_id") val supplierId: Long,
    @SerialName("supplier_name") val supplierName: String,
    @SerialName("contact_person") val contactPerson: String? = null,
    val phone: String? = null,
    val email: String? = null,
    @SerialName("is_active") val isActive: Boolean = true
)

@Serializable
private data class ReportStorageRow(
    @SerialName("storage_id") val storageId: Long,
    @SerialName("storage_name") val storageName: String,
    @SerialName("min_temperature") val minTemperature: Double = 0.0,
    @SerialName("max_temperature") val maxTemperature: Double = 0.0
)

@Serializable
private data class ReportTempLogRow(
    @SerialName("log_id") val logId: Long,
    @SerialName("storage_id") val storageId: Long,
    val temperature: Double,
    @SerialName("min_limit_at_reading") val minLimit: Double,
    @SerialName("max_limit_at_reading") val maxLimit: Double,
    @SerialName("recorded_at") val recordedAt: String
)

@Serializable
private data class TemperatureReportSummary(
    @SerialName("total_readings") val totalReadings: Long = 0,
    @SerialName("avg_temp") val avgTemp: Double? = null,
    @SerialName("min_temp") val minTemp: Double? = null,
    @SerialName("max_temp") val maxTemp: Double? = null,
    @SerialName("abnormal_count") val abnormalCount: Long = 0
)

@Serializable
private data class StockMovementReportSummary(
    @SerialName("total_movements") val totalMovements: Long = 0,
    @SerialName("in_count") val inCount: Long = 0,
    @SerialName("out_count") val outCount: Long = 0
)

data class GeneratedReportData(
    val reportName: String,
    val type: ReportType,
    val dateRangeLabel: String,
    val generatedAtLabel: String,
    val summaryMetrics: List<Pair<String, String>>,
    val headers: List<String>,
    val columnWeights: List<Float>,
    val rows: List<List<String>>,
    val truncationNotice: String? = null
)

class ReportRepository {

    companion object {
        private const val PAGE_SIZE = 1000
        private const val EXPORT_DETAIL_ROW_CAP = 2000
        private const val CATALOG_ROW_CAP = 10000
        private val MalaysiaZone: ZoneId = ZoneId.of("Asia/Kuala_Lumpur")
    }

    private val client
        get() = SupabaseClientProvider.client

    private val displayTimeFormatter =
        DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm", Locale.ENGLISH)
    private val displayDateFormatter =
        DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH)
    private val rowTimeFormatter =
        DateTimeFormatter.ofPattern("dd MMM, HH:mm", Locale.ENGLISH)

    suspend fun loadReportHistory(limit: Int = 100): List<ReportRecord> = withContext(Dispatchers.IO) {
        client.postgrest
            .rpc(
                "reports_list_history",
                buildJsonObject {
                    put("p_limit", JsonPrimitive(limit))
                }
            )
            .decodeList<ReportRecord>()
    }

    suspend fun buildReportData(
        type: ReportType,
        startDate: LocalDate?,
        endDate: LocalDate?
    ): GeneratedReportData = withContext(Dispatchers.IO) {
        val now = OffsetDateTime.now(MalaysiaZone)
        val generatedAtLabel = "${now.format(displayTimeFormatter)} MYT"
        val dateRangeLabel = if (startDate != null && endDate != null) {
            "${startDate.format(displayDateFormatter)} – ${endDate.format(displayDateFormatter)}"
        } else {
            "All Dates (Snapshot)"
        }
        val reportName = buildReportName(type, startDate, endDate, now.toLocalDate())

        when (type) {
            ReportType.INVENTORY -> buildInventoryReport(reportName, dateRangeLabel, generatedAtLabel)
            ReportType.STOCK_MOVEMENT -> buildStockMovementReport(
                reportName, dateRangeLabel, generatedAtLabel, startDate, endDate
            )
            ReportType.EXPIRY -> buildExpiryReport(reportName, dateRangeLabel, generatedAtLabel)
            ReportType.SUPPLIER -> buildSupplierReport(reportName, dateRangeLabel, generatedAtLabel)
            ReportType.TEMPERATURE -> buildTemperatureReport(
                reportName, dateRangeLabel, generatedAtLabel, startDate, endDate
            )
        }
    }

    suspend fun saveReportRecord(
        reportName: String,
        type: ReportType,
        startDate: LocalDate?,
        endDate: LocalDate?,
        format: ReportFormat
    ): ReportRecord = withContext(Dispatchers.IO) {
        val userId = client.auth.currentUserOrNull()?.id
            ?: error("Please sign in again to save report history.")

        val validRange = startDate != null && endDate != null
        val payload = NewReportInsert(
            reportName = reportName.take(150),
            reportType = type.dbValue,
            startDate = if (validRange) startDate.toString() else null,
            endDate = if (validRange) endDate.toString() else null,
            fileFormat = format.dbValue,
            generatedBy = userId
        )

        val inserted = client.from("reports")
            .insert(payload) {
                select(
                    columns = Columns.raw(
                        "report_id,report_name,report_type,start_date,end_date,file_format,generated_by,generated_at"
                    )
                )
            }
            .decodeSingle<ReportRecord>()

        // Resolve author display name cleanly via history RPC if available
        try {
            loadReportHistory(limit = 5).firstOrNull { it.reportId == inserted.reportId } ?: inserted
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            inserted
        }
    }

    private suspend fun <T> fetchPaged(
        maxRows: Int,
        fetchPage: suspend (from: Long, to: Long) -> List<T>
    ): List<T> {
        val results = mutableListOf<T>()
        var offset = 0L
        while (results.size < maxRows) {
            val remaining = maxRows - results.size
            val chunk = minOf(PAGE_SIZE, remaining)
            val batch = fetchPage(offset, offset + chunk - 1L)
            results.addAll(batch)
            if (batch.size < chunk) break
            offset += batch.size
        }
        return results
    }

    private suspend fun buildInventoryReport(
        reportName: String,
        dateRangeLabel: String,
        generatedAtLabel: String
    ): GeneratedReportData = coroutineScope {
        val productsDeferred = async {
            fetchPaged(CATALOG_ROW_CAP) { from, to ->
                client.from("products")
                    .select(
                        Columns.raw("product_id,product_code,product_name,category,unit,min_stock_level,is_active")
                    ) {
                        order("product_name", Order.ASCENDING)
                        range(from, to)
                    }
                    .decodeList<ReportProductRow>()
            }
        }
        val batchesDeferred = async {
            fetchPaged(CATALOG_ROW_CAP) { from, to ->
                client.from("inventory_batches")
                    .select(Columns.raw("batch_id,product_id,storage_id,batch_code,quantity_remaining,expiry_date")) {
                        filter { gt("quantity_remaining", 0) }
                        order("batch_id", Order.ASCENDING)
                        range(from, to)
                    }
                    .decodeList<ReportBatchRow>()
            }
        }

        val products = productsDeferred.await().filter { it.isActive }
        val batches = batchesDeferred.await()
        val qtyByProduct = batches.groupBy { it.productId }
            .mapValues { (_, list) -> list.sumOf { it.quantityRemaining } }

        var lowCount = 0
        var outCount = 0
        val rows = products.map { p ->
            val available = qtyByProduct[p.productId] ?: 0.0
            val status = when {
                available <= 0.0 -> {
                    outCount++
                    "Out of Stock"
                }
                available <= p.minStockLevel -> {
                    lowCount++
                    "Low Stock"
                }
                else -> "In Stock"
            }
            listOf(
                p.productCode.ifBlank { "PRD-${p.productId}" },
                p.productName,
                p.category.ifBlank { "—" },
                "${formatQty(available)} ${p.unit}".trim(),
                "${formatQty(p.minStockLevel)} ${p.unit}".trim(),
                status
            )
        }

        GeneratedReportData(
            reportName = reportName,
            type = ReportType.INVENTORY,
            dateRangeLabel = dateRangeLabel,
            generatedAtLabel = generatedAtLabel,
            summaryMetrics = listOf(
                "Active Products" to products.size.toString(),
                "Low Stock" to lowCount.toString(),
                "Out of Stock" to outCount.toString()
            ),
            headers = listOf("Code", "Product", "Category", "Available", "Min Level", "Status"),
            columnWeights = listOf(1.1f, 2.1f, 1.3f, 1.2f, 1.1f, 1.2f),
            rows = rows
        )
    }

    private suspend fun buildStockMovementReport(
        reportName: String,
        dateRangeLabel: String,
        generatedAtLabel: String,
        startDate: LocalDate?,
        endDate: LocalDate?
    ): GeneratedReportData = coroutineScope {
        val startIso = startDate?.atStartOfDay(MalaysiaZone)?.toOffsetDateTime()?.toString()
        val endExclusiveIso = endDate?.plusDays(1)?.atStartOfDay(MalaysiaZone)?.toOffsetDateTime()?.toString()

        val summaryDeferred = async {
            client.postgrest
                .rpc(
                    "reports_stock_movement_summary",
                    buildJsonObject {
                        put("p_start_at", startIso?.let { JsonPrimitive(it) } ?: JsonNull)
                        put("p_end_at", endExclusiveIso?.let { JsonPrimitive(it) } ?: JsonNull)
                    }
                )
                .decodeAs<StockMovementReportSummary>()
        }

        val movementsDeferred = async {
            fetchPaged(EXPORT_DETAIL_ROW_CAP) { from, to ->
                client.from("stock_transactions")
                    .select(
                        Columns.raw("movement_id,batch_id,transaction_type,reason,quantity,reference_code,recorded_at")
                    ) {
                        filter {
                            if (startIso != null) gte("recorded_at", startIso)
                            if (endExclusiveIso != null) lt("recorded_at", endExclusiveIso)
                        }
                        order("recorded_at", Order.DESCENDING)
                        order("movement_id", Order.DESCENDING)
                        range(from, to)
                    }
                    .decodeList<ReportMovementRow>()
            }
        }
        val productsDeferred = async {
            fetchPaged(CATALOG_ROW_CAP) { from, to ->
                client.from("products")
                    .select(Columns.raw("product_id,product_code,product_name,category,unit,min_stock_level,is_active")) {
                        order("product_id", Order.ASCENDING)
                        range(from, to)
                    }
                    .decodeList<ReportProductRow>()
            }
        }

        val summary = summaryDeferred.await()
        val movements = movementsDeferred.await()
        val neededBatchIds = movements.map { it.batchId }.distinct()
        val batches = mutableListOf<ReportBatchRow>()
        for (chunk in neededBatchIds.chunked(200)) {
            val part = client.from("inventory_batches")
                .select(Columns.raw("batch_id,product_id,storage_id,batch_code,quantity_remaining,expiry_date")) {
                    filter { isIn("batch_id", chunk) }
                }
                .decodeList<ReportBatchRow>()
            batches.addAll(part)
        }
        val batchMap = batches.associateBy { it.batchId }
        val productMap = productsDeferred.await().associateBy { it.productId }

        val rows = movements.map { m ->
            val batch = batchMap[m.batchId]
            val product = batch?.let { productMap[it.productId] }
            val qtyUnit = product?.unit?.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
            listOf(
                formatTimestamp(m.recordedAt),
                m.transactionType,
                product?.productName ?: "Batch #${m.batchId}",
                batch?.batchCode ?: "#${m.batchId}",
                "${formatQty(m.quantity)}$qtyUnit",
                m.referenceCode.orEmpty().trim().ifBlank { "—" },
                m.reason.replace('_', ' ').ifBlank { "—" }
            )
        }

        val truncationNotice = if (summary.totalMovements > movements.size) {
            "Showing latest ${movements.size} of ${summary.totalMovements} movements. Summary metrics cover all ${summary.totalMovements} records."
        } else {
            null
        }

        GeneratedReportData(
            reportName = reportName,
            type = ReportType.STOCK_MOVEMENT,
            dateRangeLabel = dateRangeLabel,
            generatedAtLabel = generatedAtLabel,
            summaryMetrics = listOf(
                "Total Movements" to summary.totalMovements.toString(),
                "Stock In" to summary.inCount.toString(),
                "Stock Out" to summary.outCount.toString()
            ),
            headers = listOf("Date", "Type", "Product", "Batch", "Qty", "Reference", "Reason"),
            columnWeights = listOf(1.35f, 0.55f, 1.6f, 1.15f, 0.8f, 1.15f, 1.3f),
            rows = rows,
            truncationNotice = truncationNotice
        )
    }

    private suspend fun buildExpiryReport(
        reportName: String,
        dateRangeLabel: String,
        generatedAtLabel: String
    ): GeneratedReportData = coroutineScope {
        val batchesDeferred = async {
            fetchPaged(CATALOG_ROW_CAP) { from, to ->
                client.from("inventory_batches")
                    .select(Columns.raw("batch_id,product_id,storage_id,batch_code,quantity_remaining,expiry_date")) {
                        filter { gt("quantity_remaining", 0) }
                        order("expiry_date", Order.ASCENDING)
                        order("batch_id", Order.ASCENDING)
                        range(from, to)
                    }
                    .decodeList<ReportBatchRow>()
            }
        }
        val productsDeferred = async {
            fetchPaged(CATALOG_ROW_CAP) { from, to ->
                client.from("products")
                    .select(Columns.raw("product_id,product_code,product_name,category,unit,min_stock_level,is_active")) {
                        order("product_id", Order.ASCENDING)
                        range(from, to)
                    }
                    .decodeList<ReportProductRow>()
            }
        }
        val storagesDeferred = async {
            client.from("storage_areas")
                .select(Columns.raw("storage_id,storage_name,min_temperature,max_temperature"))
                .decodeList<ReportStorageRow>()
        }

        val batches = batchesDeferred.await()
        val productMap = productsDeferred.await().associateBy { it.productId }
        val storageMap = storagesDeferred.await().associateBy { it.storageId }
        val today = LocalDate.now(MalaysiaZone)

        var expiredCount = 0
        var nearCount = 0
        val rows = batches.map { b ->
            val product = productMap[b.productId]
            val storage = storageMap[b.storageId]
            val expiry = runCatching { LocalDate.parse(b.expiryDate) }.getOrNull()
            val status = when {
                expiry != null && expiry.isBefore(today) -> {
                    expiredCount++
                    "Expired"
                }
                expiry != null && !expiry.isAfter(today.plusDays(7)) -> {
                    nearCount++
                    "Expiring <=7d"
                }
                else -> "Valid"
            }
            listOf(
                product?.productName ?: "Product #${b.productId}",
                b.batchCode,
                storage?.storageName ?: "Zone #${b.storageId}",
                "${formatQty(b.quantityRemaining)} ${product?.unit.orEmpty()}".trim(),
                expiry?.format(displayDateFormatter) ?: b.expiryDate,
                status
            )
        }

        GeneratedReportData(
            reportName = reportName,
            type = ReportType.EXPIRY,
            dateRangeLabel = dateRangeLabel,
            generatedAtLabel = generatedAtLabel,
            summaryMetrics = listOf(
                "Active Batches" to batches.size.toString(),
                "Expiring <=7d" to nearCount.toString(),
                "Expired" to expiredCount.toString()
            ),
            headers = listOf("Product", "Batch", "Storage", "Remaining", "Expiry Date", "Status"),
            columnWeights = listOf(1.9f, 1.4f, 1.3f, 1.1f, 1.3f, 1.1f),
            rows = rows
        )
    }

    private suspend fun buildSupplierReport(
        reportName: String,
        dateRangeLabel: String,
        generatedAtLabel: String
    ): GeneratedReportData {
        val suppliers = fetchPaged(CATALOG_ROW_CAP) { from, to ->
            client.from("suppliers")
                .select(Columns.raw("supplier_id,supplier_name,contact_person,phone,email,is_active")) {
                    order("supplier_name", Order.ASCENDING)
                    range(from, to)
                }
                .decodeList<ReportSupplierRow>()
        }

        val activeCount = suppliers.count { it.isActive }
        val inactiveCount = suppliers.size - activeCount

        val rows = suppliers.map { s ->
            listOf(
                s.supplierName,
                s.contactPerson.orEmpty().ifBlank { "—" },
                s.phone.orEmpty().ifBlank { "—" },
                s.email.orEmpty().ifBlank { "—" },
                if (s.isActive) "Active" else "Inactive"
            )
        }

        return GeneratedReportData(
            reportName = reportName,
            type = ReportType.SUPPLIER,
            dateRangeLabel = dateRangeLabel,
            generatedAtLabel = generatedAtLabel,
            summaryMetrics = listOf(
                "Total Suppliers" to suppliers.size.toString(),
                "Active" to activeCount.toString(),
                "Inactive" to inactiveCount.toString()
            ),
            headers = listOf("Supplier", "Contact", "Phone", "Email", "Status"),
            columnWeights = listOf(2.0f, 1.5f, 1.3f, 2.2f, 1.0f),
            rows = rows
        )
    }

    private suspend fun buildTemperatureReport(
        reportName: String,
        dateRangeLabel: String,
        generatedAtLabel: String,
        startDate: LocalDate?,
        endDate: LocalDate?
    ): GeneratedReportData = coroutineScope {
        val startIso = startDate?.atStartOfDay(MalaysiaZone)?.toOffsetDateTime()?.toString()
        val endExclusiveIso = endDate?.plusDays(1)?.atStartOfDay(MalaysiaZone)?.toOffsetDateTime()?.toString()

        val summaryDeferred = async {
            client.postgrest
                .rpc(
                    "reports_temperature_summary",
                    buildJsonObject {
                        put("p_start_at", startIso?.let { JsonPrimitive(it) } ?: JsonNull)
                        put("p_end_at", endExclusiveIso?.let { JsonPrimitive(it) } ?: JsonNull)
                    }
                )
                .decodeAs<TemperatureReportSummary>()
        }

        val storagesDeferred = async {
            client.from("storage_areas")
                .select(Columns.raw("storage_id,storage_name,min_temperature,max_temperature"))
                .decodeList<ReportStorageRow>()
        }
        val logsDeferred = async {
            fetchPaged(EXPORT_DETAIL_ROW_CAP) { from, to ->
                client.from("temperature_logs")
                    .select(
                        Columns.raw("log_id,storage_id,temperature,min_limit_at_reading,max_limit_at_reading,recorded_at")
                    ) {
                        filter {
                            if (startIso != null) gte("recorded_at", startIso)
                            if (endExclusiveIso != null) lt("recorded_at", endExclusiveIso)
                        }
                        order("recorded_at", Order.DESCENDING)
                        order("log_id", Order.DESCENDING)
                        range(from, to)
                    }
                    .decodeList<ReportTempLogRow>()
            }
        }

        val summary = summaryDeferred.await()
        val storageMap = storagesDeferred.await().associateBy { it.storageId }
        val logs = logsDeferred.await()

        val avgTemp = summary.avgTemp?.let { String.format(Locale.US, "%.1f°C", it) } ?: "—"
        val minMaxLabel = if (summary.minTemp != null && summary.maxTemp != null) {
            String.format(Locale.US, "%.1f°C / %.1f°C", summary.minTemp, summary.maxTemp)
        } else {
            "—"
        }

        val rows = logs.map { log ->
            val abnormal = log.temperature < log.minLimit || log.temperature > log.maxLimit
            val zoneName = storageMap[log.storageId]?.storageName ?: "Zone #${log.storageId}"
            listOf(
                formatTimestamp(log.recordedAt),
                zoneName,
                String.format(Locale.US, "%.1f°C", log.temperature),
                String.format(Locale.US, "%.1f to %.1f°C", log.minLimit, log.maxLimit),
                if (abnormal) "Abnormal" else "Normal"
            )
        }

        val truncationNotice = if (summary.totalReadings > logs.size) {
            "Showing latest ${logs.size} of ${summary.totalReadings} readings. Summary metrics reflect all ${summary.totalReadings} readings."
        } else {
            null
        }

        GeneratedReportData(
            reportName = reportName,
            type = ReportType.TEMPERATURE,
            dateRangeLabel = dateRangeLabel,
            generatedAtLabel = generatedAtLabel,
            summaryMetrics = listOf(
                "Total Readings" to summary.totalReadings.toString(),
                "Average Temp" to avgTemp,
                "Min / Max" to minMaxLabel,
                "Out of Range" to summary.abnormalCount.toString()
            ),
            headers = listOf("Recorded At (MYT)", "Storage Zone", "Temp", "Allowed Range", "Status"),
            columnWeights = listOf(1.9f, 1.8f, 1.0f, 1.7f, 1.1f),
            rows = rows,
            truncationNotice = truncationNotice
        )
    }

    private fun buildReportName(
        type: ReportType,
        startDate: LocalDate?,
        endDate: LocalDate?,
        today: LocalDate
    ): String {
        val suffix = if (startDate != null && endDate != null) {
            "${startDate}_${endDate}"
        } else {
            today.toString()
        }
        return "${type.label} ($suffix)"
    }

    private fun formatQty(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString()
        else String.format(Locale.US, "%.2f", value)

    private fun formatTimestamp(raw: String): String =
        runCatching {
            OffsetDateTime.parse(raw)
                .atZoneSameInstant(MalaysiaZone)
                .format(rowTimeFormatter)
        }.recoverCatching {
            Instant.parse(raw)
                .atZone(MalaysiaZone)
                .format(rowTimeFormatter)
        }.getOrElse { raw }
}
