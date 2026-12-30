package com.snipqr.app.ui.main

import android.Manifest
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.snipqr.app.R
import com.snipqr.app.capture.CaptureSessionService
import com.snipqr.app.capture.CaptureTriggerActivity
import com.snipqr.app.pin.PinOverlayService
import com.snipqr.app.tile.SnipTileService
import com.snipqr.app.util.AppPreferences

class MainActivity : ComponentActivity() {

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Optional convenience for notification Stop button */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)

        requestNotificationPermissionIfNeeded()

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                var showLegacyTileGuide by remember { mutableStateOf(false) }

                OnboardingAndSettingsScreen(
                    onAddQuickTile = {
                        requestAddQuickSettingsTile(
                            onShowManualGuide = { showLegacyTileGuide = true }
                        )
                    },
                    onTestSnipNow = {
                        val triggerIntent = Intent(this, CaptureTriggerActivity::class.java).apply {
                            putExtra(CaptureTriggerActivity.EXTRA_SKIP_SHADE_DELAY, true)
                        }
                        startActivity(triggerIntent)
                    },
                    onRequestOverlayPermission = {
                        PinOverlayService.openOverlayPermissionSettings(this)
                    },
                    onStopActiveSession = {
                        CaptureSessionService.stopSession(applicationContext)
                    }
                )

                if (showLegacyTileGuide) {
                    AlertDialog(
                        onDismissRequest = { showLegacyTileGuide = false },
                        title = { Text("상단 퀵패널에 추가하는 방법") },
                        text = {
                            Text(
                                "1. 화면 맨 위에서 아래로 두 번 쓸어내려 빠른 설정 패널을 엽니다.\n" +
                                    "2. 편집(연필 아이콘) 버튼을 누릅니다.\n" +
                                    "3. 'Snip & QR (부분 캡처·QR)' 타일을 위쪽 활성 영역으로 끌어다 놓으면 완료됩니다."
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = { showLegacyTileGuide = false }) {
                                Text("확인")
                            }
                        }
                    )
                }
            }
        }
    }

    private fun requestAddQuickSettingsTile(onShowManualGuide: () -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val statusBarManager = getSystemService(StatusBarManager::class.java)
            if (statusBarManager == null) {
                onShowManualGuide()
                return
            }
            statusBarManager.requestAddTileService(
                ComponentName(this, SnipTileService::class.java),
                getString(R.string.tile_label),
                Icon.createWithResource(this, R.drawable.ic_tile_snip),
                mainExecutor
            ) { resultCode ->
                when (resultCode) {
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> {
                        Toast.makeText(this, R.string.msg_tile_added, Toast.LENGTH_LONG).show()
                    }
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> {
                        Toast.makeText(this, R.string.msg_tile_already_added, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        } else {
            onShowManualGuide()
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}

@Composable
private fun OnboardingAndSettingsScreen(
    onAddQuickTile: () -> Unit,
    onTestSnipNow: () -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onStopActiveSession: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val isSessionActive by CaptureSessionService.isSessionActive.collectAsState()
    var overlayGranted by remember { mutableStateOf(PinOverlayService.canDrawOverlays(context)) }
    var timeoutMinutes by remember {
        mutableIntStateOf(AppPreferences.getSessionTimeoutMinutes(context))
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                overlayGranted = PinOverlayService.canDrawOverlays(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B1120))
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Header
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = "Snip & QR",
                color = Color.White,
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "갤러리를 더럽히지 않는 1초 영역 캡처 & 자동 화면 QR 리더",
                color = Color(0xFF94A3B8),
                fontSize = 14.sp
            )
        }

        // Privacy Trust Badge
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = Color(0xFF0F2922),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Color(0xFF10B981), RoundedCornerShape(16.dp))
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "100% Offline · 네트워크 권한 제로",
                    color = Color(0xFF34D399),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "이 앱은 인터넷 접근 권한(INTERNET) 자체를 포함하지 않습니다. 모든 캡처 이미지와 QR 인식은 기기 내부에서만 처리됩니다.",
                    color = Color(0xFFD1FAE5),
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )
            }
        }

        // Primary Step 1: Add Quick Settings Tile
        CardSection(
            title = "1. 상단 퀵패널 버튼 등록",
            subtitle = "어떤 앱을 보고 있든 상단바를 내려 터치 한 번으로 화면을 멈추고 원하는 부분만 복사하거나 QR을 읽습니다."
        ) {
            Button(
                onClick = onAddQuickTile,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "상단 퀵패널에 타일 추가하기",
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(vertical = 4.dp)
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            OutlinedButton(
                onClick = onTestSnipNow,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "지금 바로 캡처·QR 테스트해 보기",
                    color = Color(0xFF38BDF8)
                )
            }
        }

        // Session Timeout Settings (solves MediaProjection repeated popup fatigue)
        CardSection(
            title = "2. 연속 캡처 대기 시간 (팝업 최소화)",
            subtitle = "한 번 화면 캡처를 허용하면 설정한 시간 동안 재팝업 없이 0.3초 만에 즉시 크롭 화면이 열립니다."
        ) {
            val options = listOf(
                30 to "30분 (추천)",
                15 to "15분",
                60 to "60분",
                0 to "매번 종료"
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                options.forEach { (mins, label) ->
                    val selected = timeoutMinutes == mins
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) Color(0xFF0284C7) else Color(0xFF1E293B))
                            .clickable {
                                timeoutMinutes = mins
                                AppPreferences.setSessionTimeoutMinutes(context, mins)
                            }
                            .padding(vertical = 10.dp)
                    ) {
                        Text(
                            text = label,
                            color = if (selected) Color.White else Color(0xFFCBD5E1),
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                }
            }

            if (isSessionActive) {
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF1E293B))
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = "● 현재 즉시 캡처 세션 활성 중",
                        color = Color(0xFF38BDF8),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    TextButton(onClick = onStopActiveSession) {
                        Text("세션 종료", color = Color(0xFFF87171), fontSize = 12.sp)
                    }
                }
            }
        }

        // Lazy Permission Card: Pin to Screen
        CardSection(
            title = "3. 화면 위 고정 (Pin to Screen)",
            subtitle = "계좌번호, 인증번호, 주소를 잘라 포스트잇처럼 화면 위에 띄워두고 뒤쪽 앱에 바로 타이핑할 수 있습니다."
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (overlayGranted) "다른 앱 위에 표시 권한: 허용됨 ✓" else "다른 앱 위에 표시 권한: 미허용 (선택)",
                    color = if (overlayGranted) Color(0xFF34D399) else Color(0xFF94A3B8),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
                if (!overlayGranted) {
                    OutlinedButton(
                        onClick = onRequestOverlayPermission,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("권한 허용", fontSize = 12.sp, color = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
private fun CardSection(
    title: String,
    subtitle: String,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = Color(0xFF131C31),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, Color(0xFF1E293B), RoundedCornerShape(18.dp))
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Text(
                text = title,
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = subtitle,
                color = Color(0xFF94A3B8),
                fontSize = 12.sp,
                lineHeight = 18.sp
            )
            Spacer(modifier = Modifier.height(14.dp))
            content()
        }
    }
}
