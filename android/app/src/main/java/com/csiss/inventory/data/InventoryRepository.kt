package com.csiss.inventory.data

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import androidx.annotation.RequiresApi
import com.csiss.inventory.ui.inventory.Product
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.storage.storage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.time.LocalDate
import java.util.Locale
import java.util.UUID

private const val MAX_UPLOAD_DIMENSION = 1024
private const val MAX_UPLOAD_BYTES = 2 * 1024 * 1024 // 2 MB cap after compression
private const val MAX_RAW_INPUT_BYTES = 25 * 1024 * 1024 // 25 MB safety cap when reading raw URI stream
private const val UPLOAD_JPEG_QUALITY = 85

@Serializable
internal data class CategoryOption(
    @SerialName("category_id") val id: Long,
    @SerialName("category_name") val name: String
)

@Serializable
internal data class UnitOption(
    @SerialName("unit_id") val id: Long,
    @SerialName("unit_name") val name: String
)

@Serializable
private data class NewProductRow(
    @SerialName("product_code") val code: String,
    @SerialName("product_name") val name: String,
    val description: String,
    val category: String,
    val unit: String,
    @SerialName("category_id") val categoryId: Long,
    @SerialName("unit_id") val unitId: Long,
    @SerialName("min_stock_level") val minimum: Double,
    @SerialName("is_active") val isActive: Boolean,
    @SerialName("image_path") val imagePath: String? = null
)

@Serializable
private data class ProductRow(
    @SerialName("product_id") val id: Long,
    @SerialName("product_code") val code: String? = null,
    @SerialName("product_name") val name: String?,
    @SerialName("is_active") val isActive: Boolean,
    val category: String?,
    val unit: String?,
    @SerialName("image_path") val imagePath: String? = null,
    val description: String? = null,
    @SerialName("min_stock_level") val minimum: Double?,
    @SerialName("inventory_batches")
    val batches: List<InventoryBatchRow> = emptyList(),
    val reorders: List<ProductRefIdRow> = emptyList(),
    @SerialName("supplier_claims")
    val supplierClaims: List<ProductRefIdRow> = emptyList(),
    @SerialName("system_alerts")
    val systemAlerts: List<ProductAlertRefRow> = emptyList()
)

@Serializable
private data class ProductRefIdRow(
    val id: Long
)

@Serializable
private data class ProductAlertRefRow(
    @SerialName("alert_type") val alertType: String
)

@Serializable
private data class InventoryBatchRow(
    @SerialName("quantity_remaining") val quantity: Double?,
    @SerialName("expiry_date") val expiry: String?,
    val suppliers: BatchSupplierRow? = null,
    @SerialName("storage_areas")
    val storageArea: BatchStorageRow? = null
)

@Serializable
private data class BatchSupplierRow(
    @SerialName("supplier_name") val name: String? = null
)

@Serializable
private data class BatchStorageRow(
    @SerialName("storage_name") val name: String? = null
)

internal suspend fun loadInventoryProducts(active: Boolean? = true): List<Product> =
    withContext(Dispatchers.IO) {
        val rows = SupabaseClientProvider.client
            .from("products")
            .select(
                columns = Columns.raw(
                    """
                    product_id,
                    product_code,
                    product_name,
                    is_active,
                    category,
                    unit,
                    min_stock_level,
                    image_path,
                    description,
                    inventory_batches(
                        quantity_remaining,
                        expiry_date,
                        suppliers(supplier_name),
                        storage_areas(storage_name)
                    ),
                    reorders(id),
                    supplier_claims(id),
                    system_alerts(alert_type)
                    """.trimIndent()
                )
            ) {
                filter {
                    if (active != null) eq("is_active", active)
                }
            }
            .decodeList<ProductRow>()

        rows.map { row ->
            val batchesWithStock = row.batches.filter {
                (it.quantity ?: 0.0) > 0.0
            }

            Product(
                id = row.id,
                code = row.code.orEmpty(),
                isActive = row.isActive,
                hasBatches = row.batches.isNotEmpty(),
                hasHistory = row.batches.isNotEmpty() ||
                    row.reorders.isNotEmpty() ||
                    row.supplierClaims.isNotEmpty() ||
                    row.systemAlerts.any { it.alertType != "LOW_STOCK" },
                name = row.name.orEmpty().ifBlank { "Unnamed product" },
                category = row.category.orEmpty(),
                quantity = batchesWithStock.sumOf { it.quantity ?: 0.0 },
                unit = row.unit.orEmpty(),
                expiry = batchesWithStock.mapNotNull { batch ->
                    batch.expiry
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() }
                        ?.let { raw -> runCatching { LocalDate.parse(raw) }.getOrNull() }
                }.minOrNull(),
                minimum = row.minimum ?: 0.0,
                imagePath = row.imagePath,
                description = row.description.orEmpty(),
                storage = batchesWithStock
                    .mapNotNull { it.storageArea?.name }
                    .filter { it.isNotBlank() }
                    .distinct()
                    .joinToString(", "),
                supplier = batchesWithStock
                    .mapNotNull { it.suppliers?.name }
                    .filter { it.isNotBlank() }
                    .distinct()
                    .joinToString(", ")
            )
        }
    }

private suspend fun uploadProductImage(
    resolver: ContentResolver,
    uri: Uri
): String = withContext(Dispatchers.IO) {
    val mimeType = resolver.getType(uri).orEmpty().lowercase(Locale.ROOT)
    if (
        mimeType.isNotEmpty() &&
        !mimeType.startsWith("image/") &&
        mimeType != "application/octet-stream"
    ) {
        error("Please choose a valid image file.")
    }

    val decoded = decodeSampledBitmapFromUri(resolver, uri, MAX_UPLOAD_DIMENSION)
        ?: error("Couldn't read the selected image. Choose a JPG, PNG, WebP, HEIC, or AVIF photo.")

    val bytes = try {
        val output = ByteArrayOutputStream()
        decoded.compress(Bitmap.CompressFormat.JPEG, UPLOAD_JPEG_QUALITY, output)
        output.toByteArray()
    } finally {
        decoded.recycle()
    }

    if (bytes.isEmpty() || bytes.size > MAX_UPLOAD_BYTES) {
        error("Image is too large to upload. Please select a smaller photo.")
    }

    val path = "products/${UUID.randomUUID()}.jpg"

    SupabaseClientProvider.client.storage
        .from("product-images")
        .upload(path, bytes)

    path
}

private suspend fun deleteUploadedImageQuietly(path: String?) {
    if (path.isNullOrBlank()) return
    withContext(NonCancellable + Dispatchers.IO) {
        try {
            SupabaseClientProvider.client.storage
                .from("product-images")
                .delete(path)
        } catch (_: Exception) {
            // Best-effort cleanup to avoid masking the primary operation outcome.
        }
    }
}

internal fun decodeSampledBitmapFromUri(
    resolver: ContentResolver,
    uri: Uri,
    maxDimension: Int
): Bitmap? {
    // Prefer Android ImageDecoder on API 28+ so AVIF, HEIC/HEIF, WebP, PNG, JPEG, and EXIF rotation all work natively.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val decodedViaImageDecoder = try {
            val source = ImageDecoder.createSource(resolver, uri)
            decodeWithImageDecoder(source, maxDimension)
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Exception) {
            null
        }
        if (decodedViaImageDecoder != null) return decodedViaImageDecoder
    }

    // Single-pass stream read fallback (avoids providers that fail when opened multiple times).
    val rawBytes = readBoundedBytes(resolver, uri) ?: return null
    return decodeSampledBitmapFromBytes(rawBytes, maxDimension)
}

internal fun decodeSampledBitmapFromBytes(
    bytes: ByteArray,
    maxDimension: Int
): Bitmap? {
    if (bytes.isEmpty()) return null

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val decodedViaImageDecoder = try {
            val source = ImageDecoder.createSource(ByteBuffer.wrap(bytes))
            decodeWithImageDecoder(source, maxDimension)
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Exception) {
            null
        }
        if (decodedViaImageDecoder != null) return decodedViaImageDecoder
    }

    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    val sampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDimension)
    val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    val rawBitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return null

    val rotationDegrees = runCatching {
        bytes.inputStream().use { stream ->
            when (ExifInterface(stream).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }
    }.getOrDefault(0f)

    return rotateAndScaleBitmap(rawBitmap, rotationDegrees, maxDimension)
}

@RequiresApi(Build.VERSION_CODES.P)
private fun decodeWithImageDecoder(
    source: ImageDecoder.Source,
    maxDimension: Int
): Bitmap? {
    return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        // Software allocator is required for Bitmap.compress() and Compose asImageBitmap().
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val width = info.size.width
        val height = info.size.height
        val longest = maxOf(width, height)
        if (longest > maxDimension && width > 0 && height > 0) {
            val scale = maxDimension.toFloat() / longest.toFloat()
            decoder.setTargetSize(
                (width * scale).toInt().coerceAtLeast(1),
                (height * scale).toInt().coerceAtLeast(1)
            )
        }
    }
}

private fun readBoundedBytes(resolver: ContentResolver, uri: Uri): ByteArray? {
    return try {
        resolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                total += read
                if (total > MAX_RAW_INPUT_BYTES) return null
                out.write(buffer, 0, read)
            }
            out.toByteArray()
        }
    } catch (_: OutOfMemoryError) {
        null
    } catch (_: Exception) {
        null
    }
}

private fun calculateInSampleSize(width: Int, height: Int, maxDimension: Int): Int {
    var sampleSize = 1
    var halfW = width / 2
    var halfH = height / 2
    while (halfW / sampleSize >= maxDimension || halfH / sampleSize >= maxDimension) {
        sampleSize *= 2
    }
    return sampleSize.coerceAtLeast(1)
}

private fun rotateAndScaleBitmap(
    source: Bitmap,
    rotationDegrees: Float,
    maxDimension: Int
): Bitmap {
    val longest = maxOf(source.width, source.height)
    val scale = if (longest > maxDimension) maxDimension.toFloat() / longest.toFloat() else 1f
    if (rotationDegrees == 0f && scale == 1f) return source

    val matrix = Matrix().apply {
        if (scale < 1f) postScale(scale, scale)
        if (rotationDegrees != 0f) postRotate(rotationDegrees)
    }
    val transformed = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    if (transformed != source) {
        source.recycle()
    }
    return transformed
}

internal suspend fun insertInventoryProduct(
    resolver: ContentResolver,
    name: String,
    category: CategoryOption,
    unit: UnitOption,
    photo: Uri?,
    minimum: Double,
    description: String
) = withContext(Dispatchers.IO) {
    val imagePath = photo?.let { uploadProductImage(resolver, it) }

    try {
        SupabaseClientProvider.client
            .from("products")
            .insert(
                NewProductRow(
                    code = "PRD-${UUID.randomUUID().toString().take(8)}",
                    name = name,
                    description = description,
                    category = category.name,
                    unit = unit.name,
                    categoryId = category.id,
                    unitId = unit.id,
                    minimum = minimum,
                    isActive = true,
                    imagePath = imagePath
                )
            )
    } catch (e: CancellationException) {
        deleteUploadedImageQuietly(imagePath)
        throw e
    } catch (e: Exception) {
        deleteUploadedImageQuietly(imagePath)
        throw e
    }
}

internal suspend fun loadCategories(): List<CategoryOption> = withContext(Dispatchers.IO) {
    SupabaseClientProvider.client
        .from("categories")
        .select(columns = Columns.raw("category_id, category_name"))
        .decodeList<CategoryOption>()
        .sortedBy { it.name.lowercase(Locale.ROOT) }
}

internal suspend fun loadUnits(): List<UnitOption> = withContext(Dispatchers.IO) {
    SupabaseClientProvider.client
        .from("units")
        .select(columns = Columns.raw("unit_id, unit_name"))
        .decodeList<UnitOption>()
        .sortedBy { it.name.lowercase(Locale.ROOT) }
}

internal suspend fun addInventoryOption(
    isCategory: Boolean,
    name: String
) = withContext(Dispatchers.IO) {
    val table = if (isCategory) "categories" else "units"
    val column = if (isCategory) "category_name" else "unit_name"

    SupabaseClientProvider.client
        .from(table)
        .insert(mapOf(column to name))
}

internal suspend fun updateInventoryProduct(
    productId: Long,
    name: String,
    category: CategoryOption,
    unit: UnitOption,
    minimum: Double?,
    description: String,
    resolver: ContentResolver,
    photo: Uri?,
    previousImagePath: String? = null
): String? = withContext(Dispatchers.IO) {
    val newImagePath = photo?.let { uploadProductImage(resolver, it) }

    try {
        val updatedRows = SupabaseClientProvider.client
            .from("products")
            .update({
                set("product_name", name)
                set("category", category.name)
                set("category_id", category.id)
                set("unit", unit.name)
                set("unit_id", unit.id)
                if (minimum != null) set("min_stock_level", minimum)
                set("description", description)

                if (newImagePath != null) {
                    set("image_path", newImagePath)
                }
            }) {
                filter {
                    eq("product_id", productId)
                }

                select(columns = Columns.raw("description, image_path"))
            }
            .decodeList<UpdatedProductRow>()

        val updated = updatedRows.singleOrNull()
            ?: error("Unable to update this product. Check your permissions and try again.")

        if (newImagePath != null && !previousImagePath.isNullOrBlank() && previousImagePath != newImagePath) {
            deleteUploadedImageQuietly(previousImagePath)
        }

        updated.imagePath
    } catch (e: CancellationException) {
        deleteUploadedImageQuietly(newImagePath)
        throw e
    } catch (e: Exception) {
        deleteUploadedImageQuietly(newImagePath)
        throw e
    }
}

@Serializable
private data class UpdatedProductRow(
    val description: String? = null,
    @SerialName("image_path") val imagePath: String? = null
)

internal suspend fun changeInventoryProductState(
    productId: Long,
    action: String,
    imagePath: String? = null
) = withContext(Dispatchers.IO) {
    require(action in setOf("archive", "restore", "delete"))

    SupabaseClientProvider.client.postgrest.rpc(
        function = "csiss_inventory_product_action",
        parameters = buildJsonObject {
            put("p_product_id", JsonPrimitive(productId))
            put("p_action", JsonPrimitive(action))
        }
    )

    if (action == "delete" && !imagePath.isNullOrBlank()) {
        deleteUploadedImageQuietly(imagePath)
    }
}
