package com.example

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.AppDestination
import com.example.ui.ClipVaultViewModel
import com.example.ui.screens.DownloadScreen
import com.example.ui.screens.InAppMediaPlayerDialog
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.ClipVaultTheme

class MainActivity : ComponentActivity() {

    private val viewModel: ClipVaultViewModel by viewModels()
    private var pendingAuthSuccess: (() -> Unit)? = null

    private val deviceCredentialLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            pendingAuthSuccess?.invoke()
        }
        pendingAuthSuccess = null
    }

    private val cookieLoginLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) {
        viewModel.dismissCookieLogin()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            if (androidx.core.content.ContextCompat.checkSelfPermission(
                    this,
                    android.Manifest.permission.POST_NOTIFICATIONS
                ) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1001)
            }
        }
        handleShareIntent(intent)

        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val isDark = uiState.preferences.isDarkTheme
            val accentKey = uiState.preferences.accentColorKey
            var appUnlocked by remember { androidx.compose.runtime.mutableStateOf(false) }

            LaunchedEffect(isDark) {
                enableEdgeToEdge(
                    statusBarStyle = if (isDark) {
                        SystemBarStyle.dark(Color.Transparent.toArgb())
                    } else {
                        SystemBarStyle.light(Color.Transparent.toArgb(), Color.Transparent.toArgb())
                    },
                    navigationBarStyle = if (isDark) {
                        SystemBarStyle.dark(Color.Transparent.toArgb())
                    } else {
                        SystemBarStyle.light(Color.Transparent.toArgb(), Color.Transparent.toArgb())
                    }
                )
            }

            ClipVaultTheme(darkTheme = isDark, accentKey = accentKey) {
                if (uiState.preferences.appLockEnabled && !appUnlocked) {
                    LaunchedEffect(Unit) {
                        authenticateBiometric("ปลดล็อก ClipVault") {
                            appUnlocked = true
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background),
                        contentAlignment = Alignment.Center
                    ) {
                        androidx.compose.foundation.layout.Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                            modifier = Modifier.padding(28.dp)
                        ) {
                            Text(
                                text = "ClipVault ถูกล็อก",
                                style = MaterialTheme.typography.headlineMedium,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Text(
                                text = "ยืนยันตัวตนด้วยลายนิ้วมือหรือรหัสเครื่องเพื่อเข้าใช้งาน",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            androidx.compose.material3.Button(
                                onClick = {
                                    authenticateBiometric("ปลดล็อก ClipVault") {
                                        appUnlocked = true
                                    }
                                },
                                shape = CircleShape
                            ) {
                                Text("ปลดล็อกแอพ")
                            }
                        }
                    }
                } else {
                    ClipVaultApp(
                        viewModel = viewModel,
                        onReadClipboard = { readClipboardText() },
                        onCopyToClipboard = { text -> copyToClipboard(text) },
                        onShareText = { text -> sharePlainText(text) },
                        onRequestUnlockVault = {
                            authenticateBiometric("ปลดล็อกห้องลับ ClipVault") {
                                viewModel.unlockPrivateVault()
                            }
                        },
                        onEnterPiP = { enterVideoPiP() },
                        onOpenCookieLogin = { site ->
                            cookieLoginLauncher.launch(CookieLoginActivity.createIntent(this, site))
                        }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            viewModel.updateClipboardSuggestion(readClipboardText())
            viewModel.refreshCacheSize()
        }
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.action == com.example.service.ClipVaultTileService.ACTION_QUICK_PASTE) {
            val clip = readClipboardText()
            if (!clip.isNullOrBlank()) {
                viewModel.applyUrlAndAnalyze(clip)
            }
            return
        }
        if (intent.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!sharedText.isNullOrBlank()) {
                viewModel.handleIncomingSharedText(sharedText)
            }
        }
    }

    private fun readClipboardText(): String? {
        return runCatching {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
        }.getOrNull()
    }

    private fun copyToClipboard(text: String) {
        runCatching {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(android.content.ClipData.newPlainText("ClipVault", text))
            android.widget.Toast.makeText(this, "คัดลอกเรียบร้อยแล้ว", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private fun sharePlainText(text: String) {
        copyToClipboard(text)
        runCatching {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
                putExtra(Intent.EXTRA_SUBJECT, "ClipVault Backup JSON")
            }
            startActivity(Intent.createChooser(intent, "ส่งออกไฟล์สำรอง ClipVault"))
        }
    }

    private fun enterVideoPiP() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            runCatching {
                val params = android.app.PictureInPictureParams.Builder()
                    .setAspectRatio(android.util.Rational(16, 9))
                    .build()
                enterPictureInPictureMode(params)
            }
        } else {
            android.widget.Toast.makeText(this, "อุปกรณ์ไม่รองรับ Picture-in-Picture", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private fun authenticateBiometric(title: String, onSuccess: () -> Unit) {
        val km = getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager
        if (km == null || !km.isDeviceSecure) {
            onSuccess()
            return
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            val launched = runCatching {
                val builder = android.hardware.biometrics.BiometricPrompt.Builder(this)
                    .setTitle(title)
                    .setSubtitle("ยืนยันตัวตนเพื่อเข้าถึง")
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                    builder.setAllowedAuthenticators(
                        android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK or
                            android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
                    )
                } else {
                    @Suppress("DEPRECATION")
                    builder.setDeviceCredentialAllowed(true)
                }
                val prompt = builder.build()
                prompt.authenticate(
                    android.os.CancellationSignal(),
                    mainExecutor,
                    object : android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: android.hardware.biometrics.BiometricPrompt.AuthenticationResult?) {
                            runOnUiThread { onSuccess() }
                        }

                        override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                            if (errorCode == android.hardware.biometrics.BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS ||
                                errorCode == android.hardware.biometrics.BiometricPrompt.BIOMETRIC_ERROR_HW_NOT_PRESENT ||
                                errorCode == android.hardware.biometrics.BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE
                            ) {
                                runOnUiThread { launchDeviceCredentialFallback(km, title, onSuccess) }
                            }
                        }
                    }
                )
            }
            if (launched.isFailure) {
                launchDeviceCredentialFallback(km, title, onSuccess)
            }
        } else {
            launchDeviceCredentialFallback(km, title, onSuccess)
        }
    }

    @Suppress("DEPRECATION")
    private fun launchDeviceCredentialFallback(
        km: android.app.KeyguardManager,
        title: String,
        onSuccess: () -> Unit
    ) {
        val intent = runCatching {
            km.createConfirmDeviceCredentialIntent(title, "ยืนยันรหัสเครื่องเพื่อเข้าถึง")
        }.getOrNull()
        if (intent != null) {
            pendingAuthSuccess = onSuccess
            val started = runCatching { deviceCredentialLauncher.launch(intent) }
            if (started.isFailure) {
                pendingAuthSuccess = null
                onSuccess()
            }
        } else {
            onSuccess()
        }
    }
}

private data class NavItemSpec(
    val destination: AppDestination,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

@Composable
private fun ClipVaultApp(
    viewModel: ClipVaultViewModel,
    onReadClipboard: () -> String?,
    onCopyToClipboard: (String) -> Unit,
    onShareText: (String) -> Unit,
    onRequestUnlockVault: () -> Unit,
    onEnterPiP: () -> Unit,
    onOpenCookieLogin: (com.example.data.extractor.CookieVaultSite) -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current

    LaunchedEffect(Unit) {
        viewModel.events.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    val navItems = remember {
        listOf(
            NavItemSpec(
                destination = AppDestination.DOWNLOAD,
                labelRes = R.string.nav_download,
                selectedIcon = Icons.Filled.Download,
                unselectedIcon = Icons.Outlined.Download,
                testTag = "nav_download"
            ),
            NavItemSpec(
                destination = AppDestination.LIBRARY,
                labelRes = R.string.nav_library,
                selectedIcon = Icons.Filled.VideoLibrary,
                unselectedIcon = Icons.Outlined.VideoLibrary,
                testTag = "nav_library"
            ),
            NavItemSpec(
                destination = AppDestination.SETTINGS,
                labelRes = R.string.nav_settings,
                selectedIcon = Icons.Filled.Settings,
                unselectedIcon = Icons.Outlined.Settings,
                testTag = "nav_settings"
            )
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = {
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier.padding(bottom = if (useNavRail) 0.dp else 84.dp)
                )
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                Row(modifier = Modifier.fillMaxSize()) {
                    if (useNavRail) {
                        NavigationRail(
                            containerColor = MaterialTheme.colorScheme.surface
                        ) {
                            navItems.forEach { item ->
                                val selected = uiState.currentDestination == item.destination
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { viewModel.selectDestination(item.destination) },
                                    modifier = Modifier.testTag(item.testTag),
                                    icon = {
                                        NavIconWithBadge(
                                            item = item,
                                            selected = selected,
                                            activeCount = uiState.activeDownloads.size,
                                            libraryCount = uiState.completedDownloads.size
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = stringResource(item.labelRes),
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                )
                            }
                        }
                    }

                    when (uiState.currentDestination) {
                        AppDestination.DOWNLOAD -> {
                            DownloadScreen(
                                uiState = uiState,
                                onUrlChange = viewModel::onUrlInputChange,
                                onPasteClick = {
                                    val text = onReadClipboard()
                                    if (text.isNullOrBlank()) {
                                        viewModel.onUrlInputChange("")
                                        android.widget.Toast.makeText(
                                            context,
                                            context.getString(R.string.error_clipboard_empty),
                                            android.widget.Toast.LENGTH_SHORT
                                        ).show()
                                    } else {
                                        viewModel.applyUrlAndAnalyze(text)
                                    }
                                },
                                onClearClick = viewModel::clearUrlInput,
                                onAnalyzeClick = viewModel::analyzeCurrentUrl,
                                onUseClipboardSuggestion = viewModel::applyUrlAndAnalyze,
                                onDismissClipboardSuggestion = viewModel::dismissClipboardSuggestion,
                                onSelectQualityTab = viewModel::selectQualityTab,
                                onSelectQualityOption = viewModel::selectQualityOption,
                                onStartDownload = viewModel::startSelectedDownload,
                                onDownloadAllImages = viewModel::startDownloadAllImages,
                                onStartBatchDownload = viewModel::startBatchDownload,
                                onCopyCaption = onCopyToClipboard,
                                onOpenSubtitles = viewModel::openSubtitlesDialog,
                                onCancelDownload = viewModel::cancelDownload,
                                onRetryFailed = viewModel::retryFromFailedRecord,
                                onDownloadUpdate = viewModel::downloadAndInstallUpdate,
                                onDismissUpdateBanner = viewModel::dismissUpdateBanner
                            )
                        }

                        AppDestination.LIBRARY -> {
                            LibraryScreen(
                                uiState = uiState,
                                onSelectFilter = viewModel::selectLibraryFilter,
                                onSearchQueryChange = viewModel::onLibrarySearchChange,
                                onToggleSelect = viewModel::toggleLibrarySelection,
                                onSelectAll = viewModel::selectAllLibraryItems,
                                onClearSelection = viewModel::clearLibrarySelection,
                                onShareSelected = viewModel::shareSelectedLibraryItems,
                                onDeleteSelected = viewModel::deleteSelectedLibraryItems,
                                onRequestUnlockVault = onRequestUnlockVault,
                                onLockVault = viewModel::lockPrivateVault,
                                onPlayClick = viewModel::openInAppPlayer,
                                onShareClick = viewModel::shareRecord,
                                onOpenExternalClick = viewModel::openRecordExternally,
                                onDeleteClick = viewModel::requestDeleteRecord,
                                onNavigateToDownload = { viewModel.selectDestination(AppDestination.DOWNLOAD) }
                            )
                        }

                        AppDestination.SETTINGS -> {
                            SettingsScreen(
                                uiState = uiState,
                                onSelectPreferredQuality = viewModel::setPreferredQuality,
                                onToggleDarkTheme = viewModel::setDarkTheme,
                                onToggleAutoDetectClipboard = viewModel::setAutoDetectClipboard,
                                onToggleAutoDownloadOnShare = viewModel::setAutoDownloadOnShare,
                                onToggleSmartSubfolders = viewModel::setSmartSubfolders,
                                onClearCache = viewModel::clearAppCache,
                                onClearFailedHistory = viewModel::clearFailedHistory,
                                onCheckForUpdates = { viewModel.checkForUpdates(manual = true) },
                                onDownloadUpdate = viewModel::downloadAndInstallUpdate,
                                onOpenCookieLogin = onOpenCookieLogin,
                                onLogoutCookieSite = viewModel::logoutCookieSite,
                                onSelectAccentColor = viewModel::setAccentColorKey,
                                onToggleAppLock = viewModel::setAppLockEnabled,
                                onExportBackup = { onShareText(viewModel.buildBackupJson()) },
                                onImportBackup = {
                                    val clip = onReadClipboard()
                                    if (clip.isNullOrBlank()) {
                                        android.widget.Toast.makeText(context, "กรุณาคัดลอก JSON สำรองไว้ในคลิปบอร์ดก่อน", android.widget.Toast.LENGTH_SHORT).show()
                                    } else {
                                        viewModel.importBackupJson(clip)
                                    }
                                }
                            )
                        }
                    }
                }

                // Floating Background Audio Queue Mini-Player (Prev / Play-Pause / Next / Loop / Shuffle / Close)
                val audioState by com.example.service.AudioPlaybackService.state.collectAsStateWithLifecycle()
                if (audioState.recordId != null) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(horizontal = 14.dp)
                            .padding(bottom = if (useNavRail) 16.dp else 84.dp),
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                        shadowElevation = 10.dp,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = audioState.title.take(18),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (audioState.queueSize > 1) {
                                Surface(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable { com.example.service.AudioPlaybackService.prev(context) },
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceVariant
                                ) {
                                    Text("◀", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp))
                                }
                            }
                            Surface(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { com.example.service.AudioPlaybackService.togglePlayPause(context) },
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primary
                            ) {
                                Text(
                                    text = if (audioState.isPlaying) "พัก" else "เล่น",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                            if (audioState.queueSize > 1) {
                                Surface(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable { com.example.service.AudioPlaybackService.next(context) },
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceVariant
                                ) {
                                    Text("▶", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp))
                                }
                            }
                            Surface(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { com.example.service.AudioPlaybackService.toggleLoop(context) },
                                shape = CircleShape,
                                color = if (audioState.isLooping) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Text("↻", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp))
                            }
                            Surface(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { com.example.service.AudioPlaybackService.stop(context) },
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Text(
                                    text = "✕",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                }

                // Floating Pill Navigation Dock (AMOLED Minimal Pro)
                if (!useNavRail) {
                    FloatingPillNavBar(
                        items = navItems,
                        selectedDestination = uiState.currentDestination,
                        activeCount = uiState.activeDownloads.size,
                        libraryCount = uiState.completedDownloads.size,
                        onSelect = viewModel::selectDestination,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(bottom = 14.dp)
                    )
                }
            }
        }
    }

    // YouTube Playlist Picker Dialog
    val playlist = uiState.playlistItems
    if (playlist != null) {
        com.example.ui.screens.YouTubePlaylistDialog(
            items = playlist,
            onDownloadSelected = viewModel::downloadPlaylistVideos,
            onDismiss = viewModel::dismissPlaylistDialog
        )
    }

    // YouTube Subtitles / Transcript (.SRT) Dialog
    val subTracks = uiState.subtitleTracks
    if (subTracks != null) {
        com.example.ui.screens.SubtitleTranscriptDialog(
            tracks = subTracks,
            selectedTrack = uiState.selectedSubtitleTrack,
            isLoading = uiState.isLoadingSubtitle,
            transcriptText = uiState.subtitleText,
            onSelectTrack = viewModel::selectSubtitleTrack,
            onCopyTranscript = { text -> onCopyToClipboard(text) },
            onCopySrt = { viewModel.fetchSubtitleSrt { srt -> onCopyToClipboard(srt) } },
            onDismiss = viewModel::dismissSubtitlesDialog
        )
    }

    // In-App Media Player Dialog
    val playing = uiState.playingRecord
    if (playing != null) {
        val latestPlaying = uiState.completedDownloads.firstOrNull { it.id == playing.id } ?: playing
        InAppMediaPlayerDialog(
            record = latestPlaying,
            onDismiss = viewModel::closeInAppPlayer,
            onShare = { viewModel.shareRecord(latestPlaying) },
            onOpenExternal = { viewModel.openRecordExternally(latestPlaying) },
            onToggleFavorite = { viewModel.toggleFavorite(latestPlaying) },
            onTogglePrivate = { viewModel.togglePrivateVault(latestPlaying) },
            onEnterPiP = onEnterPiP,
            onExtractAudio = { viewModel.extractAudioFromRecord(latestPlaying) },
            onTrimVideo = { startMs, endMs -> viewModel.trimVideoRecord(latestPlaying, startMs, endMs) }
        )
    }

    // Delete Confirmation Dialog
    val pendingDelete = uiState.recordPendingDelete
    if (pendingDelete != null) {
        AlertDialog(
            onDismissRequest = viewModel::dismissDeleteDialog,
            title = { Text(stringResource(R.string.delete_dialog_title)) },
            text = { Text(stringResource(R.string.delete_dialog_message)) },
            confirmButton = {
                TextButton(
                    onClick = viewModel::confirmDeleteRecord,
                    modifier = Modifier.testTag("confirm_delete_button")
                ) {
                    Text(
                        text = stringResource(R.string.action_confirm_delete),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = viewModel::dismissDeleteDialog,
                    modifier = Modifier.testTag("cancel_delete_button")
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}

@Composable
private fun FloatingPillNavBar(
    items: List<NavItemSpec>,
    selectedDestination: AppDestination,
    activeCount: Int,
    libraryCount: Int,
    onSelect: (AppDestination) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
        shadowElevation = 14.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items.forEach { item ->
                val selected = item.destination == selectedDestination
                val pillBg = if (selected) MaterialTheme.colorScheme.onBackground else Color.Transparent
                val contentColor = if (selected) {
                    MaterialTheme.colorScheme.background
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }

                val badgeCount = when (item.destination) {
                    AppDestination.DOWNLOAD -> activeCount
                    AppDestination.LIBRARY -> libraryCount
                    AppDestination.SETTINGS -> 0
                }

                Row(
                    modifier = Modifier
                        .height(46.dp)
                        .clip(CircleShape)
                        .background(pillBg)
                        .clickable { onSelect(item.destination) }
                        .padding(horizontal = if (selected) 16.dp else 14.dp)
                        .testTag(item.testTag),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Box {
                        Icon(
                            imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                            contentDescription = stringResource(item.labelRes),
                            tint = contentColor,
                            modifier = Modifier.size(21.dp)
                        )
                        if (badgeCount > 0 && !selected) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (item.destination == AppDestination.DOWNLOAD) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.secondary
                                        }
                                    )
                            )
                        }
                    }
                    if (selected) {
                        Spacer(modifier = Modifier.width(7.dp))
                        Text(
                            text = stringResource(item.labelRes),
                            style = MaterialTheme.typography.labelMedium,
                            color = contentColor
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NavIconWithBadge(
    item: NavItemSpec,
    selected: Boolean,
    activeCount: Int,
    libraryCount: Int
) {
    val badgeCount = when (item.destination) {
        AppDestination.DOWNLOAD -> activeCount
        AppDestination.LIBRARY -> libraryCount
        AppDestination.SETTINGS -> 0
    }
    val icon = if (selected) item.selectedIcon else item.unselectedIcon
    if (badgeCount > 0) {
        BadgedBox(
            badge = {
                Badge(
                    containerColor = if (item.destination == AppDestination.DOWNLOAD) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.secondary
                    }
                ) {
                    Text(if (badgeCount > 99) "99+" else badgeCount.toString())
                }
            }
        ) {
            Icon(imageVector = icon, contentDescription = stringResource(item.labelRes))
        }
    } else {
        Icon(imageVector = icon, contentDescription = stringResource(item.labelRes))
    }
}
