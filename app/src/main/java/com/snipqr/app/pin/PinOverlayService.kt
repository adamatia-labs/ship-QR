package com.snipqr.app.pin

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.snipqr.app.R
import com.snipqr.app.util.ImageActionHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Floating "Pin to Screen" sticky-note overlay service.
 * Uses FLAG_NOT_FOCUSABLE so the user can freely type into bank apps, messengers,
 * or notes behind the pinned screenshot without losing keyboard focus.
 */
class PinOverlayService : Service() {

    private data class ActivePin(
        val rootView: View,
        val bitmap: Bitmap
    )

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var overlayContext: Context
    private lateinit var windowManager: WindowManager
    private val activePins = mutableListOf<ActivePin>()

    override fun onCreate() {
        super.onCreate()
        val dm = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val defaultDisplay = dm.getDisplay(Display.DEFAULT_DISPLAY)
        overlayContext = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && defaultDisplay != null) {
            createWindowContext(
                defaultDisplay,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                null
            )
        } else if (defaultDisplay != null) {
            createDisplayContext(defaultDisplay)
        } else {
            this
        }
        windowManager = overlayContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CLOSE_ALL_PINS) {
            removeAllPins()
            stopSelf()
            return START_NOT_STICKY
        }

        if (!canDrawOverlays(this)) {
            pendingBitmaps.clear()
            stopSelf()
            return START_NOT_STICKY
        }

        startForegroundSafely()

        while (true) {
            val nextBitmap = pendingBitmaps.poll() ?: break
            addFloatingPin(nextBitmap)
        }

        if (activePins.isEmpty()) {
            stopSelf()
        }

        return START_NOT_STICKY
    }

    private fun startForegroundSafely() {
        val notification = buildPinNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun addFloatingPin(bitmap: Bitmap) {
        if (activePins.size >= MAX_CONCURRENT_PINS) {
            removePin(activePins.first())
        }

        val (screenWidth, screenHeight) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.maximumWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            overlayContext.resources.displayMetrics.widthPixels to
                overlayContext.resources.displayMetrics.heightPixels
        }

        val maxInitialWidth = (screenWidth * 0.58f).roundToInt()
        val minPinWidth = dpToPx(110f)
        val maxPinWidth = (screenWidth * 0.90f).roundToInt()

        val aspect = bitmap.height.toFloat() / bitmap.width.toFloat().coerceAtLeast(1f)
        var currentImgWidth = bitmap.width.coerceIn(minPinWidth, maxInitialWidth)
        var currentImgHeight = (currentImgWidth * aspect).roundToInt().coerceAtLeast(dpToPx(48f))

        val cardBackground = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPx(14f).toFloat()
            setColor(Color.parseColor("#EE0F172A"))
            setStroke(dpToPx(1.5f), Color.parseColor("#AA38BDF8"))
        }

        val container = FrameLayout(overlayContext).apply {
            background = cardBackground
            elevation = dpToPx(10f).toFloat()
            clipToOutline = true
            setPadding(dpToPx(3f), dpToPx(3f), dpToPx(3f), dpToPx(3f))
        }

        val imageView = ImageView(overlayContext).apply {
            setImageBitmap(bitmap)
            scaleType = ImageView.ScaleType.FIT_XY
            layoutParams = FrameLayout.LayoutParams(currentImgWidth, currentImgHeight)
        }
        container.addView(imageView)

        // Top mini control bar (toggled on single tap)
        val controlsBar = LinearLayout(overlayContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(10f).toFloat()
                setColor(Color.parseColor("#CC0F172A"))
            }
            setPadding(dpToPx(6f), dpToPx(4f), dpToPx(6f), dpToPx(4f))
            visibility = View.VISIBLE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply {
                setMargins(dpToPx(6f), dpToPx(6f), dpToPx(6f), dpToPx(6f))
            }
        }

        var isTranslucent = false
        val opacityBtn = createMiniActionButton("50%") {
            isTranslucent = !isTranslucent
            container.alpha = if (isTranslucent) 0.45f else 1.0f
        }
        val copyBtn = createMiniActionButton("복사") {
            serviceScope.launch {
                ImageActionHelper.copyBitmapToClipboard(applicationContext, bitmap)
            }
        }

        val pinEntry = ActivePin(rootView = container, bitmap = bitmap)
        val closeBtn = createMiniActionButton("✕") {
            removePin(pinEntry)
            if (activePins.isEmpty()) {
                stopSelf()
            }
        }

        controlsBar.addView(opacityBtn)
        controlsBar.addView(copyBtn)
        controlsBar.addView(closeBtn)
        container.addView(controlsBar)

        val cascadeOffset = activePins.size * dpToPx(22f)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (dpToPx(20f) + cascadeOffset).coerceAtMost(screenWidth - currentImgWidth)
            y = (dpToPx(96f) + cascadeOffset).coerceAtMost(screenHeight - currentImgHeight)
        }

        val scaleDetector = ScaleGestureDetector(
            overlayContext,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    val newWidth = (currentImgWidth * detector.scaleFactor)
                        .roundToInt()
                        .coerceIn(minPinWidth, maxPinWidth)
                    val newHeight = (newWidth * aspect).roundToInt().coerceAtLeast(dpToPx(48f))
                    currentImgWidth = newWidth
                    currentImgHeight = newHeight
                    imageView.layoutParams = FrameLayout.LayoutParams(newWidth, newHeight)
                    windowManager.updateViewLayout(container, params)
                    return true
                }
            }
        )

        var downRawX = 0f
        var downRawY = 0f
        var startParamX = 0
        var startParamY = 0
        var dragged = false
        val touchSlop = dpToPx(8f)

        container.setOnTouchListener { _, event ->
            scaleDetector.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startParamX = params.x
                    startParamY = params.y
                    dragged = false
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    if (!scaleDetector.isInProgress) {
                        val dx = event.rawX - downRawX
                        val dy = event.rawY - downRawY
                        if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                            dragged = true
                        }
                        if (dragged) {
                            params.x = (startParamX + dx.roundToInt())
                                .coerceIn(0, (screenWidth - dpToPx(64f)).coerceAtLeast(0))
                            params.y = (startParamY + dy.roundToInt())
                                .coerceIn(0, (screenHeight - dpToPx(64f)).coerceAtLeast(0))
                            windowManager.updateViewLayout(container, params)
                        }
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    if (!dragged && !scaleDetector.isInProgress) {
                        controlsBar.visibility =
                            if (controlsBar.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                    }
                    true
                }

                else -> false
            }
        }

        windowManager.addView(container, params)
        activePins.add(pinEntry)
    }

    private fun createMiniActionButton(text: String, onClick: () -> Unit): TextView {
        return TextView(overlayContext).apply {
            this.text = text
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(dpToPx(8f), dpToPx(4f), dpToPx(8f), dpToPx(4f))
            setOnClickListener { onClick() }
        }
    }

    private fun removePin(pin: ActivePin) {
        if (activePins.remove(pin)) {
            try {
                windowManager.removeView(pin.rootView)
            } catch (_: Exception) {
                // View already detached
            }
        }
    }

    private fun removeAllPins() {
        activePins.toList().forEach { removePin(it) }
        activePins.clear()
    }

    private fun dpToPx(dp: Float): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp,
            resources.displayMetrics
        ).roundToInt()
    }

    private fun ensureNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_pin),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildPinNotification(): Notification {
        val closeIntent = Intent(this, PinOverlayService::class.java).apply {
            action = ACTION_CLOSE_ALL_PINS
        }
        val closePendingIntent = PendingIntent.getService(
            this,
            3001,
            closeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile_snip)
            .setContentTitle(getString(R.string.notif_pin_title))
            .setContentText(getString(R.string.notif_pin_body))
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, getString(R.string.notif_action_close_pins), closePendingIntent)
            .build()
    }

    override fun onDestroy() {
        removeAllPins()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "snip_pin_overlay_channel"
        private const val NOTIFICATION_ID = 4102
        private const val MAX_CONCURRENT_PINS = 4
        private const val ACTION_CLOSE_ALL_PINS = "com.snipqr.app.action.CLOSE_ALL_PINS"

        private val pendingBitmaps = ConcurrentLinkedQueue<Bitmap>()

        fun canDrawOverlays(context: Context): Boolean {
            return Settings.canDrawOverlays(context)
        }

        fun openOverlayPermissionSettings(context: Context) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }

        fun pinBitmap(context: Context, bitmap: Bitmap) {
            pendingBitmaps.offer(bitmap)
            val serviceIntent = Intent(context, PinOverlayService::class.java)
            context.startForegroundService(serviceIntent)
        }
    }
}
