package com.example.data.local

import android.content.Context
import com.example.data.download.DownloadEngine
import com.example.data.download.MediaStoreSaver
import com.example.data.extractor.MediaExtractorOrchestrator
import com.example.model.DownloadProgressState
import com.example.model.DownloadStatus
import com.example.model.ExtractedMedia
import com.example.model.QualityOption
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

class DownloadRepository(context: Context) {

    private val appContext = context.applicationContext
    private val database = AppDatabase.getInstance(appContext)
    private val downloadDao = database.downloadDao()
    private val extractorOrchestrator = MediaExtractorOrchestrator(appContext)
    val httpClient = extractorOrchestrator.httpClient
    val mediaStoreSaver = MediaStoreSaver(appContext)
    private val downloadEngine = DownloadEngine(
        context = appContext,
        httpClient = extractorOrchestrator.httpClient,
        downloadDao = downloadDao,
        mediaStoreSaver = mediaStoreSaver
    )

    val allDownloads: Flow<List<DownloadRecordEntity>> = downloadDao.observeAllDownloads()
    val liveProgress: StateFlow<Map<Long, DownloadProgressState>> = downloadEngine.progressMap

    suspend fun recoverStaleDownloads() {
        downloadDao.markStaleActiveDownloadsAsFailed()
    }

    suspend fun extractMedia(rawInput: String): Result<ExtractedMedia> {
        return extractorOrchestrator.extract(rawInput)
    }

    suspend fun extractYouTubePlaylist(playlistId: String): Result<List<com.example.model.PlaylistVideoItem>> {
        return extractorOrchestrator.extractYouTubePlaylist(playlistId)
    }

    suspend fun fetchYouTubeSubtitle(track: com.example.model.SubtitleTrack, asSrt: Boolean): Result<String> {
        return extractorOrchestrator.fetchYouTubeSubtitle(track, asSrt)
    }

    suspend fun startDownload(
        media: ExtractedMedia,
        quality: QualityOption,
        usePlatformSubfolder: Boolean = true
    ): Long {
        val record = DownloadRecordEntity(
            sourceUrl = media.sourceUrl,
            platform = media.platform.name,
            title = media.title,
            author = media.author,
            thumbnailUrl = media.thumbnailUrl,
            qualityLabel = quality.label,
            fileExtension = quality.fileExtension,
            mimeType = quality.mimeType,
            isAudioOnly = quality.isAudioOnly,
            fileSizeBytes = quality.fileSizeBytes ?: 0L,
            durationSeconds = media.durationSeconds,
            status = DownloadStatus.QUEUED.name
        )
        val recordId = downloadDao.insert(record)
        val subfolder = if (usePlatformSubfolder) media.platform.displayName else null
        downloadEngine.enqueueDownload(recordId, media, quality, subfolder)
        return recordId
    }

    suspend fun toggleFavorite(record: DownloadRecordEntity) {
        downloadDao.setFavorite(record.id, !record.isFavorite)
    }

    suspend fun togglePrivateVault(record: DownloadRecordEntity, usePlatformSubfolder: Boolean): Boolean {
        val uri = record.savedUri ?: return false
        return if (!record.isPrivate) {
            val newUri = mediaStoreSaver.moveToPrivateVault(uri, record.fileName ?: "vault.${record.fileExtension}")
            if (newUri != null) {
                downloadDao.updatePrivateState(record.id, true, newUri)
                true
            } else false
        } else {
            val sub = if (usePlatformSubfolder) record.platformEnum.displayName else null
            val restoredUri = mediaStoreSaver.restoreFromPrivateVault(
                vaultUriString = uri,
                fileName = record.fileName ?: "restored.${record.fileExtension}",
                extension = record.fileExtension,
                mimeType = record.mimeType,
                isAudioOnly = record.isAudioOnly,
                isImage = record.isImage,
                subfolder = sub
            )
            if (restoredUri != null) {
                downloadDao.updatePrivateState(record.id, false, restoredUri)
                true
            } else false
        }
    }

    fun getCacheSizeBytes(): Long = mediaStoreSaver.calculateCacheSizeBytes()

    suspend fun clearAppCache(): Long = mediaStoreSaver.clearAppCache()

    suspend fun extractAudioFromVideo(
        record: DownloadRecordEntity,
        usePlatformSubfolder: Boolean
    ): Result<Long> {
        val uriStr = record.savedUri ?: return Result.failure(IllegalStateException("ไม่พบไฟล์ต้นฉบับ"))
        val tempFile = java.io.File(appContext.cacheDir, "extract_audio_${System.currentTimeMillis()}.m4a")
        return try {
            com.example.data.download.OnDeviceMediaEditor.extractAudioToM4a(
                context = appContext,
                sourceUri = android.net.Uri.parse(uriStr),
                outputFile = tempFile
            ).map { outFile ->
                val baseName = com.example.data.extractor.UrlParser.sanitizeFileName("${record.title}_audio")
                val sub = if (usePlatformSubfolder) record.platformEnum.displayName else null
                val saved = mediaStoreSaver.saveToDeviceStorage(
                    sourceFile = outFile,
                    desiredBaseName = baseName,
                    extension = "m4a",
                    mimeType = "audio/mp4",
                    isAudioOnly = true,
                    isImage = false,
                    subfolder = sub
                )
                downloadDao.insert(
                    DownloadRecordEntity(
                        sourceUrl = record.sourceUrl,
                        platform = record.platform,
                        title = "${record.title} (เสียง)",
                        author = record.author,
                        thumbnailUrl = record.thumbnailUrl,
                        qualityLabel = "แยกเสียง (M4A)",
                        fileExtension = "m4a",
                        mimeType = "audio/mp4",
                        isAudioOnly = true,
                        fileSizeBytes = saved.sizeBytes,
                        durationSeconds = record.durationSeconds,
                        savedUri = saved.uriString,
                        fileName = saved.displayFileName,
                        status = DownloadStatus.COMPLETED.name
                    )
                )
            }
        } finally {
            runCatching { if (tempFile.exists()) tempFile.delete() }
        }
    }

    suspend fun trimVideo(
        record: DownloadRecordEntity,
        startMs: Long,
        endMs: Long,
        usePlatformSubfolder: Boolean
    ): Result<Long> {
        val uriStr = record.savedUri ?: return Result.failure(IllegalStateException("ไม่พบไฟล์ต้นฉบับ"))
        val tempFile = java.io.File(appContext.cacheDir, "trim_video_${System.currentTimeMillis()}.mp4")
        return try {
            com.example.data.download.OnDeviceMediaEditor.trimVideoMp4(
                context = appContext,
                sourceUri = android.net.Uri.parse(uriStr),
                outputFile = tempFile,
                startMs = startMs,
                endMs = endMs
            ).map { outFile ->
                val baseName = com.example.data.extractor.UrlParser.sanitizeFileName("${record.title}_trim")
                val sub = if (usePlatformSubfolder) record.platformEnum.displayName else null
                val saved = mediaStoreSaver.saveToDeviceStorage(
                    sourceFile = outFile,
                    desiredBaseName = baseName,
                    extension = "mp4",
                    mimeType = "video/mp4",
                    isAudioOnly = false,
                    isImage = false,
                    subfolder = sub
                )
                downloadDao.insert(
                    DownloadRecordEntity(
                        sourceUrl = record.sourceUrl,
                        platform = record.platform,
                        title = "${record.title} (ตัดแล้ว)",
                        author = record.author,
                        thumbnailUrl = record.thumbnailUrl,
                        qualityLabel = "ตัดคลิป (MP4)",
                        fileExtension = "mp4",
                        mimeType = "video/mp4",
                        isAudioOnly = false,
                        fileSizeBytes = saved.sizeBytes,
                        durationSeconds = ((endMs - startMs) / 1000L).coerceAtLeast(1L),
                        savedUri = saved.uriString,
                        fileName = saved.displayFileName,
                        status = DownloadStatus.COMPLETED.name
                    )
                )
            }
        } finally {
            runCatching { if (tempFile.exists()) tempFile.delete() }
        }
    }

    fun cancelDownload(recordId: Long) {
        downloadEngine.cancelDownload(recordId)
    }

    suspend fun deleteDownload(record: DownloadRecordEntity) {
        downloadEngine.cancelDownload(record.id)
        mediaStoreSaver.deleteSavedFile(record.savedUri)
        downloadDao.deleteById(record.id)
    }

    suspend fun clearFailedAndCancelled() {
        downloadDao.clearFailedAndCancelled()
    }
}
