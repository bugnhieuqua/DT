package com.example

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.AppUpdateInfo
import com.example.core.AppUpdater
import com.example.core.AudioPlayerController
import com.example.core.AudioTrack
import com.example.core.DeviceDocument
import com.example.core.DocumentCategory
import com.example.core.DocumentsCore
import com.example.core.DocxPdfCore
import com.example.core.MediaFormat
import com.example.core.QueueItem
import com.example.core.VideoAdvisor
import com.example.core.queryUriFileMeta
import com.example.service.FloatingBubbleService
import com.example.ui.NhacScreen
import com.example.ui.NhacViewModel
import com.example.ui.studio.MoreToolsScreen
import com.example.ui.studio.StudioShell
import com.example.ui.studio.ToolRegistry
import com.example.ui.studio.ToolStatus
import com.example.ui.theme.NhacTheme
import com.example.ui.tools.DocumentsScreen
import com.example.ui.tools.DocumentsViewModel
import com.example.ui.tools.DriveFilesViewModel
import com.example.ui.tools.DuplicateFinderScreen
import com.example.ui.tools.DuplicateFinderViewModel
import com.example.ui.tools.ImagePdfHubScreen
import com.example.ui.tools.ImagePdfMode
import com.example.ui.tools.ImagePdfViewModel
import com.example.ui.tools.FullAudioPlayerSheet
import com.example.ui.tools.MiniAudioPlayerBar
import com.example.ui.tools.OfficeViewerDialog
import com.example.ui.tools.QrToolScreen
import com.example.ui.tools.QrToolViewModel
import com.example.ui.tools.VideoHubScreen
import com.example.ui.tools.VideoHubViewModel
import com.example.ui.tools.VideoPlayerDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

open class MainActivity : ComponentActivity() {

    protected open val isFloatingPanel: Boolean = false

    private val nhacViewModel: NhacViewModel by viewModels()
    private val driveViewModel: DriveFilesViewModel by viewModels()
    private val videoHubViewModel: VideoHubViewModel by viewModels()
    private val qrViewModel: QrToolViewModel by viewModels()
    private val imagePdfViewModel: ImagePdfViewModel by viewModels()
    private val duplicateViewModel: DuplicateFinderViewModel by viewModels()
    private val documentsViewModel: DocumentsViewModel by viewModels()

    private var pendingForceDownloadTab by mutableStateOf(false)
    private var pendingShareHub by mutableStateOf<String?>(null)
    private var pendingExternalViewRequest by mutableStateOf<Pair<Uri, String>?>(null)
    private var pendingBubbleDocuments by mutableStateOf(false)
    private var pendingEnableBubbleAfterPermission = false
    protected var externalViewingVideo by mutableStateOf<DeviceDocument?>(null)

    protected fun requestOpenDocumentsTab() {
        pendingBubbleDocuments = true
    }

    @Composable
    protected open fun WrapContent(isDarkTheme: Boolean, content: @Composable () -> Unit) {
        content()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingEnableBubbleAfterPermission = savedInstanceState?.getBoolean("pending_bubble_perm", false) ?: false
        if (!isFloatingPanel) {
            enableEdgeToEdge()
        }
        if (savedInstanceState == null) {
            handleShareIntent(intent)
        }

        val prefsRepo = (application as NhacApplication).preferencesRepository

        setContent {
            // Wait for DataStore first emission so theme and active tab render accurately on frame 1 (no flash/jump)
            val loadedPrefs by prefsRepo.preferences.collectAsStateWithLifecycle(initialValue = null)
            val prefs = loadedPrefs ?: return@setContent
            val formState by nhacViewModel.formState.collectAsStateWithLifecycle()
            val engineStatus by nhacViewModel.engineStatus.collectAsStateWithLifecycle()
            val sessionState by nhacViewModel.sessionState.collectAsStateWithLifecycle()
            val videoSession by videoHubViewModel.sessionState.collectAsStateWithLifecycle()
            val audioState by AudioPlayerController.state.collectAsStateWithLifecycle()
            var showFullAudioSheet by remember { mutableStateOf(false) }
            val scope = rememberCoroutineScope()

            // Use persisted theme until ViewModel catches up once, keeping later toggles instant
            var themeSynced by remember { mutableStateOf(false) }
            LaunchedEffect(formState.isDarkTheme, prefs.isDarkTheme) {
                if (!themeSynced && formState.isDarkTheme == prefs.isDarkTheme) themeSynced = true
            }
            val effectiveDarkTheme = if (themeSynced) formState.isDarkTheme else prefs.isDarkTheme

            // Status bar sits on the Berry Rose gradient header -> always crisp white icons
            val view = LocalView.current
            if (!isFloatingPanel) {
                SideEffect {
                    val controller = WindowCompat.getInsetsController(window, view)
                    controller.isAppearanceLightStatusBars = false
                    controller.isAppearanceLightNavigationBars = !effectiveDarkTheme
                }
            }

            // Ensure bubble service stays aligned with persisted preference (default false)
            LaunchedEffect(prefs.bubbleEnabled) {
                if (prefs.bubbleEnabled && FloatingBubbleService.canDrawOverlays(this@MainActivity)) {
                    FloatingBubbleService.start(this@MainActivity)
                }
            }

            val toggleBubble: (Boolean) -> Unit = { enable ->
                if (!enable) {
                    pendingEnableBubbleAfterPermission = false
                    FloatingBubbleService.stop(this@MainActivity)
                    scope.launch { prefsRepo.setBubbleEnabled(false) }
                } else if (FloatingBubbleService.canDrawOverlays(this@MainActivity)) {
                    scope.launch { prefsRepo.setBubbleEnabled(true) }
                    FloatingBubbleService.start(this@MainActivity)
                    nhacViewModel.showSnackbar("Đã bật bong bóng DT Studio")
                } else {
                    pendingEnableBubbleAfterPermission = true
                    runCatching {
                        startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:$packageName")
                            )
                        )
                    }.onFailure {
                        pendingEnableBubbleAfterPermission = false
                        nhacViewModel.showSnackbar("Không mở được cài đặt quyền hiển thị trên ứng dụng khác")
                    }
                    nhacViewModel.showSnackbar("Cấp quyền 'Hiển thị trên ứng dụng khác' rồi quay lại")
                }
            }

            var activeHubId by remember {
                mutableStateOf(
                    if (pendingForceDownloadTab) ToolRegistry.TAB_DOWNLOAD
                    else ToolRegistry.resolveHubId(prefs.lastTabId)
                )
            }
            var activeModeHint by remember { mutableStateOf<String?>(null) }
            var modeHintSeq by remember { mutableStateOf(0) }

            var isCheckingUpdate by remember { mutableStateOf(false) }
            var availableUpdate by remember { mutableStateOf<AppUpdateInfo?>(null) }
            var isDownloadingUpdate by remember { mutableStateOf(false) }
            var updateDownloadPct by remember { mutableStateOf(0f) }
            var externalViewingDoc by remember { mutableStateOf<DeviceDocument?>(null) }
            var openedExternally by remember { mutableStateOf(false) }

            LaunchedEffect(pendingExternalViewRequest) {
                val req = pendingExternalViewRequest ?: return@LaunchedEffect
                val (uri, rawMime) = req
                val doc = withContext(Dispatchers.IO) {
                    val meta = queryUriFileMeta(this@MainActivity, uri, fallbackName = uri.lastPathSegment ?: "document")
                    val resolvedMime = rawMime.takeIf { it.isNotBlank() && it != "*/*" && it != "application/octet-stream" }
                        ?: runCatching { contentResolver.getType(uri) }.getOrNull().orEmpty()
                    val cat = DocumentsCore.classifyDocument(meta.displayName, resolvedMime) ?: DocumentCategory.TXT
                    DeviceDocument(
                        uri = uri,
                        name = meta.displayName,
                        sizeBytes = meta.sizeBytes,
                        lastModifiedSec = 0L,
                        mimeType = resolvedMime.ifBlank { "application/octet-stream" },
                        category = cat,
                        folderLabel = "Bên ngoài"
                    )
                }
                openedExternally = true
                when (doc.category) {
                    DocumentCategory.AUDIO -> {
                        AudioPlayerController.playSingle(
                            this@MainActivity,
                            AudioTrack(doc.uri, doc.name, doc.artist, doc.mimeType, doc.durationSec)
                        )
                        showFullAudioSheet = true
                    }
                    DocumentCategory.VIDEO -> externalViewingVideo = doc
                    else -> externalViewingDoc = doc
                }
                // Clear AFTER IO finishes so Compose does not cancel this LaunchedEffect mid-flight
                pendingExternalViewRequest = null
            }

            LaunchedEffect(pendingBubbleDocuments) {
                if (pendingBubbleDocuments) {
                    activeHubId = ToolRegistry.TAB_DOCUMENTS
                    pendingBubbleDocuments = false
                }
            }

            val triggerUpdateCheck: (Boolean) -> Unit = { manual ->
                if (!isCheckingUpdate) {
                    isCheckingUpdate = true
                    scope.launch {
                        val res = AppUpdater.checkForUpdate(BuildConfig.VERSION_NAME)
                        isCheckingUpdate = false
                        res.onSuccess { info ->
                            if (info != null) {
                                availableUpdate = info
                            } else if (manual) {
                                nhacViewModel.showSnackbar("Đang dùng bản mới nhất (v${BuildConfig.VERSION_NAME})")
                            }
                        }.onFailure { err ->
                            if (manual) {
                                nhacViewModel.showSnackbar(err.localizedMessage ?: "Không kiểm tra được cập nhật")
                            }
                        }
                    }
                }
            }

            // Defer silent update check so cold launch renders smoothly first
            LaunchedEffect(Unit) {
                delay(1500L)
                triggerUpdateCheck(false)
            }

            LaunchedEffect(pendingForceDownloadTab) {
                if (pendingForceDownloadTab) {
                    activeHubId = ToolRegistry.TAB_DOWNLOAD
                    activeModeHint = "media"
                    pendingForceDownloadTab = false
                }
            }

            LaunchedEffect(pendingShareHub) {
                pendingShareHub?.let { target ->
                    activeHubId = ToolRegistry.resolveHubId(target)
                    pendingShareHub = null
                }
            }

            val cookiePickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri != null) nhacViewModel.onCookieFileSelected(uri)
            }

            val folderPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
                if (uri != null) {
                    try {
                        contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        )
                    } catch (_: SecurityException) {
                    }
                }
                nhacViewModel.onSaveFolderPicked(uri)
            }

            val notificationPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

            LaunchedEffect(Unit) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    val granted = ContextCompat.checkSelfPermission(
                        this@MainActivity, Manifest.permission.POST_NOTIFICATIONS
                    ) == PackageManager.PERMISSION_GRANTED
                    if (!granted) {
                        delay(800L)
                        notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            }

            val selectHub: (String, String?) -> Unit = { hubId, hint ->
                activeHubId = ToolRegistry.resolveHubId(hubId)
                activeModeHint = hint
                if (hint != null) {
                    modeHintSeq++
                    when (activeHubId) {
                        ToolRegistry.TAB_VIDEO -> videoHubViewModel.applyModeHint(hint)
                        ToolRegistry.TAB_IMAGE_PDF -> imagePdfViewModel.applyModeHint(hint)
                        ToolRegistry.TAB_QR -> qrViewModel.applyModeHint(hint)
                        ToolRegistry.TAB_DUPLICATES -> duplicateViewModel.applyModeHint(hint)
                    }
                }
                scope.launch { prefsRepo.setLastTabId(activeHubId) }
            }

            NhacTheme(darkTheme = effectiveDarkTheme) {
                WrapContent(isDarkTheme = effectiveDarkTheme) {
                externalViewingDoc?.let { target ->
                    OfficeViewerDialog(
                        doc = target,
                        isDarkTheme = effectiveDarkTheme,
                        onClose = {
                            externalViewingDoc = null
                            if (openedExternally) {
                                openedExternally = false
                                finish()
                            }
                        },
                        onOpenExternal = {
                            val extIntent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(target.uri, target.mimeType)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            try {
                                startActivity(Intent.createChooser(extIntent, "Mở bằng ứng dụng khác"))
                            } catch (_: ActivityNotFoundException) {
                                nhacViewModel.showSnackbar(getString(R.string.no_player_app))
                            }
                        },
                        onShare = { shareUri(target.uri, target.mimeType, target.name) },
                        onCopyText = ::copyTextToClipboard,
                        onShowMessage = nhacViewModel::showSnackbar
                    )
                }
                externalViewingVideo?.let { target ->
                    VideoPlayerDialog(
                        uri = target.uri,
                        title = target.name,
                        mimeType = target.mimeType,
                        onClose = {
                            externalViewingVideo = null
                            if (openedExternally) {
                                openedExternally = false
                                finish()
                            }
                        },
                        onOpenExternal = {
                            val extIntent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(target.uri, target.mimeType)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            try {
                                startActivity(Intent.createChooser(extIntent, "Mở bằng ứng dụng khác"))
                            } catch (_: ActivityNotFoundException) {
                                nhacViewModel.showSnackbar(getString(R.string.no_player_app))
                            }
                        },
                        onShare = { shareUri(target.uri, target.mimeType, target.name) }
                    )
                }
                if (showFullAudioSheet && audioState.hasActiveTrack) {
                    FullAudioPlayerSheet(
                        state = audioState,
                        onDismiss = {
                            showFullAudioSheet = false
                            if (openedExternally) {
                                openedExternally = false
                                finish()
                            }
                        },
                        onOpenExternal = ::openUri,
                        onShare = ::shareUri
                    )
                }
                availableUpdate?.let { upd ->
                    AlertDialog(
                        onDismissRequest = { if (!isDownloadingUpdate) availableUpdate = null },
                        title = { Text("Có bản mới v${upd.versionName}") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (upd.apkSizeBytes > 0L) {
                                    Text("Dung lượng: ${VideoAdvisor.formatSize(upd.apkSizeBytes.toDouble())}")
                                }
                                if (upd.changelog.isNotBlank()) {
                                    Text(upd.changelog)
                                }
                                if (isDownloadingUpdate) {
                                    LinearProgressIndicator(
                                        progress = { (updateDownloadPct / 100f).coerceIn(0f, 1f) },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Text("Đang tải ${updateDownloadPct.toInt()}%")
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(
                                enabled = !isDownloadingUpdate,
                                onClick = {
                                    isDownloadingUpdate = true
                                    updateDownloadPct = 0f
                                    scope.launch {
                                        runCatching {
                                            val apk = AppUpdater.downloadApk(this@MainActivity, upd) { p ->
                                                updateDownloadPct = p
                                            }
                                            val launched = AppUpdater.installApk(this@MainActivity, apk)
                                            if (!launched) {
                                                nhacViewModel.showSnackbar("Bật 'Cài đặt ứng dụng không xác định' rồi bấm lại")
                                            } else {
                                                availableUpdate = null
                                            }
                                        }.onFailure { err ->
                                            nhacViewModel.showSnackbar(err.localizedMessage ?: "Tải cập nhật thất bại")
                                        }
                                        isDownloadingUpdate = false
                                    }
                                }
                            ) {
                                Text(if (isDownloadingUpdate) "Đang tải..." else "Cập nhật")
                            }
                        },
                        dismissButton = {
                            TextButton(
                                enabled = !isDownloadingUpdate,
                                onClick = { availableUpdate = null }
                            ) { Text("Để sau") }
                        }
                    )
                }
                StudioShell(
                    activeTabId = activeHubId,
                    isDarkTheme = effectiveDarkTheme,
                    engineStatus = engineStatus,
                    downloadRunningPercent = if (sessionState.isDownloading) sessionState.progressPercent.toInt() else null,
                    videoRunningPercent = if (videoSession.isRunning) videoSession.progressPercent.toInt() else null,
                    snackbarMessage = formState.snackbarMessage,
                    onSelectTab = selectHub,
                    onToggleTheme = nhacViewModel::onToggleTheme,
                    onUpdateYtDlp = nhacViewModel::onUpdateYtDlp,
                    onShowMessage = nhacViewModel::showSnackbar,
                    onConsumeSnackbar = nhacViewModel::onConsumeSnackbar,
                    isFloatingPanel = isFloatingPanel,
                    miniPlayer = if (audioState.hasActiveTrack) {
                        {
                            MiniAudioPlayerBar(
                                state = audioState,
                                onExpand = { showFullAudioSheet = true },
                                onTogglePlay = AudioPlayerController::togglePlayPause,
                                onNext = { AudioPlayerController.skipNext(fromCompletion = false) },
                                onClose = AudioPlayerController::stop
                            )
                        }
                    } else null
                ) { hubId ->
                    when (hubId) {
                        ToolRegistry.TAB_DOWNLOAD -> NhacScreen(
                            formState = formState,
                            engineStatus = engineStatus,
                            sessionState = sessionState,
                            driveViewModel = driveViewModel,
                            initialModeHint = activeModeHint,
                            modeHintSeq = modeHintSeq,
                            onRetryEngineInit = nhacViewModel::onRetryEngineInit,
                            onInputChanged = nhacViewModel::onInputChanged,
                            onAcceptClipboard = nhacViewModel::onAcceptClipboardSuggestion,
                            onDismissClipboard = nhacViewModel::onDismissClipboardSuggestion,
                            onClearInput = nhacViewModel::onClearInput,
                            onDismissPreview = nhacViewModel::onDismissPreview,
                            onFormatSelected = nhacViewModel::onFormatSelected,
                            onAudioBitrateSelected = nhacViewModel::onAudioBitrateSelected,
                            onVideoQualitySelected = nhacViewModel::onVideoQualitySelected,
                            onTrimEnabledChanged = nhacViewModel::onTrimEnabledChanged,
                            onTrimStartChanged = nhacViewModel::onTrimStartChanged,
                            onTrimEndChanged = nhacViewModel::onTrimEndChanged,
                            onTrimSliderChanged = nhacViewModel::onTrimSliderChanged,
                            onAskSaveLocationChanged = nhacViewModel::onAskSaveLocationChanged,
                            onPickSaveFolder = {
                                nhacViewModel.onPrepareFolderPick(rememberChoice = false, startAfterPick = false)
                                folderPickerLauncher.launch(null)
                            },
                            onClearSaveFolder = nhacViewModel::onClearCustomSaveFolder,
                            onSaveLocationUseDefault = nhacViewModel::onSaveLocationUseDefault,
                            onSaveLocationUseCustom = nhacViewModel::onSaveLocationUseCustom,
                            onSaveLocationPickOther = { remember ->
                                nhacViewModel.onPrepareFolderPick(rememberChoice = remember, startAfterPick = true)
                                folderPickerLauncher.launch(null)
                            },
                            onDismissSaveLocation = nhacViewModel::onDismissSaveLocationDialog,
                            onPickCookies = { cookiePickerLauncher.launch(arrayOf("text/plain", "*/*")) },
                            onClearCookies = nhacViewModel::onClearCookieFile,
                            onStartDownload = nhacViewModel::onStartDownload,
                            onCancelDownload = nhacViewModel::onCancelDownload,
                            onOpenQueueItem = ::openMediaItem,
                            onShareQueueItem = ::shareMediaItem,
                            onRetryQueueItem = nhacViewModel::onRetryQueueItem,
                            onClearQueue = nhacViewModel::onClearQueue,
                            onRadioDecision = nhacViewModel::onRadioDecision,
                            onPlaylistPickerDecision = nhacViewModel::onPlaylistPickerDecision,
                            onConflictDecision = nhacViewModel::onConflictDecision,
                            onOpenUri = ::openUri,
                            onShowMessage = nhacViewModel::showSnackbar
                        )
                        ToolRegistry.TAB_VIDEO -> VideoHubScreen(
                            viewModel = videoHubViewModel,
                            initialModeHint = activeModeHint,
                            onShowMessage = nhacViewModel::showSnackbar,
                            onOpenUri = ::openUri,
                            onShareUri = ::shareUri
                        )
                        ToolRegistry.TAB_IMAGE_PDF -> ImagePdfHubScreen(
                            viewModel = imagePdfViewModel,
                            initialModeHint = activeModeHint,
                            onShowMessage = nhacViewModel::showSnackbar,
                            onOpenUri = ::openUri,
                            onShareUri = ::shareUri
                        )
                        ToolRegistry.TAB_QR -> QrToolScreen(
                            viewModel = qrViewModel,
                            onShowMessage = nhacViewModel::showSnackbar,
                            onCopyText = ::copyTextToClipboard,
                            onOpenUrl = ::openExternalUrl,
                            onShareImageUri = { uri, name -> shareUri(uri, "image/png", name) }
                        )
                        ToolRegistry.TAB_DUPLICATES -> DuplicateFinderScreen(
                            viewModel = duplicateViewModel,
                            onShowMessage = nhacViewModel::showSnackbar
                        )
                        ToolRegistry.TAB_DOCUMENTS -> DocumentsScreen(
                            viewModel = documentsViewModel,
                            isDarkTheme = effectiveDarkTheme,
                            onOpenUri = ::openUri,
                            onShareUri = ::shareUri,
                            onCopyText = ::copyTextToClipboard,
                            onSendToImagePdf = { mode, uri ->
                                imagePdfViewModel.onModeSelected(mode)
                                if (mode == ImagePdfMode.DOCX_TO_PDF) {
                                    imagePdfViewModel.onAddDocx(listOf(uri))
                                } else {
                                    imagePdfViewModel.onAddPdfs(listOf(uri), replaceSingle = true)
                                }
                                selectHub(ToolRegistry.TAB_IMAGE_PDF, mode.hint)
                            },
                            onSendToVideoHub = { hint, uri ->
                                videoHubViewModel.onVideosPicked(listOf(uri), replaceSingle = true)
                                selectHub(ToolRegistry.TAB_VIDEO, hint)
                            },
                            onShowMessage = nhacViewModel::showSnackbar
                        )
                        else -> MoreToolsScreen(
                            bubbleEnabled = prefs.bubbleEnabled,
                            onToggleBubble = toggleBubble,
                            isCheckingUpdate = isCheckingUpdate,
                            onCheckUpdate = { triggerUpdateCheck(true) },
                            onSelectTool = { tool ->
                                if (tool.status == ToolStatus.READY) {
                                    selectHub(tool.parentHubId, tool.modeHint)
                                } else {
                                    nhacViewModel.showSnackbar("${tool.title} - Sắp có")
                                }
                            }
                        )
                    }
                }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("pending_bubble_perm", pendingEnableBubbleAfterPermission)
    }

    override fun onResume() {
        super.onResume()
        if (pendingEnableBubbleAfterPermission) {
            pendingEnableBubbleAfterPermission = false
            if (FloatingBubbleService.canDrawOverlays(this)) {
                val repo = (application as NhacApplication).preferencesRepository
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                    repo.setBubbleEnabled(true)
                }
                FloatingBubbleService.start(this)
                nhacViewModel.showSnackbar("Đã bật bong bóng DT Studio")
            }
        }
        window.decorView.post {
            nhacViewModel.onCheckClipboardSuggestion(readClipboardText())
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent == null) return
        val action = intent.action
        val type = intent.type.orEmpty()
        if (action == Intent.ACTION_VIEW) {
            val dataUri = intent.data ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            if (dataUri != null && (dataUri.scheme == "content" || dataUri.scheme == "file")) {
                pendingExternalViewRequest = dataUri to type
            }
            return
        }
        if (action == Intent.ACTION_SEND && type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!sharedText.isNullOrBlank()) {
                pendingForceDownloadTab = true
                nhacViewModel.onSharedText(sharedText)
            }
            return
        }
        val uris: List<Uri> = when (action) {
            Intent.ACTION_SEND -> {
                val u = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                listOfNotNull(u)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
                }
            }
            else -> emptyList()
        }
        if (uris.isEmpty()) return
        when {
            type.startsWith("video/") -> {
                videoHubViewModel.onVideosPicked(uris, replaceSingle = false)
                pendingShareHub = ToolRegistry.TAB_VIDEO
            }
            type.startsWith("image/") -> {
                imagePdfViewModel.onModeSelected(ImagePdfMode.COMPRESS_IMG)
                imagePdfViewModel.onAddImages(uris)
                pendingShareHub = ToolRegistry.TAB_IMAGE_PDF
            }
            type == "application/pdf" -> {
                imagePdfViewModel.onModeSelected(ImagePdfMode.PDF_TO_DOCX)
                imagePdfViewModel.onAddPdfs(uris, replaceSingle = true)
                pendingShareHub = ToolRegistry.TAB_IMAGE_PDF
            }
            type == DocxPdfCore.DOCX_MIME -> {
                imagePdfViewModel.onModeSelected(ImagePdfMode.DOCX_TO_PDF)
                imagePdfViewModel.onAddDocx(uris)
                pendingShareHub = ToolRegistry.TAB_IMAGE_PDF
            }
        }
    }

    private fun readClipboardText(): String? {
        val clipboard = getSystemService(ClipboardManager::class.java) ?: return null
        val clip = clipboard.primaryClip ?: return null
        if (clip.itemCount == 0) return null
        return clip.getItemAt(0).coerceToText(this)?.toString()
    }

    private fun copyTextToClipboard(text: String) {
        val clipboard = getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("DT Studio", text))
    }

    private fun openExternalUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            nhacViewModel.showSnackbar("Không có trình duyệt để mở liên kết")
        }
    }

    private fun openUri(uri: Uri, mimeType: String) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try { startActivity(intent) } catch (_: ActivityNotFoundException) {
            nhacViewModel.showSnackbar(getString(R.string.no_player_app))
        }
    }

    private fun shareUri(uri: Uri, mimeType: String, subject: String) {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, subject)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try { startActivity(Intent.createChooser(sendIntent, getString(R.string.queue_action_share))) } catch (_: ActivityNotFoundException) {
            nhacViewModel.showSnackbar(getString(R.string.no_share_app))
        }
    }

    private fun openMediaItem(item: QueueItem) {
        val uri = item.outputUri ?: return
        val name = item.savedDisplayName ?: item.title
        if (item.format == MediaFormat.MP3) {
            AudioPlayerController.playSingle(
                this,
                AudioTrack(uri = uri, title = name, mimeType = item.format.mimeType)
            )
        } else {
            externalViewingVideo = DeviceDocument(
                uri = uri,
                name = name,
                sizeBytes = item.fileSizeBytes ?: 0L,
                lastModifiedSec = 0L,
                mimeType = item.format.mimeType,
                category = DocumentCategory.VIDEO,
                folderLabel = item.savedFolderLabel ?: "DT Studio"
            )
        }
    }

    private fun shareMediaItem(item: QueueItem) {
        val uri = item.outputUri ?: return
        shareUri(uri, item.format.mimeType, item.savedDisplayName ?: item.title)
    }
}
