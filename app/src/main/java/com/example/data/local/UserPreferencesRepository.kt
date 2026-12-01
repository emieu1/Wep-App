package com.example.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "clipvault_settings")

data class UserPreferences(
    val preferredQualityHeight: Int = 1080,
    val isDarkTheme: Boolean = true,
    val autoDetectClipboard: Boolean = true,
    val autoDownloadOnShare: Boolean = false,
    val smartSubfolders: Boolean = true,
    val accentColorKey: String = "CRIMSON",
    val appLockEnabled: Boolean = false
)

class UserPreferencesRepository(private val context: Context) {

    private object Keys {
        val PREFERRED_QUALITY = intPreferencesKey("preferred_quality_height")
        val IS_DARK_THEME = booleanPreferencesKey("is_dark_theme")
        val AUTO_DETECT_CLIPBOARD = booleanPreferencesKey("auto_detect_clipboard")
        val AUTO_DOWNLOAD_ON_SHARE = booleanPreferencesKey("auto_download_on_share")
        val SMART_SUBFOLDERS = booleanPreferencesKey("smart_subfolders")
        val ACCENT_COLOR_KEY = androidx.datastore.preferences.core.stringPreferencesKey("accent_color_key")
        val APP_LOCK_ENABLED = booleanPreferencesKey("app_lock_enabled")
    }

    val preferences: Flow<UserPreferences> = context.dataStore.data.map { prefs ->
        UserPreferences(
            preferredQualityHeight = prefs[Keys.PREFERRED_QUALITY] ?: 1080,
            isDarkTheme = prefs[Keys.IS_DARK_THEME] ?: true,
            autoDetectClipboard = prefs[Keys.AUTO_DETECT_CLIPBOARD] ?: true,
            autoDownloadOnShare = prefs[Keys.AUTO_DOWNLOAD_ON_SHARE] ?: false,
            smartSubfolders = prefs[Keys.SMART_SUBFOLDERS] ?: true,
            accentColorKey = prefs[Keys.ACCENT_COLOR_KEY] ?: "CRIMSON",
            appLockEnabled = prefs[Keys.APP_LOCK_ENABLED] ?: false
        )
    }

    suspend fun setPreferredQuality(height: Int) {
        context.dataStore.edit { it[Keys.PREFERRED_QUALITY] = height }
    }

    suspend fun setDarkTheme(isDark: Boolean) {
        context.dataStore.edit { it[Keys.IS_DARK_THEME] = isDark }
    }

    suspend fun setAutoDetectClipboard(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_DETECT_CLIPBOARD] = enabled }
    }

    suspend fun setAutoDownloadOnShare(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_DOWNLOAD_ON_SHARE] = enabled }
    }

    suspend fun setSmartSubfolders(enabled: Boolean) {
        context.dataStore.edit { it[Keys.SMART_SUBFOLDERS] = enabled }
    }

    suspend fun setAccentColorKey(key: String) {
        context.dataStore.edit { it[Keys.ACCENT_COLOR_KEY] = key }
    }

    suspend fun setAppLockEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.APP_LOCK_ENABLED] = enabled }
    }
}
