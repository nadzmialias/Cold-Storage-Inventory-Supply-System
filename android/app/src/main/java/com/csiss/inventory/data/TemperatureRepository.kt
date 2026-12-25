package com.csiss.inventory.data

import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.OffsetDateTime

const val MIN_SENSOR_TEMP_C = -55.0
const val MAX_SENSOR_TEMP_C = 125.0

@Serializable
data class StorageArea(
    @SerialName("storage_id")
    val storageId: Long,

    @SerialName("storage_name")
    val storageName: String,

    @SerialName("min_temperature")
    val minTemperature: Double,

    @SerialName("max_temperature")
    val maxTemperature: Double,

    @SerialName("is_active")
    val isActive: Boolean = true
)

@Serializable
data class TemperatureLog(
    @SerialName("log_id")
    val logId: Long,

    val temperature: Double,

    @SerialName("recorded_at")
    val recordedAt: String,

    @SerialName("min_limit_at_reading")
    val minLimit: Double,

    @SerialName("max_limit_at_reading")
    val maxLimit: Double
) {
    val isAbnormal: Boolean
        get() = temperature < minLimit || temperature > maxLimit
}

@Serializable
data class TemperatureAlert(
    @SerialName("alert_id")
    val alertId: Long,

    @SerialName("alert_type")
    val alertType: String = "TEMP_OUT_OF_RANGE",

    val title: String,
    val message: String,
    val status: String,

    @SerialName("created_at")
    val createdAt: String
)

@Serializable
private data class TemperatureDashboardResponse(
    @SerialName("server_now")
    val serverNow: String? = null,
    @SerialName("storage_areas")
    val storageAreas: List<StorageArea> = emptyList(),
    val storage: StorageArea,
    val logs: List<TemperatureLog> = emptyList(),
    val alerts: List<TemperatureAlert> = emptyList()
)

data class TemperatureSnapshot(
    val storage: StorageArea,
    val storageAreas: List<StorageArea> = listOf(storage),
    val logs: List<TemperatureLog>,
    val alerts: List<TemperatureAlert>,
    val serverNow: Instant? = null
)

class TemperatureRepository {

    private val client
        get() = SupabaseClientProvider.client

    suspend fun loadLive(storageId: Long? = null): TemperatureSnapshot = withContext(Dispatchers.IO) {
        val response = client.postgrest
            .rpc(
                "temperature_dashboard",
                buildJsonObject {
                    put("p_storage_id", storageId?.let { JsonPrimitive(it) } ?: JsonNull)
                }
            )
            .decodeAs<TemperatureDashboardResponse>()

        val parsedServerNow = response.serverNow?.let { raw ->
            runCatching { OffsetDateTime.parse(raw).toInstant() }
                .recoverCatching { Instant.parse(raw) }
                .getOrNull()
        }

        TemperatureSnapshot(
            storage = response.storage,
            storageAreas = response.storageAreas.ifEmpty { listOf(response.storage) },
            logs = response.logs,
            alerts = response.alerts,
            serverNow = parsedServerNow
        )
    }

    suspend fun updateLimits(
        storageId: Long,
        minimum: Double,
        maximum: Double
    ): StorageArea = withContext(Dispatchers.IO) {
        require(minimum.isFinite() && maximum.isFinite()) {
            "Enter valid temperature numbers."
        }
        val roundedMin = BigDecimal.valueOf(minimum).setScale(2, RoundingMode.HALF_UP).toDouble()
        val roundedMax = BigDecimal.valueOf(maximum).setScale(2, RoundingMode.HALF_UP).toDouble()

        require(roundedMin >= MIN_SENSOR_TEMP_C && roundedMax <= MAX_SENSOR_TEMP_C) {
            "Limits must stay within DS18B20 sensor range (-55°C to 125°C)."
        }
        require(roundedMin < roundedMax) {
            "Minimum temperature must be lower than maximum temperature."
        }

        client.from("storage_areas")
            .update(
                {
                    set("min_temperature", roundedMin)
                    set("max_temperature", roundedMax)
                }
            ) {
                select(
                    columns = Columns.raw(
                        "storage_id,storage_name,min_temperature,max_temperature"
                    )
                )
                filter {
                    eq("storage_id", storageId)
                }
            }
            .decodeSingle<StorageArea>()
    }
}
