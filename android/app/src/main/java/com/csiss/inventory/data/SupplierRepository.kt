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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal class SupplierInviteException(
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
)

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
private data class InviteSupplierResponse(
    val success: Boolean = false,
    val code: String? = null,
    val message: String? = null,
    val supplier: SupplierRow? = null
)

@Serializable
private data class UpdateSupplierRow(
    @SerialName("supplier_name") val name: String,
    @SerialName("contact_person") val contactPerson: String,
    val phone: String,
    val email: String,
    val address: String
)

@Serializable
private data class UpdateSupplierActiveRow(
    @SerialName("is_active") val isActive: Boolean
)

private val supplierHttp by lazy { HttpClient(OkHttp) }
private val supplierJson = Json { ignoreUnknownKeys = true }

internal suspend fun loadSuppliersData(): List<Supplier> {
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

    return rows.map { row ->
        Supplier(
            id = row.id,
            name = row.name.orEmpty().ifBlank { "Unnamed Supplier" },
            contactPerson = row.contactPerson.orEmpty(),
            phone = row.phone.orEmpty(),
            email = row.email.orEmpty(),
            address = row.address.orEmpty(),
            isActive = row.isActive ?: true,
            createdAt = row.createdAt.orEmpty()
        )
    }
}

internal suspend fun inviteAndInsertSupplierData(
    name: String,
    contactPerson: String,
    phone: String,
    email: String,
    address: String,
    username: String
): Supplier = withContext(Dispatchers.IO) {
    val token = SupabaseClientProvider.client.auth
        .currentSessionOrNull()
        ?.accessToken
        ?: throw SupplierInviteException("UNAUTHORIZED", "Please sign in again.")

    val response = try {
        supplierHttp.post(
            "${BuildConfig.SUPABASE_URL.trimEnd('/')}/functions/v1/invite-supplier"
        ) {
            header("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody(
                supplierJson.encodeToString(
                    InviteSupplierRequest(
                        supplierName = name,
                        contactPerson = contactPerson,
                        phone = phone,
                        email = email,
                        address = address,
                        username = username
                    )
                )
            )
        }
    } catch (e: Exception) {
        throw SupplierInviteException(
            "INVITE_FAILED",
            "Unable to reach the server to invite the supplier."
        )
    }

    val text = response.bodyAsText()
    val parsed = runCatching {
        supplierJson.decodeFromString<InviteSupplierResponse>(text)
    }.getOrNull()

    if (response.status.value !in 200..299 || parsed?.success != true || parsed.supplier == null) {
        val code = parsed?.code ?: "INVITE_FAILED"
        val message = parsed?.message ?: "Failed to add and invite supplier."
        throw SupplierInviteException(code, message)
    }

    val row = parsed.supplier
    Supplier(
        id = row.id,
        name = row.name.orEmpty().ifBlank { name },
        contactPerson = row.contactPerson.orEmpty(),
        phone = row.phone.orEmpty(),
        email = row.email.orEmpty(),
        address = row.address.orEmpty(),
        isActive = row.isActive ?: true,
        createdAt = row.createdAt.orEmpty()
    )
}

internal suspend fun updateSupplierData(
    supplierId: Long,
    name: String,
    contactPerson: String,
    phone: String,
    email: String,
    address: String
) {
    SupabaseClientProvider.client
        .from("suppliers")
        .update(
            UpdateSupplierRow(
                name = name,
                contactPerson = contactPerson,
                phone = phone,
                email = email,
                address = address
            )
        ) {
            filter {
                eq("supplier_id", supplierId)
            }
        }
}

internal suspend fun setSupplierActiveData(
    supplierId: Long,
    isActive: Boolean
) {
    SupabaseClientProvider.client
        .from("suppliers")
        .update(
            UpdateSupplierActiveRow(isActive = isActive)
        ) {
            filter {
                eq("supplier_id", supplierId)
            }
        }
}

internal suspend fun deleteSupplierData(supplierId: Long) {
    SupabaseClientProvider.client
        .from("suppliers")
        .delete {
            filter {
                eq("supplier_id", supplierId)
            }
        }
}
