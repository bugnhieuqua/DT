package com.example.ui.tools

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Forward10
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.RepeatOne
import androidx.compose.material.icons.outlined.Replay10
import androidx.compose.material.icons.outlined.ScreenRotation
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.core.AudioPlayerController
import com.example.core.AudioPlayerState
import com.example.core.RepeatMode
import com.example.ui.theme.BrandCoralPink
import com.example.ui.theme.BrandRose
import kotlinx.coroutines.delay

@Composable
fun MiniAudioPlayerBar(
    state: AudioPlayerState,
    onExpand: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit
) {
    val track = state.currentTrack ?: return
    val colorScheme = MaterialTheme.colorScheme
    val progress = if (state.durationMs > 0L) {
        (state.positionMs.toFloat() / state.durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Surface(
        color = colorScheme.surface,
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth().height(2.5.dp),
                color = BrandRose,
                trackColor = colorScheme.outline
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onExpand)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Brush.linearGradient(listOf(BrandRose, BrandCoralPink))),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.GraphicEq,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (state.errorMessage != null) state.errorMessage else {
                            "${AudioPlayerController.formatDurationMs(state.positionMs)} / ${AudioPlayerController.formatDurationMs(state.durationMs)}"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (state.errorMessage != null) colorScheme.error else colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
                IconButton(onClick = onTogglePlay, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = if (state.isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                        contentDescription = if (state.isPlaying) "Tạm dừng" else "Phát",
                        tint = BrandRose
                    )
                }
                if (state.playlist.size > 1) {
                    IconButton(onClick = onNext, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Outlined.SkipNext, contentDescription = "Bài tiếp", tint = colorScheme.onSurface)
                    }
                }
                IconButton(onClick = onClose, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Outlined.Close, contentDescription = "Đóng", tint = colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
            }
            HorizontalDivider(color = colorScheme.outline)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FullAudioPlayerSheet(
    state: AudioPlayerState,
    onDismiss: () -> Unit,
    onOpenExternal: (Uri, String) -> Unit,
    onShare: (Uri, String, String) -> Unit
) {
    val track = state.currentTrack ?: return
    val colorScheme = MaterialTheme.colorScheme
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val speeds = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
    val sleepOpts = listOf(null to "Tắt", 15 to "15p", 30 to "30p", 60 to "60p")

    var draggingPos by remember { mutableStateOf<Float?>(null) }
    val sliderVal = draggingPos ?: if (state.durationMs > 0L) {
        state.positionMs.toFloat() / state.durationMs.toFloat()
    } else 0f

    val remainingSleepMin = state.sleepEndTimeMs?.let { end ->
        ((end - System.currentTimeMillis() + 59_999L) / 60_000L).coerceAtLeast(0L)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(88.dp)
                    .clip(CircleShape)
                    .background(Brush.linearGradient(listOf(BrandRose, BrandCoralPink))),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Outlined.GraphicEq, contentDescription = null, tint = Color.White, modifier = Modifier.size(44.dp))
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = track.title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (!track.artist.isNullOrBlank()) {
                Text(
                    text = track.artist,
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            state.errorMessage?.let { err ->
                Spacer(Modifier.height(6.dp))
                Text(text = err, style = MaterialTheme.typography.bodySmall, color = colorScheme.error)
            }

            Spacer(Modifier.height(16.dp))
            Slider(
                value = sliderVal.coerceIn(0f, 1f),
                onValueChange = { draggingPos = it },
                onValueChangeFinished = {
                    val target = draggingPos ?: sliderVal
                    draggingPos = null
                    AudioPlayerController.seekTo((target * state.durationMs).toLong())
                },
                colors = SliderDefaults.colors(
                    thumbColor = BrandRose,
                    activeTrackColor = BrandRose
                ),
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val curMs = draggingPos?.let { (it * state.durationMs).toLong() } ?: state.positionMs
                Text(AudioPlayerController.formatDurationMs(curMs), style = MaterialTheme.typography.labelSmall, color = colorScheme.onSurfaceVariant)
                Text(AudioPlayerController.formatDurationMs(state.durationMs), style = MaterialTheme.typography.labelSmall, color = colorScheme.onSurfaceVariant)
            }

            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                IconButton(onClick = AudioPlayerController::toggleShuffle) {
                    Icon(
                        Icons.Outlined.Shuffle,
                        contentDescription = "Trộn bài",
                        tint = if (state.shuffle) BrandRose else colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = AudioPlayerController::skipPrev) {
                    Icon(Icons.Outlined.SkipPrevious, contentDescription = "Trước", modifier = Modifier.size(28.dp))
                }
                IconButton(onClick = { AudioPlayerController.seekBy(-10_000L) }) {
                    Icon(Icons.Outlined.Replay10, contentDescription = "Lùi 10s")
                }
                Surface(
                    shape = CircleShape,
                    color = BrandRose,
                    modifier = Modifier.size(58.dp).clickable(onClick = AudioPlayerController::togglePlayPause)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (state.isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                            contentDescription = if (state.isPlaying) "Tạm dừng" else "Phát",
                            tint = Color.White,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                }
                IconButton(onClick = { AudioPlayerController.seekBy(10_000L) }) {
                    Icon(Icons.Outlined.Forward10, contentDescription = "Tua 10s")
                }
                IconButton(onClick = { AudioPlayerController.skipNext(fromCompletion = false) }) {
                    Icon(Icons.Outlined.SkipNext, contentDescription = "Tiếp", modifier = Modifier.size(28.dp))
                }
                IconButton(onClick = AudioPlayerController::cycleRepeatMode) {
                    Icon(
                        imageVector = if (state.repeatMode == RepeatMode.ONE) Icons.Outlined.RepeatOne else Icons.Outlined.Repeat,
                        contentDescription = "Lặp lại",
                        tint = if (state.repeatMode != RepeatMode.OFF) BrandRose else colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            Text("Tốc độ phát", style = MaterialTheme.typography.labelSmall, color = colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.Start))
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                speeds.forEach { sp ->
                    val active = kotlin.math.abs(state.speed - sp) < 0.05f
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (active) BrandRose else colorScheme.surfaceVariant,
                        modifier = Modifier.clip(RoundedCornerShape(999.dp)).clickable { AudioPlayerController.setSpeed(sp) }
                    ) {
                        Text(
                            text = "${sp}x",
                            color = if (active) Color.White else colorScheme.onSurface,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Timer, contentDescription = null, modifier = Modifier.size(16.dp), tint = colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (remainingSleepMin != null) "Hẹn tắt: còn ${remainingSleepMin}p" else "Hẹn giờ tắt",
                        style = MaterialTheme.typography.labelSmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                sleepOpts.forEach { (mins, label) ->
                    val active = (mins == null && state.sleepEndTimeMs == null) ||
                        (mins != null && remainingSleepMin != null && kotlin.math.abs(remainingSleepMin - mins) <= 1)
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (active) BrandRose else colorScheme.surfaceVariant,
                        modifier = Modifier.clip(RoundedCornerShape(999.dp)).clickable {
                            AudioPlayerController.setSleepTimerMinutes(mins)
                        }
                    ) {
                        Text(
                            text = label,
                            color = if (active) Color.White else colorScheme.onSurface,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { onShare(track.uri, track.mimeType, track.title) },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Chia sẻ")
                }
                OutlinedButton(
                    onClick = { onOpenExternal(track.uri, track.mimeType) },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Mở ngoài")
                }
            }
        }
    }
}

@Composable
fun VideoPlayerDialog(
    uri: Uri,
    title: String,
    mimeType: String,
    onClose: () -> Unit,
    onOpenExternal: () -> Unit,
    onShare: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val audioManager = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val maxVol = remember { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }

    var videoViewRef by remember { mutableStateOf<VideoView?>(null) }
    var mediaPlayerRef by remember { mutableStateOf<MediaPlayer?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    var isMuted by remember { mutableStateOf(false) }
    var speed by remember { mutableFloatStateOf(1.0f) }
    var posMs by remember { mutableLongStateOf(0L) }
    var durMs by remember { mutableLongStateOf(0L) }
    var controlsVisible by remember { mutableStateOf(true) }
    var landscape by remember { mutableStateOf(false) }
    var gestureHud by remember { mutableStateOf<String?>(null) }
    var draggingPos by remember { mutableStateOf<Float?>(null) }

    val speeds = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

    // Restore orientation and brightness on exit
    val initialOrientation = remember { activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    val initialBrightness = remember { activity?.window?.attributes?.screenBrightness ?: -1f }

    LaunchedEffect(landscape) {
        activity?.requestedOrientation = if (landscape) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { videoViewRef?.stopPlayback() }
            activity?.requestedOrientation = initialOrientation
            activity?.window?.let { win ->
                val lp = win.attributes
                lp.screenBrightness = initialBrightness
                win.attributes = lp
            }
        }
    }

    LaunchedEffect(isPlaying, videoViewRef) {
        while (isPlaying) {
            videoViewRef?.let { vv ->
                posMs = runCatching { vv.currentPosition.toLong().coerceAtLeast(0L) }.getOrDefault(posMs)
                if (durMs <= 0L) durMs = runCatching { vv.duration.toLong().coerceAtLeast(0L) }.getOrDefault(0L)
            }
            delay(350L)
        }
    }

    LaunchedEffect(gestureHud) {
        if (gestureHud != null) {
            delay(900L)
            gestureHud = null
        }
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .pointerInput(Unit) {
                    detectVerticalDragGestures { change, dragAmount ->
                        change.consume()
                        val isLeft = change.position.x < size.width / 2f
                        val delta = -dragAmount / (size.height.coerceAtLeast(1) * 0.65f)
                        if (isLeft && activity != null) {
                            val win = activity.window
                            val lp = win.attributes
                            val cur = if (lp.screenBrightness in 0f..1f) lp.screenBrightness else 0.5f
                            val next = (cur + delta).coerceIn(0.05f, 1.0f)
                            lp.screenBrightness = next
                            win.attributes = lp
                            gestureHud = "Độ sáng: ${(next * 100).toInt()}%"
                        } else {
                            val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                            val nextVol = (curVol + delta * maxVol).toInt().coerceIn(0, maxVol)
                            if (nextVol != curVol) {
                                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, nextVol, 0)
                            }
                            gestureHud = "Âm lượng: ${(nextVol * 100) / maxVol}%"
                        }
                    }
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { controlsVisible = !controlsVisible }
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize().align(Alignment.Center),
                factory = { ctx ->
                    VideoView(ctx).apply {
                        setVideoURI(uri)
                        setOnPreparedListener { mp ->
                            mediaPlayerRef = mp
                            durMs = mp.duration.toLong().coerceAtLeast(0L)
                            mp.setVolume(if (isMuted) 0f else 1f, if (isMuted) 0f else 1f)
                            runCatching {
                                val p = mp.playbackParams
                                p.speed = speed
                                mp.playbackParams = p
                            }
                            start()
                            isPlaying = true
                        }
                        setOnCompletionListener { isPlaying = false }
                        videoViewRef = this
                    }
                }
            )

            gestureHud?.let { hud ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color.Black.copy(alpha = 0.72f),
                    modifier = Modifier.align(Alignment.Center)
                ) {
                    Text(
                        text = hud,
                        color = Color.White,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
                    )
                }
            }

            if (controlsVisible) {
                // Top bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.55f))
                        .systemBarsPadding()
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                        .align(Alignment.TopCenter),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Quay lại", tint = Color.White)
                    }
                    Text(
                        text = title,
                        color = Color.White,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { landscape = !landscape }) {
                        Icon(Icons.Outlined.ScreenRotation, contentDescription = "Xoay màn hình", tint = Color.White)
                    }
                    IconButton(onClick = onOpenExternal) {
                        Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = "Mở ngoài", tint = Color.White)
                    }
                    IconButton(onClick = onShare) {
                        Icon(Icons.Outlined.Share, contentDescription = "Chia sẻ", tint = Color.White)
                    }
                }

                // Bottom bar
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.62f))
                        .systemBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .align(Alignment.BottomCenter)
                ) {
                    val curSlider = draggingPos ?: if (durMs > 0L) posMs.toFloat() / durMs.toFloat() else 0f
                    Slider(
                        value = curSlider.coerceIn(0f, 1f),
                        onValueChange = { draggingPos = it },
                        onValueChangeFinished = {
                            val target = ((draggingPos ?: curSlider) * durMs).toInt()
                            draggingPos = null
                            videoViewRef?.seekTo(target)
                            posMs = target.toLong()
                        },
                        colors = SliderDefaults.colors(thumbColor = BrandRose, activeTrackColor = BrandRose)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "${AudioPlayerController.formatDurationMs(posMs)} / ${AudioPlayerController.formatDurationMs(durMs)}",
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = {
                                val next = (posMs - 10_000L).coerceAtLeast(0L)
                                videoViewRef?.seekTo(next.toInt())
                                posMs = next
                            }) { Icon(Icons.Outlined.Replay10, contentDescription = "Lùi 10s", tint = Color.White) }
                            IconButton(onClick = {
                                val vv = videoViewRef ?: return@IconButton
                                if (isPlaying) { vv.pause(); isPlaying = false }
                                else { vv.start(); isPlaying = true }
                            }) {
                                Icon(
                                    if (isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                    contentDescription = if (isPlaying) "Tạm dừng" else "Phát",
                                    tint = Color.White,
                                    modifier = Modifier.size(30.dp)
                                )
                            }
                            IconButton(onClick = {
                                val next = (posMs + 10_000L).coerceIn(0L, durMs.coerceAtLeast(0L))
                                videoViewRef?.seekTo(next.toInt())
                                posMs = next
                            }) { Icon(Icons.Outlined.Forward10, contentDescription = "Tua 10s", tint = Color.White) }
                            IconButton(onClick = {
                                isMuted = !isMuted
                                mediaPlayerRef?.setVolume(if (isMuted) 0f else 1f, if (isMuted) 0f else 1f)
                            }) {
                                Icon(
                                    if (isMuted) Icons.AutoMirrored.Outlined.VolumeOff else Icons.AutoMirrored.Outlined.VolumeUp,
                                    contentDescription = "Âm thanh",
                                    tint = Color.White
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = BrandRose,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable {
                                        val idx = speeds.indexOfFirst { kotlin.math.abs(it - speed) < 0.05f }
                                        val nextSp = speeds[(idx + 1) % speeds.size]
                                        speed = nextSp
                                        mediaPlayerRef?.let { mp ->
                                            runCatching {
                                                val p = mp.playbackParams
                                                p.speed = nextSp
                                                mp.playbackParams = p
                                            }
                                        }
                                    }
                            ) {
                                Text(
                                    text = "${speed}x",
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
