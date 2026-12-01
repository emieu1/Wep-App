package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.extractor.RemoteExtractorConfig
import com.example.data.extractor.UrlParser
import com.example.data.local.DownloadRecordEntity
import com.example.data.local.DownloadRepository
import com.example.data.local.UserPreferences
import com.example.data.local.UserPreferencesRepository
import com.example.data.update.AppUpdateManager
import com.example.data.update.UpdateUiState
import com.example.model.DownloadProgressState
import com.example.model.DownloadStatus
import com.example.model.ExtractedMedia
import com.example.model.MediaPlatform
import com.example.model.QualityOption
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AppDestination {
    DOWNLOAD,
    LIBRARY,
    SETTINGS
}

enum class QualityTab {
    VIDEO,
    IMAGE,
    AUDIO
}

enum class LibraryFilter(val label: String) {
    ALL("ทั้งหมด"),
    YOUTUBE("YouTube"),
    TIKTOK("TikTok"),
    INSTAGRAM("Instagram"),
    TWITTER("X"),
    FACEBOOK("Facebook"),
    IMAGE("รูปภาพ"),
    AUDIO("เสียงเท่านั้น")
}

sealed interface ExtractionUiState {
    data object Idle : ExtractionUiState
    data class Loading(val platform: MediaPlatform?) : ExtractionUiState
    data class Success(
        val media: ExtractedMedia,
        val selectedTab: QualityTab,
        val selectedQualityId: String
    ) : ExtractionUiState {
        val currentOptions: List<QualityOption>
            get() = when (selectedTab) {
                QualityTab.VIDEO -> media.videoQualities
                QualityTab.IMAGE -> media.imageQualities
                QualityTab.AUDIO -> media.audioQualities
            }

        val selectedQuality: QualityOption?
            get() = currentOptions.firstOrNull { it.id == selectedQualityId }
                ?: currentOptions.firstOrNull()
    }
    data class Error(val message: String) : ExtractionUiState
}

data class ClipVaultUiState(
    val currentDestination: AppDestination = AppDestination.DOWNLOAD,
    val urlInput: String = "",
    val detectedPlatform: MediaPlatform? = null,
    val clipboardSuggestedUrl: String? = null,
    val extractionState: ExtractionUiState = ExtractionUiState.Idle,
    val libraryFilter: LibraryFilter = LibraryFilter.ALL,
    val librarySearchQuery: String = "",
    val selectedLibraryIds: Set<Long> = emptySet(),
    val playingRecord: DownloadRecordEntity? = null,
    val recordPendingDelete: DownloadRecordEntity? = null,
    val preferences: UserPreferences = UserPreferences(),
    val activeDownloads: List<DownloadRecordEntity> = emptyList(),
    val completedDownloads: List<DownloadRecordEntity> = emptyList(),
    val failedDownloads: List<DownloadRecordEntity> = emptyList(),
    val liveProgress: Map<Long, DownloadProgressState> = emptyMap(),
    val updateState: UpdateUiState = UpdateUiState.Idle,
    val currentAppVersion: String = "2.1",
    val updateBannerDismissed: Boolean = false
) {
    val isSelectionMode: Boolean
        get() = selectedLibraryIds.isNotEmpty()

    val filteredLibraryItems: List<DownloadRecordEntity>
        get() {
            val byFilter = when (libraryFilter) {
                LibraryFilter.ALL -> completedDownloads
                LibraryFilter.YOUTUBE -> completedDownloads.filter { it.platformEnum == MediaPlatform.YOUTUBE && !it.isAudioOnly }
                LibraryFilter.TIKTOK -> completedDownloads.filter { it.platformEnum == MediaPlatform.TIKTOK && !it.isAudioOnly }
                LibraryFilter.INSTAGRAM -> completedDownloads.filter { it.platformEnum == MediaPlatform.INSTAGRAM && !it.isAudioOnly }
                LibraryFilter.TWITTER -> completedDownloads.filter { it.platformEnum == MediaPlatform.TWITTER && !it.isAudioOnly }
                LibraryFilter.FACEBOOK -> completedDownloads.filter { it.platformEnum == MediaPlatform.FACEBOOK && !it.isAudioOnly }
                LibraryFilter.IMAGE -> completedDownloads.filter { it.isImage }
                LibraryFilter.AUDIO -> completedDownloads.filter { it.isAudioOnly }
            }
            val q = librarySearchQuery.trim()
            if (q.isEmpty()) return byFilter
            return byFilter.filter {
                it.title.contains(q, ignoreCase = true) ||
                    it.author.contains(q, ignoreCase = true) ||
                    it.platformEnum.displayName.contains(q, ignoreCase = true)
            }
        }

    val totalSavedBytes: Long
        get() = completedDownloads.sumOf { it.fileSizeBytes.coerceAtLeast(0L) }
}

class ClipVaultViewModel(application: Application) : AndroidViewModel(application) {

    private val downloadRepository = DownloadRepository(application)
    private val preferencesRepository = UserPreferencesRepository(application)
    private val appUpdateManager = AppUpdateManager(application, downloadRepository.httpClient)

    private val _localState = MutableStateFlow(
        LocalUiState(currentAppVersion = appUpdateManager.getCurrentVersionName())
    )
    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events: SharedFlow<String> = _events.asSharedFlow()

    private data class LocalUiState(
        val currentDestination: AppDestination = AppDestination.DOWNLOAD,
        val urlInput: String = "",
        val detectedPlatform: MediaPlatform? = null,
        val clipboardSuggestedUrl: String? = null,
        val extractionState: ExtractionUiState = ExtractionUiState.Idle,
        val libraryFilter: LibraryFilter = LibraryFilter.ALL,
        val librarySearchQuery: String = "",
        val selectedLibraryIds: Set<Long> = emptySet(),
        val playingRecord: DownloadRecordEntity? = null,
        val recordPendingDelete: DownloadRecordEntity? = null,
        val updateState: UpdateUiState = UpdateUiState.Idle,
        val currentAppVersion: String = "2.1",
        val updateBannerDismissed: Boolean = false
    )

    val uiState: StateFlow<ClipVaultUiState> = combine(
        _localState,
        preferencesRepository.preferences,
        downloadRepository.allDownloads,
        downloadRepository.liveProgress
    ) { local, prefs, allRecords, progressMap ->
        val active = allRecords.filter { it.statusEnum.isActive }
        val completed = allRecords.filter { it.statusEnum == DownloadStatus.COMPLETED }
        val failed = allRecords.filter {
            it.statusEnum == DownloadStatus.FAILED || it.statusEnum == DownloadStatus.CANCELLED
        }
        ClipVaultUiState(
            currentDestination = local.currentDestination,
            urlInput = local.urlInput,
            detectedPlatform = local.detectedPlatform,
            clipboardSuggestedUrl = local.clipboardSuggestedUrl,
            extractionState = local.extractionState,
            libraryFilter = local.libraryFilter,
            librarySearchQuery = local.librarySearchQuery,
            selectedLibraryIds = local.selectedLibraryIds,
            playingRecord = local.playingRecord,
            recordPendingDelete = local.recordPendingDelete,
            preferences = prefs,
            activeDownloads = active,
            completedDownloads = completed,
            failedDownloads = failed,
            liveProgress = progressMap,
            updateState = local.updateState,
            currentAppVersion = local.currentAppVersion,
            updateBannerDismissed = local.updateBannerDismissed
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ClipVaultUiState(currentAppVersion = appUpdateManager.getCurrentVersionName())
    )

    init {
        RemoteExtractorConfig.loadCached(application)
        viewModelScope.launch {
            downloadRepository.recoverStaleDownloads()
        }
        viewModelScope.launch {
            RemoteExtractorConfig.refreshInBackground(application, downloadRepository.httpClient)
        }
        checkForUpdates(manual = false)
    }

    fun checkForUpdates(manual: Boolean = true) {
        if (_localState.value.updateState is UpdateUiState.Downloading) return
        if (manual) {
            _localState.update { it.copy(updateState = UpdateUiState.Checking, updateBannerDismissed = false) }
        }
        viewModelScope.launch {
            val result = appUpdateManager.checkForUpdate()
            result.fold(
                onSuccess = { info ->
                    if (info != null) {
                        _localState.update {
                            it.copy(
                                updateState = UpdateUiState.Available(info),
                                updateBannerDismissed = false
                            )
                        }
                    } else {
                        _localState.update {
                            it.copy(updateState = if (manual) UpdateUiState.UpToDate else UpdateUiState.Idle)
                        }
                        if (manual) _events.emit("คุณกำลังใช้เวอร์ชันล่าสุดอยู่แล้ว (v${_localState.value.currentAppVersion})")
                    }
                },
                onFailure = { err ->
                    if (manual) {
                        val msg = err.message ?: "ไม่สามารถตรวจสอบอัปเดตได้"
                        _localState.update { it.copy(updateState = UpdateUiState.Error(msg)) }
                        _events.emit(msg)
                    }
                }
            )
        }
    }

    fun downloadAndInstallUpdate() {
        val current = _localState.value.updateState
        val info = (current as? UpdateUiState.Available)?.info ?: return
        _localState.update { it.copy(updateState = UpdateUiState.Downloading(info, 0f)) }

        viewModelScope.launch {
            val result = appUpdateManager.downloadApk(info) { progress ->
                _localState.update { it.copy(updateState = UpdateUiState.Downloading(info, progress)) }
            }
            result.fold(
                onSuccess = { apkFile ->
                    _localState.update { it.copy(updateState = UpdateUiState.Available(info)) }
                    val launched = appUpdateManager.launchApkInstaller(apkFile)
                    if (!launched) {
                        _events.emit("ดาวน์โหลดเสร็จแล้ว แต่ไม่สามารถเปิดตัวติดตั้งได้")
                    }
                },
                onFailure = { err ->
                    val msg = err.message ?: "ดาวน์โหลดไฟล์อัปเดตไม่สำเร็จ"
                    _localState.update { it.copy(updateState = UpdateUiState.Available(info)) }
                    _events.emit(msg)
                }
            )
        }
    }

    fun dismissUpdateBanner() {
        _localState.update { it.copy(updateBannerDismissed = true) }
    }

    fun selectDestination(destination: AppDestination) {
        _localState.update { it.copy(currentDestination = destination) }
    }

    fun onUrlInputChange(newText: String) {
        val detected = UrlParser.detectPlatform(newText)
        _localState.update {
            it.copy(
                urlInput = newText,
                detectedPlatform = detected,
                extractionState = if (newText.isBlank()) ExtractionUiState.Idle else it.extractionState
            )
        }
    }

    fun clearUrlInput() {
        _localState.update {
            it.copy(
                urlInput = "",
                detectedPlatform = null,
                extractionState = ExtractionUiState.Idle
            )
        }
    }

    fun updateClipboardSuggestion(clipboardText: String?) {
        if (!uiState.value.preferences.autoDetectClipboard) {
            _localState.update { it.copy(clipboardSuggestedUrl = null) }
            return
        }
        val extracted = clipboardText?.let { UrlParser.extractFirstUrl(it) }
        val isSupported = extracted != null && UrlParser.detectPlatform(extracted) != null
        val isDifferent = extracted != uiState.value.urlInput.trim()
        _localState.update {
            it.copy(clipboardSuggestedUrl = if (isSupported && isDifferent) extracted else null)
        }
    }

    fun dismissClipboardSuggestion() {
        _localState.update { it.copy(clipboardSuggestedUrl = null) }
    }

    fun handleIncomingSharedText(sharedText: String) {
        val url = UrlParser.extractFirstUrl(sharedText) ?: sharedText.trim()
        if (url.isBlank()) return
        _localState.update {
            it.copy(
                currentDestination = AppDestination.DOWNLOAD,
                urlInput = url,
                detectedPlatform = UrlParser.detectPlatform(url),
                clipboardSuggestedUrl = null
            )
        }
        analyzeCurrentUrl(autoStart = uiState.value.preferences.autoDownloadOnShare)
    }

    fun applyUrlAndAnalyze(url: String) {
        val extracted = UrlParser.extractFirstUrl(url) ?: url.trim()
        _localState.update {
            it.copy(
                urlInput = extracted,
                detectedPlatform = UrlParser.detectPlatform(extracted),
                clipboardSuggestedUrl = null
            )
        }
        analyzeCurrentUrl()
    }

    fun analyzeCurrentUrl(autoStart: Boolean = false) {
        val raw = _localState.value.urlInput.trim()
        if (raw.isEmpty()) {
            _localState.update {
                it.copy(extractionState = ExtractionUiState.Error("กรุณาวางลิงก์ก่อนตรวจสอบ"))
            }
            return
        }
        val platform = UrlParser.detectPlatform(raw)
        if (platform == null) {
            _localState.update {
                it.copy(
                    extractionState = ExtractionUiState.Error(
                        "ไม่พบลิงก์ YouTube, TikTok, Instagram, X หรือ Facebook ที่รองรับ"
                    )
                )
            }
            return
        }

        _localState.update {
            it.copy(
                detectedPlatform = platform,
                extractionState = ExtractionUiState.Loading(platform)
            )
        }

        viewModelScope.launch {
            val result = downloadRepository.extractMedia(raw)
            result.fold(
                onSuccess = { media ->
                    val preferredHeight = uiState.value.preferences.preferredQualityHeight
                    val initialTab = when {
                        media.videoQualities.isNotEmpty() -> QualityTab.VIDEO
                        media.imageQualities.isNotEmpty() -> QualityTab.IMAGE
                        else -> QualityTab.AUDIO
                    }
                    val options = when (initialTab) {
                        QualityTab.VIDEO -> media.videoQualities
                        QualityTab.IMAGE -> media.imageQualities
                        QualityTab.AUDIO -> media.audioQualities
                    }
                    val bestMatch = pickPreferredQuality(options, preferredHeight)
                    _localState.update {
                        it.copy(
                            extractionState = ExtractionUiState.Success(
                                media = media,
                                selectedTab = initialTab,
                                selectedQualityId = bestMatch?.id.orEmpty()
                            )
                        )
                    }
                    if (autoStart) {
                        if (initialTab == QualityTab.IMAGE && media.imageQualities.size > 1) {
                            media.imageQualities.forEach { img ->
                                downloadRepository.startDownload(media, img)
                            }
                            _events.emit("เริ่มดาวน์โหลดอัตโนมัติ ${media.imageQualities.size} รูปแล้ว")
                        } else if (bestMatch != null) {
                            downloadRepository.startDownload(media, bestMatch)
                            _events.emit("เริ่มดาวน์โหลดอัตโนมัติ (${bestMatch.label}) แล้ว")
                        }
                    }
                },
                onFailure = { err ->
                    _localState.update {
                        it.copy(
                            extractionState = ExtractionUiState.Error(
                                err.message ?: "ไม่สามารถดึงข้อมูลวิดีโอหรือรูปภาพจากลิงก์นี้ได้"
                            )
                        )
                    }
                }
            )
        }
    }

    fun selectQualityTab(tab: QualityTab) {
        val current = _localState.value.extractionState as? ExtractionUiState.Success ?: return
        val options = when (tab) {
            QualityTab.VIDEO -> current.media.videoQualities
            QualityTab.IMAGE -> current.media.imageQualities
            QualityTab.AUDIO -> current.media.audioQualities
        }
        if (options.isEmpty()) return
        val preferred = pickPreferredQuality(options, uiState.value.preferences.preferredQualityHeight)
        _localState.update {
            it.copy(
                extractionState = current.copy(
                    selectedTab = tab,
                    selectedQualityId = preferred?.id ?: options.first().id
                )
            )
        }
    }

    fun selectQualityOption(optionId: String) {
        val current = _localState.value.extractionState as? ExtractionUiState.Success ?: return
        _localState.update {
            it.copy(extractionState = current.copy(selectedQualityId = optionId))
        }
    }

    fun startSelectedDownload() {
        val state = _localState.value.extractionState as? ExtractionUiState.Success ?: return
        val quality = state.selectedQuality ?: return
        viewModelScope.launch {
            downloadRepository.startDownload(state.media, quality)
            _events.emit("เริ่มดาวน์โหลด ${quality.label} ลงเครื่องแล้ว")
        }
    }

    fun startDownloadAllImages() {
        val state = _localState.value.extractionState as? ExtractionUiState.Success ?: return
        val images = state.media.imageQualities
        if (images.isEmpty()) return
        viewModelScope.launch {
            images.forEach { img ->
                downloadRepository.startDownload(state.media, img)
            }
            _events.emit("เริ่มดาวน์โหลดรูปภาพทั้งหมด ${images.size} รูปลงเครื่องแล้ว")
        }
    }

    fun cancelDownload(recordId: Long) {
        downloadRepository.cancelDownload(recordId)
    }

    fun retryFromFailedRecord(record: DownloadRecordEntity) {
        viewModelScope.launch {
            downloadRepository.deleteDownload(record)
            applyUrlAndAnalyze(record.sourceUrl)
        }
    }

    fun selectLibraryFilter(filter: LibraryFilter) {
        _localState.update { it.copy(libraryFilter = filter) }
    }

    fun onLibrarySearchChange(query: String) {
        _localState.update { it.copy(librarySearchQuery = query) }
    }

    fun toggleLibrarySelection(recordId: Long) {
        _localState.update { state ->
            val next = if (recordId in state.selectedLibraryIds) {
                state.selectedLibraryIds - recordId
            } else {
                state.selectedLibraryIds + recordId
            }
            state.copy(selectedLibraryIds = next)
        }
    }

    fun selectAllLibraryItems() {
        val allIds = uiState.value.filteredLibraryItems.map { it.id }.toSet()
        _localState.update { it.copy(selectedLibraryIds = allIds) }
    }

    fun clearLibrarySelection() {
        _localState.update { it.copy(selectedLibraryIds = emptySet()) }
    }

    fun deleteSelectedLibraryItems() {
        val ids = _localState.value.selectedLibraryIds
        if (ids.isEmpty()) return
        val targets = uiState.value.completedDownloads.filter { it.id in ids }
        _localState.update { it.copy(selectedLibraryIds = emptySet()) }
        viewModelScope.launch {
            targets.forEach { downloadRepository.deleteDownload(it) }
            _events.emit("ลบไฟล์ที่เลือก ${targets.size} รายการแล้ว")
        }
    }

    fun shareSelectedLibraryItems() {
        val ids = _localState.value.selectedLibraryIds
        if (ids.isEmpty()) return
        val uris = uiState.value.completedDownloads
            .filter { it.id in ids }
            .mapNotNull { it.savedUri }
        if (uris.isNotEmpty()) {
            downloadRepository.mediaStoreSaver.shareMultipleMedia(uris, "ClipVault (${uris.size} ไฟล์)")
        }
        _localState.update { it.copy(selectedLibraryIds = emptySet()) }
    }

    fun setAutoDownloadOnShare(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setAutoDownloadOnShare(enabled)
        }
    }

    fun openInAppPlayer(record: DownloadRecordEntity) {
        _localState.update { it.copy(playingRecord = record) }
    }

    fun closeInAppPlayer() {
        _localState.update { it.copy(playingRecord = null) }
    }

    fun requestDeleteRecord(record: DownloadRecordEntity) {
        _localState.update { it.copy(recordPendingDelete = record) }
    }

    fun dismissDeleteDialog() {
        _localState.update { it.copy(recordPendingDelete = null) }
    }

    fun confirmDeleteRecord() {
        val target = _localState.value.recordPendingDelete ?: return
        _localState.update {
            it.copy(
                recordPendingDelete = null,
                playingRecord = if (it.playingRecord?.id == target.id) null else it.playingRecord
            )
        }
        viewModelScope.launch {
            downloadRepository.deleteDownload(target)
            _events.emit("ลบไฟล์ออกจากเครื่องแล้ว")
        }
    }

    fun openRecordExternally(record: DownloadRecordEntity) {
        val uri = record.savedUri ?: return
        val ok = downloadRepository.mediaStoreSaver.openExternally(uri, record.mimeType)
        if (!ok) {
            viewModelScope.launch { _events.emit("ไม่พบแอพสำหรับเปิดไฟล์นี้") }
        }
    }

    fun shareRecord(record: DownloadRecordEntity) {
        val uri = record.savedUri ?: return
        downloadRepository.mediaStoreSaver.shareMedia(uri, record.mimeType, record.title)
    }

    fun setPreferredQuality(height: Int) {
        viewModelScope.launch {
            preferencesRepository.setPreferredQuality(height)
            _events.emit("ตั้งค่าความละเอียดเริ่มต้นเป็น ${height}p แล้ว")
        }
    }

    fun setDarkTheme(isDark: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setDarkTheme(isDark)
        }
    }

    fun setAutoDetectClipboard(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setAutoDetectClipboard(enabled)
        }
    }

    fun clearFailedHistory() {
        viewModelScope.launch {
            downloadRepository.clearFailedAndCancelled()
            _events.emit("ล้างรายการที่ไม่สำเร็จแล้ว")
        }
    }

    private fun pickPreferredQuality(options: List<QualityOption>, preferredHeight: Int): QualityOption? {
        if (options.isEmpty()) return null
        if (options.first().isAudioOnly || options.first().isImage) return options.first()
        // Pick exact match or closest lower/equal resolution, otherwise highest available
        return options.firstOrNull { it.resolutionHeight == preferredHeight }
            ?: options.filter { it.resolutionHeight <= preferredHeight }.maxByOrNull { it.resolutionHeight }
            ?: options.minByOrNull { it.resolutionHeight }
    }
}
