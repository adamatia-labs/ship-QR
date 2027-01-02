package com.snipqr.app.crop

import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Surface
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface as ComposeSurface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect as ComposeRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.snipqr.app.R
import com.snipqr.app.capture.CapturedBitmapHolder
import com.snipqr.app.pin.PinOverlayService
import com.snipqr.app.qr.DetectedQrCode
import com.snipqr.app.qr.ParsedQrKind
import com.snipqr.app.qr.QrScannerManager
import com.snipqr.app.util.ImageActionHelper
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class CropOverlayActivity : ComponentActivity() {

    private var pendingPinBitmap: Bitmap? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val payload = CapturedBitmapHolder.peek()
        if (payload == null || payload.bitmap.isRecycled) {
            finishSilently()
            return
        }

        lockScreenOrientation(payload.capturedRotation)
        configureImmersiveFullscreen()

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                UnifiedCropAndQrScreen(
                    fullBitmap = payload.bitmap,
                    onCopyImage = { cropped ->
                        ImageActionHelper.copyBitmapToClipboard(applicationContext, cropped)
                        finishSilently()
                    },
                    onShareImage = { cropped ->
                        ImageActionHelper.shareBitmapWithoutSaving(applicationContext, cropped)
                        finishSilently()
                    },
                    onPinImage = { cropped ->
                        handlePinRequest(cropped)
                    },
                    onSaveImage = { cropped ->
                        ImageActionHelper.saveBitmapToGallery(applicationContext, cropped)
                        finishSilently()
                    },
                    onOpenExternalUri = { rawUri ->
                        openExternalUriSafely(rawUri)
                        finishSilently()
                    },
                    onCopyQrText = { label, value ->
                        ImageActionHelper.copyTextToClipboard(applicationContext, label, value)
                        finishSilently()
                    },
                    onOpenWifiSettings = { password ->
                        if (password.isNotEmpty()) {
                            ImageActionHelper.copyTextToClipboard(applicationContext, "Wi-Fi Password", password)
                        }
                        openWifiSettingsSafely()
                        finishSilently()
                    },
                    onCancel = {
                        finishSilently()
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // If user just granted "Display over other apps" and came back, pin immediately!
        val waitingPin = pendingPinBitmap
        if (waitingPin != null && PinOverlayService.canDrawOverlays(this)) {
            pendingPinBitmap = null
            PinOverlayService.pinBitmap(applicationContext, waitingPin)
            finishSilently()
        }
    }

    private fun handlePinRequest(cropped: Bitmap) {
        if (PinOverlayService.canDrawOverlays(this)) {
            PinOverlayService.pinBitmap(applicationContext, cropped)
            finishSilently()
        } else {
            pendingPinBitmap = cropped
            Toast.makeText(
                applicationContext,
                R.string.msg_overlay_permission_needed,
                Toast.LENGTH_LONG
            ).show()
            PinOverlayService.openOverlayPermissionSettings(this)
        }
    }

    private fun openExternalUriSafely(rawUri: String) {
        try {
            val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse(rawUri)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(viewIntent)
        } catch (_: Exception) {
            ImageActionHelper.copyTextToClipboard(applicationContext, "QR Link", rawUri)
        }
    }

    private fun openWifiSettingsSafely() {
        try {
            val wifiIntent = Intent(Settings.ACTION_WIFI_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(wifiIntent)
        } catch (_: Exception) {
            // Password is already copied to clipboard
        }
    }

    private fun lockScreenOrientation(rotation: Int) {
        requestedOrientation = when (rotation) {
            Surface.ROTATION_90 -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            Surface.ROTATION_180 -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
            Surface.ROTATION_270 -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }

    private fun configureImmersiveFullscreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    private fun finishSilently() {
        if (pendingPinBitmap == null) {
            CapturedBitmapHolder.clear()
        }
        finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }
}

private enum class DragMode {
    NONE,
    NEW_SELECTION,
    MOVE,
    RESIZE_TOP_LEFT,
    RESIZE_TOP_RIGHT,
    RESIZE_BOTTOM_LEFT,
    RESIZE_BOTTOM_RIGHT
}

@Composable
private fun UnifiedCropAndQrScreen(
    fullBitmap: Bitmap,
    onCopyImage: suspend (Bitmap) -> Unit,
    onShareImage: suspend (Bitmap) -> Unit,
    onPinImage: (Bitmap) -> Unit,
    onSaveImage: suspend (Bitmap) -> Unit,
    onOpenExternalUri: (String) -> Unit,
    onCopyQrText: (String, String) -> Unit,
    onOpenWifiSettings: (String) -> Unit,
    onCancel: () -> Unit
) {
    BackHandler(onBack = onCancel)

    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current
    var detectedQrs by remember { mutableStateOf<List<DetectedQrCode>>(emptyList()) }
    var selectionRect by remember { mutableStateOf<ComposeRect?>(null) }
    var selectedQrOverride by remember { mutableStateOf<DetectedQrCode?>(null) }

    var dragMode by remember { mutableStateOf(DragMode.NONE) }
    var dragAnchor by remember { mutableStateOf(Offset.Zero) }
    var rectAtDragStart by remember { mutableStateOf<ComposeRect?>(null) }

    LaunchedEffect(fullBitmap) {
        detectedQrs = QrScannerManager.scanBitmap(fullBitmap)
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val viewWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val viewHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val scaleX = fullBitmap.width.toFloat() / viewWidthPx
        val scaleY = fullBitmap.height.toFloat() / viewHeightPx
        val handleTouchRadiusPx = with(density) { 28.dp.toPx() }
        val minCropSizePx = with(density) { 32.dp.toPx() }

        fun bitmapRectToView(rect: Rect): ComposeRect {
            return ComposeRect(
                left = rect.left / scaleX,
                top = rect.top / scaleY,
                right = rect.right / scaleX,
                bottom = rect.bottom / scaleY
            )
        }

        fun viewRectToBitmap(rect: ComposeRect): Rect {
            val left = (rect.left * scaleX).roundToInt().coerceIn(0, fullBitmap.width - 1)
            val top = (rect.top * scaleY).roundToInt().coerceIn(0, fullBitmap.height - 1)
            val right = (rect.right * scaleX).roundToInt().coerceIn(left + 1, fullBitmap.width)
            val bottom = (rect.bottom * scaleY).roundToInt().coerceIn(top + 1, fullBitmap.height)
            return Rect(left, top, right, bottom)
        }

        fun cropSelectedBitmap(rect: ComposeRect): Bitmap? {
            val bmpRect = viewRectToBitmap(rect)
            if (bmpRect.width() < 4 || bmpRect.height() < 4) return null
            return Bitmap.createBitmap(
                fullBitmap,
                bmpRect.left,
                bmpRect.top,
                bmpRect.width(),
                bmpRect.height()
            )
        }

        val imageBitmap = remember(fullBitmap) { fullBitmap.asImageBitmap() }

        // 1. Frozen screenshot background
        Image(
            bitmap = imageBitmap,
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize()
        )

        // 2. Dimmed overlay + clear selection cutout + QR auto-highlight boxes
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .pointerInput(detectedQrs) {
                    detectTapGestures { tapOffset ->
                        // Check if user tapped directly on a highlighted QR code
                        val tappedQr = detectedQrs.firstOrNull { qr ->
                            bitmapRectToView(qr.boundingBox)
                                .inflate(with(density) { 12.dp.toPx() })
                                .contains(tapOffset)
                        }
                        if (tappedQr != null) {
                            selectedQrOverride = tappedQr
                            selectionRect = bitmapRectToView(tappedQr.boundingBox)
                                .inflate(with(density) { 8.dp.toPx() })
                                .clampToBounds(viewWidthPx, viewHeightPx)
                        } else if (selectionRect == null) {
                            // Tapping empty space with no selection cancels cleanly
                            onCancel()
                        } else if (selectionRect?.contains(tapOffset) == false) {
                            // Tapping outside clears current selection
                            selectionRect = null
                            selectedQrOverride = null
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { startPos ->
                            selectedQrOverride = null
                            val existing = selectionRect
                            dragAnchor = startPos
                            rectAtDragStart = existing
                            dragMode = determineDragMode(existing, startPos, handleTouchRadiusPx)
                            if (dragMode == DragMode.NEW_SELECTION) {
                                selectionRect = ComposeRect(startPos, startPos)
                            }
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            val currentPos = change.position
                            when (dragMode) {
                                DragMode.NEW_SELECTION -> {
                                    selectionRect = normalizeRect(dragAnchor, currentPos)
                                        .clampToBounds(viewWidthPx, viewHeightPx)
                                }

                                DragMode.MOVE -> {
                                    val current = selectionRect ?: return@detectDragGestures
                                    val dx = dragAmount.x.coerceIn(-current.left, viewWidthPx - current.right)
                                    val dy = dragAmount.y.coerceIn(-current.top, viewHeightPx - current.bottom)
                                    selectionRect = current.translate(dx, dy)
                                }

                                DragMode.RESIZE_TOP_LEFT -> {
                                    val base = rectAtDragStart ?: return@detectDragGestures
                                    selectionRect = normalizeRect(currentPos, Offset(base.right, base.bottom))
                                        .clampToBounds(viewWidthPx, viewHeightPx)
                                }

                                DragMode.RESIZE_TOP_RIGHT -> {
                                    val base = rectAtDragStart ?: return@detectDragGestures
                                    selectionRect = normalizeRect(
                                        Offset(base.left, currentPos.y),
                                        Offset(currentPos.x, base.bottom)
                                    ).clampToBounds(viewWidthPx, viewHeightPx)
                                }

                                DragMode.RESIZE_BOTTOM_LEFT -> {
                                    val base = rectAtDragStart ?: return@detectDragGestures
                                    selectionRect = normalizeRect(
                                        Offset(currentPos.x, base.top),
                                        Offset(base.right, currentPos.y)
                                    ).clampToBounds(viewWidthPx, viewHeightPx)
                                }

                                DragMode.RESIZE_BOTTOM_RIGHT -> {
                                    val base = rectAtDragStart ?: return@detectDragGestures
                                    selectionRect = normalizeRect(Offset(base.left, base.top), currentPos)
                                        .clampToBounds(viewWidthPx, viewHeightPx)
                                }

                                DragMode.NONE -> Unit
                            }
                        },
                        onDragEnd = {
                            val finalRect = selectionRect
                            if (finalRect != null &&
                                (finalRect.width < minCropSizePx || finalRect.height < minCropSizePx)
                            ) {
                                selectionRect = null
                            }
                            dragMode = DragMode.NONE
                        }
                    )
                }
        ) {
            val activeSelection = selectionRect
            val dimAlpha = if (activeSelection == null) 0.28f else 0.56f
            drawRect(color = Color.Black.copy(alpha = dimAlpha))

            // Cut out selected snip area
            if (activeSelection != null && activeSelection.width > 2f && activeSelection.height > 2f) {
                drawRect(
                    color = Color.Transparent,
                    topLeft = activeSelection.topLeft,
                    size = activeSelection.size,
                    blendMode = BlendMode.Clear
                )
                drawRect(
                    color = Color(0xFF38BDF8),
                    topLeft = activeSelection.topLeft,
                    size = activeSelection.size,
                    style = Stroke(width = 2.dp.toPx())
                )

                // Corner handles
                val handleRadius = 6.dp.toPx()
                listOf(
                    activeSelection.topLeft,
                    activeSelection.topRight,
                    activeSelection.bottomLeft,
                    activeSelection.bottomRight
                ).forEach { corner ->
                    drawCircle(color = Color.White, radius = handleRadius + 2f, center = corner)
                    drawCircle(color = Color(0xFF0284C7), radius = handleRadius, center = corner)
                }
            }

            // Highlight every detected QR code on screen
            detectedQrs.forEach { qr ->
                val qrViewRect = bitmapRectToView(qr.boundingBox).inflate(4.dp.toPx())
                if (activeSelection == null) {
                    drawRoundRect(
                        color = Color.Transparent,
                        topLeft = qrViewRect.topLeft,
                        size = qrViewRect.size,
                        cornerRadius = CornerRadius(10.dp.toPx()),
                        blendMode = BlendMode.Clear
                    )
                }
                drawRoundRect(
                    color = Color(0xFF22D3EE),
                    topLeft = qrViewRect.topLeft,
                    size = qrViewRect.size,
                    cornerRadius = CornerRadius(10.dp.toPx()),
                    style = Stroke(width = 3.dp.toPx())
                )
            }
        }

        // 3. Top instruction pill when no region is dragged yet
        if (selectionRect == null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 44.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xDD0F172A))
                    .border(1.dp, Color(0x5538BDF8), RoundedCornerShape(50))
                    .padding(horizontal = 18.dp, vertical = 10.dp)
            ) {
                val hintText = if (detectedQrs.isNotEmpty()) {
                    "QR ${detectedQrs.size}개 자동 감지됨 (탭하여 선택) · 드래그하여 부분 캡처"
                } else {
                    "원하는 영역을 드래그하세요 · 빈 곳 탭하여 취소"
                }
                Text(
                    text = hintText,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        // 4. Unified Action Panel (QR smart actions + Snip actions)
        val activeSelection = selectionRect
        val matchingQrs = remember(activeSelection, detectedQrs, selectedQrOverride) {
            when {
                selectedQrOverride != null -> listOf(selectedQrOverride!!)
                activeSelection != null -> {
                    val bmpSelection = viewRectToBitmap(activeSelection)
                    detectedQrs.filter { it.overlaps(bmpSelection) }
                }
                // Instant 1-tap QR action even before dragging when QR is already visible on screen!
                detectedQrs.size == 1 -> detectedQrs
                else -> emptyList()
            }
        }

        if (activeSelection != null || matchingQrs.isNotEmpty()) {
            val panelEstimatedHeightPx = with(density) {
                (if (matchingQrs.isNotEmpty() && activeSelection != null) 168.dp else 104.dp).toPx()
            }
            val panelMarginPx = with(density) { 14.dp.toPx() }

            val anchorRect = activeSelection ?: matchingQrs.firstOrNull()?.let {
                bitmapRectToView(it.boundingBox)
            }

            val panelOffsetY = if (anchorRect != null) {
                val belowY = anchorRect.bottom + panelMarginPx
                val aboveY = anchorRect.top - panelEstimatedHeightPx - panelMarginPx
                when {
                    belowY + panelEstimatedHeightPx <= viewHeightPx - panelMarginPx -> belowY
                    aboveY >= panelMarginPx -> aboveY
                    else -> (viewHeightPx - panelEstimatedHeightPx - panelMarginPx * 2f)
                        .coerceAtLeast(panelMarginPx)
                }
            } else {
                viewHeightPx - panelEstimatedHeightPx - panelMarginPx * 2f
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxWidth()
                    .offset { IntOffset(0, panelOffsetY.roundToInt()) }
                    .padding(horizontal = 16.dp)
            ) {
                // Smart QR Action Card (if a QR is inside selection or auto-detected)
                matchingQrs.firstOrNull()?.let { qr ->
                    SmartQrActionCard(
                        qr = qr,
                        onOpenUri = onOpenExternalUri,
                        onCopyText = onCopyQrText,
                        onOpenWifi = onOpenWifiSettings
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }

                // Image Snip Action Bar (whenever a region is selected)
                if (activeSelection != null) {
                    SnipToolbar(
                        onCopy = {
                            cropSelectedBitmap(activeSelection)?.let { bmp ->
                                coroutineScope.launch { onCopyImage(bmp) }
                            }
                        },
                        onShare = {
                            cropSelectedBitmap(activeSelection)?.let { bmp ->
                                coroutineScope.launch { onShareImage(bmp) }
                            }
                        },
                        onPin = {
                            cropSelectedBitmap(activeSelection)?.let { bmp ->
                                onPinImage(bmp)
                            }
                        },
                        onSave = {
                            cropSelectedBitmap(activeSelection)?.let { bmp ->
                                coroutineScope.launch { onSaveImage(bmp) }
                            }
                        },
                        onDismiss = onCancel
                    )
                }
            }
        }
    }
}

@Composable
private fun SmartQrActionCard(
    qr: DetectedQrCode,
    onOpenUri: (String) -> Unit,
    onCopyText: (String, String) -> Unit,
    onOpenWifi: (String) -> Unit
) {
    ComposeSurface(
        shape = RoundedCornerShape(16.dp),
        color = Color(0xF20F172A),
        tonalElevation = 8.dp,
        modifier = Modifier
            .border(1.dp, Color(0x8822D3EE), RoundedCornerShape(16.dp))
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Column(modifier = Modifier.weight(1f, fill = false)) {
                val badgeTitle = when (qr.kind) {
                    is ParsedQrKind.Url -> "QR 링크 감지 (도메인 확인)"
                    is ParsedQrKind.Wifi -> "Wi-Fi QR · ${qr.kind.ssid}"
                    is ParsedQrKind.PaymentUri -> "결제 QR · ${qr.kind.schemeLabel}"
                    is ParsedQrKind.PlainText -> "QR 텍스트 감지"
                }
                val subtitle = when (qr.kind) {
                    is ParsedQrKind.Url -> qr.kind.hostPreview
                    is ParsedQrKind.Wifi -> if (qr.kind.password.isNotEmpty()) "보안: ${qr.kind.securityType}" else "오픈 네트워크"
                    is ParsedQrKind.PaymentUri -> qr.kind.rawUri
                    is ParsedQrKind.PlainText -> qr.kind.preview
                }
                Text(
                    text = badgeTitle,
                    color = Color(0xFF38BDF8),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = subtitle,
                    color = Color.White,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                when (val kind = qr.kind) {
                    is ParsedQrKind.Url -> {
                        Button(
                            onClick = { onOpenUri(kind.fullUrl) },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7))
                        ) {
                            Text("열기", fontSize = 12.sp, color = Color.White)
                        }
                        OutlinedButton(onClick = { onCopyText("QR URL", kind.fullUrl) }) {
                            Text("복사", fontSize = 12.sp, color = Color.White)
                        }
                    }

                    is ParsedQrKind.Wifi -> {
                        Button(
                            onClick = { onOpenWifi(kind.password) },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7))
                        ) {
                            Text(
                                text = if (kind.password.isNotEmpty()) "비번 복사·설정" else "Wi-Fi 설정",
                                fontSize = 12.sp,
                                color = Color.White
                            )
                        }
                    }

                    is ParsedQrKind.PaymentUri -> {
                        Button(
                            onClick = { onOpenUri(kind.rawUri) },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7))
                        ) {
                            Text("결제 앱 열기", fontSize = 12.sp, color = Color.White)
                        }
                        OutlinedButton(onClick = { onCopyText("Payment QR", kind.rawUri) }) {
                            Text("복사", fontSize = 12.sp, color = Color.White)
                        }
                    }

                    is ParsedQrKind.PlainText -> {
                        Button(
                            onClick = { onCopyText("QR Text", kind.fullText) },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7))
                        ) {
                            Text("텍스트 복사", fontSize = 12.sp, color = Color.White)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SnipToolbar(
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onPin: () -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit
) {
    ComposeSurface(
        shape = RoundedCornerShape(50),
        color = Color(0xF20F172A),
        tonalElevation = 10.dp,
        modifier = Modifier
            .border(1.dp, Color(0x4494A3B8), RoundedCornerShape(50))
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            ToolbarChip(label = "복사", highlight = true, onClick = onCopy)
            ToolbarChip(label = "공유", highlight = false, onClick = onShare)
            ToolbarChip(label = "고정", highlight = false, onClick = onPin)
            ToolbarChip(label = "저장", highlight = false, onClick = onSave)
            ToolbarChip(label = "✕", highlight = false, onClick = onDismiss)
        }
    }
}

@Composable
private fun ToolbarChip(
    label: String,
    highlight: Boolean,
    onClick: () -> Unit
) {
    val bg = if (highlight) Color(0xFF0284C7) else Color.Transparent
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 8.dp)
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = if (highlight) FontWeight.Bold else FontWeight.Medium
        )
    }
}

private fun determineDragMode(
    existing: ComposeRect?,
    point: Offset,
    handleRadius: Float
): DragMode {
    if (existing == null) return DragMode.NEW_SELECTION
    return when {
        (point - existing.topLeft).getDistance() <= handleRadius -> DragMode.RESIZE_TOP_LEFT
        (point - existing.topRight).getDistance() <= handleRadius -> DragMode.RESIZE_TOP_RIGHT
        (point - existing.bottomLeft).getDistance() <= handleRadius -> DragMode.RESIZE_BOTTOM_LEFT
        (point - existing.bottomRight).getDistance() <= handleRadius -> DragMode.RESIZE_BOTTOM_RIGHT
        existing.contains(point) -> DragMode.MOVE
        else -> DragMode.NEW_SELECTION
    }
}

private fun normalizeRect(a: Offset, b: Offset): ComposeRect {
    return ComposeRect(
        left = min(a.x, b.x),
        top = min(a.y, b.y),
        right = max(a.x, b.x),
        bottom = max(a.y, b.y)
    )
}

private fun ComposeRect.clampToBounds(maxW: Float, maxH: Float): ComposeRect {
    val clampedLeft = left.coerceIn(0f, maxW)
    val clampedTop = top.coerceIn(0f, maxH)
    val clampedRight = right.coerceIn(clampedLeft, maxW)
    val clampedBottom = bottom.coerceIn(clampedTop, maxH)
    return ComposeRect(
        left = clampedLeft,
        top = clampedTop,
        right = clampedRight,
        bottom = clampedBottom
    )
}
