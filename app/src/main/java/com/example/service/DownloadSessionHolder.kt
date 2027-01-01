package com.example.service

import com.example.core.ConflictResolution
import com.example.core.DownloadRequestConfig
import com.example.core.DownloadSessionState
import com.example.core.PendingConflictPrompt
import com.example.core.PendingPlaylistPickerPrompt
import com.example.core.PendingRadioPrompt
import com.example.core.PlaylistEntry
import com.example.core.QueueItem
import com.example.core.RadioChoice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicReference

data class ConflictDecision(
    val resolution: ConflictResolution,
    val applyToQueue: Boolean
)

/**
 * In-memory session holder connecting DownloadForegroundService and NhacViewModel.
 * Never writes download history to disk.
 */
object DownloadSessionHolder {

    private val _state = MutableStateFlow(DownloadSessionState())
    val state: StateFlow<DownloadSessionState> = _state.asStateFlow()

    private val pendingConfigRef = AtomicReference<DownloadRequestConfig?>(null)

    fun setPendingConfig(config: DownloadRequestConfig) {
        pendingConfigRef.set(config)
    }

    fun consumePendingConfig(): DownloadRequestConfig? = pendingConfigRef.getAndSet(null)

    fun clearPendingConfig() {
        pendingConfigRef.set(null)
    }

    private val radioDeferred = AtomicReference<CompletableDeferred<RadioChoice>?>(null)
    private val playlistPickerDeferred = AtomicReference<CompletableDeferred<List<PlaylistEntry>?>?>(null)
    private val conflictDeferred = AtomicReference<CompletableDeferred<ConflictDecision>?>(null)

    fun updateState(transform: (DownloadSessionState) -> DownloadSessionState) {
        _state.update(transform)
    }

    fun updateItem(id: String, transform: (QueueItem) -> QueueItem) {
        _state.update { current ->
            current.copy(items = current.items.map { if (it.id == id) transform(it) else it })
        }
    }

    fun clearQueue() {
        _state.update { current ->
            if (current.isDownloading) current
            else current.copy(
                items = emptyList(),
                activeItemIndex = 0,
                totalItems = 0,
                progressPercent = 0f,
                speedText = "",
                etaText = "",
                statusDetail = ""
            )
        }
    }

    suspend fun awaitRadioDecision(prompt: PendingRadioPrompt): RadioChoice {
        val deferred = CompletableDeferred<RadioChoice>()
        radioDeferred.getAndSet(deferred)?.cancel()
        _state.update { it.copy(pendingRadioPrompt = prompt) }
        return try {
            deferred.await()
        } finally {
            _state.update { it.copy(pendingRadioPrompt = null) }
            radioDeferred.compareAndSet(deferred, null)
        }
    }

    fun submitRadioDecision(choice: RadioChoice) {
        radioDeferred.get()?.complete(choice)
    }

    suspend fun awaitPlaylistPickerDecision(prompt: PendingPlaylistPickerPrompt): List<PlaylistEntry>? {
        val deferred = openPlaylistPicker(prompt)
        return awaitPlaylistDecision(deferred)
    }

    /**
     * Shows the picker immediately and returns a handle that the caller can await later.
     * While the caller keeps loading more entries it can push updates through
     * [updatePendingPlaylistPicker].
     */
    fun openPlaylistPicker(prompt: PendingPlaylistPickerPrompt): CompletableDeferred<List<PlaylistEntry>?> {
        val deferred = CompletableDeferred<List<PlaylistEntry>?>()
        playlistPickerDeferred.getAndSet(deferred)?.cancel()
        _state.update { it.copy(pendingPlaylistPickerPrompt = prompt) }
        return deferred
    }

    fun updatePendingPlaylistPicker(transform: (PendingPlaylistPickerPrompt) -> PendingPlaylistPickerPrompt) {
        _state.update { current ->
            val prompt = current.pendingPlaylistPickerPrompt ?: return@update current
            current.copy(pendingPlaylistPickerPrompt = transform(prompt))
        }
    }

    suspend fun awaitPlaylistDecision(deferred: CompletableDeferred<List<PlaylistEntry>?>): List<PlaylistEntry>? {
        return try {
            deferred.await()
        } finally {
            _state.update { it.copy(pendingPlaylistPickerPrompt = null) }
            playlistPickerDeferred.compareAndSet(deferred, null)
        }
    }

    fun clearPlaylistPicker(deferred: CompletableDeferred<List<PlaylistEntry>?>) {
        playlistPickerDeferred.compareAndSet(deferred, null)
        _state.update { it.copy(pendingPlaylistPickerPrompt = null) }
    }

    fun submitPlaylistPickerDecision(selected: List<PlaylistEntry>?) {
        val deferred = playlistPickerDeferred.get() ?: return
        _state.update { it.copy(pendingPlaylistPickerPrompt = null) }
        deferred.complete(selected)
    }

    suspend fun awaitConflictDecision(prompt: PendingConflictPrompt): ConflictDecision {
        val deferred = CompletableDeferred<ConflictDecision>()
        conflictDeferred.getAndSet(deferred)?.cancel()
        _state.update { it.copy(pendingConflictPrompt = prompt) }
        return try {
            deferred.await()
        } finally {
            _state.update { it.copy(pendingConflictPrompt = null) }
            conflictDeferred.compareAndSet(deferred, null)
        }
    }

    fun submitConflictDecision(resolution: ConflictResolution, applyToQueue: Boolean) {
        conflictDeferred.get()?.complete(ConflictDecision(resolution, applyToQueue))
    }

    fun cancelPendingDialogs() {
        radioDeferred.getAndSet(null)?.cancel()
        playlistPickerDeferred.getAndSet(null)?.cancel()
        conflictDeferred.getAndSet(null)?.cancel()
        _state.update {
            it.copy(
                pendingRadioPrompt = null,
                pendingPlaylistPickerPrompt = null,
                pendingConflictPrompt = null
            )
        }
    }

    fun clearMessage() {
        _state.update { it.copy(lastMessage = null) }
    }
}
