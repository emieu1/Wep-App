package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloads ORDER BY createdAt DESC")
    fun observeAllDownloads(): Flow<List<DownloadRecordEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(record: DownloadRecordEntity): Long

    @Query("UPDATE downloads SET status = :status, errorMessage = :errorMessage WHERE id = :id")
    suspend fun updateStatus(id: Long, status: String, errorMessage: String? = null)

    @Query(
        "UPDATE downloads SET status = :status, savedUri = :savedUri, fileName = :fileName, fileSizeBytes = :fileSizeBytes, errorMessage = NULL WHERE id = :id"
    )
    suspend fun markCompleted(
        id: Long,
        status: String,
        savedUri: String,
        fileName: String,
        fileSizeBytes: Long
    )

    @Query("DELETE FROM downloads WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM downloads WHERE status IN ('FAILED', 'CANCELLED')")
    suspend fun clearFailedAndCancelled()

    @Query("UPDATE downloads SET status = 'FAILED', errorMessage = 'การดาวน์โหลดถูกขัดจังหวะ' WHERE status IN ('QUEUED', 'DOWNLOADING_VIDEO', 'DOWNLOADING_AUDIO', 'MUXING', 'SAVING')")
    suspend fun markStaleActiveDownloadsAsFailed()

    @Query("UPDATE downloads SET isFavorite = :favorite WHERE id = :id")
    suspend fun setFavorite(id: Long, favorite: Boolean)

    @Query("UPDATE downloads SET isPrivate = :isPrivate, savedUri = :newUri WHERE id = :id")
    suspend fun updatePrivateState(id: Long, isPrivate: Boolean, newUri: String?)

    @Query("UPDATE downloads SET collectionName = :collectionName WHERE id = :id")
    suspend fun setCollectionName(id: Long, collectionName: String)
}
