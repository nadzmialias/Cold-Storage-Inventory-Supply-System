package com.csiss.inventory.ui.stock

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.google.zxing.common.BitMatrix
import java.time.LocalDate
import java.time.ZoneId

private val FefoMalaysiaZone: ZoneId = ZoneId.of("Asia/Kuala_Lumpur")

object BatchQrCodec {

    fun generateQrBitmap(
        content: String,
        sizePx: Int = 512
    ): Bitmap? = generateBarcodeBitmap(
        content = content,
        format = BarcodeFormat.QR_CODE,
        widthPx = sizePx,
        heightPx = sizePx,
        margin = 1
    )

    fun generateCode128Bitmap(
        content: String,
        widthPx: Int = 840,
        heightPx: Int = 220
    ): Bitmap? = generateBarcodeBitmap(
        content = content,
        format = BarcodeFormat.CODE_128,
        widthPx = widthPx,
        heightPx = heightPx,
        margin = 8
    )

    private fun generateBarcodeBitmap(
        content: String,
        format: BarcodeFormat,
        widthPx: Int,
        heightPx: Int,
        margin: Int
    ): Bitmap? {
        if (content.isBlank() || widthPx <= 0 || heightPx <= 0) return null
        return try {
            val hints = mapOf(
                EncodeHintType.MARGIN to margin,
                EncodeHintType.CHARACTER_SET to "UTF-8"
            )
            val bitMatrix = MultiFormatWriter().encode(
                content.trim(),
                format,
                widthPx,
                heightPx,
                hints
            )
            bitMatrixToBitmap(bitMatrix)
        } catch (_: Exception) {
            null
        }
    }

    private fun bitMatrixToBitmap(bitMatrix: BitMatrix): Bitmap {
        val width = bitMatrix.width
        val height = bitMatrix.height
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            val offset = y * width
            for (x in 0 until width) {
                pixels[offset + x] = if (bitMatrix[x, y]) Color.BLACK else Color.WHITE
            }
        }
        return createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, width, 0, 0, width, height)
        }
    }

    fun scanBatchQr(
        context: Context,
        onResult: (String?) -> Unit,
        onError: (String) -> Unit = {}
    ) {
        val options = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .enableAutoZoom()
            .build()

        val scanner = GmsBarcodeScanning.getClient(context, options)
        scanner.startScan()
            .addOnSuccessListener { barcode ->
                val raw = barcode.rawValue?.trim()
                onResult(if (!raw.isNullOrEmpty()) raw else null)
            }
            .addOnCanceledListener {
                onResult(null)
            }
            .addOnFailureListener { ex ->
                onError(ex.localizedMessage ?: "Unable to scan QR code")
            }
    }
}

data class StockBatchItem(
    val batchId: String,
    val productId: String,
    val productName: String,
    val batchCode: String,
    val expiryDate: LocalDate?,
    val quantityRemaining: Double,
    val storageZone: String = ""
)

data class FefoWarningState(
    val selectedBatch: StockBatchItem,
    val earlierBatch: StockBatchItem
)

object FefoEvaluator {

    fun checkFefo(
        selectedBatch: StockBatchItem,
        allBatches: List<StockBatchItem>,
        movementType: String,
        today: LocalDate = LocalDate.now(FefoMalaysiaZone)
    ): FefoWarningState? {
        val normalizedMode = movementType.uppercase()
        if (normalizedMode !in setOf("OUT", "DISPOSAL")) return null
        val selectedExpiry = selectedBatch.expiryDate ?: return null

        val earlierBatch = allBatches
            .asSequence()
            .mapNotNull { candidate ->
                val expiry = candidate.expiryDate ?: return@mapNotNull null
                // Never recommend switching a sale dispatch (OUT) to an already-expired batch.
                val eligibleForMode = normalizedMode != "OUT" || !expiry.isBefore(today)
                if (
                    candidate.batchId != selectedBatch.batchId &&
                    candidate.productId == selectedBatch.productId &&
                    candidate.quantityRemaining > 0.0 &&
                    eligibleForMode &&
                    expiry.isBefore(selectedExpiry)
                ) {
                    candidate to expiry
                } else {
                    null
                }
            }
            .minByOrNull { it.second }
            ?.first

        return earlierBatch?.let {
            FefoWarningState(
                selectedBatch = selectedBatch,
                earlierBatch = it
            )
        }
    }
}

@Composable
fun ScanQrButton(
    onBatchCodeScanned: (String) -> Unit,
    onScanError: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String = "Scan QR",
    enabled: Boolean = true
) {
    val context = LocalContext.current
    OutlinedButton(
        enabled = enabled,
        onClick = {
            BatchQrCodec.scanBatchQr(
                context = context,
                onResult = { scanned ->
                    if (!scanned.isNullOrBlank()) {
                        onBatchCodeScanned(scanned)
                    }
                },
                onError = onScanError
            )
        },
        modifier = modifier
    ) {
        Text(text = label, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun FefoWarningBanner(
    warning: FefoWarningState,
    onSwitchToEarlierBatch: (StockBatchItem) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.errorContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "!  FEFO Warning: Earlier Expiring Batch Available",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Selected ${warning.selectedBatch.batchCode} (exp: ${warning.selectedBatch.expiryDate}), " +
                        "but ${warning.earlierBatch.batchCode} expires earlier on ${warning.earlierBatch.expiryDate} " +
                        "(${warning.earlierBatch.quantityRemaining} remaining).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer
            )

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                Button(
                    onClick = { onSwitchToEarlierBatch(warning.earlierBatch) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("Switch to ${warning.earlierBatch.batchCode}")
                }
            }
        }
    }
}
