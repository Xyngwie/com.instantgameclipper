package com.instantgameclipper.codec

import java.util.ArrayDeque
import kotlin.math.abs

/**
 * Thread-safe 40-second RAM queue. No file I/O.
 *
 * Video and audio streams are kept in separate deques so differences in their
 * clock domains can never cause premature eviction.
 */
class MemoryRingBuffer(
    capacityUs: Long = DEFAULT_CAPACITY_US,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
) {
    private val lock = Any()
    private val videoFrames = ArrayDeque<EncodedFrame>()
    private val audioFrames = ArrayDeque<EncodedFrame>()
    private var capacityUs: Long = capacityUs.coerceAtLeast(MIN_CAPACITY_US)
    private var bytes: Long = 0

    fun setCapacityUs(newCapacityUs: Long) {
        synchronized(lock) {
            capacityUs = newCapacityUs.coerceAtLeast(MIN_CAPACITY_US)
            evictVideoLocked()
            evictAudioLocked()
        }
    }

    fun add(frame: EncodedFrame) {
        synchronized(lock) {
            if (frame.isConfig) return
            when (frame.kind) {
                EncodedFrame.Kind.VIDEO -> {
                    videoFrames.addLast(frame)
                    bytes += frame.data.size
                    evictVideoLocked()
                }
                EncodedFrame.Kind.AUDIO -> {
                    audioFrames.addLast(frame)
                    bytes += frame.data.size
                    evictAudioLocked()
                }
            }
        }
    }

    fun snapshot(): List<EncodedFrame> {
        synchronized(lock) {
            val combined = ArrayList<EncodedFrame>(videoFrames.size + audioFrames.size)
            combined.addAll(videoFrames)
            combined.addAll(audioFrames)
            return combined
        }
    }

    /** Last [durationUs] ending at the newest video frame, aligned to the preceding video keyframe. */
    fun snapshotTrailingClip(durationUs: Long = DEFAULT_CLIP_US): ClipSnapshot {
        synchronized(lock) {
            if (videoFrames.isEmpty()) {
                return ClipSnapshot(emptyList(), emptyList(), 0L, 0L)
            }

            val videoList = videoFrames.toList()
            val videoEndUs = videoList.last().presentationTimeUs
            val cutUs = videoEndUs - durationUs

            var keyIndex = -1
            videoList.forEachIndexed { index, frame ->
                if (frame.isKeyframe && !frame.isConfig && frame.presentationTimeUs <= cutUs) {
                    keyIndex = index
                }
            }

            val startIndex = if (keyIndex >= 0) {
                keyIndex
            } else {
                videoList.indexOfFirst { it.isKeyframe && !it.isConfig }.let { if (it >= 0) it else 0 }
            }

            val clippedVideo = videoList.subList(startIndex, videoList.size)
            val videoStartUs = clippedVideo.first().presentationTimeUs
            val clipDurationUs = (videoEndUs - videoStartUs).coerceAtLeast(0L)

            if (audioFrames.isEmpty()) {
                return ClipSnapshot(clippedVideo, emptyList(), videoStartUs, 0L)
            }

            val audioList = audioFrames.toList()
            val audioEndUs = audioList.last().presentationTimeUs
            val sameClockDomain = abs(audioEndUs - videoEndUs) < CLOCK_MATCH_TOLERANCE_US

            val (audioStartUs, clippedAudio) = if (sameClockDomain) {
                val maxAudioUs = videoEndUs + AUDIO_TAIL_TOLERANCE_US
                videoStartUs to audioList.filter {
                    !it.isConfig && it.presentationTimeUs in videoStartUs..maxAudioUs
                }
            } else {
                val fallbackStartUs = (audioEndUs - clipDurationUs).coerceAtLeast(0L)
                fallbackStartUs to audioList.filter {
                    !it.isConfig && it.presentationTimeUs >= fallbackStartUs
                }
            }

            return ClipSnapshot(
                videoFrames = clippedVideo,
                audioFrames = clippedAudio,
                videoBasePtsUs = videoStartUs,
                audioBasePtsUs = audioStartUs,
            )
        }
    }

    /** Legacy helper returning combined trailing frames. */
    fun snapshotTrailing(durationUs: Long = DEFAULT_CLIP_US): List<EncodedFrame> {
        val clip = snapshotTrailingClip(durationUs)
        val combined = ArrayList<EncodedFrame>(clip.videoFrames.size + clip.audioFrames.size)
        combined.addAll(clip.videoFrames)
        combined.addAll(clip.audioFrames)
        return combined
    }

    fun clear() {
        synchronized(lock) {
            videoFrames.clear()
            audioFrames.clear()
            bytes = 0
        }
    }

    fun stats(): Stats {
        synchronized(lock) {
            val start = videoFrames.firstOrNull()?.presentationTimeUs ?: 0L
            val end = videoFrames.lastOrNull()?.presentationTimeUs ?: 0L
            return Stats(
                frameCount = videoFrames.size + audioFrames.size,
                byteCount = bytes,
                durationUs = (end - start).coerceAtLeast(0L),
            )
        }
    }

    private fun evictVideoLocked() {
        while (videoFrames.size >= 2 && (spanOf(videoFrames) > capacityUs || bytes > maxBytes)) {
            val removed = videoFrames.removeFirst()
            bytes -= removed.data.size
        }
        while (videoFrames.size > 1) {
            val head = videoFrames.first()
            if (head.isKeyframe) break
            val removed = videoFrames.removeFirst()
            bytes -= removed.data.size
        }
        if (bytes < 0) bytes = 0
    }

    private fun evictAudioLocked() {
        while (audioFrames.size >= 2 && spanOf(audioFrames) > capacityUs) {
            val removed = audioFrames.removeFirst()
            bytes -= removed.data.size
        }
        if (bytes < 0) bytes = 0
    }

    private fun spanOf(queue: ArrayDeque<EncodedFrame>): Long {
        if (queue.size < 2) return 0L
        return queue.last().presentationTimeUs - queue.first().presentationTimeUs
    }

    data class ClipSnapshot(
        val videoFrames: List<EncodedFrame>,
        val audioFrames: List<EncodedFrame>,
        val videoBasePtsUs: Long,
        val audioBasePtsUs: Long,
    )

    data class Stats(
        val frameCount: Int,
        val byteCount: Long,
        val durationUs: Long,
    )

    companion object {
        const val DEFAULT_CAPACITY_US = 40_000_000L
        const val DEFAULT_CLIP_US = 30_000_000L
        private const val MIN_CAPACITY_US = 10_000_000L
        private const val DEFAULT_MAX_BYTES = 200L * 1024L * 1024L
        private const val CLOCK_MATCH_TOLERANCE_US = 10_000_000L
        private const val AUDIO_TAIL_TOLERANCE_US = 500_000L
    }
}
