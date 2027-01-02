package com.example.core

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import com.example.service.MediaPlaybackService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.random.Random

enum class RepeatMode { OFF, ONE, ALL }

data class AudioTrack(
    val uri: Uri,
    val title: String,
    val artist: String? = null,
    val mimeType: String = "audio/mpeg",
    val durationSec: Long = 0L
)

data class AudioPlayerState(
    val playlist: List<AudioTrack> = emptyList(),
    val currentIndex: Int = -1,
    val isPlaying: Boolean = false,
    val isPreparing: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val shuffle: Boolean = false,
    val speed: Float = 1.0f,
    val sleepEndTimeMs: Long? = null,
    val errorMessage: String? = null
) {
    val currentTrack: AudioTrack?
        get() = playlist.getOrNull(currentIndex)
    val hasActiveTrack: Boolean
        get() = currentTrack != null
}

/**
 * Pure Kotlin singleton MP3/audio controller backed by native android.media.MediaPlayer (+0 MB deps).
 * Handles AudioFocus, MediaSession (Bluetooth/lock-screen keys), speed, repeat, shuffle & sleep timer.
 */
object AudioPlayerController {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(AudioPlayerState())
    val state: StateFlow<AudioPlayerState> = _state.asStateFlow()

    private var appContext: Context? = null
    private var player: MediaPlayer? = null
    private var mediaSession: MediaSession? = null
    private var focusRequest: AudioFocusRequest? = null
    private var tickJob: Job? = null
    private var resumeOnFocusGain = false

    fun playQueue(context: Context, tracks: List<AudioTrack>, startIndex: Int = 0) {
        if (tracks.isEmpty()) return
        val ctx = context.applicationContext
        appContext = ctx
        ensureMediaSession(ctx)
        val safeIdx = startIndex.coerceIn(0, tracks.lastIndex)
        _state.update {
            it.copy(
                playlist = tracks,
                currentIndex = safeIdx,
                errorMessage = null,
                positionMs = 0L,
                durationMs = (tracks[safeIdx].durationSec * 1000L).coerceAtLeast(0L)
            )
        }
        startTrack(tracks[safeIdx])
    }

    fun playSingle(context: Context, track: AudioTrack) {
        playQueue(context, listOf(track), 0)
    }

    fun togglePlayPause() {
        val cur = _state.value
        val mp = player
        if (!cur.hasActiveTrack) return
        if (mp == null) {
            cur.currentTrack?.let { startTrack(it) }
            return
        }
        if (cur.isPreparing) return
        if (cur.isPlaying) {
            runCatching { mp.pause() }
            _state.update { it.copy(isPlaying = false, positionMs = currentPosSafe(mp)) }
            stopTick()
            syncSessionAndNotification()
        } else {
            if (requestAudioFocus()) {
                applySpeed(mp, cur.speed)
                runCatching { mp.start() }
                _state.update { it.copy(isPlaying = true, errorMessage = null) }
                startTick()
                syncSessionAndNotification()
            }
        }
    }

    fun seekTo(positionMs: Long) {
        val mp = player ?: return
        val dur = _state.value.durationMs
        val clamped = if (dur > 0L) positionMs.coerceIn(0L, dur) else positionMs.coerceAtLeast(0L)
        runCatching { mp.seekTo(clamped.toInt()) }
        _state.update { it.copy(positionMs = clamped) }
        syncSessionAndNotification()
    }

    fun seekBy(deltaMs: Long) {
        seekTo(_state.value.positionMs + deltaMs)
    }

    fun skipNext(fromCompletion: Boolean = false) {
        val cur = _state.value
        if (cur.playlist.isEmpty()) return
        if (fromCompletion && cur.repeatMode == RepeatMode.ONE) {
            seekTo(0L)
            player?.let { mp ->
                runCatching { mp.start() }
                _state.update { it.copy(isPlaying = true) }
                startTick()
                syncSessionAndNotification()
            }
            return
        }
        val next = computeNextIndex(
            currentIndex = cur.currentIndex,
            size = cur.playlist.size,
            repeatMode = cur.repeatMode,
            shuffle = cur.shuffle,
            fromCompletion = fromCompletion,
            randomPick = { bound -> Random.nextInt(bound) }
        )
        if (next == null) {
            _state.update { it.copy(isPlaying = false, positionMs = it.durationMs) }
            stopTick()
            syncSessionAndNotification()
            return
        }
        _state.update { it.copy(currentIndex = next, positionMs = 0L, errorMessage = null) }
        startTrack(cur.playlist[next])
    }

    fun skipPrev() {
        val cur = _state.value
        if (cur.playlist.isEmpty()) return
        if (cur.positionMs > 4_000L) {
            seekTo(0L)
            return
        }
        val prev = computePrevIndex(cur.currentIndex, cur.playlist.size)
        _state.update { it.copy(currentIndex = prev, positionMs = 0L, errorMessage = null) }
        startTrack(cur.playlist[prev])
    }

    fun cycleRepeatMode() {
        _state.update {
            val next = when (it.repeatMode) {
                RepeatMode.OFF -> RepeatMode.ALL
                RepeatMode.ALL -> RepeatMode.ONE
                RepeatMode.ONE -> RepeatMode.OFF
            }
            it.copy(repeatMode = next)
        }
    }

    fun toggleShuffle() {
        _state.update { it.copy(shuffle = !it.shuffle) }
    }

    fun setSpeed(speed: Float) {
        val clamped = clampPlaybackSpeed(speed)
        _state.update { it.copy(speed = clamped) }
        player?.let { mp ->
            if (_state.value.isPlaying) applySpeed(mp, clamped)
        }
        syncSessionAndNotification()
    }

    fun setSleepTimerMinutes(minutes: Int?) {
        val end = minutes?.takeIf { it > 0 }?.let { System.currentTimeMillis() + it * 60_000L }
        _state.update { it.copy(sleepEndTimeMs = end) }
    }

    fun stop() {
        stopTick()
        releasePlayer()
        abandonAudioFocus()
        mediaSession?.isActive = false
        _state.value = AudioPlayerState(
            repeatMode = _state.value.repeatMode,
            shuffle = _state.value.shuffle,
            speed = _state.value.speed
        )
        appContext?.let { MediaPlaybackService.stop(it) }
    }

    private fun startTrack(track: AudioTrack) {
        val ctx = appContext ?: return
        stopTick()
        releasePlayer()
        if (!requestAudioFocus()) {
            _state.update { it.copy(isPlaying = false, isPreparing = false, errorMessage = "Không lấy được quyền âm thanh") }
            return
        }
        _state.update { it.copy(isPreparing = true, isPlaying = false, errorMessage = null) }
        val mp = MediaPlayer()
        player = mp
        runCatching {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build()
            )
            mp.setDataSource(ctx, track.uri)
            mp.setOnPreparedListener { ready ->
                if (player !== ready) return@setOnPreparedListener
                val dur = ready.duration.toLong().coerceAtLeast(0L)
                applySpeed(ready, _state.value.speed)
                ready.start()
                _state.update {
                    it.copy(isPreparing = false, isPlaying = true, durationMs = dur, positionMs = 0L, errorMessage = null)
                }
                startTick()
                syncSessionAndNotification(startService = true)
            }
            mp.setOnCompletionListener { finished ->
                if (player !== finished) return@setOnCompletionListener
                skipNext(fromCompletion = true)
            }
            mp.setOnErrorListener { failed, _, _ ->
                if (player !== failed) return@setOnErrorListener true
                _state.update {
                    it.copy(isPreparing = false, isPlaying = false, errorMessage = "Không phát được tệp âm thanh này")
                }
                stopTick()
                syncSessionAndNotification()
                true
            }
            mp.prepareAsync()
        }.onFailure { err ->
            releasePlayer()
            _state.update {
                it.copy(
                    isPreparing = false,
                    isPlaying = false,
                    errorMessage = err.localizedMessage ?: "Không mở được tệp âm thanh"
                )
            }
            syncSessionAndNotification()
        }
    }

    private fun applySpeed(mp: MediaPlayer, speed: Float) {
        runCatching {
            val params: PlaybackParams = mp.playbackParams
            params.speed = clampPlaybackSpeed(speed)
            mp.playbackParams = params
        }
    }

    private fun startTick() {
        tickJob?.cancel()
        tickJob = scope.launch {
            while (true) {
                delay(350L)
                val mp = player ?: break
                val st = _state.value
                if (!st.isPlaying) break
                val sleepEnd = st.sleepEndTimeMs
                if (sleepEnd != null && System.currentTimeMillis() >= sleepEnd) {
                    _state.update { it.copy(sleepEndTimeMs = null) }
                    togglePlayPause()
                    break
                }
                _state.update { it.copy(positionMs = currentPosSafe(mp)) }
            }
        }
    }

    private fun stopTick() {
        tickJob?.cancel()
        tickJob = null
    }

    private fun currentPosSafe(mp: MediaPlayer): Long =
        runCatching { mp.currentPosition.toLong().coerceAtLeast(0L) }.getOrDefault(_state.value.positionMs)

    private fun releasePlayer() {
        player?.let { mp ->
            runCatching { mp.reset() }
            runCatching { mp.release() }
        }
        player = null
    }

    private fun ensureMediaSession(ctx: Context) {
        if (mediaSession != null) return
        mediaSession = MediaSession(ctx, "DTStudioAudio").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { if (!_state.value.isPlaying) togglePlayPause() }
                override fun onPause() { if (_state.value.isPlaying) togglePlayPause() }
                override fun onSkipToNext() { skipNext(fromCompletion = false) }
                override fun onSkipToPrevious() { skipPrev() }
                override fun onSeekTo(pos: Long) { seekTo(pos) }
                override fun onStop() { stop() }
            })
            isActive = true
        }
    }

    private fun syncSessionAndNotification(startService: Boolean = false) {
        val st = _state.value
        val track = st.currentTrack
        mediaSession?.let { session ->
            session.isActive = st.hasActiveTrack
            if (track != null) {
                session.setMetadata(
                    MediaMetadata.Builder()
                        .putString(MediaMetadata.METADATA_KEY_TITLE, track.title)
                        .putString(MediaMetadata.METADATA_KEY_ARTIST, track.artist ?: "DT Studio")
                        .putLong(MediaMetadata.METADATA_KEY_DURATION, st.durationMs)
                        .build()
                )
            }
            val pbState = when {
                st.isPreparing -> PlaybackState.STATE_BUFFERING
                st.isPlaying -> PlaybackState.STATE_PLAYING
                st.hasActiveTrack -> PlaybackState.STATE_PAUSED
                else -> PlaybackState.STATE_STOPPED
            }
            val actions = PlaybackState.ACTION_PLAY or
                PlaybackState.ACTION_PAUSE or
                PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_SKIP_TO_NEXT or
                PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                PlaybackState.ACTION_SEEK_TO or
                PlaybackState.ACTION_STOP
            session.setPlaybackState(
                PlaybackState.Builder()
                    .setActions(actions)
                    .setState(pbState, st.positionMs, if (st.isPlaying) st.speed else 0f)
                    .build()
            )
        }
        val ctx = appContext ?: return
        if (st.hasActiveTrack) {
            if (startService) MediaPlaybackService.startOrUpdate(ctx)
            else MediaPlaybackService.updateIfRunning(ctx)
        }
    }

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                resumeOnFocusGain = false
                if (_state.value.isPlaying) togglePlayPause()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                resumeOnFocusGain = _state.value.isPlaying
                if (_state.value.isPlaying) togglePlayPause()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                runCatching { player?.setVolume(0.25f, 0.25f) }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                runCatching { player?.setVolume(1.0f, 1.0f) }
                if (resumeOnFocusGain) {
                    resumeOnFocusGain = false
                    if (!_state.value.isPlaying) togglePlayPause()
                }
            }
        }
    }

    private fun requestAudioFocus(): Boolean {
        val ctx = appContext ?: return false
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setOnAudioFocusChangeListener(audioFocusListener)
                .build()
                .also { focusRequest = it }
            am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            @Suppress("DEPRECATION")
            am.requestAudioFocus(
                audioFocusListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
    }

    private fun abandonAudioFocus() {
        val ctx = appContext ?: return
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { am.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            am.abandonAudioFocus(audioFocusListener)
        }
    }

    // ------------------------------------------------------------------
    // Pure Kotlin helpers (unit-tested)
    // ------------------------------------------------------------------

    fun computeNextIndex(
        currentIndex: Int,
        size: Int,
        repeatMode: RepeatMode,
        shuffle: Boolean,
        fromCompletion: Boolean,
        randomPick: (Int) -> Int = { 0 }
    ): Int? {
        if (size <= 0) return null
        if (size == 1) return if (repeatMode == RepeatMode.OFF && fromCompletion) null else 0
        if (shuffle) {
            var candidate = randomPick(size).coerceIn(0, size - 1)
            if (candidate == currentIndex) candidate = (candidate + 1) % size
            return candidate
        }
        val next = currentIndex + 1
        return when {
            next < size -> next
            repeatMode == RepeatMode.ALL || !fromCompletion -> 0
            else -> null
        }
    }

    fun computePrevIndex(currentIndex: Int, size: Int): Int {
        if (size <= 0) return 0
        return if (currentIndex <= 0) size - 1 else currentIndex - 1
    }

    fun clampPlaybackSpeed(speed: Float): Float = speed.coerceIn(0.5f, 2.0f)

    fun formatDurationMs(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0L) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
    }
}
