package com.example.data.download

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer

object OnDeviceMediaEditor {

    suspend fun extractAudioToM4a(
        context: Context,
        sourceUri: Uri,
        outputFile: File
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val extractor = MediaExtractor()
            var muxer: MediaMuxer? = null
            var started = false
            try {
                extractor.setDataSource(context, sourceUri, null)
                var audioTrackIndex = -1
                var audioFormat: MediaFormat? = null
                var audioMime = ""
                for (i in 0 until extractor.trackCount) {
                    val fmt = extractor.getTrackFormat(i)
                    val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                    if (mime.startsWith("audio/")) {
                        audioTrackIndex = i
                        audioFormat = fmt
                        audioMime = mime
                        break
                    }
                }
                if (audioTrackIndex < 0 || audioFormat == null) {
                    throw IllegalStateException("ไม่พบแทร็กเสียงในวิดีโอนี้")
                }

                val muxerFormat = if (audioMime.contains("opus", true) || audioMime.contains("vorbis", true)) {
                    MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
                } else {
                    MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
                }

                extractor.selectTrack(audioTrackIndex)
                muxer = MediaMuxer(outputFile.absolutePath, muxerFormat)
                val outTrack = muxer.addTrack(audioFormat)
                muxer.start()
                started = true

                val buffer = ByteBuffer.allocate(512 * 1024)
                val info = MediaCodec.BufferInfo()
                var lastPts = 0L
                while (true) {
                    val size = extractor.readSampleData(buffer, 0)
                    if (size < 0) break
                    val rawPts = extractor.sampleTime.coerceAtLeast(0L)
                    val safePts = if (rawPts < lastPts) lastPts else rawPts
                    lastPts = safePts
                    info.offset = 0
                    info.size = size
                    info.presentationTimeUs = safePts
                    info.flags = extractor.sampleFlags
                    muxer.writeSampleData(outTrack, buffer, info)
                    extractor.advance()
                }
                outputFile
            } catch (e: Throwable) {
                runCatching { outputFile.delete() }
                throw e
            } finally {
                if (started) runCatching { muxer?.stop() }
                runCatching { muxer?.release() }
                runCatching { extractor.release() }
            }
        }
    }

    suspend fun trimVideoMp4(
        context: Context,
        sourceUri: Uri,
        outputFile: File,
        startMs: Long,
        endMs: Long
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            if (endMs <= startMs + 500L) {
                throw IllegalArgumentException("ช่วงเวลาที่ตัดต้องมากกว่า 0.5 วินาที")
            }
            val startUs = startMs * 1000L
            val endUs = endMs * 1000L

            // Preserve portrait/landscape rotation hint (TikTok/IG Reels/Shorts are often 90/270 deg)
            val rotationDegrees = runCatching {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(context, sourceUri)
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                        ?.toIntOrNull() ?: 0
                } finally {
                    runCatching { retriever.release() }
                }
            }.getOrDefault(0)

            val extractor = MediaExtractor()
            var muxer: MediaMuxer? = null
            var started = false
            try {
                extractor.setDataSource(context, sourceUri, null)
                muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                if (rotationDegrees in listOf(0, 90, 180, 270)) {
                    muxer.setOrientationHint(rotationDegrees)
                }

                val trackMap = HashMap<Int, Int>()
                val lastPtsMap = HashMap<Int, Long>()
                for (i in 0 until extractor.trackCount) {
                    val fmt = extractor.getTrackFormat(i)
                    val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                    if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                        extractor.selectTrack(i)
                        trackMap[i] = muxer.addTrack(fmt)
                    }
                }
                if (trackMap.isEmpty()) {
                    throw IllegalStateException("ไม่พบแทร็กวิดีโอในไฟล์นี้")
                }

                muxer.start()
                started = true
                // Seek to the previous sync keyframe and keep samples from that keyframe
                // so the trimmed MP4 starts cleanly without black/corrupted frames.
                extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

                val buffer = ByteBuffer.allocate(1024 * 1024)
                val info = MediaCodec.BufferInfo()
                var baseTimeUs = -1L

                while (true) {
                    val sampleTrack = extractor.sampleTrackIndex
                    if (sampleTrack < 0) break
                    val sampleTime = extractor.sampleTime
                    if (sampleTime > endUs) break

                    val size = extractor.readSampleData(buffer, 0)
                    if (size < 0) break

                    val outTrack = trackMap[sampleTrack]
                    if (outTrack != null) {
                        if (baseTimeUs < 0L) baseTimeUs = sampleTime
                        val rawPts = (sampleTime - baseTimeUs).coerceAtLeast(0L)
                        val prevPts = lastPtsMap[outTrack] ?: -1L
                        val safePts = if (rawPts <= prevPts) prevPts + 1L else rawPts
                        lastPtsMap[outTrack] = safePts

                        info.offset = 0
                        info.size = size
                        info.presentationTimeUs = safePts
                        info.flags = extractor.sampleFlags
                        muxer.writeSampleData(outTrack, buffer, info)
                    }
                    extractor.advance()
                }
                outputFile
            } catch (e: Throwable) {
                runCatching { outputFile.delete() }
                throw e
            } finally {
                if (started) runCatching { muxer?.stop() }
                runCatching { muxer?.release() }
                runCatching { extractor.release() }
            }
        }
    }
}
