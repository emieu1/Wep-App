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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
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
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleShareIntent(intent)

        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val isDark = uiState.preferences.isDarkTheme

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

            ClipVaultTheme(darkTheme = isDark) {
                ClipVaultApp(
                    viewModel = viewModel,
                    onReadClipboard = { readClipboardText() }
                )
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
        }
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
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
    onReadClipboard: () -> String?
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
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (!useNavRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 4.dp
                    ) {
                        navItems.forEach { item ->
                            val selected = uiState.currentDestination == item.destination
                            NavigationBarItem(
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
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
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
                            onCancelDownload = viewModel::cancelDownload,
                            onRetryFailed = viewModel::retryFromFailedRecord
                        )
                    }

                    AppDestination.LIBRARY -> {
                        LibraryScreen(
                            uiState = uiState,
                            onSelectFilter = viewModel::selectLibraryFilter,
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
                            onToggleAutoPaste = viewModel::setAutoDetectClipboard,
                            onClearFailedHistory = viewModel::clearFailedHistory,
                            onNavigateBack = { viewModel.selectDestination(AppDestination.DOWNLOAD) }
                        )
                    }
                }
            }
        }
    }

    // In-App Media Player Dialog
    val playing = uiState.playingRecord
    if (playing != null) {
        InAppMediaPlayerDialog(
            record = playing,
            onDismiss = viewModel::closeInAppPlayer,
            onShare = { viewModel.shareRecord(playing) },
            onOpenExternal = { viewModel.openRecordExternally(playing) }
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
