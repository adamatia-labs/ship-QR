package com.snipqr.app.capture

import android.graphics.Bitmap

/**
 * Holds the latest full-screen snip bitmap in memory during the handoff from
 * [CaptureSessionService] to [com.snipqr.app.crop.CropOverlayActivity], avoiding
 * Android's 1MB Binder transaction limit without writing temporary files to disk.
 */
object CapturedBitmapHolder {
    data class Payload(
        val bitmap: Bitmap,
        val capturedRotation: Int,
        val timestampMs: Long = System.currentTimeMillis()
    )

    @Volatile
    private var currentPayload: Payload? = null

    fun store(bitmap: Bitmap, rotation: Int) {
        currentPayload = Payload(bitmap = bitmap, capturedRotation = rotation)
    }

    fun peek(): Payload? = currentPayload

    fun clear() {
        currentPayload = null
    }
}
