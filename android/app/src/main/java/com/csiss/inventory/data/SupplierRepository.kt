package com.csiss.inventory.data

import com.csiss.inventory.BuildConfig
import com.csiss.inventory.ui.supplier.Supplier
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Order
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal class SupplierActionException(
    val code: String,
    override val message: String
) : Exception(message)

@Serializable
private data class SupplierRow(
    @SerialName("supplier_id") val id: Long,
    @SerialName("supplier_name") val name: String?,
    @SerialName("contact_person") val contactPerson: String? = null,
    val phone: String? = null,
    val email: String? = null,
    val address: String? = null,
    @SerialName("is_active") val isActive: Boolean? = true,
    @SerialName("created_at") val createdAt: String? = null
) {
    fun toDomain(fallbackName: String = "Unnamed Supplier"): Supplier = Supplier(
        id = id,
        name = name.orEmpty().ifBlank { fallbackName },
        contactPerson = contactPerson.orEmpty(),
        phone = phone.orEmpty(),
        email = email.orEmpty(),
        address = address.orEmpty(),
        isActive = isActive ?: true,
        createdAt = createdAt.orEmpty()
    )
}

@Serializable
private data class InviteSupplierRequest(
    @SerialName("supplier_name") val supplierName: String,
    @SerialName("contact_person") val contactPerson: String,
    val phone: String,
    val email: String,
    val address: String,
    val username: String
)

@Serializable
private data class UpdateSupplierRequest(
    val action: String = "update",
    @SerialName("supplier_id") val supplierId: Long,
    @SerialName("supplier_name") val supplierName: String,
    @SerialName("contact_person") val contactPerson: String,
    val phone: String,
    val email: String,
    val address: String
)

@Serializable
private data class UpdateSupplierStatusRequest(
    val action: String = "status",
    @SerialName("supplier_id") val supplierId: Long,
    @SerialName("is_active") val isActive: Boolean
)

@Serializable
private data class DeleteSupplierRequest(
    val action: String = "delete",
    @SerialName("supplier_id") val supplierId: Long
)

@Serializable
private data class EdgeSupplierResponse(
    val success: Boolean = false,
    val code: String? = null,
    val message: String? = null,
    val msg: String? = null,
    val supplier: SupplierRow? = null
)

private val supplierHttp by lazy { HttpClient(OkHttp) }
private val supplierJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

internal suspend fun loadSuppliersData(): List<Supplier> = withContext(Dispatchers.IO) {
    val rows = SupabaseClientProvider.client
        .from("suppliers")
        .select(
            columns = Columns.raw(
                """
                supplier_id,
                supplier_name,
                contact_person,
                phone,
                email,
                address,
                is_active,
                created_at
                """.trimIndent()
            )
        ) {
            order("is_active", Order.DESCENDING)
            order("supplier_name", Order.ASCENDING)
        }
        .decodeList<SupplierRow>()

    rows.map { it.toDomain() }
}

internal suspend fun inviteAndInsertSupplierData(
    name: String,
    contactPerson: String,
    phone: String,
    email: String,
    address: String,
    username: String
): Supplier {
    val body = supplierJson.encodeToString(
        InviteSupplierRequest(
            supplierName = name,
            contactPerson = contactPerson,
            phone = phone,
            email = email,
            address = address,
            username = username
        )
    )
    val parsed = callSupplierEdgeFunction(
        functionName = "invite-supplier",
        bodyJson = body,
        fallbackErrorCode = "INVITE_FAILED",
        networkErrorMessage = "Unable to reach the server to invite the supplier.",
        fallbackErrorMessage = "Failed to add and invite supplier."
    )
    val row = parsed.supplier
        ?: throw SupplierActionException("INVITE_FAILED", "Failed to add and invite supplier.")
    return row.toDomain(fallbackName = name)
}

internal suspend fun updateSupplierData(
    supplierId: Long,
    name: String,
    contactPerson: String,
    phone: String,
    email: String,
    address: String
): Supplier {
    val body = supplierJson.encodeToString(
        UpdateSupplierRequest(
            supplierId = supplierId,
            supplierName = name,
            contactPerson = contactPerson,
            phone = phone,
            email = email,
            address = address
        )
    )
    val parsed = callSupplierEdgeFunction(
        functionName = "manage-supplier",
        bodyJson = body,
        fallbackErrorCode = "UPDATE_FAILED",
        networkErrorMessage = "Unable to reach the server to update the supplier.",
        fallbackErrorMessage = "Failed to update supplier."
    )
    val row = parsed.supplier
        ?: throw SupplierActionException("UPDATE_FAILED", "Failed to update supplier.")
    return row.toDomain(fallbackName = name)
}

internal suspend fun setSupplierActiveData(
    supplierId: Long,
    isActive: Boolean
): Supplier {
    val body = supplierJson.encodeToString(
        UpdateSupplierStatusRequest(
            supplierId = supplierId,
            isActive = isActive
        )
    )
    val parsed = callSupplierEdgeFunction(
        functionName = "manage-supplier",
        bodyJson = body,
        fallbackErrorCode = "STATUS_FAILED",
        networkErrorMessage = "Unable to reach the server to update supplier status.",
        fallbackErrorMessage = "Failed to update supplier status."
    )
    val row = parsed.supplier
        ?: throw SupplierActionException("STATUS_FAILED", "Failed to update supplier status.")
    return row.toDomain()
}

internal suspend fun deleteSupplierData(supplierId: Long) {
    val body = supplierJson.encodeToString(
        DeleteSupplierRequest(supplierId = supplierId)
    )
    callSupplierEdgeFunction(
        functionName = "manage-supplier",
        bodyJson = body,
        fallbackErrorCode = "DELETE_FAILED",
        networkErrorMessage = "Unable to reach the server to delete the supplier.",
        fallbackErrorMessage = "Failed to delete supplier."
    )
}

private suspend fun callSupplierEdgeFunction(
    functionName: String,
    bodyJson: String,
    fallbackErrorCode: String,
    networkErrorMessage: String,
    fallbackErrorMessage: String
): EdgeSupplierResponse = withContext(Dispatchers.IO) {
    val token = SupabaseClientProvider.client.auth
        .currentSessionOrNull()
        ?.accessToken
        ?: throw SupplierActionException("UNAUTHORIZED", "Your session expired. Please sign in again.")

    val response = try {
        supplierHttp.post(
            "${BuildConfig.SUPABASE_URL.trimEnd('/')}/functions/v1/$functionName"
        ) {
            header("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody(bodyJson)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        throw SupplierActionException(fallbackErrorCode, networkErrorMessage)
    }

    val text = try {
        response.bodyAsText()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        ""
    }

    val parsed = runCatching {
        supplierJson.decodeFromString<EdgeSupplierResponse>(text)
    }.getOrNull()

    if (response.status.value !in 200..299 || parsed?.success != true) {
        val parsedCode = parsed?.code?.takeIf { it.isNotBlank() }
        val parsedMessage = parsed?.message?.takeIf { it.isNotBlank() }
        val parsedMsg = parsed?.msg?.takeIf { it.isNotBlank() }
        val code = when {
            parsedCode != null -> parsedCode
            response.status.value == 401 -> "UNAUTHORIZED"
            response.status.value == 403 -> "FORBIDDEN"
            else -> fallbackErrorCode
        }
        val message = when {
            parsedMessage != null -> parsedMessage
            response.status.value == 401 -> "Your session expired. Please sign in again."
            response.status.value == 403 -> "Only administrators can manage suppliers."
            parsedMsg != null -> parsedMsg
            else -> fallbackErrorMessage
        }
        throw SupplierActionException(code, message)
    }

    parsed
}
