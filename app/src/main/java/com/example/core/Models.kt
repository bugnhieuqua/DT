package com.example.core

import android.net.Uri

enum class MediaFormat(val label: String, val extension: String, val mimeType: String) {
    MP3("MP3", "mp3", "audio/mpeg"),
    MP4("MP4", "mp4", "video/mp4")
}

enum class AudioBitrate(val kbps: Int, val label: String) {
    B320(320, "320 kbps"),
    B192(192, "192 kbps"),
    B128(128, "128 kbps")
}

enum class VideoQuality(val maxHeight: Int?, val label: String) {
    BEST(null, "Cao nhất"),
    P1080(1080, "1080p"),
    P720(720, "720p"),
    P480(480, "480p")
}

enum class PlatformType(val displayName: String) {
    YOUTUBE("YouTube"),
    TIKTOK("TikTok"),
    FACEBOOK("Facebook"),
    SUNO("Suno"),
    GOOGLE_DRIVE("Google Drive"),
    INSTAGRAM("Instagram"),
    SOUNDCLOUD("SoundCloud"),
    DOUYIN("Douyin"),
    ZINGMP3("ZingMP3"),
    X("X"),
    WEB("Web")
}

sealed interface EngineStatus {
    data object Initializing : EngineStatus
    data class Ready(val version: String?) : EngineStatus
    data class Updating(val previousVersion: String?) : EngineStatus
    data class Error(val message: String) : EngineStatus
}

data class MediaPreview(
    val url: String,
    val title: String,
    val platform: PlatformType,
    val durationSeconds: Long? = null,
    val thumbnailUrl: String? = null,
    val uploader: String? = null,
    val isPlaylist: Boolean = false
)

sealed interface PreviewState {
    data object Idle : PreviewState
    data object Loading : PreviewState
    data class Loaded(val preview: MediaPreview) : PreviewState
    data class Error(val message: String) : PreviewState
}

enum class QueueItemStatus {
    PENDING,
    DOWNLOADING,
    DONE,
    SKIPPED,
    FAILED,
    CANCELLED
}

data class QueueItem(
    val id: String,
    val url: String,
    val title: String,
    val platform: PlatformType,
    val format: MediaFormat,
    val status: QueueItemStatus = QueueItemStatus.PENDING,
    val progressPercent: Float = 0f,
    val outputUri: Uri? = null,
    val savedDisplayName: String? = null,
    val savedFolderLabel: String? = null,
    val fileSizeBytes: Long? = null,
    val errorMessage: String? = null,
    val note: String? = null,
    val uploader: String? = null,
    val thumbnailUrl: String? = null,
    val configSnapshot: DownloadRequestConfig? = null
)

data class ClipboardSuggestion(
    val url: String,
    val platform: PlatformType
)

enum class RadioChoice {
    SINGLE_VIDEO,
    PICK_FROM_MIX,
    CANCEL
}

enum class ConflictResolution {
    SKIP,
    RENAME,
    OVERWRITE
}

data class PlaylistEntry(
    val url: String,
    val title: String,
    val durationSeconds: Long? = null
)

data class PlaylistFetchResult(
    val title: String,
    val entries: List<PlaylistEntry>
)

data class PendingRadioPrompt(
    val url: String
)

data class PendingPlaylistPickerPrompt(
    val playlistTitle: String,
    val sourceUrl: String,
    val isRadioMix: Boolean,
    val entries: List<PlaylistEntry>,
    val isLoadingMore: Boolean = false
)

data class PendingSaveLocationPrompt(
    val format: MediaFormat,
    val defaultFolderLabel: String,
    val savedCustomTreeUri: String?,
    val savedCustomFolderLabel: String?
)

data class PendingConflictPrompt(
    val fileName: String,
    val targetFolder: String
)

data class TrimRange(
    val startSeconds: Long,
    val endSeconds: Long,
    val startFormatted: String,
    val endFormatted: String
)

data class DownloadRequestConfig(
    val urls: List<String>,
    val format: MediaFormat,
    val audioBitrate: AudioBitrate,
    val videoQuality: VideoQuality,
    val trimRange: TrimRange?,
    val cookieFilePath: String?,
    val targetTreeUri: String? = null,
    val targetFolderLabel: String? = null,
    val knownTitle: String? = null,
    val knownUploader: String? = null,
    val knownThumbnailUrl: String? = null,
    val retryItemId: String? = null
)

data class UserPreferences(
    val isDarkTheme: Boolean = true,
    val defaultFormat: MediaFormat = MediaFormat.MP3,
    val audioBitrate: AudioBitrate = AudioBitrate.B320,
    val videoQuality: VideoQuality = VideoQuality.BEST,
    val askSaveLocation: Boolean = true,
    val customTreeUri: String? = null,
    val customFolderLabel: String? = null,
    val lastTabId: String = "audio",
    val pinnedToolIds: List<String> = listOf("audio", "video_compress", "qr"),
    val bubbleEnabled: Boolean = false
)

data class DownloadSessionState(
    val isDownloading: Boolean = false,
    val activeItemIndex: Int = 0,
    val totalItems: Int = 0,
    val progressPercent: Float = 0f,
    val speedText: String = "",
    val etaText: String = "",
    val statusDetail: String = "",
    val items: List<QueueItem> = emptyList(),
    val pendingRadioPrompt: PendingRadioPrompt? = null,
    val pendingPlaylistPickerPrompt: PendingPlaylistPickerPrompt? = null,
    val pendingConflictPrompt: PendingConflictPrompt? = null,
    val lastMessage: String? = null
)
