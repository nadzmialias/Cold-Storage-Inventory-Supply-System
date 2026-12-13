package com.csiss.inventory.data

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
import java.time.LocalDate
import java.time.ZoneId

private val StockMalaysiaZone: ZoneId = ZoneId.of("Asia/Kuala_Lumpur")

// =====================================
// 1. MASTER & BATCH MODELS
// =====================================

@Serializable
data class ProductItem(
    @SerialName("product_id")
    val productId: Long,

    @SerialName("product_code")
    val productCode: String,

    @SerialName("product_name")
    val productName: String,

    val category: String,
    val unit: String = "units",

    @SerialName("min_stock_level")
    val minStockLevel: Double = 0.0,

    @SerialName("is_active")
    val isActive: Boolean = true
)

@Serializable
data class SupplierItem(
    @SerialName("supplier_id")
    val supplierId: Long,

    @SerialName("supplier_name")
    val supplierName: String,

    @SerialName("is_active")
    val isActive: Boolean = true
)

@Serializable
data class InventoryBatch(
    @SerialName("batch_id")
    val batchId: Long,

    @SerialName("product_id")
    val productId: Long,

    @SerialName("supplier_id")
    val supplierId: Long? = null,

    @SerialName("storage_id")
    val storageId: Long? = null,

    @SerialName("batch_code")
    val batchCode: String,

    @SerialName("quantity_remaining")
    val quantityRemaining: Double,

    @SerialName("expiry_date")
    val expiryDate: String,

    @SerialName("received_at")
    val receivedAt: String? = null
)

@Serializable
data class TransactionProductInfo(
    @SerialName("product_name")
    val productName: String? = null,

    val unit: String? = null
)

@Serializable
data class TransactionBatchInfo(
    @SerialName("batch_code")
    val batchCode: String? = null,

    val products: TransactionProductInfo? = null
)

@Serializable
data class StockTransaction(
    @SerialName("movement_id")
    val movementId: Long,

    @SerialName("batch_id")
    val batchId: Long,

    @SerialName("user_id")
    val userId: String? = null,

    @SerialName("transaction_type")
    val transactionType: String,

    val reason: String? = null,
    val quantity: Double,

    @SerialName("reference_code")
    val referenceCode: String? = null,

    val notes: String? = null,

    @SerialName("recorded_at")
    val recordedAt: String,

    @SerialName("inventory_batches")
    val batchInfo: TransactionBatchInfo? = null
)

// =====================================
// 2. UI SNAPSHOT MODEL
// =====================================

data class EnrichedBatch(
    val batch: InventoryBatch,
    val product: ProductItem?,
    val storage: StorageArea?,
    val supplier: SupplierItem?,
    val productTotalRemaining: Double = batch.quantityRemaining,
    val isLowStock: Boolean = product != null && productTotalRemaining <= product.minStockLevel,
    val isExpiringSoon: Boolean = computeExpiringSoon(batch.expiryDate),
    val isExpired: Boolean = computeExpired(batch.expiryDate)
)

private fun computeExpiringSoon(expiryDate: String, today: LocalDate = LocalDate.now(StockMalaysiaZone)): Boolean =
    runCatching {
        val exp = LocalDate.parse(expiryDate.trim())
        !exp.isAfter(today.plusDays(7))
    }.getOrDefault(false)

private fun computeExpired(expiryDate: String, today: LocalDate = LocalDate.now(StockMalaysiaZone)): Boolean =
    runCatching {
        LocalDate.parse(expiryDate.trim()).isBefore(today)
    }.getOrDefault(false)

data class StockSnapshot(
    val batches: List<EnrichedBatch>,
    val transactions: List<StockTransaction>,
    val products: List<ProductItem>,
    val storageAreas: List<StorageArea>,
    val suppliers: List<SupplierItem>
)

// =====================================
// 3. STOCK REPOSITORY
// =====================================

class StockRepository {

    private val client
        get() = SupabaseClientProvider.client

    suspend fun loadLive(): StockSnapshot = withContext(Dispatchers.IO) {
        coroutineScope {
            val productsDeferred = async {
                client.from("products")
                    .select(
                        columns = Columns.raw(
                            "product_id,product_code,product_name,category,unit,min_stock_level,is_active"
                        )
                    ) {
                        filter { eq("is_active", true) }
                        order("product_name", Order.ASCENDING)
                    }
                    .decodeList<ProductItem>()
            }

            val storagesDeferred = async {
                client.from("storage_areas")
                    .select(
                        columns = Columns.raw(
                            "storage_id,storage_name,min_temperature,max_temperature"
                        )
                    ) {
                        filter { eq("is_active", true) }
                        order("storage_id", Order.ASCENDING)
                    }
                    .decodeList<StorageArea>()
            }

            val suppliersDeferred = async {
                client.from("suppliers")
                    .select(
                        columns = Columns.raw(
                            "supplier_id,supplier_name,is_active"
                        )
                    ) {
                        filter { eq("is_active", true) }
                        order("supplier_name", Order.ASCENDING)
                    }
                    .decodeList<SupplierItem>()
            }

            val batchesDeferred = async {
                client.from("inventory_batches")
                    .select(
                        columns = Columns.raw(
                            "batch_id,product_id,supplier_id,storage_id,batch_code," +
                                "quantity_remaining,expiry_date,received_at"
                        )
                    ) {
                        filter { gt("quantity_remaining", 0.0) }
                        order("expiry_date", Order.ASCENDING)
                    }
                    .decodeList<InventoryBatch>()
            }

            val transactionsDeferred = async {
                client.from("stock_transactions")
                    .select(
                        columns = Columns.raw(
                            "movement_id,batch_id,user_id,transaction_type,reason," +
                                "quantity,reference_code,notes,recorded_at," +
                                "inventory_batches(batch_code,products(product_name,unit))"
                        )
                    ) {
                        order("recorded_at", Order.DESCENDING)
                        limit(50)
                    }
                    .decodeList<StockTransaction>()
            }

            val products = productsDeferred.await()
            val storages = storagesDeferred.await()
            val suppliers = suppliersDeferred.await()
            val rawBatches = batchesDeferred.await()
            val transactions = transactionsDeferred.await()

            val productMap = products.associateBy { it.productId }
            val storageMap = storages.associateBy { it.storageId }
            val supplierMap = suppliers.associateBy { it.supplierId }
            val totalQtyByProduct = rawBatches
                .groupBy { it.productId }
                .mapValues { (_, list) -> list.sumOf { it.quantityRemaining } }
            val today = LocalDate.now(StockMalaysiaZone)

            val enriched = rawBatches.map { batch ->
                val product = productMap[batch.productId]
                val totalRemaining = totalQtyByProduct[batch.productId] ?: batch.quantityRemaining
                EnrichedBatch(
                    batch = batch,
                    product = product,
                    storage = batch.storageId?.let { storageMap[it] },
                    supplier = batch.supplierId?.let { supplierMap[it] },
                    productTotalRemaining = totalRemaining,
                    isLowStock = product != null && totalRemaining <= product.minStockLevel,
                    isExpiringSoon = computeExpiringSoon(batch.expiryDate, today),
                    isExpired = computeExpired(batch.expiryDate, today)
                )
            }

            StockSnapshot(
                batches = enriched,
                transactions = transactions,
                products = products,
                storageAreas = storages,
                suppliers = suppliers
            )
        }
    }

    /**
     * STOCK IN: Atomically creates an inventory_batches row and logs an 'IN' PURCHASE_RECEIPT
     * transaction via the Postgres RPC `stock_receive_batch`.
     */
    suspend fun receiveStockBatch(
        productId: Long,
        supplierId: Long?,
        storageId: Long,
        batchCode: String,
        quantity: Double,
        expiryDate: String,
        referenceCode: String?,
        notes: String?

    ): StockTransaction = withContext(Dispatchers.IO) {
        require(quantity.isFinite() && quantity > 0.0) { "Quantity must be greater than zero." }
        val trimmedCode = batchCode.trim()
        require(trimmedCode.isNotEmpty() && trimmedCode.length <= 50) { "Batch code must be 1–50 characters." }
        val parsedDate = runCatching { LocalDate.parse(expiryDate.trim()) }
            .getOrElse { throw IllegalArgumentException("Expiry date must be YYYY-MM-DD.") }

        client.postgrest.rpc(
            function = "stock_receive_batch",
            parameters = buildJsonObject {
                put("p_product_id", JsonPrimitive(productId))
                if (supplierId != null) put("p_supplier_id", JsonPrimitive(supplierId)) else put("p_supplier_id", JsonNull)
                put("p_storage_id", JsonPrimitive(storageId))
                put("p_batch_code", JsonPrimitive(trimmedCode))
                put("p_quantity", JsonPrimitive(quantity))
                put("p_expiry_date", JsonPrimitive(parsedDate.toString()))
                val ref = referenceCode?.trim()?.ifBlank { null }
                if (ref != null) put("p_reference_code", JsonPrimitive(ref)) else put("p_reference_code", JsonNull)
                val note = notes?.trim()?.ifBlank { null }
                if (note != null) put("p_notes", JsonPrimitive(note)) else put("p_notes", JsonNull)
            }
        ).decodeAs<StockTransaction>()
    }

    /**
     * STOCK OUT / DISPOSAL / ADJUSTMENT: Atomically locks the batch row (`FOR UPDATE`),
     * updates quantity_remaining, and records the valid 'IN'/'OUT' audit transaction via RPC.
     */
    suspend fun recordStockMovement(
        batchId: Long,
        currentRemaining: Double,
        mode: String, // "OUT", "DISPOSAL", "ADJUSTMENT"
        reason: String,
        quantity: Double,
        referenceCode: String?,
        notes: String?
    ): StockTransaction = withContext(Dispatchers.IO) {
        require(quantity.isFinite()) { "Enter a valid quantity." }

        if (mode == "ADJUSTMENT") {
            require(quantity >= 0.0) { "Adjusted quantity must be zero or greater." }
            require(quantity != currentRemaining) { "New quantity matches the current batch quantity." }
        } else {
            require(quantity > 0.0) { "Quantity must be greater than zero." }
            require(quantity <= currentRemaining) { "Insufficient stock. Remaining: $currentRemaining" }
        }

        client.postgrest.rpc(
            function = "stock_record_movement",
            parameters = buildJsonObject {
                put("p_batch_id", JsonPrimitive(batchId))
                put("p_mode", JsonPrimitive(mode))
                put("p_reason", JsonPrimitive(reason))
                put("p_quantity", JsonPrimitive(quantity))
                val ref = referenceCode?.trim()?.ifBlank { null }
                if (ref != null) put("p_reference_code", JsonPrimitive(ref)) else put("p_reference_code", JsonNull)
                val note = notes?.trim()?.ifBlank { null }
                if (note != null) put("p_notes", JsonPrimitive(note)) else put("p_notes", JsonNull)
            }
        ).decodeAs<StockTransaction>()
    }
}
