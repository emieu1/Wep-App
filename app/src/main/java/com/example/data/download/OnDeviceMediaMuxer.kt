package com.example.data.download

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import kotlin.coroutines.coroutineContext

object OnDeviceMediaMuxer {

    suspend fun muxVideoAndAudio(
        videoFile: File,
        audioFile: File,
        outputFile: File,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var muxerStarted = false

        try {
            videoExtractor.setDataSource(videoFile.absolutePath)
            audioExtractor.setDataSource(audioFile.absolutePath)

            val videoTrackIndex = findTrackIndex(videoExtractor, "video/")
                ?: throw IllegalStateException("ไม่พบแทร็กวิดีโอสำหรับรวมไฟล์")
            val audioTrackIndex = findTrackIndex(audioExtractor, "audio/")
                ?: throw IllegalStateException("ไม่พบแทร็กเสียงสำหรับรวมไฟล์")

            videoExtractor.selectTrack(videoTrackIndex)
            audioExtractor.selectTrack(audioTrackIndex)

            val videoFormat = videoExtractor.getTrackFormat(videoTrackIndex)
            val audioFormat = audioExtractor.getTrackFormat(audioTrackIndex)

            val videoDurationUs = if (videoFormat.containsKey(MediaFormat.KEY_DURATION)) {
                videoFormat.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(1L)
            } else {
                1L
            }
            val audioDurationUs = if (audioFormat.containsKey(MediaFormat.KEY_DURATION)) {
                audioFormat.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(1L)
            } else {
                videoDurationUs
            }

            if (outputFile.exists()) outputFile.delete()
            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            if (videoFormat.containsKey(MediaFormat.KEY_ROTATION)) {
                runCatching {
                    muxer.setOrientationHint(videoFormat.getInteger(MediaFormat.KEY_ROTATION))
                }
            }

            val outVideoTrack = muxer.addTrack(videoFormat)
            val outAudioTrack = muxer.addTrack(audioFormat)
            muxer.start()
            muxerStarted = true

            val maxInputVideo = if (videoFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                videoFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
            } else {
                2 * 1024 * 1024
            }
            val bufferSize = maxInputVideo.coerceIn(512 * 1024, 4 * 1024 * 1024)
            val buffer = ByteBuffer.allocate(bufferSize)
            val bufferInfo = MediaCodec.BufferInfo()

            // Copy video samples (0.0 -> 0.75 progress)
            var lastReportedProgress = 0f
            while (true) {
                coroutineContext.ensureActive()
                bufferInfo.offset = 0
                bufferInfo.size = videoExtractor.readSampleData(buffer, 0)
                if (bufferInfo.size < 0) break
                bufferInfo.presentationTimeUs = videoExtractor.sampleTime
                bufferInfo.flags = mapExtractorFlagsToCodecFlags(videoExtractor.sampleFlags)
                muxer.writeSampleData(outVideoTrack, buffer, bufferInfo)
                videoExtractor.advance()

                val p = ((bufferInfo.presentationTimeUs.toFloat() / videoDurationUs) * 0.75f)
                    .coerceIn(0f, 0.75f)
                if (p - lastReportedProgress >= 0.02f) {
                    lastReportedProgress = p
                    onProgress(p)
                }
            }

            // Copy audio samples (0.75 -> 1.0 progress)
            while (true) {
                coroutineContext.ensureActive()
                bufferInfo.offset = 0
                bufferInfo.size = audioExtractor.readSampleData(buffer, 0)
                if (bufferInfo.size < 0) break
                bufferInfo.presentationTimeUs = audioExtractor.sampleTime
                bufferInfo.flags = mapExtractorFlagsToCodecFlags(audioExtractor.sampleFlags)
                muxer.writeSampleData(outAudioTrack, buffer, bufferInfo)
                audioExtractor.advance()

                val p = (0.75f + (bufferInfo.presentationTimeUs.toFloat() / audioDurationUs) * 0.25f)
                    .coerceIn(0.75f, 0.99f)
                if (p - lastReportedProgress >= 0.02f) {
                    lastReportedProgress = p
                    onProgress(p)
                }
            }

            onProgress(1f)
        } finally {
            runCatching { videoExtractor.release() }
            runCatching { audioExtractor.release() }
            if (muxer != null) {
                if (muxerStarted) {
                    runCatching { muxer.stop() }
                }
                runCatching { muxer.release() }
            }
        }
    }

    private fun findTrackIndex(extractor: MediaExtractor, mimePrefix: String): Int? {
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            if (mime.startsWith(mimePrefix)) return i
        }
        return null
    }

    private fun mapExtractorFlagsToCodecFlags(sampleFlags: Int): Int {
        var codecFlags = 0
        if ((sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
            codecFlags = codecFlags or MediaCodec.BUFFER_FLAG_KEY_FRAME
        }
        if ((sampleFlags and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) != 0) {
            codecFlags = codecFlags or MediaCodec.BUFFER_FLAG_PARTIAL_FRAME
        }
        return codecFlags
    }
}
