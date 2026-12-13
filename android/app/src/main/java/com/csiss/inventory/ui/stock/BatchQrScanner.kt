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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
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
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.time.LocalDate
import androidx.core.graphics.createBitmap
import androidx.core.graphics.set

private val icons: Any
    get() {
        TODO()
    }


object BatchQrCodec {

    fun generateQrBitmap(
        content: String,
        sizePx: Int = 512
    ): Bitmap? {
        if (content.isBlank() || sizePx <= 0) return null
        return try {
            val hints = mapOf(
                EncodeHintType.MARGIN to 1,
                EncodeHintType.CHARACTER_SET to "UTF-8"
            )
            val bitMatrix = QRCodeWriter().encode(
                content.trim(),
                BarcodeFormat.QR_CODE,
                sizePx,
                sizePx,
                hints
            )
            val bitmap = createBitmap(sizePx, sizePx)
            for (x in 0 until sizePx) {
                for (y in 0 until sizePx) {
                    bitmap[x, y] = if (bitMatrix[x, y]) Color.BLACK else Color.WHITE
                }
            }
            bitmap
        } catch (_: Exception) {
            null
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
        movementType: String
    ): FefoWarningState? {
        if (movementType.uppercase() !in setOf("OUT", "DISPOSAL")) return null
        val selectedExpiry = selectedBatch.expiryDate ?: return null

        val earlierBatch = allBatches
            .asSequence()
            .filter { candidate ->
                candidate.batchId != selectedBatch.batchId &&
                        candidate.productId == selectedBatch.productId &&
                        candidate.quantityRemaining > 0.0 &&
                        candidate.expiryDate != null &&
                        candidate.expiryDate.isBefore(selectedExpiry)
            }
            .minByOrNull { it.expiryDate!! }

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
    label: String = "Scan QR"
) {
    val context = LocalContext.current
    OutlinedButton(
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
        Icon(
            imageVector = Icons.Outlined.QrCodeScanner,
            contentDescription = label,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(label)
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
                Icon(
                    imageVector = Icons.Outlined.WarningAmber,
                    contentDescription = "FEFO Warning",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "FEFO Warning: Earlier Expiring Batch Available",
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
