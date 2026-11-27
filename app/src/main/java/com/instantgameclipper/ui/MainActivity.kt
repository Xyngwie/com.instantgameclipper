package com.instantgameclipper.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.instantgameclipper.service.ClipperForegroundService
import com.instantgameclipper.service.ServiceState

class MainActivity : ComponentActivity() {
    private var resumeTick by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    SetupScreen(resumeTick = resumeTick)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumeTick++
    }
}

@Composable
private fun SetupScreen(resumeTick: Int) {
    val context = LocalContext.current
    val running by ServiceState.isRunning.collectAsState()

    var notificationGranted by remember {
        mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled())
    }
    var overlayGranted by remember {
        mutableStateOf(Settings.canDrawOverlays(context))
    }
    var recordGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        notificationGranted = NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    val recordLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        recordGranted = granted
    }

    val overlayLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        overlayGranted = Settings.canDrawOverlays(context)
    }

    val projectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            ClipperForegroundService.start(context, result.resultCode, data)
        }
    }

    fun refresh(): Boolean {
        val notif = NotificationManagerCompat.from(context).areNotificationsEnabled()
        val overlay = Settings.canDrawOverlays(context)
        val record = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        notificationGranted = notif
        overlayGranted = overlay
        recordGranted = record
        return notif && overlay
    }

    LaunchedEffect(resumeTick) {
        refresh()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("InstantGameClipper", style = MaterialTheme.typography.headlineSmall)
        Text("権限を揃えて「開始」を押すと画面収録の許可後に待機します。CLIPボタンで直近30秒を保存します。")

        PermissionRow("通知", notificationGranted, "許可する") {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                notificationGranted = true
            }
        }

        PermissionRow("オーバーレイ", overlayGranted, "設定を開く") {
            overlayLauncher.launch(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:${context.packageName}"),
                ),
            )
        }

        PermissionRow("内部音声 (RECORD_AUDIO / 任意)", recordGranted, "許可する") {
            recordLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }

        val ready = notificationGranted && overlayGranted
        Text(
            when {
                running -> "サービス: 稼働中（直近40秒をバッファ中）"
                ready -> "サービス: 開始できます（開始時に画面収録を許可）"
                else -> "サービス: 先に通知とオーバーレイを許可してください"
            },
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Button(
                onClick = {
                    val isReadyNow = refresh()
                    if (!isReadyNow) return@Button
                    val manager = context.getSystemService(MediaProjectionManager::class.java)
                    projectionLauncher.launch(manager.createScreenCaptureIntent())
                },
                enabled = !running && ready,
            ) { Text("開始") }

            OutlinedButton(
                onClick = { ClipperForegroundService.stop(context) },
                enabled = running,
            ) { Text("停止") }
        }

        Button(
            onClick = { ClipperForegroundService.export(context) },
            enabled = running,
        ) { Text("直近30秒を保存") }

        OutlinedButton(onClick = { refresh() }) { Text("状態を再読み込み") }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    granted: Boolean,
    buttonLabel: String,
    onClick: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(if (granted) "許可済み" else "未許可")
        if (!granted) {
            Button(onClick = onClick) { Text(buttonLabel) }
        }
    }
}
