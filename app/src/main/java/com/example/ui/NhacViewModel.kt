package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.NhacApplication
import com.example.R
import com.example.core.AudioBitrate
import com.example.core.ClipboardSuggestion
import com.example.core.ConflictResolution
import com.example.core.DownloadRequestConfig
import com.example.core.DownloadSessionState
import com.example.core.EngineStatus
import com.example.core.GoogleDriveHandler
import com.example.core.MediaFormat
import com.example.core.MediaPreview
import com.example.core.MediaStoreSaver
import com.example.core.PendingSaveLocationPrompt
import com.example.core.PlatformType
import com.example.core.PlaylistEntry
import com.example.core.PreviewState
import com.example.core.QueueItem
import com.example.core.RadioChoice
import com.example.core.SunoHandler
import com.example.core.TikTokFallback
import com.example.core.UrlParser
import com.example.core.VideoQuality
import com.example.core.WebMediaHandler
import com.example.core.YoutubeDlEngine
import com.example.core.queryUriFileMeta
import com.example.service.DownloadForegroundService
import com.example.service.DownloadSessionHolder
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicReference

data class NhacFormState(
    val isDarkTheme: Boolean = true,
    val rawInput: String = "",
    val parsedUrls: List<String> = emptyList(),
    val detectedPlatform: PlatformType? = null,
    val previewState: PreviewState = PreviewState.Idle,
    val isPreviewBannerVisible: Boolean = false,
    val format: MediaFormat = MediaFormat.MP3,
    val audioBitrate: AudioBitrate = AudioBitrate.B320,
    val videoQuality: VideoQuality = VideoQuality.BEST,
    val trimEnabled: Boolean = false,
    val trimStart: String = "",
    val trimEnd: String = "",
    val trimError: String? = null,
    val cookieFileName: String? = null,
    val cookieTempPath: String? = null,
    val askSaveLocation: Boolean = true,
    val customTreeUri: String? = null,
    val customFolderLabel: String? = null,
    val pendingSaveLocationPrompt: PendingSaveLocationPrompt? = null,
    val clipboardSuggestion: ClipboardSuggestion? = null,
    val snackbarMessage: String? = null
) {
    val previewDurationSeconds: Long?
        get() = (previewState as? PreviewState.Loaded)
            ?.preview
            ?.takeIf { it.url == parsedUrls.firstOrNull() || parsedUrls.size == 1 }
            ?.durationSeconds
            ?.takeIf { it > 1L }
}

class NhacViewModel(application: Application) : AndroidViewModel(application) {

    private val nhacApp = application as NhacApplication
    private val prefsRepo = nhacApp.preferencesRepository
    private val sunoHandler = SunoHandler()
    private val googleDriveHandler = GoogleDriveHandler()
    private val webMediaHandler = WebMediaHandler()
    private val tikTokFallback = TikTokFallback()
    private val youtubeDlEngine = YoutubeDlEngine(application)
    private val mediaStoreSaver = MediaStoreSaver(application)

    private var previewJob: Job? = null
    private var previewHideJob: Job? = null
    private var autoCheckJob: Job? = null
    private val activePreviewCall = AtomicReference<Call?>(null)
    private var preferencesInitialized = false
    private val dismissedClipboardUrls = mutableSetOf<String>()
    private var pendingRememberAfterFolderPick = false
    private var pendingStartAfterFolderPick = false

    val engineStatus: StateFlow<EngineStatus> = nhacApp.engineStatus
    val sessionState: StateFlow<DownloadSessionState> = DownloadSessionHolder.state

    private val _formState = MutableStateFlow(NhacFormState())
    val formState: StateFlow<NhacFormState> = _formState.asStateFlow()

    init {
        viewModelScope.launch {
            prefsRepo.preferences.collect { prefs ->
                _formState.update { current ->
                    if (!preferencesInitialized) {
                        preferencesInitialized = true
                        current.copy(
                            isDarkTheme = prefs.isDarkTheme,
                            format = prefs.defaultFormat,
                            audioBitrate = prefs.audioBitrate,
                            videoQuality = prefs.videoQuality,
                            askSaveLocation = prefs.askSaveLocation,
                            customTreeUri = prefs.customTreeUri,
                            customFolderLabel = prefs.customFolderLabel
                        )
                    } else {
                        current.copy(
                            isDarkTheme = prefs.isDarkTheme,
                            askSaveLocation = prefs.askSaveLocation,
                            customTreeUri = prefs.customTreeUri,
                            customFolderLabel = prefs.customFolderLabel
                        )
                    }
                }
            }
        }

        viewModelScope.launch {
            DownloadSessionHolder.state.collect { session ->
                val msg = session.lastMessage
                if (!msg.isNullOrBlank()) {
                    _formState.update { it.copy(snackbarMessage = msg) }
                    DownloadSessionHolder.clearMessage()
                }
            }
        }
    }

    fun onToggleTheme() {
        val target = !_formState.value.isDarkTheme
        _formState.update { it.copy(isDarkTheme = target) }
        viewModelScope.launch { prefsRepo.setDarkTheme(target) }
    }

    fun onInputChanged(newText: String) {
        val urls = UrlParser.extractUrls(newText)
        val platform = urls.firstOrNull()?.let(UrlParser::detectPlatform)
        val oldFirst = _formState.value.parsedUrls.firstOrNull()
        val newFirst = urls.firstOrNull()
        if (oldFirst != newFirst) {
            cancelPreviewRequest()
        }
        _formState.update { current ->
            val clearedSuggestion = if (current.clipboardSuggestion?.url in urls) null else current.clipboardSuggestion
            current.copy(
                rawInput = newText,
                parsedUrls = urls,
                detectedPlatform = platform,
                previewState = if (oldFirst != newFirst) PreviewState.Idle else current.previewState,
                isPreviewBannerVisible = if (oldFirst != newFirst) false else current.isPreviewBannerVisible,
                clipboardSuggestion = clearedSuggestion
            )
        }
        // Automatically check/preview non-Drive URLs (Drive auto-scans directly in DriveFilesViewModel)
        if (newFirst != null && oldFirst != newFirst && platform != PlatformType.GOOGLE_DRIVE) {
            autoCheckJob?.cancel()
            autoCheckJob = viewModelScope.launch {
                delay(250L)
                if (_formState.value.parsedUrls.firstOrNull() == newFirst) {
                    onCheckPreview(silentIfUnavailable = true)
                }
            }
        }
    }

    fun onCheckClipboardSuggestion(clipboardText: String?) {
        val suggestion = UrlParser.findClipboardSuggestion(
            clipboardText = clipboardText,
            currentUrls = _formState.value.parsedUrls,
            dismissedUrls = dismissedClipboardUrls
        )
        _formState.update { it.copy(clipboardSuggestion = suggestion) }
    }

    fun onAcceptClipboardSuggestion() {
        val suggestion = _formState.value.clipboardSuggestion ?: return
        _formState.update { it.copy(clipboardSuggestion = null) }
        onInputChanged(suggestion.url)
        onCheckPreview()
    }

    fun onDismissClipboardSuggestion() {
        val suggestion = _formState.value.clipboardSuggestion ?: return
        dismissedClipboardUrls.add(suggestion.url)
        _formState.update { it.copy(clipboardSuggestion = null) }
    }

    fun onPasteReplace(clipboardText: String?) {
        val text = clipboardText?.trim().orEmpty()
        if (text.isEmpty()) {
            showSnackbar(nhacApp.getString(R.string.clipboard_empty))
            return
        }
        val urls = UrlParser.extractUrls(text)
        val cleaned = if (urls.isNotEmpty()) urls.joinToString("\n") else text
        onInputChanged(cleaned)
    }

    fun onSharedText(sharedText: String?) {
        if (sharedText.isNullOrBlank()) return
        val urls = UrlParser.extractUrls(sharedText)
        val value = if (urls.isNotEmpty()) urls.joinToString("\n") else sharedText.trim()
        onInputChanged(value)
        if (urls.size == 1) {
            onCheckPreview()
        }
    }

    fun onClearInput() {
        cancelPreviewRequest()
        _formState.update {
            it.copy(
                rawInput = "",
                parsedUrls = emptyList(),
                detectedPlatform = null,
                previewState = PreviewState.Idle,
                isPreviewBannerVisible = false
            )
        }
    }

    fun onDismissPreview() {
        previewHideJob?.cancel()
        previewHideJob = null
        if (_formState.value.previewState is PreviewState.Loading) {
            cancelPreviewRequest()
            _formState.update { it.copy(previewState = PreviewState.Idle, isPreviewBannerVisible = false) }
        } else {
            _formState.update { it.copy(isPreviewBannerVisible = false) }
        }
    }

    fun onCheckPreview(silentIfUnavailable: Boolean = false) {
        val firstUrl = _formState.value.parsedUrls.firstOrNull()
        if (firstUrl == null) {
            if (!silentIfUnavailable) showSnackbar(nhacApp.getString(R.string.invalid_url_warning))
            return
        }
        val platform = UrlParser.detectPlatform(firstUrl)
        val canUseYouTubeFastPreview = platform == PlatformType.YOUTUBE &&
            (UrlParser.extractYouTubeVideoId(firstUrl) != null || UrlParser.extractYouTubePlaylistId(firstUrl) != null)
        val isDirectHttp = platform == PlatformType.SUNO ||
            platform == PlatformType.TIKTOK ||
            platform == PlatformType.GOOGLE_DRIVE ||
            UrlParser.isDirectMediaUrl(firstUrl)
        val isEngineReady = engineStatus.value is EngineStatus.Ready
        if (!isDirectHttp && !canUseYouTubeFastPreview && !isEngineReady) {
            if (!silentIfUnavailable) showSnackbar(nhacApp.getString(R.string.engine_not_ready_warning))
            return
        }

        if (platform == PlatformType.GOOGLE_DRIVE) return
        cancelPreviewRequest()
        _formState.update { it.copy(previewState = PreviewState.Loading, isPreviewBannerVisible = true) }
        val cookiePath = _formState.value.cookieTempPath

        previewJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    when {
                        platform == PlatformType.SUNO ->
                            sunoHandler.toPreview(firstUrl) { call -> activePreviewCall.set(call) }
                        platform == PlatformType.TIKTOK -> {
                            // Fast HTTP TikWM preview (~0.4s) avoids booting embedded Python yt-dlp just for metadata
                            try {
                                val info = tikTokFallback.fetchMediaInfo(firstUrl) { call -> activePreviewCall.set(call) }
                                activePreviewCall.set(null)
                                MediaPreview(
                                    url = firstUrl,
                                    title = info.title,
                                    platform = PlatformType.TIKTOK,
                                    thumbnailUrl = info.coverUrl,
                                    uploader = info.author
                                )
                            } catch (tkErr: Exception) {
                                if (tkErr is kotlinx.coroutines.CancellationException) throw tkErr
                                activePreviewCall.set(null)
                                youtubeDlEngine.fetchPreview(
                                    url = firstUrl,
                                    cookieFilePath = cookiePath,
                                    allowYtDlpFallback = isEngineReady
                                )
                            }
                        }
                        platform == PlatformType.GOOGLE_DRIVE ->
                            googleDriveHandler.toPreview(firstUrl) { call -> activePreviewCall.set(call) }
                        UrlParser.isDirectMediaUrl(firstUrl) -> {
                            val res = webMediaHandler.discoverMedia(firstUrl) { call -> activePreviewCall.set(call) }
                            MediaPreview(url = firstUrl, title = res.title, platform = PlatformType.WEB)
                        }
                        else -> try {
                            youtubeDlEngine.fetchPreview(
                                url = firstUrl,
                                cookieFilePath = cookiePath,
                                allowYtDlpFallback = isEngineReady
                            )
                        } catch (ytErr: Exception) {
                            if (platform != PlatformType.WEB) throw ytErr
                            val res = webMediaHandler.discoverMedia(firstUrl) { call -> activePreviewCall.set(call) }
                            val first = res.entries.firstOrNull() ?: throw ytErr
                            MediaPreview(
                                url = firstUrl,
                                title = if (res.entries.size > 1) "${res.title} (${res.entries.size} tệp media)" else first.title,
                                platform = PlatformType.WEB,
                                isPlaylist = res.entries.size > 1
                            )
                        }
                    }
                }
            }
            activePreviewCall.set(null)
            result.onSuccess { preview ->
                _formState.update { current ->
                    val duration = preview.durationSeconds?.takeIf { it > 1L }
                    val hasUserTrim = current.trimStart.isNotBlank() || current.trimEnd.isNotBlank()
                    val updatedStart: String
                    val updatedEnd: String
                    val updatedTrimErr: String?
                    if (duration != null && hasUserTrim) {
                        val curStart = UrlParser.parseTimestampToSeconds(current.trimStart) ?: 0L
                        val curEnd = UrlParser.parseTimestampToSeconds(current.trimEnd) ?: duration.coerceAtMost(30L)
                        val (clampedStart, clampedEnd) = UrlParser.clampTrimSliderRange(curStart, curEnd, duration)
                        updatedStart = UrlParser.formatSeconds(clampedStart)
                        updatedEnd = UrlParser.formatSeconds(clampedEnd)
                        updatedTrimErr = if (current.trimEnabled) {
                            UrlParser.validateTrimRange(updatedStart, updatedEnd).second
                        } else {
                            null
                        }
                    } else {
                        updatedStart = current.trimStart
                        updatedEnd = current.trimEnd
                        updatedTrimErr = current.trimError
                    }
                    current.copy(
                        previewState = PreviewState.Loaded(preview),
                        isPreviewBannerVisible = true,
                        trimStart = updatedStart,
                        trimEnd = updatedEnd,
                        trimError = updatedTrimErr
                    )
                }
                schedulePreviewBannerAutoHide()
            }.onFailure { err ->
                _formState.update { current ->
                    val msg = err.localizedMessage?.takeIf { it.isNotBlank() }
                        ?: "Không thể đọc thông tin liên kết"
                    current.copy(previewState = PreviewState.Error(msg), isPreviewBannerVisible = true)
                }
                schedulePreviewBannerAutoHide()
            }
        }
    }

    private fun schedulePreviewBannerAutoHide() {
        previewHideJob?.cancel()
        previewHideJob = viewModelScope.launch {
            delay(4000L)
            _formState.update { it.copy(isPreviewBannerVisible = false) }
        }
    }

    fun onFormatSelected(format: MediaFormat) {
        _formState.update { it.copy(format = format) }
        viewModelScope.launch { prefsRepo.setDefaultFormat(format) }
    }

    fun onAudioBitrateSelected(bitrate: AudioBitrate) {
        _formState.update { it.copy(audioBitrate = bitrate) }
        viewModelScope.launch { prefsRepo.setAudioBitrate(bitrate) }
    }

    fun onVideoQualitySelected(quality: VideoQuality) {
        _formState.update { it.copy(videoQuality = quality) }
        viewModelScope.launch { prefsRepo.setVideoQuality(quality) }
    }

    fun onTrimEnabledChanged(enabled: Boolean) {
        _formState.update { current ->
            val maxDur = current.previewDurationSeconds
            val (nextStart, nextEnd) = applyTrimToggleDefaults(
                enabled = enabled,
                currentStart = current.trimStart,
                currentEnd = current.trimEnd,
                maxDurationSeconds = maxDur
            )
            val err = if (enabled) {
                UrlParser.validateTrimRange(nextStart, nextEnd, maxDur).second
            } else {
                null
            }
            current.copy(
                trimEnabled = enabled,
                trimStart = nextStart,
                trimEnd = nextEnd,
                trimError = err
            )
        }
    }

    fun onTrimStartChanged(value: String) {
        _formState.update { current ->
            val err = if (current.trimEnabled) {
                UrlParser.validateTrimRange(value, current.trimEnd, current.previewDurationSeconds).second
            } else {
                null
            }
            current.copy(trimStart = value, trimError = err)
        }
    }

    fun onTrimEndChanged(value: String) {
        _formState.update { current ->
            val err = if (current.trimEnabled) {
                UrlParser.validateTrimRange(current.trimStart, value, current.previewDurationSeconds).second
            } else {
                null
            }
            current.copy(trimEnd = value, trimError = err)
        }
    }

    fun onTrimSliderChanged(startSeconds: Long, endSeconds: Long) {
        val duration = _formState.value.previewDurationSeconds ?: return
        val (clampedStart, clampedEnd) = UrlParser.clampTrimSliderRange(startSeconds, endSeconds, duration)
        _formState.update {
            it.copy(
                trimStart = UrlParser.formatSeconds(clampedStart),
                trimEnd = UrlParser.formatSeconds(clampedEnd),
                trimError = null
            )
        }
    }

    fun onCookieFileSelected(uri: Uri) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val displayName = queryUriFileMeta(nhacApp, uri, "cookies.txt").displayName
                    val tempFile = File(nhacApp.cacheDir, "nhac_cookies.txt")
                    nhacApp.contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(tempFile).use { output ->
                            input.copyTo(output)
                        }
                    } ?: error("Không thể đọc tệp cookies đã chọn")
                    displayName to tempFile.absolutePath
                }
            }
            result.onSuccess { (name, path) ->
                _formState.update { it.copy(cookieFileName = name, cookieTempPath = path) }
                showSnackbar("Đã nạp $name")
            }.onFailure { err ->
                showSnackbar(err.localizedMessage ?: "Không thể nạp tệp cookies")
            }
        }
    }

    fun onClearCookieFile() {
        val path = _formState.value.cookieTempPath
        if (!path.isNullOrBlank()) {
            File(path).delete()
        }
        _formState.update { it.copy(cookieFileName = null, cookieTempPath = null) }
    }

    fun onAskSaveLocationChanged(enabled: Boolean) {
        _formState.update { it.copy(askSaveLocation = enabled) }
        viewModelScope.launch { prefsRepo.setAskSaveLocation(enabled) }
    }

    fun onClearCustomSaveFolder() {
        _formState.update { it.copy(customTreeUri = null, customFolderLabel = null) }
        viewModelScope.launch { prefsRepo.setCustomSaveFolder(null, null) }
        showSnackbar("Đã đặt lại thư mục lưu mặc định")
    }

    fun onPrepareFolderPick(rememberChoice: Boolean, startAfterPick: Boolean) {
        pendingRememberAfterFolderPick = rememberChoice
        pendingStartAfterFolderPick = startAfterPick
        _formState.update { it.copy(pendingSaveLocationPrompt = null) }
    }

    fun onSaveFolderPicked(uri: Uri?) {
        val shouldStart = pendingStartAfterFolderPick
        val shouldRemember = pendingRememberAfterFolderPick
        pendingStartAfterFolderPick = false
        pendingRememberAfterFolderPick = false
        if (uri == null) return

        val uriStr = uri.toString()
        val label = MediaStoreSaver.resolveTreeDisplayName(uri)
        _formState.update {
            it.copy(
                customTreeUri = uriStr,
                customFolderLabel = label,
                askSaveLocation = if (shouldRemember) false else it.askSaveLocation
            )
        }
        viewModelScope.launch {
            prefsRepo.setCustomSaveFolder(uriStr, label)
            if (shouldRemember) {
                prefsRepo.setAskSaveLocation(false)
            }
        }
        showSnackbar("Nơi lưu: $label")
        if (shouldStart) {
            launchValidatedDownload(targetTreeUri = uriStr, targetFolderLabel = label)
        }
    }

    fun onSaveLocationUseDefault(rememberChoice: Boolean) {
        _formState.update {
            it.copy(
                pendingSaveLocationPrompt = null,
                customTreeUri = if (rememberChoice) null else it.customTreeUri,
                customFolderLabel = if (rememberChoice) null else it.customFolderLabel,
                askSaveLocation = if (rememberChoice) false else it.askSaveLocation
            )
        }
        if (rememberChoice) {
            viewModelScope.launch {
                prefsRepo.setCustomSaveFolder(null, null)
                prefsRepo.setAskSaveLocation(false)
            }
        }
        launchValidatedDownload(targetTreeUri = null, targetFolderLabel = null)
    }

    fun onSaveLocationUseCustom(rememberChoice: Boolean) {
        val form = _formState.value
        val uriStr = form.customTreeUri
        val label = form.customFolderLabel
        _formState.update {
            it.copy(
                pendingSaveLocationPrompt = null,
                askSaveLocation = if (rememberChoice) false else it.askSaveLocation
            )
        }
        if (rememberChoice) {
            viewModelScope.launch { prefsRepo.setAskSaveLocation(false) }
        }
        launchValidatedDownload(targetTreeUri = uriStr, targetFolderLabel = label)
    }

    fun onDismissSaveLocationDialog() {
        _formState.update { it.copy(pendingSaveLocationPrompt = null) }
    }

    fun onStartDownload() {
        if (sessionState.value.isDownloading) {
            showSnackbar("Đang tải, vui lòng chờ hoặc hủy trước")
            return
        }
        val form = _formState.value
        if (!validateReadyToDownload(form)) return
        if (form.askSaveLocation) {
            _formState.update {
                it.copy(
                    pendingSaveLocationPrompt = PendingSaveLocationPrompt(
                        format = form.format,
                        defaultFolderLabel = mediaStoreSaver.relativeFolder(form.format),
                        savedCustomTreeUri = form.customTreeUri,
                        savedCustomFolderLabel = form.customFolderLabel
                    )
                )
            }
            return
        }
        launchValidatedDownload(
            targetTreeUri = form.customTreeUri,
            targetFolderLabel = form.customFolderLabel
        )
    }

    private fun validateReadyToDownload(form: NhacFormState): Boolean {
        if (form.parsedUrls.isEmpty()) {
            showSnackbar(nhacApp.getString(R.string.invalid_url_warning))
            return false
        }
        val needsEngine = form.parsedUrls.any { u ->
            val p = UrlParser.detectPlatform(u)
            p != PlatformType.SUNO && p != PlatformType.GOOGLE_DRIVE && !UrlParser.isDirectMediaUrl(u)
        } || form.trimEnabled || form.format == MediaFormat.MP3
        if (needsEngine && engineStatus.value !is EngineStatus.Ready) {
            showSnackbar(nhacApp.getString(R.string.engine_not_ready_warning))
            return false
        }
        if (form.trimEnabled) {
            val (range, error) = UrlParser.validateTrimRange(form.trimStart, form.trimEnd, form.previewDurationSeconds)
            if (error != null || range == null) {
                _formState.update { it.copy(trimError = error) }
                showSnackbar(error ?: "Mốc cắt đoạn không hợp lệ")
                return false
            }
        }
        return true
    }

    private fun launchValidatedDownload(targetTreeUri: String?, targetFolderLabel: String?) {
        if (sessionState.value.isDownloading) {
            showSnackbar("Đang tải, vui lòng chờ hoặc hủy trước")
            return
        }
        val form = _formState.value
        if (!validateReadyToDownload(form)) return
        val trimRange = if (form.trimEnabled) {
            UrlParser.validateTrimRange(form.trimStart, form.trimEnd).first
        } else {
            null
        }
        val loadedPreview = (form.previewState as? PreviewState.Loaded)
            ?.preview
            ?.takeIf { it.url == form.parsedUrls.firstOrNull() || form.parsedUrls.size == 1 }

        val config = DownloadRequestConfig(
            urls = form.parsedUrls,
            format = form.format,
            audioBitrate = form.audioBitrate,
            videoQuality = form.videoQuality,
            trimRange = trimRange,
            cookieFilePath = form.cookieTempPath,
            targetTreeUri = targetTreeUri,
            targetFolderLabel = targetFolderLabel,
            knownTitle = loadedPreview?.title,
            knownUploader = loadedPreview?.uploader,
            knownThumbnailUrl = loadedPreview?.thumbnailUrl
        )
        DownloadForegroundService.start(nhacApp, config)
    }

    fun onRetryQueueItem(item: QueueItem) {
        if (sessionState.value.isDownloading) {
            showSnackbar("Đang có phiên tải khác, vui lòng chờ hoặc hủy trước")
            return
        }
        val needsEngine = (item.platform != PlatformType.SUNO &&
            item.platform != PlatformType.GOOGLE_DRIVE &&
            !UrlParser.isDirectMediaUrl(item.url)) ||
            item.configSnapshot?.trimRange != null ||
            item.format == MediaFormat.MP3
        if (needsEngine && engineStatus.value !is EngineStatus.Ready) {
            showSnackbar(nhacApp.getString(R.string.engine_not_ready_warning))
            return
        }
        val form = _formState.value
        val baseConfig = item.configSnapshot ?: DownloadRequestConfig(
            urls = listOf(item.url),
            format = item.format,
            audioBitrate = form.audioBitrate,
            videoQuality = form.videoQuality,
            trimRange = null,
            cookieFilePath = form.cookieTempPath,
            knownTitle = item.title,
            knownUploader = item.uploader,
            knownThumbnailUrl = item.thumbnailUrl
        )
        DownloadForegroundService.start(
            nhacApp,
            baseConfig.copy(urls = listOf(item.url), retryItemId = item.id)
        )
    }

    fun onCancelDownload() {
        DownloadForegroundService.cancel(nhacApp)
    }

    fun onRetryEngineInit() {
        nhacApp.initEngineAsync()
    }

    fun onUpdateYtDlp() {
        if (engineStatus.value is EngineStatus.Updating || engineStatus.value is EngineStatus.Initializing) {
            return
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { nhacApp.updateYtDlp() }
            result.onSuccess { status ->
                val message = when (status) {
                    YoutubeDL.UpdateStatus.DONE -> nhacApp.getString(R.string.update_done)
                    YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> nhacApp.getString(R.string.update_already_latest)
                }
                showSnackbar(message)
            }.onFailure { err ->
                val detail = err.localizedMessage?.takeIf { it.isNotBlank() }
                val base = nhacApp.getString(R.string.update_failed)
                showSnackbar(if (detail != null) "$base: $detail" else base)
            }
        }
    }

    fun onRadioDecision(choice: RadioChoice) {
        DownloadSessionHolder.submitRadioDecision(choice)
    }

    fun onPlaylistPickerDecision(selected: List<PlaylistEntry>?) {
        DownloadSessionHolder.submitPlaylistPickerDecision(selected)
    }

    fun onClearQueue() {
        DownloadSessionHolder.clearQueue()
    }

    fun onConflictDecision(resolution: ConflictResolution, applyToQueue: Boolean) {
        DownloadSessionHolder.submitConflictDecision(resolution, applyToQueue)
    }

    fun showSnackbar(message: String) {
        _formState.update { it.copy(snackbarMessage = message) }
    }

    fun onConsumeSnackbar() {
        _formState.update { it.copy(snackbarMessage = null) }
    }

    private fun cancelPreviewRequest() {
        previewHideJob?.cancel()
        previewHideJob = null
        autoCheckJob?.cancel()
        autoCheckJob = null
        previewJob?.cancel()
        previewJob = null
        activePreviewCall.getAndSet(null)?.cancel()
        youtubeDlEngine.cancelFastApiCalls()
    }

    override fun onCleared() {
        cancelPreviewRequest()
        super.onCleared()
    }

    companion object {
        /**
         * Đồng bộ với nhac.py: khi bật Cắt đoạn và cả 2 ô đang trống thì tự điền 00:00 – 00:30.
         * Nếu người dùng đã sửa giá trị rồi tắt/bật lại thì giữ nguyên giá trị đã sửa.
         */
        fun applyTrimToggleDefaults(
            enabled: Boolean,
            currentStart: String,
            currentEnd: String,
            maxDurationSeconds: Long? = null
        ): Pair<String, String> {
            if (!enabled) return currentStart to currentEnd
            return if (currentStart.isBlank() && currentEnd.isBlank()) {
                val safeEnd = if (maxDurationSeconds != null && maxDurationSeconds in 1L..29L) {
                    UrlParser.formatSeconds(maxDurationSeconds)
                } else {
                    "00:30"
                }
                "00:00" to safeEnd
            } else {
                currentStart to currentEnd
            }
        }
    }
}
