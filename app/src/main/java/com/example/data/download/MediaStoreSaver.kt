package com.example.data.download

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class MediaStoreSaver(private val context: Context) {

    data class SavedFileResult(
        val uriString: String,
        val displayFileName: String,
        val sizeBytes: Long
    )

    suspend fun saveToDeviceStorage(
        sourceFile: File,
        desiredBaseName: String,
        extension: String,
        mimeType: String,
        isAudioOnly: Boolean,
        isImage: Boolean = false
    ): SavedFileResult = withContext(Dispatchers.IO) {
        val timestamp = System.currentTimeMillis() % 100000
        val fileName = "${desiredBaseName}_$timestamp.$extension"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val collection = when {
                isImage -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                isAudioOnly -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                else -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            }
            val relativePath = when {
                isImage -> "${Environment.DIRECTORY_PICTURES}/ClipVault"
                isAudioOnly -> "${Environment.DIRECTORY_MUSIC}/ClipVault"
                else -> "${Environment.DIRECTORY_MOVIES}/ClipVault"
            }

            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }

            val resolver = context.contentResolver
            val insertedUri = resolver.insert(collection, values)
                ?: throw IllegalStateException("ไม่สามารถสร้างไฟล์ในคลังสื่อของเครื่องได้")

            try {
                resolver.openOutputStream(insertedUri)?.use { output ->
                    sourceFile.inputStream().use { input ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                    }
                } ?: throw IllegalStateException("ไม่สามารถเขียนข้อมูลลงคลังสื่อได้")

                val doneValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                resolver.update(insertedUri, doneValues, null, null)

                SavedFileResult(
                    uriString = insertedUri.toString(),
                    displayFileName = fileName,
                    sizeBytes = sourceFile.length()
                )
            } catch (e: Exception) {
                runCatching { resolver.delete(insertedUri, null, null) }
                throw e
            }
        } else {
            val dirType = when {
                isImage -> Environment.DIRECTORY_PICTURES
                isAudioOnly -> Environment.DIRECTORY_MUSIC
                else -> Environment.DIRECTORY_MOVIES
            }
            val targetDir = File(context.getExternalFilesDir(dirType), "ClipVault").apply { mkdirs() }
            val destFile = File(targetDir, fileName)
            sourceFile.copyTo(destFile, overwrite = true)

            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                destFile
            )
            SavedFileResult(
                uriString = uri.toString(),
                displayFileName = fileName,
                sizeBytes = destFile.length()
            )
        }
    }

    suspend fun deleteSavedFile(uriString: String?) = withContext(Dispatchers.IO) {
        if (uriString.isNullOrBlank()) return@withContext
        runCatching {
            val uri = Uri.parse(uriString)
            if (uri.scheme == "content") {
                context.contentResolver.delete(uri, null, null)
            } else if (uri.scheme == "file") {
                uri.path?.let { File(it).delete() }
            }
        }
    }

    fun openExternally(uriString: String, mimeType: String): Boolean {
        return runCatching {
            val uri = Uri.parse(uriString)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun shareMedia(uriString: String, mimeType: String, title: String): Boolean {
        return runCatching {
            val uri = Uri.parse(uriString)
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, title)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(shareIntent, title).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            true
        }.getOrDefault(false)
    }

    fun shareMultipleMedia(uriStrings: List<String>, title: String = "ClipVault"): Boolean {
        val uris = ArrayList(uriStrings.mapNotNull { runCatching { Uri.parse(it) }.getOrNull() })
        if (uris.isEmpty()) return false
        return runCatching {
            val shareIntent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "*/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(shareIntent, title).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            true
        }.getOrDefault(false)
    }
}
