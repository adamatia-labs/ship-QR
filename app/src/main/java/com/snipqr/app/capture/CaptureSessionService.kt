package com.snipqr.app.capture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Display
import android.view.Surface
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.snipqr.app.R
import com.snipqr.app.util.AppPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Maintains an active [MediaProjection] with a single reusable [VirtualDisplay] so that:
 * 1. Android 14+ (API 34+) never throws SecurityException from multiple createVirtualDisplay calls.
 * 2. Subsequent snips within the user's idle timeout happen in <50ms with zero system popups.
 */
class CaptureSessionService : Service() {

    sealed interface CaptureResult {
        data class Success(val bitmap: Bitmap, val rotation: Int) : CaptureResult
        data object SecureScreenBlocked : CaptureResult
        data object Failed : CaptureResult
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var currentWidth: Int = 0
    private var currentHeight: Int = 0
    private var currentDensityDpi: Int = 0
    private var idleTimeoutJob: Job? = null

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            teardownSession()
            stopSelf()
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_SESSION) {
            teardownSession()
            stopSelf()
            return START_NOT_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (resultCode != 0 && resultData != null) {
            try {
                startForegroundWithType()
                initializeProjection(resultCode, resultData)
            } catch (_: Exception) {
                teardownSession()
                stopSelf()
            }
        } else if (mediaProjection == null) {
            stopSelf()
        }

        return START_NOT_STICKY
    }

    private fun startForegroundWithType() {
        val notification = buildSessionNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun initializeProjection(resultCode: Int, resultData: Intent) {
        teardownSession()
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = manager.getMediaProjection(resultCode, resultData) ?: run {
            stopSelf()
            return
        }

        // Mandatory on Android 14+ BEFORE createVirtualDisplay
        projection.registerCallback(projectionCallback, mainHandler)
        mediaProjection = projection

        val metrics = readRealDisplayMetrics()
        currentWidth = metrics.width
        currentHeight = metrics.height
        currentDensityDpi = metrics.densityDpi

        val reader = ImageReader.newInstance(
            currentWidth,
            currentHeight,
            PixelFormat.RGBA_8888,
            2
        )
        imageReader = reader

        virtualDisplay = projection.createVirtualDisplay(
            "SnipQrCaptureDisplay",
            currentWidth,
            currentHeight,
            currentDensityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            mainHandler
        )

        _isSessionActive.value = true
        resetIdleTimer()
    }

    private suspend fun captureCurrentScreenInternal(): CaptureResult = withContext(Dispatchers.Main) {
        if (mediaProjection == null || virtualDisplay == null) {
            return@withContext CaptureResult.Failed
        }

        val metrics = readRealDisplayMetrics()
        if (metrics.width != currentWidth || metrics.height != currentHeight) {
            // Resize existing VirtualDisplay on rotation (allowed on Android 14+ without re-creating)
            currentWidth = metrics.width
            currentHeight = metrics.height
            currentDensityDpi = metrics.densityDpi

            val oldReader = imageReader
            val newReader = ImageReader.newInstance(
                currentWidth,
                currentHeight,
                PixelFormat.RGBA_8888,
                2
            )
            imageReader = newReader
            virtualDisplay?.resize(currentWidth, currentHeight, currentDensityDpi)
            virtualDisplay?.surface = newReader.surface
            oldReader?.close()
            delay(120)
        }

        val reader = imageReader ?: return@withContext CaptureResult.Failed
        val rotation = metrics.rotation

        val rawBitmap = withContext(Dispatchers.Default) {
            var extracted: Bitmap? = null
            repeat(12) { attempt ->
                val image = reader.acquireLatestImage()
                if (image != null) {
                    try {
                        val plane = image.planes[0]
                        val buffer = plane.buffer
                        val pixelStride = plane.pixelStride
                        val rowStride = plane.rowStride
                        val rowPadding = rowStride - pixelStride * image.width

                        val paddedWidth = image.width + rowPadding / pixelStride
                        val fullBitmap = Bitmap.createBitmap(
                            paddedWidth,
                            image.height,
                            Bitmap.Config.ARGB_8888
                        )
                        buffer.rewind()
                        fullBitmap.copyPixelsFromBuffer(buffer)

                        extracted = if (paddedWidth != image.width) {
                            val cropped = Bitmap.createBitmap(fullBitmap, 0, 0, image.width, image.height)
                            fullBitmap.recycle()
                            cropped
                        } else {
                            fullBitmap
                        }
                    } finally {
                        image.close()
                    }
                    return@repeat
                }
                if (attempt < 11) {
                    delay(50)
                }
            }
            extracted
        } ?: return@withContext CaptureResult.Failed

        val isSecureBlack = withContext(Dispatchers.Default) {
            isAllBlackBitmap(rawBitmap)
        }

        val timeoutMinutes = AppPreferences.getSessionTimeoutMinutes(this@CaptureSessionService)
        if (timeoutMinutes <= 0) {
            teardownSession()
            stopSelf()
        } else {
            resetIdleTimer()
        }

        if (isSecureBlack) {
            rawBitmap.recycle()
            return@withContext CaptureResult.SecureScreenBlocked
        }

        CaptureResult.Success(bitmap = rawBitmap, rotation = rotation)
    }

    /**
     * Detects FLAG_SECURE black frames by sampling a 20x20 grid across the entire screen
     * (including status bar icons and navigation pill). A real AMOLED dark app still renders
     * clock/battery/UI pixels, whereas FLAG_SECURE produces 100% pure zero RGB everywhere.
     */
    private fun isAllBlackBitmap(bitmap: Bitmap): Boolean {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return true

        val stepsX = 20
        val stepsY = 20
        for (ix in 0 until stepsX) {
            val x = ((ix + 0.5f) * w / stepsX).toInt().coerceIn(0, w - 1)
            for (iy in 0 until stepsY) {
                val y = ((iy + 0.5f) * h / stepsY).toInt().coerceIn(0, h - 1)
                val pixel = bitmap.getPixel(x, y)
                val rgb = pixel and 0x00FFFFFF
                if (rgb != 0) {
                    return false
                }
            }
        }
        return true
    }

    private fun resetIdleTimer() {
        idleTimeoutJob?.cancel()
        val minutes = AppPreferences.getSessionTimeoutMinutes(this)
        if (minutes <= 0) return
        idleTimeoutJob = serviceScope.launch {
            delay(minutes * 60_000L)
            teardownSession()
            stopSelf()
        }
    }

    private data class DisplayInfo(
        val width: Int,
        val height: Int,
        val densityDpi: Int,
        val rotation: Int
    )

    private fun readRealDisplayMetrics(): DisplayInfo {
        val dm = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val defaultDisplay = dm.getDisplay(Display.DEFAULT_DISPLAY)
        val rotation = defaultDisplay?.rotation ?: Surface.ROTATION_0

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && defaultDisplay != null) {
            val displayContext = createDisplayContext(defaultDisplay)
            val wm = displayContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val bounds = wm.maximumWindowMetrics.bounds
            val densityDpi = displayContext.resources.displayMetrics.densityDpi
            return DisplayInfo(
                width = bounds.width().coerceAtLeast(1),
                height = bounds.height().coerceAtLeast(1),
                densityDpi = densityDpi,
                rotation = rotation
            )
        }

        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        @Suppress("DEPRECATION")
        val targetDisplay = defaultDisplay ?: wm.defaultDisplay
        @Suppress("DEPRECATION")
        val realMetrics = android.util.DisplayMetrics().also {
            targetDisplay.getRealMetrics(it)
        }
        return DisplayInfo(
            width = realMetrics.widthPixels.coerceAtLeast(1),
            height = realMetrics.heightPixels.coerceAtLeast(1),
            densityDpi = realMetrics.densityDpi,
            rotation = rotation
        )
    }

    private fun teardownSession() {
        idleTimeoutJob?.cancel()
        idleTimeoutJob = null
        _isSessionActive.value = false

        virtualDisplay?.release()
        virtualDisplay = null

        imageReader?.close()
        imageReader = null

        mediaProjection?.let { proj ->
            proj.unregisterCallback(projectionCallback)
            proj.stop()
        }
        mediaProjection = null
    }

    private fun ensureNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_session),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildSessionNotification(): Notification {
        val stopIntent = Intent(this, CaptureSessionService::class.java).apply {
            action = ACTION_STOP_SESSION
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            2001,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile_snip)
            .setContentTitle(getString(R.string.notif_session_title))
            .setContentText(getString(R.string.notif_session_body))
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, getString(R.string.notif_action_stop_session), stopPendingIntent)
            .build()
    }

    override fun onDestroy() {
        teardownSession()
        if (instance === this) {
            instance = null
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "snip_session_channel"
        private const val NOTIFICATION_ID = 4101
        private const val ACTION_STOP_SESSION = "com.snipqr.app.action.STOP_SESSION"
        private const val EXTRA_RESULT_CODE = "extra_result_code"
        private const val EXTRA_RESULT_DATA = "extra_result_data"

        private val _isSessionActive = MutableStateFlow(false)
        val isSessionActive: StateFlow<Boolean> = _isSessionActive.asStateFlow()

        @Volatile
        private var instance: CaptureSessionService? = null

        fun startSession(context: Context, resultCode: Int, resultData: Intent) {
            val serviceIntent = Intent(context, CaptureSessionService::class.java).apply {
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, resultData)
            }
            context.startForegroundService(serviceIntent)
        }

        fun stopSession(context: Context) {
            if (!_isSessionActive.value) return
            val stopIntent = Intent(context, CaptureSessionService::class.java).apply {
                action = ACTION_STOP_SESSION
            }
            context.startService(stopIntent)
        }

        suspend fun captureNow(): CaptureResult {
            val activeService = instance ?: return CaptureResult.Failed
            return activeService.captureCurrentScreenInternal()
        }
    }
}
