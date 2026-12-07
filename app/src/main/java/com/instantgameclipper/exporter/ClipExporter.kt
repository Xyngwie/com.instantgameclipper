package com.instantgameclipper.exporter

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import com.instantgameclipper.capture.CaptureRuntime
import com.instantgameclipper.codec.EncodedFrame
import com.instantgameclipper.codec.MemoryRingBuffer
import java.nio.ByteBuffer

class ClipExporter(
    private val context: Context,
    private val ringBuffer: MemoryRingBuffer = CaptureRuntime.ringBuffer,
) {
    fun exportLast30Seconds(): Result<Uri> = exportLastSeconds(30)

    fun exportLastSeconds(durationSec: Int): Result<Uri> = runCatching {
        val durationUs = durationSec.coerceAtLeast(1) * 1_000_000L
        val clip = ringBuffer.snapshotTrailingClip(durationUs)
        val videoSamples = clip.videoFrames.filter { !it.isConfig && it.data.isNotEmpty() }
        val audioSamples = clip.audioFrames.filter { !it.isConfig && it.data.isNotEmpty() }
        require(videoSamples.isNotEmpty()) { "ring buffer has no video" }

        val videoFormat = buildVideoFormat()
        val audioFormat = CaptureRuntime.audioFormat

        val name = "IGC_${System.currentTimeMillis()}.mp4"
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(
                MediaStore.Video.Media.RELATIVE_PATH,
                Environment.DIRECTORY_MOVIES + "/InstantGameClipper",
            )
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }

        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("MediaStore insert failed")

        try {
            resolver.openFileDescriptor(uri, "w")?.use { pfd ->
                val muxer = MediaMuxer(pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                var started = false
                var stopped = false
                try {
                    val videoTrack = muxer.addTrack(videoFormat)
                    val audioTrack = if (audioFormat != null && audioSamples.isNotEmpty()) {
                        muxer.addTrack(MediaFormat(audioFormat))
                    } else {
                        -1
                    }
                    muxer.start()
                    started = true

                    writeTrack(muxer, videoTrack, videoSamples, clip.videoBasePtsUs)
                    if (audioTrack >= 0) {
                        writeTrack(muxer, audioTrack, audioSamples, clip.audioBasePtsUs)
                    }
                    muxer.stop()
                    stopped = true
                } finally {
                    if (started && !stopped) {
                        runCatching { muxer.stop() }
                    }
                    runCatching { muxer.release() }
                }
            } ?: error("openFileDescriptor failed")

            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri
        } catch (t: Throwable) {
            resolver.delete(uri, null, null)
            throw t
        }
    }

    fun share(uri: Uri) {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(sendIntent, "クリップを共有").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(chooser)
    }

    private fun writeTrack(
        muxer: MediaMuxer,
        track: Int,
        samples: List<EncodedFrame>,
        basePtsUs: Long,
    ) {
        val info = MediaCodec.BufferInfo()
        var lastPtsUs = -1L
        samples.forEach { frame ->
            val rawPts = (frame.presentationTimeUs - basePtsUs).coerceAtLeast(0L)
            val pts = if (lastPtsUs >= 0L && rawPts <= lastPtsUs) lastPtsUs + 1L else rawPts
            lastPtsUs = pts

            info.offset = 0
            info.size = frame.data.size
            info.presentationTimeUs = pts
            info.flags = if (frame.isKeyframe) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
            muxer.writeSampleData(track, ByteBuffer.wrap(frame.data), info)
        }
    }

    private fun buildVideoFormat(): MediaFormat {
        val stored = CaptureRuntime.videoFormat
            ?: error("video encoder format not ready yet")
        return MediaFormat(stored)
    }

    companion object {
        const val TAG = "ClipExporter"
        fun log(result: Result<Uri>) {
            result
                .onSuccess { Log.i(TAG, "exported $it") }
                .onFailure { Log.e(TAG, "export failed", it) }
        }
    }
}
