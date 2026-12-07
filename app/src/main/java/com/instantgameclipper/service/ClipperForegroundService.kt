package com.instantgameclipper.service

import android.app.Activity
import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcelable
import android.util.Log
import android.widget.Toast
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.instantgameclipper.capture.CaptureRuntime
import com.instantgameclipper.exporter.ClipExporter
import com.instantgameclipper.overlay.ClipOverlay
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class ClipperForegroundService : Service() {

    private var mediaProjection: MediaProjection? = null
    private var projectionResultCode: Int = Activity.RESULT_CANCELED
    private var projectionResultData: Intent? = null
    private var activeClipDurationSec: Int = ClipperPrefs.DEFAULT_CLIP_DURATION_SEC
    private val exportExecutor = Executors.newSingleThreadExecutor()
    private val exporting = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var overlay: ClipOverlay? = null

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.i(TAG, "MediaProjection stopped")
            overlay?.hide()
            CaptureRuntime.session.stop()
            releaseProjection()
            stopSelf()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        overlay = ClipOverlay(applicationContext)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> handleStart(intent)
            ACTION_EXPORT -> handleExport()
            ACTION_STOP -> stopSelf()
            else -> {
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        overlay?.hide()
        overlay = null
        exportExecutor.shutdownNow()
        CaptureRuntime.session.stop()
        CaptureRuntime.ringBuffer.clear()
        CaptureRuntime.videoFormat = null
        CaptureRuntime.audioFormat = null
        releaseProjection()
        ServiceState.setRunning(false)
        super.onDestroy()
    }

    private fun handleStart(intent: Intent) {
        val requestedDuration = intent.getIntExtra(
            EXTRA_CLIP_DURATION_SEC,
            ClipperPrefs.getClipDurationSec(applicationContext),
        )
        activeClipDurationSec = if (requestedDuration in ClipperPrefs.CLIP_DURATION_OPTIONS) {
            requestedDuration
        } else {
            ClipperPrefs.DEFAULT_CLIP_DURATION_SEC
        }

        if (!promoteToForeground(activeClipDurationSec)) {
            stopSelf()
            return
        }

        projectionResultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        projectionResultData = intent.parcelableExtraCompat(EXTRA_RESULT_DATA)

        val projection = acquireMediaProjection()
        if (projection == null) {
            Log.e(TAG, "MediaProjection token missing")
            stopSelf()
            return
        }

        val capacityUs = (activeClipDurationSec + ClipperPrefs.BUFFER_MARGIN_SEC) * 1_000_000L
        CaptureRuntime.ringBuffer.clear()
        CaptureRuntime.ringBuffer.setCapacityUs(capacityUs)

        runCatching { CaptureRuntime.session.start(projection) }
            .onFailure { error ->
                Log.e(TAG, "capture start failed", error)
                stopSelf()
                return
            }

        overlay?.show()
        ServiceState.setRunning(true)
    }

    private fun handleExport() {
        if (!exporting.compareAndSet(false, true)) {
            showToast("保存処理を実行中です")
            return
        }
        val durationSec = activeClipDurationSec
        showToast("直近${durationSec}秒を保存中...")
        exportExecutor.execute {
            try {
                val exporter = ClipExporter(applicationContext)
                val result = exporter.exportLastSeconds(durationSec)
                ClipExporter.log(result)
                result
                    .onSuccess { uri ->
                        showToast("直近${durationSec}秒を保存しました")
                        if (ClipperPrefs.getShareAfterSave(applicationContext)) {
                            runCatching { exporter.share(uri) }
                                .onFailure { Log.e(TAG, "share failed", it) }
                        }
                    }
                    .onFailure { error ->
                        showToast("保存失敗: ${error.message ?: "不明なエラー"}")
                    }
            } finally {
                exporting.set(false)
            }
        }
    }

    private fun showToast(message: String) {
        mainHandler.post {
            Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
        }
    }

    private fun promoteToForeground(clipDurationSec: Int): Boolean {
        return runCatching {
            val notification: Notification = ServiceNotification.build(this, clipDurationSec)
            ServiceCompat.startForeground(
                this,
                ServiceNotification.NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
            )
            true
        }.getOrElse { error ->
            Log.e(TAG, "startForeground(MEDIA_PROJECTION) failed", error)
            false
        }
    }

    private fun acquireMediaProjection(): MediaProjection? {
        val data = projectionResultData ?: return null
        if (projectionResultCode != Activity.RESULT_OK) return null
        mediaProjection?.let { return it }

        val manager = getSystemService(MediaProjectionManager::class.java)
        val projection = manager.getMediaProjection(projectionResultCode, data) ?: return null
        projection.registerCallback(projectionCallback, Handler(mainLooper))
        mediaProjection = projection
        return projection
    }

    private fun releaseProjection() {
        mediaProjection?.unregisterCallback(projectionCallback)
        mediaProjection?.stop()
        mediaProjection = null
        projectionResultData = null
        projectionResultCode = Activity.RESULT_CANCELED
    }

    companion object {
        private const val TAG = "ClipperFgs"

        const val ACTION_START = "com.instantgameclipper.action.START"
        const val ACTION_STOP = "com.instantgameclipper.action.STOP"
        const val ACTION_EXPORT = "com.instantgameclipper.action.EXPORT"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"
        const val EXTRA_CLIP_DURATION_SEC = "extra_clip_duration_sec"

        fun start(
            context: Context,
            resultCode: Int,
            resultData: Intent,
            clipDurationSec: Int = ClipperPrefs.getClipDurationSec(context),
        ) {
            val intent = Intent(context, ClipperForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, resultData)
                putExtra(EXTRA_CLIP_DURATION_SEC, clipDurationSec)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, ClipperForegroundService::class.java).apply {
                    action = ACTION_STOP
                },
            )
        }

        fun export(context: Context) {
            context.startService(
                Intent(context, ClipperForegroundService::class.java).apply {
                    action = ACTION_EXPORT
                },
            )
        }
    }
}

private inline fun <reified T : Parcelable> Intent.parcelableExtraCompat(key: String): T? {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        getParcelableExtra(key, T::class.java)
    } else {
        @Suppress("DEPRECATION")
        getParcelableExtra(key)
    }
}
