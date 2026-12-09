package com.csiss.inventory.data

import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.math.BigDecimal

@Serializable
internal data class ReorderOption(
    val id: Long,
    val name: String,
    val unit: String? = null,
    val active: Boolean = true,
    val previousSupplierIds: List<Long> = emptyList()
)

@Serializable
internal data class ReorderReceipt(
    val movementId: Long,
    val batchId: Long,
    val batchCode: String = "",
    val productId: Long,
    val supplierId: Long,
    val quantity: Double,
    val referenceCode: String? = null,
    val recordedAt: String = ""
)

@Serializable
internal data class ReorderOptions(
    val role: String,
    val userId: String,
    val products: List<ReorderOption> = emptyList(),
    val suppliers: List<ReorderOption> = emptyList(),
    val receipts: List<ReorderReceipt> = emptyList()
)

@Serializable
internal data class ReorderHistory(
    val id: Long,
    val status: String,
    val note: String = "",
    @SerialName("changed_at") val changedAt: String = ""
)

@Serializable
internal data class Reorder(
    val id: Long,
    @SerialName("product_id") val productId: Long,
    @SerialName("supplier_id") val supplierId: Long,
    val quantity: Double,
    @SerialName("expected_delivery") val date: String? = null,
    val reference: String = "",
    val notes: String = "",
    val status: String,
    @SerialName("created_by") val createdBy: String = "",
    @SerialName("receipt_id") val receiptId: Long? = null,
    @SerialName("released_to_supplier") val releasedToSupplier: Boolean = true,
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("created_by_role") val createdByRole: String? = null,
    @SerialName("additional_reason") val additionalReason: String = "",
    val priority: String = "NORMAL"
)

@Serializable
private data class ReorderRequester(val name: String? = null)

internal class ReorderRepository {
    private val client = SupabaseClientProvider.client

    suspend fun options(): ReorderOptions = withContext(Dispatchers.IO) {
        client.postgrest.rpc("reorder_options").decodeAs()
    }

    suspend fun requests(): List<Reorder> = withContext(Dispatchers.IO) {
        client.from("reorders")
            .select {
                order("id", Order.DESCENDING)
            }
            .decodeList()
    }

    suspend fun requesterName(id: Long): String? = withContext(Dispatchers.IO) {
        client.postgrest.rpc("reorder_requester", buildJsonObject {
            put("p_reorder_id", JsonPrimitive(id))
        }).decodeAs<ReorderRequester>().name
    }

    suspend fun history(id: Long): List<ReorderHistory> = withContext(Dispatchers.IO) {
        client.from("reorder_history")
            .select {
                filter { eq("reorder_id", id) }
                order("id", Order.DESCENDING)
            }
            .decodeList()
    }

    suspend fun save(
        requestId: Long?,
        product: Long,
        supplier: Long,
        quantity: BigDecimal,
        priority: String,
        additionalReason: String,
        expectedDelivery: String?,
        reference: String,
        notes: String
    ): Long = withContext(Dispatchers.IO) {
        val plainQuantity = quantity.stripTrailingZeros().toPlainString()
        client.postgrest.rpc("reorder_save_v2", buildJsonObject {
            put("p_id", requestId?.let { JsonPrimitive(it) } ?: JsonNull)
            put("p_product", JsonPrimitive(product))
            put("p_supplier", JsonPrimitive(supplier))
            put("p_quantity", JsonPrimitive(plainQuantity))
            put("p_priority", JsonPrimitive(priority))
            put("p_reason", JsonPrimitive(additionalReason))
            put("p_date", expectedDelivery?.takeIf { it.isNotBlank() }?.let { JsonPrimitive(it) } ?: JsonNull)
            put("p_reference", JsonPrimitive(reference))
            put("p_notes", JsonPrimitive(notes))
        }).decodeAs()
    }

    suspend fun transition(id: Long, status: String, note: String, receipt: Long?) =
        withContext(Dispatchers.IO) {
            client.postgrest.rpc("reorder_transition", buildJsonObject {
                put("p_id", JsonPrimitive(id))
                put("p_status", JsonPrimitive(status))
                put("p_note", JsonPrimitive(note))
                put("p_receipt", receipt?.let { JsonPrimitive(it) } ?: JsonNull)
            })
            Unit
        }
}
