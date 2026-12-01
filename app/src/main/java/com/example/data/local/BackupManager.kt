package com.example.data.local

import org.json.JSONArray
import org.json.JSONObject

object BackupManager {

    fun exportToJson(records: List<DownloadRecordEntity>): String {
        val arr = JSONArray()
        records.forEach { r ->
            arr.put(
                JSONObject().apply {
                    put("sourceUrl", r.sourceUrl)
                    put("platform", r.platform)
                    put("title", r.title)
                    put("author", r.author)
                    put("thumbnailUrl", r.thumbnailUrl ?: "")
                    put("qualityLabel", r.qualityLabel)
                    put("fileExtension", r.fileExtension)
                    put("mimeType", r.mimeType)
                    put("isAudioOnly", r.isAudioOnly)
                    put("fileSizeBytes", r.fileSizeBytes)
                    put("durationSeconds", r.durationSeconds)
                    put("isFavorite", r.isFavorite)
                    put("collectionName", r.collectionName)
                    put("createdAt", r.createdAt)
                }
            )
        }
        return JSONObject().apply {
            put("app", "ClipVault")
            put("schemaVersion", 1)
            put("exportedAt", System.currentTimeMillis())
            put("count", arr.length())
            put("items", arr)
        }.toString(2)
    }

    fun parseBackupUrls(jsonText: String): Result<List<String>> = runCatching {
        val root = JSONObject(jsonText.trim())
        val items = root.optJSONArray("items") ?: throw IllegalArgumentException("รูปแบบไฟล์สำรองไม่ถูกต้อง")
        val urls = mutableListOf<String>()
        for (i in 0 until items.length()) {
            val u = items.optJSONObject(i)?.optString("sourceUrl").orEmpty()
            if (u.startsWith("http")) urls.add(u)
        }
        urls.distinct()
    }
}
