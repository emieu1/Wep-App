package com.example.data.update

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

data class AppUpdateInfo(
    val versionName: String,
    val title: String,
    val releaseNotes: String,
    val apkDownloadUrl: String,
    val releasePageUrl: String
)

sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data object UpToDate : UpdateUiState
    data class Available(val info: AppUpdateInfo) : UpdateUiState
    data class Downloading(val info: AppUpdateInfo, val progress: Float) : UpdateUiState
    data class Error(val message: String) : UpdateUiState
}

class AppUpdateManager(
    private val context: Context,
    private val client: OkHttpClient
) {
    private val latestReleaseApiUrl = "https://api.github.com/repos/emieu1/Wep-App/releases/latest"
    private val rawApkRegex = Regex("""https://github\.com/emieu1/Wep-App/raw/apk-release/[^\s)\]"']+\.apk""")

    fun getCurrentVersionName(): String {
        return runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            info.versionName ?: "2.0"
        }.getOrDefault("2.0")
    }

    suspend fun checkForUpdate(): Result<AppUpdateInfo?> = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(latestReleaseApiUrl)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "ClipVault-Android/${getCurrentVersionName()}")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("ตรวจสอบอัปเดตไม่สำเร็จ (HTTP ${response.code})")
                }
                val raw = response.body?.string() ?: return@use null
                val json = JSONObject(raw)
                val tagName = json.optString("tag_name").trim()
                val latestVersion = tagName.removePrefix("v").removePrefix("V")
                if (latestVersion.isBlank()) return@use null

                val currentVersion = getCurrentVersionName()
                if (compareSemanticVersions(latestVersion, currentVersion) <= 0) {
                    return@use null
                }

                val title = json.optString("name").ifBlank { "ClipVault v$latestVersion" }
                val body = json.optString("body")
                val htmlUrl = json.optString("html_url")
                    .ifBlank { "https://github.com/emieu1/Wep-App/releases/latest" }

                // Prefer attached APK asset, else parse raw apk-release link from release notes
                var apkUrl: String? = null
                val assets = json.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.optJSONObject(i) ?: continue
                        val url = asset.optString("browser_download_url")
                        if (url.endsWith(".apk", ignoreCase = true)) {
                            apkUrl = url
                            break
                        }
                    }
                }
                if (apkUrl == null) {
                    apkUrl = rawApkRegex.find(body)?.value
                }
                if (apkUrl == null) {
                    val shortVer = latestVersion.split(".").take(2).joinToString(".")
                    apkUrl = "https://github.com/emieu1/Wep-App/raw/apk-release/ClipVault-v$shortVer.apk"
                }

                AppUpdateInfo(
                    versionName = latestVersion,
                    title = title,
                    releaseNotes = cleanReleaseNotes(body),
                    apkDownloadUrl = apkUrl,
                    releasePageUrl = htmlUrl
                )
            }
        }
    }

    suspend fun downloadApk(
        info: AppUpdateInfo,
        onProgress: (Float) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            // Clean previous cached APKs
            updatesDir.listFiles()?.forEach { runCatching { it.delete() } }

            val targetFile = File(updatesDir, "ClipVault-v${info.versionName}.apk")
            val request = Request.Builder()
                .url(info.apkDownloadUrl)
                .header("User-Agent", "ClipVault-Android/${getCurrentVersionName()}")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("ดาวน์โหลดไฟล์อัปเดตไม่สำเร็จ (HTTP ${response.code})")
                }
                val body = response.body ?: throw IllegalStateException("ไม่พบข้อมูลไฟล์ APK")
                val total = body.contentLength()
                val buffer = ByteArray(64 * 1024)
                var downloaded = 0L
                var lastEmit = 0L

                body.byteStream().use { input ->
                    FileOutputStream(targetFile).use { output ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            val now = System.currentTimeMillis()
                            if (total > 0L && now - lastEmit >= 120L) {
                                lastEmit = now
                                onProgress((downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                            }
                        }
                    }
                }
            }
            onProgress(1f)
            targetFile
        }
    }

    fun launchApkInstaller(apkFile: File): Boolean {
        return runCatching {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun cleanReleaseNotes(raw: String): String {
        return raw.lines()
            .filterNot { it.trim().startsWith("##") || it.contains("SHA-256") || it.contains("raw/apk-release") }
            .joinToString("\n") { it.replace("**", "").trim() }
            .trim()
            .take(360)
            .ifBlank { "ปรับปรุงความเสถียรและเพิ่มประสิทธิภาพการดาวน์โหลด" }
    }

    private fun compareSemanticVersions(a: String, b: String): Int {
        val partsA = a.split(".").map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val partsB = b.split(".").map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val maxLen = maxOf(partsA.size, partsB.size)
        for (i in 0 until maxLen) {
            val va = partsA.getOrElse(i) { 0 }
            val vb = partsB.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }
}
