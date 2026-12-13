package com.csiss.inventory.ui.inventory

import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.csiss.inventory.data.SupabaseClientProvider
import com.csiss.inventory.data.decodeSampledBitmapFromBytes
import com.csiss.inventory.data.decodeSampledBitmapFromUri
import io.github.jan.supabase.storage.storage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

internal val Ink = Color(0xFF182B48)
internal val Muted = Color(0xFF718198)
internal val Blue = Color(0xFF132945)
internal val Background = Color(0xFFF1F6FB)
internal val Line = Color(0xFFE0E6EF)
internal val White = Color.White
internal val Red = Color(0xFFE45465)
internal val Shape = RoundedCornerShape(16.dp)
internal val DateFormat = DateTimeFormatter.ofPattern("dd/MM/uuuu")
    .withResolverStyle(ResolverStyle.STRICT)

private const val THUMBNAIL_MAX_PX = 512

private object ProductImageCache {
    private val maxCacheKb = ((Runtime.getRuntime().maxMemory() / 1024L) / 8L)
        .coerceIn(4096L, 16384L)
        .toInt()

    private val cache = object : LruCache<String, Bitmap>(maxCacheKb) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.allocationByteCount / 1024).coerceAtLeast(1)
    }

    fun get(key: String): Bitmap? = cache.get(key)

    fun put(key: String, bitmap: Bitmap) {
        cache.put(key, bitmap)
    }
}

@Composable
internal fun ProductCard(product: Product, today: LocalDate, onClick: (() -> Unit)? = null) {
    val status = product.status(today)
    val content: @Composable () -> Unit = {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(56.dp)
                    .background(Color(0xFFEAF3FE), RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center
            ) {
                ProductThumbnail(
                    uri = product.photo,
                    imagePath = product.imagePath,
                    productName = product.name
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = product.name,
                    color = Ink,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = product.category,
                    color = Muted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${product.quantity.display()} ${product.unit}",
                    color = Muted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = status.title,
                color = status.foreground,
                fontSize = 10.sp,
                modifier = Modifier
                    .background(status.background, RoundedCornerShape(8.dp))
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            )
            if (onClick != null) {
                Text(
                    text = " ›",
                    color = Color(0xFF34B9DB),
                    modifier = Modifier.clearAndSetSemantics {}
                )
            }
        }
    }

    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = White,
            content = content
        )
    } else {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = White,
            content = content
        )
    }
}

@Composable
internal fun ProductThumbnail(
    uri: Uri?,
    imagePath: String?,
    productName: String = ""
) {
    val resolver = LocalContext.current.contentResolver
    val cacheKey = remember(uri, imagePath) {
        when {
            !imagePath.isNullOrBlank() -> "storage:$imagePath"
            uri != null -> "uri:$uri"
            else -> null
        }
    }

    val bitmap by produceState<Bitmap?>(
        initialValue = cacheKey?.let { ProductImageCache.get(it) },
        uri,
        imagePath,
        resolver
    ) {
        if (cacheKey == null) {
            value = null
            return@produceState
        }

        val cached = ProductImageCache.get(cacheKey)
        if (cached != null) {
            value = cached
            return@produceState
        }

        value = withContext(Dispatchers.IO) {
            try {
                val decoded = when {
                    !imagePath.isNullOrBlank() -> {
                        val bytes = SupabaseClientProvider.client.storage
                            .from("product-images")
                            .downloadAuthenticated(imagePath)
                        decodeSampledBitmapFromBytes(bytes, THUMBNAIL_MAX_PX)
                    }
                    uri != null -> decodeSampledBitmapFromUri(resolver, uri, THUMBNAIL_MAX_PX)
                    else -> null
                }
                if (decoded != null) {
                    ProductImageCache.put(cacheKey, decoded)
                }
                decoded
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                android.util.Log.w("InventoryImage", error.javaClass.simpleName)
                null
            }
        }
    }

    val image = bitmap
    if (image == null) {
        Text(
            text = "❄",
            color = Blue,
            modifier = Modifier.clearAndSetSemantics {}
        )
    } else {
        Image(
            bitmap = image.asImageBitmap(),
            contentDescription = if (productName.isNotBlank()) "$productName photo" else "Product photo",
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(8.dp)),
            contentScale = ContentScale.Crop
        )
    }
}

@Composable
internal fun Field(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    keyboard: KeyboardType = KeyboardType.Text,
    placeholder: String = "",
    enabled: Boolean = true
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        placeholder = if (placeholder.isEmpty()) null else { { Text(placeholder) } },
        enabled = enabled,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        singleLine = true,
        shape = Shape,
        modifier = Modifier.fillMaxWidth(),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = White,
            unfocusedContainerColor = White,
            disabledContainerColor = Background,
            unfocusedBorderColor = Line,
            focusedBorderColor = Blue,
            focusedTextColor = Ink,
            unfocusedTextColor = Ink,
            focusedLabelColor = Blue,
            unfocusedLabelColor = Muted
        )
    )
}

@Composable
internal fun ScreenTitle(
    title: String,
    caption: String,
    back: () -> Unit,
    backEnabled: Boolean = true
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        TextButton(
            onClick = back,
            enabled = backEnabled,
            contentPadding = PaddingValues(0.dp),
            modifier = Modifier.heightIn(min = 48.dp)
        ) {
            Text(
                text = "‹ Back",
                color = if (backEnabled) Blue else Muted,
                fontSize = 14.sp
            )
        }

        Text(
            text = title,
            color = Ink,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold
        )

        Text(
            text = caption,
            color = Muted,
            fontSize = 12.sp
        )
    }
}

@Composable
internal fun PrimaryButton(
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    loading: Boolean = false
) {
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = Blue,
            contentColor = White
        )
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                color = White,
                strokeWidth = 2.dp
            )
        } else {
            Text(
                text = label,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}
