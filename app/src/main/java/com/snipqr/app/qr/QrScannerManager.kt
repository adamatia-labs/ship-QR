package com.snipqr.app.qr

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

data class DetectedQrCode(
    val rawValue: String,
    val boundingBox: Rect,
    val kind: ParsedQrKind
) {
    fun overlaps(selectionInBitmap: Rect): Boolean {
        return Rect.intersects(boundingBox, selectionInBitmap)
    }
}

/**
 * 100% On-device QR scanner powered by the bundled ML Kit Barcode model.
 * Finds multiple QR codes anywhere on a full-resolution screenshot in ~50-100ms
 * without requiring INTERNET permission.
 */
object QrScannerManager {

    private val options: BarcodeScannerOptions by lazy {
        BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .build()
    }

    suspend fun scanBitmap(bitmap: Bitmap): List<DetectedQrCode> = withContext(Dispatchers.Default) {
        val scanner = BarcodeScanning.getClient(options)
        try {
            val inputImage = InputImage.fromBitmap(bitmap, 0)
            val barcodes = scanner.process(inputImage).await()
            barcodes.mapNotNull { barcode ->
                val raw = barcode.rawValue?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val box = barcode.boundingBox ?: Rect(0, 0, bitmap.width, bitmap.height)
                DetectedQrCode(
                    rawValue = raw,
                    boundingBox = box,
                    kind = QrPayloadParser.parse(raw)
                )
            }
        } catch (_: Exception) {
            emptyList()
        } finally {
            scanner.close()
        }
    }
}
