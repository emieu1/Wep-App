package com.example.data.download

import android.content.Context
import com.example.data.extractor.UrlParser
import com.example.data.local.DownloadDao
import com.example.model.DownloadProgressState
import com.example.model.DownloadStatus
import com.example.model.ExtractedMedia
import com.example.model.QualityOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

class DownloadEngine(
    private val context: Context,
    private val httpClient: OkHttpClient,
    private val downloadDao: DownloadDao,
    private val mediaStoreSaver: MediaStoreSaver
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<Long, Job>()
    private val activeTitles = ConcurrentHashMap<Long, String>()
    @Volatile
    private var lastNotificationUpdateMs = 0L

    private val _progressMap = MutableStateFlow<Map<Long, DownloadProgressState>>(emptyMap())
    val progressMap: StateFlow<Map<Long, DownloadProgressState>> = _progressMap.asStateFlow()

    fun enqueueDownload(
        recordId: Long,
        media: ExtractedMedia,
        quality: QualityOption,
        subfolder: String? = null
    ) {
        activeTitles[recordId] = media.title
        DownloadForegroundService.start(context, media.title)
        val job = scope.launch {
            val workDir = File(context.cacheDir, "clipvault_work").apply { mkdirs() }
            val tempFiles = mutableListOf<File>()

            try {
                val nameSuffix = when {
                    quality.isImage -> "img"
                    quality.resolutionHeight > 0 -> "${quality.resolutionHeight}p"
                    else -> "audio"
                }
                val safeBaseName = UrlParser.sanitizeFileName("${media.title}_$nameSuffix")

                val finalSourceFile: File = if (quality.requiresMuxing && !quality.audioUrl.isNullOrBlank()) {
                    val tempVideo = File(workDir, "video_$recordId.mp4").also { tempFiles.add(it) }
                    val tempAudio = File(workDir, "audio_$recordId.m4a").also { tempFiles.add(it) }
                    val tempMuxed = File(workDir, "muxed_$recordId.mp4").also { tempFiles.add(it) }

                    // Phase 1: Download video stream (0.00 -> 0.70)
                    updatePhase(recordId, DownloadStatus.DOWNLOADING_VIDEO, 0f)
                    downloadStreamToFile(
                        recordId = recordId,
                        url = quality.videoUrl,
                        headers = quality.requestHeaders,
                        destFile = tempVideo,
                        status = DownloadStatus.DOWNLOADING_VIDEO,
                        progressStart = 0f,
                        progressSpan = 0.70f
                    )

                    // Phase 2: Download audio stream (0.70 -> 0.85)
                    updatePhase(recordId, DownloadStatus.DOWNLOADING_AUDIO, 0.70f)
                    downloadStreamToFile(
                        recordId = recordId,
                        url = quality.audioUrl,
                        headers = quality.requestHeaders,
                        destFile = tempAudio,
                        status = DownloadStatus.DOWNLOADING_AUDIO,
                        progressStart = 0.70f,
                        progressSpan = 0.15f
                    )

                    // Phase 3: Native on-device MediaMuxer merge (0.85 -> 0.96)
                    updatePhase(recordId, DownloadStatus.MUXING, 0.85f)
                    OnDeviceMediaMuxer.muxVideoAndAudio(
                        videoFile = tempVideo,
                        audioFile = tempAudio,
                        outputFile = tempMuxed
                    ) { muxProgress ->
                        val overall = (0.85f + muxProgress * 0.11f).coerceIn(0.85f, 0.96f)
                        emitProgress(
                            DownloadProgressState(
                                recordId = recordId,
                                status = DownloadStatus.MUXING,
                                progress = overall
                            )
                        )
                    }
                    tempMuxed
                } else {
                    val tempMedia = File(workDir, "media_$recordId.${quality.fileExtension}")
                        .also { tempFiles.add(it) }
                    val phase = if (quality.isAudioOnly) {
                        DownloadStatus.DOWNLOADING_AUDIO
                    } else {
                        DownloadStatus.DOWNLOADING_VIDEO
                    }
                    updatePhase(recordId, phase, 0f)
                    downloadStreamToFile(
                        recordId = recordId,
                        url = quality.videoUrl,
                        headers = quality.requestHeaders,
                        destFile = tempMedia,
                        status = phase,
                        progressStart = 0f,
                        progressSpan = 0.95f
                    )
                    tempMedia
                }

                // Phase 4: Save to device MediaStore (Gallery / Pictures / Music)
                updatePhase(recordId, DownloadStatus.SAVING, 0.97f)
                val saved = mediaStoreSaver.saveToDeviceStorage(
                    sourceFile = finalSourceFile,
                    desiredBaseName = safeBaseName,
                    extension = quality.fileExtension,
                    mimeType = quality.mimeType,
                    isAudioOnly = quality.isAudioOnly,
                    isImage = quality.isImage,
                    subfolder = subfolder
                )

                downloadDao.markCompleted(
                    id = recordId,
                    status = DownloadStatus.COMPLETED.name,
                    savedUri = saved.uriString,
                    fileName = saved.displayFileName,
                    fileSizeBytes = saved.sizeBytes
                )
                removeProgress(recordId)
                DownloadNotificationHelper.showCompleted(
                    context = context,
                    recordId = recordId,
                    title = media.title,
                    savedUri = saved.uriString,
                    mimeType = quality.mimeType
                )
            } catch (_: CancellationException) {
                withContext(NonCancellable) {
                    downloadDao.updateStatus(recordId, DownloadStatus.CANCELLED.name, "ผู้ใช้ยกเลิกการดาวน์โหลด")
                    removeProgress(recordId)
                }
            } catch (e: Exception) {
                withContext(NonCancellable) {
                    val msg = e.message?.take(140) ?: "เกิดข้อผิดพลาดระหว่างดาวน์โหลด"
                    downloadDao.updateStatus(recordId, DownloadStatus.FAILED.name, msg)
                    removeProgress(recordId)
                    DownloadNotificationHelper.showFailed(context, recordId, media.title, msg)
                }
            } finally {
                activeJobs.remove(recordId)
                activeTitles.remove(recordId)
                if (activeJobs.isEmpty()) {
                    DownloadForegroundService.stop(context)
                }
                tempFiles.forEach { file -> runCatching { if (file.exists()) file.delete() } }
            }
        }
        activeJobs[recordId] = job
    }

    fun cancelDownload(recordId: Long) {
        activeJobs[recordId]?.cancel()
        activeJobs.remove(recordId)
    }

    private suspend fun updatePhase(recordId: Long, status: DownloadStatus, initialProgress: Float) {
        downloadDao.updateStatus(recordId, status.name, null)
        emitProgress(
            DownloadProgressState(
                recordId = recordId,
                status = status,
                progress = initialProgress
            )
        )
    }

    private suspend fun downloadStreamToFile(
        recordId: Long,
        url: String,
        headers: Map<String, String>,
        destFile: File,
        status: DownloadStatus,
        progressStart: Float,
        progressSpan: Float
    ) {
        // YouTube googlevideo.com requires bounded Range requests to avoid throttling / mid-stream 403
        if (url.contains("googlevideo.com", ignoreCase = true)) {
            downloadChunkedRangeFallback(
                recordId = recordId,
                url = url,
                headers = headers,
                destFile = destFile,
                status = status,
                progressStart = progressStart,
                progressSpan = progressSpan
            )
            return
        }

        val reqBuilder = Request.Builder().url(url)
        headers.forEach { (k, v) -> reqBuilder.header(k, v) }
        if (!headers.containsKey("User-Agent")) {
            reqBuilder.header(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Mobile Safari/537.36"
            )
        }

        httpClient.newCall(reqBuilder.build()).execute().use { response ->
            if (response.code == 403) {
                downloadChunkedRangeFallback(
                    recordId = recordId,
                    url = url,
                    headers = headers,
                    destFile = destFile,
                    status = status,
                    progressStart = progressStart,
                    progressSpan = progressSpan
                )
                return
            }
            if (!response.isSuccessful) {
                throw IllegalStateException("เซิร์ฟเวอร์ตอบกลับรหัส ${response.code}")
            }
            val body = response.body ?: throw IllegalStateException("ไม่พบข้อมูลไฟล์จากเซิร์ฟเวอร์")
            val totalBytes = body.contentLength()
            val buffer = ByteArray(64 * 1024)

            var downloaded = 0L
            var lastTickTime = System.currentTimeMillis()
            var bytesSinceTick = 0L

            body.byteStream().use { input ->
                FileOutputStream(destFile).use { output ->
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        bytesSinceTick += read

                        val now = System.currentTimeMillis()
                        val elapsedMs = now - lastTickTime
                        if (elapsedMs >= 200L) {
                            val speed = (bytesSinceTick * 1000L) / elapsedMs.coerceAtLeast(1L)
                            val frac = if (totalBytes > 0L) {
                                (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                            } else {
                                0.5f
                            }
                            emitProgress(
                                DownloadProgressState(
                                    recordId = recordId,
                                    status = status,
                                    progress = progressStart + frac * progressSpan,
                                    bytesDownloaded = downloaded,
                                    totalBytes = totalBytes,
                                    speedBytesPerSec = speed
                                )
                            )
                            lastTickTime = now
                            bytesSinceTick = 0L
                        }
                    }
                    output.flush()
                }
            }

            if (downloaded == 0L) {
                throw IllegalStateException("ไฟล์ที่ดาวน์โหลดว่างเปล่า (0 bytes)")
            }
        }
    }

    private suspend fun downloadChunkedRangeFallback(
        recordId: Long,
        url: String,
        headers: Map<String, String>,
        destFile: File,
        status: DownloadStatus,
        progressStart: Float,
        progressSpan: Float
    ) {
        val chunkSize = 4L * 1024L * 1024L // 4 MB bounded chunks
        var offset = 0L
        var totalBytes = -1L
        val buffer = ByteArray(64 * 1024)
        var lastTickTime = System.currentTimeMillis()
        var bytesSinceTick = 0L

        FileOutputStream(destFile).use { output ->
            while (totalBytes < 0L || offset < totalBytes) {
                coroutineContext.ensureActive()
                val end = if (totalBytes > 0L) {
                    minOf(offset + chunkSize - 1L, totalBytes - 1L)
                } else {
                    offset + chunkSize - 1L
                }
                val reqBuilder = Request.Builder().url(url)
                headers.forEach { (k, v) -> reqBuilder.header(k, v) }
                if (!headers.containsKey("User-Agent")) {
                    reqBuilder.header(
                        "User-Agent",
                        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Mobile Safari/537.36"
                    )
                }
                reqBuilder.header("Range", "bytes=$offset-$end")

                httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    if (resp.code != 200 && resp.code != 206) {
                        throw IllegalStateException("เซิร์ฟเวอร์ตอบกลับรหัส ${resp.code}")
                    }
                    val contentRange = resp.header("Content-Range")
                    if (contentRange != null && contentRange.contains('/')) {
                        val parsedTotal = contentRange.substringAfterLast('/').trim().toLongOrNull()
                        if (parsedTotal != null && parsedTotal > 0L) totalBytes = parsedTotal
                    }
                    val body = resp.body ?: throw IllegalStateException("ไม่พบข้อมูลไฟล์จากเซิร์ฟเวอร์")
                    if (resp.code == 200 && totalBytes < 0L) {
                        totalBytes = body.contentLength()
                    }

                    var chunkRead = 0L
                    body.byteStream().use { input ->
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            offset += read
                            chunkRead += read
                            bytesSinceTick += read

                            val now = System.currentTimeMillis()
                            val elapsedMs = now - lastTickTime
                            if (elapsedMs >= 200L) {
                                val speed = (bytesSinceTick * 1000L) / elapsedMs.coerceAtLeast(1L)
                                val frac = if (totalBytes > 0L) {
                                    (offset.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                                } else {
                                    0.5f
                                }
                                emitProgress(
                                    DownloadProgressState(
                                        recordId = recordId,
                                        status = status,
                                        progress = progressStart + frac * progressSpan,
                                        bytesDownloaded = offset,
                                        totalBytes = totalBytes,
                                        speedBytesPerSec = speed
                                    )
                                )
                                lastTickTime = now
                                bytesSinceTick = 0L
                            }
                        }
                    }
                    if (resp.code == 200 || chunkRead == 0L) {
                        totalBytes = offset
                    }
                }
            }
            output.flush()
        }

        if (offset == 0L) {
            throw IllegalStateException("ไฟล์ที่ดาวน์โหลดว่างเปล่า (0 bytes)")
        }
    }

    private fun emitProgress(state: DownloadProgressState) {
        _progressMap.update { current -> current + (state.recordId to state) }
        val now = System.currentTimeMillis()
        if (now - lastNotificationUpdateMs >= 500L) {
            lastNotificationUpdateMs = now
            val pct = (state.progress * 100).toInt().coerceIn(0, 100)
            val title = activeTitles[state.recordId] ?: "ClipVault"
            val activeCount = activeJobs.size
            val prefix = if (activeCount > 1) "($activeCount งาน) " else ""
            val speedText = if (state.speedBytesPerSec > 0L) {
                val mb = state.speedBytesPerSec / (1024.0 * 1024.0)
                if (mb >= 1.0) String.format(java.util.Locale.US, " • %.1f MB/s", mb)
                else String.format(java.util.Locale.US, " • %.0f KB/s", state.speedBytesPerSec / 1024.0)
            } else ""
            val statusText = "$prefix$pct%$speedText"
            val indeterminate = state.status == DownloadStatus.QUEUED || state.status == DownloadStatus.SAVING
            DownloadNotificationHelper.updateProgress(
                context = context,
                title = title,
                statusText = statusText,
                progressPercent = pct,
                indeterminate = indeterminate
            )
        }
    }

    private fun removeProgress(recordId: Long) {
        _progressMap.update { current -> current - recordId }
    }
}
