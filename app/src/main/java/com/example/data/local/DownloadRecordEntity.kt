package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.model.DownloadStatus
import com.example.model.MediaPlatform

@Entity(tableName = "downloads")
data class DownloadRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val sourceUrl: String,
    val platform: String = MediaPlatform.YOUTUBE.name,
    val title: String,
    val author: String,
    val thumbnailUrl: String? = null,
    val qualityLabel: String,
    val fileExtension: String,
    val mimeType: String,
    val isAudioOnly: Boolean = false,
    val fileSizeBytes: Long = 0L,
    val durationSeconds: Long = 0L,
    val savedUri: String? = null,
    val fileName: String? = null,
    val status: String = DownloadStatus.QUEUED.name,
    val errorMessage: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val isFavorite: Boolean = false,
    val isPrivate: Boolean = false,
    val collectionName: String = ""
) {
    val platformEnum: MediaPlatform
        get() = runCatching { MediaPlatform.valueOf(platform) }.getOrDefault(MediaPlatform.YOUTUBE)

    val statusEnum: DownloadStatus
        get() = runCatching { DownloadStatus.valueOf(status) }.getOrDefault(DownloadStatus.FAILED)

    val isImage: Boolean
        get() = mimeType.startsWith("image/", ignoreCase = true)
}
