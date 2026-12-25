package com.csiss.inventory.data

import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.util.Locale

@Serializable
data class SystemAlertRow(
    @SerialName("alert_id") val alertId: Long = 0,
    @SerialName("product_id") val productId: Long? = null,
    @SerialName("batch_id") val batchId: Long? = null,
    @SerialName("storage_id") val storageId: Long? = null,
    @SerialName("temperature_log_id") val temperatureLogId: Long? = null,
    @SerialName("alert_type") val alertType: String = "",
    @SerialName("title") val title: String = "",
    @SerialName("message") val message: String = "",
    @SerialName("status") val status: String = "OPEN",
    @SerialName("acknowledged_at") val acknowledgedAt: String? = null,
    @SerialName("resolved_at") val resolvedAt: String? = null,
    @SerialName("created_at") val createdAt: String = ""
) {
    val isOpen: Boolean
        get() = status.uppercase(Locale.ROOT) == "OPEN"

    val isResolved: Boolean
        get() = status.uppercase(Locale.ROOT) in setOf("RESOLVED", "DONE", "CLOSED")

    val isAcknowledged: Boolean
        get() = status.uppercase(Locale.ROOT) == "ACKNOWLEDGED"

    val isStockRelated: Boolean
        get() {
            val t = alertType.uppercase(Locale.ROOT)
            return productId != null || batchId != null || t.contains("STOCK") || t.contains("EXPIR")
        }

    val isTempRelated: Boolean
        get() {
            val t = alertType.uppercase(Locale.ROOT)
            return temperatureLogId != null || storageId != null || t.contains("TEMP") || t == "SENSOR_OFFLINE"
        }

    val requiresAckBeforeResolve: Boolean
        get() = alertType.uppercase(Locale.ROOT) == "TEMP_OUT_OF_RANGE" && isOpen
}

class AlertRepository {
    private val db get() = SupabaseClientProvider.client.postgrest

    suspend fun syncAndLoadAlerts(resolvedLimit: Int = 100): List<SystemAlertRow> =
        withContext(Dispatchers.IO) {
            db.rpc(
                "alerts_sync_and_list",
                buildJsonObject {
                    put("p_resolved_limit", JsonPrimitive(resolvedLimit))
                }
            ).decodeList<SystemAlertRow>()
        }

    suspend fun acknowledgeAlert(alertId: Long): SystemAlertRow =
        withContext(Dispatchers.IO) {
            db.rpc(
                "alerts_update_status",
                buildJsonObject {
                    put("p_alert_id", JsonPrimitive(alertId))
                    put("p_action", JsonPrimitive("ACKNOWLEDGE"))
                }
            ).decodeAs<SystemAlertRow>()
        }

    suspend fun resolveAlert(alertId: Long): SystemAlertRow =
        withContext(Dispatchers.IO) {
            db.rpc(
                "alerts_update_status",
                buildJsonObject {
                    put("p_alert_id", JsonPrimitive(alertId))
                    put("p_action", JsonPrimitive("RESOLVE"))
                }
            ).decodeAs<SystemAlertRow>()
        }

    suspend fun acknowledgeAllOpenAlerts(): Int =
        withContext(Dispatchers.IO) {
            db.rpc("alerts_acknowledge_all").decodeAs<Int>()
        }
}
