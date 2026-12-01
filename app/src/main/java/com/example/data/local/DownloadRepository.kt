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

    suspend fun startDownload(media: ExtractedMedia, quality: QualityOption): Long {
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
        downloadEngine.enqueueDownload(recordId, media, quality)
        return recordId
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
