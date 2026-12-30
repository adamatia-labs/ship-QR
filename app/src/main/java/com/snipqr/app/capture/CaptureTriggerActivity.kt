package com.snipqr.app.capture

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.snipqr.app.R
import com.snipqr.app.crop.CropOverlayActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Invisible zero-UI bridge launched when the user taps the Quick Settings Tile.
 * Waits briefly for the notification shade to finish collapsing, reuses an active
 * [CaptureSessionService] if available, or requests MediaProjection permission once.
 */
class CaptureTriggerActivity : ComponentActivity() {

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            CaptureSessionService.startSession(applicationContext, result.resultCode, data)
            lifecycleScope.launch {
                val ready = withTimeoutOrNull(2_000L) {
                    CaptureSessionService.isSessionActive.first { it }
                } ?: false

                if (!ready) {
                    Toast.makeText(
                        applicationContext,
                        R.string.msg_capture_failed,
                        Toast.LENGTH_SHORT
                    ).show()
                    finishWithoutAnimation()
                    return@launch
                }

                // Wait for the system permission dialog fade-out animation to clear the screen
                delay(220L)
                performCaptureAndProceed()
            }
        } else {
            finishWithoutAnimation()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val skipShadeDelay = intent?.getBooleanExtra(EXTRA_SKIP_SHADE_DELAY, false) ?: false

        lifecycleScope.launch {
            if (!skipShadeDelay) {
                // Allow Quick Settings shade collapse animation to complete cleanly
                delay(330L)
            }

            if (CaptureSessionService.isSessionActive.value) {
                performCaptureAndProceed()
            } else {
                requestProjectionPermission()
            }
        }
    }

    private fun requestProjectionPermission() {
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val captureIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // Pre-selects full screen instead of single-app dropdown on Android 14+
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            manager.createScreenCaptureIntent()
        }
        projectionLauncher.launch(captureIntent)
    }

    private suspend fun performCaptureAndProceed() {
        when (val result = CaptureSessionService.captureNow()) {
            is CaptureSessionService.CaptureResult.Success -> {
                CapturedBitmapHolder.store(result.bitmap, result.rotation)
                val cropIntent = Intent(applicationContext, CropOverlayActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                }
                startActivity(cropIntent)
            }

            CaptureSessionService.CaptureResult.SecureScreenBlocked -> {
                Toast.makeText(
                    applicationContext,
                    R.string.msg_secure_screen_blocked,
                    Toast.LENGTH_SHORT
                ).show()
            }

            CaptureSessionService.CaptureResult.Failed -> {
                Toast.makeText(
                    applicationContext,
                    R.string.msg_capture_failed,
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        finishWithoutAnimation()
    }

    private fun finishWithoutAnimation() {
        finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    companion object {
        const val EXTRA_SKIP_SHADE_DELAY = "extra_skip_shade_delay"
    }
}
