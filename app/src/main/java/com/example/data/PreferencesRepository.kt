package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.core.AudioBitrate
import com.example.core.MediaFormat
import com.example.core.UserPreferences
import com.example.core.VideoQuality
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.nhacDataStore: DataStore<Preferences> by preferencesDataStore(name = "nhac_prefs")

class PreferencesRepository(private val context: Context) {

    private object Keys {
        val IS_DARK_THEME = booleanPreferencesKey("is_dark_theme")
        val DEFAULT_FORMAT = stringPreferencesKey("default_format")
        val AUDIO_BITRATE = stringPreferencesKey("audio_bitrate")
        val VIDEO_QUALITY = stringPreferencesKey("video_quality")
        val ASK_SAVE_LOCATION = booleanPreferencesKey("ask_save_location")
        val CUSTOM_TREE_URI = stringPreferencesKey("custom_tree_uri")
        val CUSTOM_FOLDER_LABEL = stringPreferencesKey("custom_folder_label")
        val LAST_TAB_ID = stringPreferencesKey("last_tab_id")
        val PINNED_TOOL_IDS = stringPreferencesKey("pinned_tool_ids")
        val BUBBLE_ENABLED = booleanPreferencesKey("bubble_enabled")
    }

    val preferences: Flow<UserPreferences> = context.nhacDataStore.data.map { prefs ->
        val formatName = prefs[Keys.DEFAULT_FORMAT]
        val bitrateName = prefs[Keys.AUDIO_BITRATE]
        val qualityName = prefs[Keys.VIDEO_QUALITY]

        UserPreferences(
            isDarkTheme = prefs[Keys.IS_DARK_THEME] ?: true,
            defaultFormat = MediaFormat.entries.firstOrNull { it.name == formatName } ?: MediaFormat.MP3,
            audioBitrate = AudioBitrate.entries.firstOrNull { it.name == bitrateName } ?: AudioBitrate.B320,
            videoQuality = VideoQuality.entries.firstOrNull { it.name == qualityName } ?: VideoQuality.BEST,
            askSaveLocation = prefs[Keys.ASK_SAVE_LOCATION] ?: true,
            customTreeUri = prefs[Keys.CUSTOM_TREE_URI]?.takeIf { it.isNotBlank() },
            customFolderLabel = prefs[Keys.CUSTOM_FOLDER_LABEL]?.takeIf { it.isNotBlank() },
            lastTabId = prefs[Keys.LAST_TAB_ID]?.takeIf { it.isNotBlank() } ?: "audio",
            pinnedToolIds = prefs[Keys.PINNED_TOOL_IDS]
                ?.split(",")
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?.takeIf { it.isNotEmpty() }
                ?: listOf("audio", "video_compress", "qr"),
            bubbleEnabled = prefs[Keys.BUBBLE_ENABLED] ?: false
        )
    }

    suspend fun setDarkTheme(isDark: Boolean) {
        context.nhacDataStore.edit { it[Keys.IS_DARK_THEME] = isDark }
    }

    suspend fun setDefaultFormat(format: MediaFormat) {
        context.nhacDataStore.edit { it[Keys.DEFAULT_FORMAT] = format.name }
    }

    suspend fun setAudioBitrate(bitrate: AudioBitrate) {
        context.nhacDataStore.edit { it[Keys.AUDIO_BITRATE] = bitrate.name }
    }

    suspend fun setVideoQuality(quality: VideoQuality) {
        context.nhacDataStore.edit { it[Keys.VIDEO_QUALITY] = quality.name }
    }

    suspend fun setAskSaveLocation(ask: Boolean) {
        context.nhacDataStore.edit { it[Keys.ASK_SAVE_LOCATION] = ask }
    }

    suspend fun setCustomSaveFolder(treeUri: String?, folderLabel: String?) {
        context.nhacDataStore.edit {
            if (treeUri.isNullOrBlank()) {
                it.remove(Keys.CUSTOM_TREE_URI)
                it.remove(Keys.CUSTOM_FOLDER_LABEL)
            } else {
                it[Keys.CUSTOM_TREE_URI] = treeUri
                it[Keys.CUSTOM_FOLDER_LABEL] = folderLabel.orEmpty()
            }
        }
    }

    suspend fun setLastTabId(tabId: String) {
        context.nhacDataStore.edit { it[Keys.LAST_TAB_ID] = tabId }
    }

    suspend fun setPinnedToolIds(ids: List<String>) {
        context.nhacDataStore.edit { it[Keys.PINNED_TOOL_IDS] = ids.joinToString(",") }
    }

    suspend fun setBubbleEnabled(enabled: Boolean) {
        context.nhacDataStore.edit { it[Keys.BUBBLE_ENABLED] = enabled }
    }
}
