package com.csiss.inventory.data

import android.content.ContentResolver
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.storage.storage
import io.ktor.http.ContentType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.io.ByteArrayOutputStream
import java.util.UUID

@Serializable
data class ClaimProduct(
    val id: Long,
    val name: String,
    val code: String = "",
    val category: String = "",
    val unit: String = "",
    val active: Boolean = true
)

@Serializable
data class ClaimSupplier(
    val id: Long,
    val name: String,
    val active: Boolean = true
)

@Serializable
data class ClaimBatch(
    val id: Long,
    val batchCode: String,
    val productId: Long,
    val supplierId: Long? = null,
    val quantityRemaining: Double = 0.0,
    val quantityReceived: Double? = null,
    val expiryDate: String? = null
)

@Serializable
data class ClaimReceipt(
    val movementId: Long,
    val batchId: Long,
    val batchCode: String = "",
    val productId: Long,
    val supplierId: Long,
    val quantity: Double,
    val referenceCode: String? = null,
    val createdAt: String = ""
)

@Serializable
data class ClaimOptions(
    val userId: String,
    val role: String,
    val products: List<ClaimProduct> = emptyList(),
    val suppliers: List<ClaimSupplier> = emptyList(),
    val batches: List<ClaimBatch> = emptyList(),
    val receipts: List<ClaimReceipt> = emptyList()
)

@Serializable
data class SupplierClaim(
    val id: Long = 0,
    @SerialName("claim_code") val claimCode: String? = null,
    @SerialName("product_id") val productId: Long,
    @SerialName("supplier_id") val supplierId: Long,
    @SerialName("batch_id") val batchId: Long? = null,
    @SerialName("affected_quantity") val affectedQuantity: Double,
    @SerialName("claim_type") val claimType: String,           // REPLACEMENT | REFUND
    @SerialName("reason_category") val reasonCategory: String,
    @SerialName("reason_description") val reasonDescription: String,
    @SerialName("evidence_url") val evidenceUrl: String? = null,
    @SerialName("evidence_note") val evidenceNote: String? = null,
    val status: String = "PENDING",
    val priority: String = "NORMAL",                           // LOW | NORMAL | HIGH | URGENT
    @SerialName("resolution_reference") val resolutionReference: String? = null,
    @SerialName("resolution_notes") val resolutionNotes: String? = null,
    @SerialName("receipt_id") val receiptId: Long? = null,
    @SerialName("refund_qr_url") val refundQrUrl: String? = null,
    @SerialName("refund_receipt_url") val refundReceiptUrl: String? = null,
    @SerialName("resolution_selected_at") val resolutionSelectedAt: String? = null,
    @SerialName("resolution_selected_by") val resolutionSelectedBy: String? = null,
    @SerialName("created_by") val createdBy: String = "",
    @SerialName("created_by_role") val createdByRole: String? = null,
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("updated_at") val updatedAt: String = ""
)

@Serializable
data class ClaimHistory(
    val id: Long = 0,
    @SerialName("claim_id") val claimId: Long,
    val status: String,
    val note: String? = null,
    @SerialName("changed_by") val changedBy: String,
    @SerialName("changed_by_role") val changedByRole: String? = null,
    @SerialName("changed_at") val changedAt: String = ""
)

@Serializable
private data class ClaimRequester(val name: String? = null)

data class PickedRefundReceiptInfo(
    val displayName: String,
    val isPdf: Boolean,
    val sizeBytes: Int,
    val previewBitmap: Bitmap?
)

class ClaimRepository(private val client: SupabaseClient) {

    /** Load dropdown options (products, suppliers, batches, eligible receipts) + current user info. */
    suspend fun options(): ClaimOptions = withContext(Dispatchers.IO) {
        client.postgrest.rpc("supplier_claim_options")
            .decodeAs()
    }

    /** Load all claims visible to the signed-in user (Staff/Admin: all; Supplier: own via RLS). */
    suspend fun claims(): List<SupplierClaim> = withContext(Dispatchers.IO) {
        client.from("supplier_claims")
            .select {
                order("id", Order.DESCENDING)
            }
            .decodeList<SupplierClaim>()
    }

    suspend fun requesterName(claimId: Long): String? = withContext(Dispatchers.IO) {
        client.postgrest.rpc(
            "supplier_claim_requester",
            buildJsonObject {
                put("p_claim_id", JsonPrimitive(claimId))
            }
        ).decodeAs<ClaimRequester>().name
    }

    suspend fun history(claimId: Long): List<ClaimHistory> = withContext(Dispatchers.IO) {
        client.from("supplier_claim_history")
            .select {
                filter { eq("claim_id", claimId) }
                order("changed_at", Order.DESCENDING)
            }
            .decodeList()
    }

    /**
     * Create a new claim (claimId = null) or update an existing PENDING claim (claimId != null).
     * Returns the saved claim's ID.
     */
    suspend fun save(
        claimId: Long?,
        productId: Long,
        supplierId: Long,
        batchId: Long?,
        affectedQuantity: Double,
        claimType: String,
        reasonCategory: String,
        reasonDescription: String,
        evidenceUrl: String?,
        evidenceNote: String?,
        priority: String
    ): Long = withContext(Dispatchers.IO) {
        client.postgrest.rpc(
            "supplier_claim_save",
            buildJsonObject {
                put("p_id", claimId?.let { JsonPrimitive(it) } ?: JsonNull)
                put("p_product", JsonPrimitive(productId))
                put("p_supplier", JsonPrimitive(supplierId))
                put("p_batch", batchId?.let { JsonPrimitive(it) } ?: JsonNull)
                put("p_quantity", JsonPrimitive(affectedQuantity))
                put("p_type", JsonPrimitive(claimType))
                put("p_category", JsonPrimitive(reasonCategory))
                put("p_priority", JsonPrimitive(priority))
                put("p_description", JsonPrimitive(reasonDescription))
                put("p_evidence", evidenceUrl?.let { JsonPrimitive(it) } ?: JsonNull)
                put("p_evidence_note", evidenceNote?.let { JsonPrimitive(it) } ?: JsonNull)
            }
        ).decodeAs()
    }

    /**
     * Admin chooses REPLACEMENT (New Supply) or REFUND (Money Back + QR) after claim approval.
     */
    suspend fun selectResolution(
        claimId: Long,
        claimType: String,
        refundQrUrl: String? = null,
        note: String? = null
    ) = withContext(Dispatchers.IO) {
        client.postgrest.rpc(
            "supplier_claim_select_resolution",
            buildJsonObject {
                put("p_id", JsonPrimitive(claimId))
                put("p_claim_type", JsonPrimitive(claimType))
                put("p_refund_qr_url", refundQrUrl?.let { JsonPrimitive(it) } ?: JsonNull)
                put("p_note", note?.let { JsonPrimitive(it) } ?: JsonNull)
            }
        )
        Unit
    }

    private fun readUriBytesBounded(
        resolver: ContentResolver,
        uri: Uri,
        maxBytes: Int,
        tooLargeMessage: String
    ): ByteArray? = resolver.openInputStream(uri)?.use { input ->
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            total += read
            if (total > maxBytes) {
                error(tooLargeMessage)
            }
            out.write(buf, 0, read)
        }
        out.toByteArray()
    }

    private fun readOpenableDisplayName(resolver: ContentResolver, uri: Uri): String? =
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
            }
        }.getOrNull()?.takeIf { it.isNotBlank() }

    private fun hasPdfMagicHeader(bytes: ByteArray): Boolean =
        bytes.size >= 5 &&
            bytes[0] == '%'.code.toByte() &&
            bytes[1] == 'P'.code.toByte() &&
            bytes[2] == 'D'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[4] == '-'.code.toByte()

    private fun compressDecodedClaimBitmap(
        decoded: Bitmap,
        preferLosslessPng: Boolean,
        tooLargeMessage: String
    ): Pair<String, ByteArray> {
        val (ext, bytes) = try {
            if (preferLosslessPng) {
                val pngOut = ByteArrayOutputStream()
                decoded.compress(Bitmap.CompressFormat.PNG, 100, pngOut)
                val pngBytes = pngOut.toByteArray()
                if (pngBytes.isNotEmpty() && pngBytes.size <= MAX_QR_BYTES) {
                    "png" to pngBytes
                } else {
                    val jpgOut = ByteArrayOutputStream()
                    decoded.compress(Bitmap.CompressFormat.JPEG, 90, jpgOut)
                    "jpg" to jpgOut.toByteArray()
                }
            } else {
                val jpgOut = ByteArrayOutputStream()
                decoded.compress(Bitmap.CompressFormat.JPEG, 88, jpgOut)
                "jpg" to jpgOut.toByteArray()
            }
        } finally {
            decoded.recycle()
        }

        if (bytes.isEmpty() || bytes.size > MAX_QR_BYTES) {
            error(tooLargeMessage)
        }
        return ext to bytes
    }

    /**
     * Reads a picked image URI in a single stream pass and decodes a bounded Bitmap.
     * Avoids reopening content URIs multiple times on Android Photo Picker / OEM galleries.
     */
    suspend fun decodeQrBitmapFromUri(
        resolver: ContentResolver,
        uri: Uri,
        maxDimension: Int = MAX_QR_DIMENSION
    ): Bitmap? = withContext(Dispatchers.IO) {
        val rawBytes = readUriBytesBounded(
            resolver = resolver,
            uri = uri,
            maxBytes = MAX_SOURCE_QR_BYTES,
            tooLargeMessage = "Selected image exceeds 15 MB. Please choose a smaller picture."
        ) ?: return@withContext null

        if (rawBytes.isEmpty()) return@withContext null
        decodeSampledBitmapFromBytes(rawBytes, maxDimension)
    }

    /**
     * Inspects a picked refund receipt URI (PDF or image) and returns metadata + preview bitmap if image.
     */
    suspend fun inspectPickedRefundReceipt(
        resolver: ContentResolver,
        uri: Uri
    ): PickedRefundReceiptInfo = withContext(Dispatchers.IO) {
        val mimeType = resolver.getType(uri).orEmpty().lowercase()
        val displayName = readOpenableDisplayName(resolver, uri)
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "receipt"

        val expectsPdf = mimeType == "application/pdf" ||
            displayName.endsWith(".pdf", ignoreCase = true)
        if (!expectsPdf && mimeType.isNotEmpty() && !mimeType.startsWith("image/") && mimeType != "application/octet-stream") {
            error("Please choose a PDF document or an image picture (PNG, JPG, WebP, HEIC).")
        }

        val rawBytes = readUriBytesBounded(
            resolver = resolver,
            uri = uri,
            maxBytes = MAX_SOURCE_QR_BYTES,
            tooLargeMessage = "Selected file is too large. Keep PDFs under 10 MB and pictures under 15 MB."
        ) ?: error("Couldn't read the selected receipt file.")

        if (rawBytes.isEmpty()) {
            error("Selected receipt file is empty.")
        }

        val isPdf = hasPdfMagicHeader(rawBytes)
        if (isPdf) {
            if (rawBytes.size > MAX_RECEIPT_PDF_BYTES) {
                error("PDF receipt exceeds 10 MB. Please choose a smaller PDF file.")
            }
            val safeName = if (displayName.endsWith(".pdf", ignoreCase = true)) displayName else "$displayName.pdf"
            PickedRefundReceiptInfo(
                displayName = safeName,
                isPdf = true,
                sizeBytes = rawBytes.size,
                previewBitmap = null
            )
        } else {
            if (expectsPdf) {
                error("Selected file is not a valid PDF document.")
            }
            val preview = decodeSampledBitmapFromBytes(rawBytes, MAX_QR_DIMENSION)
                ?: error("Couldn't read the selected receipt. Choose a valid PDF or image picture.")
            PickedRefundReceiptInfo(
                displayName = displayName,
                isPdf = false,
                sizeBytes = rawBytes.size,
                previewBitmap = preview
            )
        }
    }

    /**
     * Uploads Supplier's refund receipt (PDF or image) to product-images/claim-refund-receipt/<claimId>/.
     */
    suspend fun uploadRefundReceipt(
        resolver: ContentResolver,
        uri: Uri,
        claimId: Long
    ): String = withContext(Dispatchers.IO) {
        val mimeType = resolver.getType(uri).orEmpty().lowercase()
        val displayName = readOpenableDisplayName(resolver, uri)
            ?: uri.lastPathSegment?.substringAfterLast('/').orEmpty()
        val expectsPdf = mimeType == "application/pdf" ||
            displayName.endsWith(".pdf", ignoreCase = true)

        if (!expectsPdf && mimeType.isNotEmpty() && !mimeType.startsWith("image/") && mimeType != "application/octet-stream") {
            error("Please upload a PDF document or an image picture for the refund receipt.")
        }

        val rawBytes = readUriBytesBounded(
            resolver = resolver,
            uri = uri,
            maxBytes = MAX_SOURCE_QR_BYTES,
            tooLargeMessage = "Selected receipt file exceeds the size limit."
        ) ?: error("Couldn't read the selected receipt file.")

        if (rawBytes.isEmpty()) {
            error("Selected receipt file is empty.")
        }

        val folder = "$CLAIM_REFUND_RECEIPT_FOLDER/$claimId"
        if (hasPdfMagicHeader(rawBytes)) {
            if (rawBytes.size > MAX_RECEIPT_PDF_BYTES) {
                error("PDF receipt exceeds 10 MB. Please choose a smaller PDF file.")
            }
            val path = "$folder/${UUID.randomUUID()}.pdf"
            client.storage
                .from(CLAIM_QR_BUCKET)
                .upload(path, rawBytes) {
                    contentType = ContentType.Application.Pdf
                }
            return@withContext path
        }

        if (expectsPdf) {
            error("Selected file is not a valid PDF document.")
        }

        val decoded = decodeSampledBitmapFromBytes(rawBytes, MAX_QR_DIMENSION)
            ?: error("Couldn't read the selected receipt. Choose a valid PDF or image picture.")
        val (ext, bytes) = compressDecodedClaimBitmap(
            decoded = decoded,
            preferLosslessPng = false,
            tooLargeMessage = "Receipt picture is too large to upload. Please choose a smaller picture."
        )
        val path = "$folder/${UUID.randomUUID()}.$ext"
        val imageMime = if (ext == "png") ContentType.Image.PNG else ContentType.Image.JPEG
        client.storage
            .from(CLAIM_QR_BUCKET)
            .upload(path, bytes) {
                contentType = imageMime
            }
        path
    }

    /**
     * Compresses and uploads Admin's payment QR image to private storage under product-images/claim-qr/.
     * Prefers lossless PNG so QR finder patterns stay crisp, falling back to JPEG 90 if needed.
     */
    suspend fun uploadRefundQrImage(
        resolver: ContentResolver,
        uri: Uri
    ): String = uploadClaimImage(
        resolver = resolver,
        uri = uri,
        folder = CLAIM_QR_FOLDER,
        preferLosslessPng = true,
        invalidMimeMessage = "Please choose a valid image file for the payment QR code.",
        unreadableMessage = "Couldn't read the selected QR image. Choose a PNG, JPG, WebP, or HEIC picture.",
        tooLargeMessage = "QR image is too large to upload. Please choose a smaller picture."
    )

    /**
     * Compresses and uploads a claim evidence photo under product-images/claim-evidence/.
     */
    suspend fun uploadEvidenceImage(
        resolver: ContentResolver,
        uri: Uri
    ): String = uploadClaimImage(
        resolver = resolver,
        uri = uri,
        folder = CLAIM_EVIDENCE_FOLDER,
        preferLosslessPng = false,
        invalidMimeMessage = "Please choose a valid image file for the claim evidence.",
        unreadableMessage = "Couldn't read the selected evidence photo. Choose a PNG, JPG, WebP, or HEIC picture.",
        tooLargeMessage = "Evidence photo is too large to upload. Please choose a smaller picture."
    )

    private suspend fun uploadClaimImage(
        resolver: ContentResolver,
        uri: Uri,
        folder: String,
        preferLosslessPng: Boolean,
        invalidMimeMessage: String,
        unreadableMessage: String,
        tooLargeMessage: String
    ): String = withContext(Dispatchers.IO) {
        val mimeType = resolver.getType(uri).orEmpty()
        if (mimeType.isNotEmpty() && !mimeType.startsWith("image/") && mimeType != "application/octet-stream") {
            error(invalidMimeMessage)
        }

        val decoded = decodeQrBitmapFromUri(resolver, uri, MAX_QR_DIMENSION)
            ?: error(unreadableMessage)

        val (ext, bytes) = compressDecodedClaimBitmap(
            decoded = decoded,
            preferLosslessPng = preferLosslessPng,
            tooLargeMessage = tooLargeMessage
        )

        val path = "$folder/${UUID.randomUUID()}.$ext"
        client.storage
            .from(CLAIM_QR_BUCKET)
            .upload(path, bytes)
        path
    }

    /** Downloads raw bytes of an authenticated claim file stored under product-images/. */
    suspend fun downloadStorageBytes(path: String): ByteArray = withContext(Dispatchers.IO) {
        client.storage
            .from(CLAIM_QR_BUCKET)
            .downloadAuthenticated(path)
    }

    /** Best-effort cleanup of an uploaded storage image if a save or RPC call fails. */
    suspend fun deleteQrImageQuietly(path: String?) {
        if (path.isNullOrBlank()) return
        try {
            client.storage
                .from(CLAIM_QR_BUCKET)
                .delete(path)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    /** Downloads and decodes an authenticated claim image stored under product-images/. */
    suspend fun downloadQrBitmap(path: String, maxDimension: Int = MAX_QR_DIMENSION): Bitmap? =
        withContext(Dispatchers.IO) {
            val bytes = client.storage
                .from(CLAIM_QR_BUCKET)
                .downloadAuthenticated(path)
            decodeSampledBitmapFromBytes(bytes, maxDimension)
        }

    /**
     * Transition a claim to a new status.
     * [reference] carries courier tracking ref (DISPATCHED) or credit note/bank ref (REFUND_ISSUED / CLOSED REFUND).
     * [receiptId] links the validated Stock-In Purchase Receipt movement when closing a REPLACEMENT claim.
     * [refundReceiptUrl] stores the supplier's payment receipt (PDF or image) for REFUND_ISSUED.
     */
    suspend fun transition(
        claimId: Long,
        newStatus: String,
        note: String? = null,
        reference: String? = null,
        receiptId: Long? = null,
        refundReceiptUrl: String? = null
    ) = withContext(Dispatchers.IO) {
        client.postgrest.rpc(
            "supplier_claim_transition",
            buildJsonObject {
                put("p_id", JsonPrimitive(claimId))
                put("p_status", JsonPrimitive(newStatus))
                put("p_note", note?.let { JsonPrimitive(it) } ?: JsonNull)
                put("p_reference", reference?.let { JsonPrimitive(it) } ?: JsonNull)
                put("p_receipt_id", receiptId?.let { JsonPrimitive(it) } ?: JsonNull)
                put("p_refund_receipt_url", refundReceiptUrl?.let { JsonPrimitive(it) } ?: JsonNull)
            }
        )
        Unit
    }

    private companion object {
        const val CLAIM_QR_BUCKET = "product-images"
        const val CLAIM_QR_FOLDER = "claim-qr"
        const val CLAIM_EVIDENCE_FOLDER = "claim-evidence"
        const val CLAIM_REFUND_RECEIPT_FOLDER = "claim-refund-receipt"
        const val MAX_QR_DIMENSION = 1024
        const val MAX_QR_BYTES = 2 * 1024 * 1024
        const val MAX_RECEIPT_PDF_BYTES = 10 * 1024 * 1024
        const val MAX_SOURCE_QR_BYTES = 15 * 1024 * 1024
    }
}
