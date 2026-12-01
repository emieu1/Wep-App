package com.example.data.extractor

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

data class ExtractorConfigData(
    val igPolarisDocId: String = "27130156389949648",
    val igPolarisFriendlyName: String = "PolarisLoggedOutDesktopWWWPostRootContentQuery",
    val igAppId: String = "936619743392459",
    val igAsbdId: String = "359341",
    val igLegacyDocId: String = "10015901848480474",
    val ytVisionOsVersion: String = "1.02",
    val ytIosProducerVersion: String = "0.147.945",
    val configVersion: Int = 1
)

object RemoteExtractorConfig {
    private const val REMOTE_URL =
        "https://raw.githubusercontent.com/emieu1/Wep-App/apk-release/extractor-config.json"
    private const val PREFS_NAME = "clipvault_remote_config"
    private const val KEY_JSON = "cached_json"

    @Volatile
    var current: ExtractorConfigData = ExtractorConfigData()
        private set

    fun loadCached(context: Context) {
        runCatching {
            val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_JSON, null)
            if (!raw.isNullOrBlank()) {
                current = parseJson(raw)
            }
        }
    }

    suspend fun refreshInBackground(context: Context, client: OkHttpClient) = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url(REMOTE_URL)
                .header("Accept", "application/json")
                .header("Cache-Control", "no-cache")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use
                val raw = resp.body?.string()?.trim() ?: return@use
                if (!raw.startsWith("{")) return@use
                val parsed = parseJson(raw)
                current = parsed
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_JSON, raw)
                    .apply()
            }
        }
    }

    private fun parseJson(raw: String): ExtractorConfigData {
        val j = JSONObject(raw)
        val defaults = ExtractorConfigData()
        return ExtractorConfigData(
            igPolarisDocId = j.optString("igPolarisDocId").ifBlank { defaults.igPolarisDocId },
            igPolarisFriendlyName = j.optString("igPolarisFriendlyName").ifBlank { defaults.igPolarisFriendlyName },
            igAppId = j.optString("igAppId").ifBlank { defaults.igAppId },
            igAsbdId = j.optString("igAsbdId").ifBlank { defaults.igAsbdId },
            igLegacyDocId = j.optString("igLegacyDocId").ifBlank { defaults.igLegacyDocId },
            ytVisionOsVersion = j.optString("ytVisionOsVersion").ifBlank { defaults.ytVisionOsVersion },
            ytIosProducerVersion = j.optString("ytIosProducerVersion").ifBlank { defaults.ytIosProducerVersion },
            configVersion = j.optInt("configVersion", defaults.configVersion)
        )
    }
}
