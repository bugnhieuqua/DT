package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.core.AudioPlayerController

/**
 * Lightweight background audio playback service (+0 MB deps).
 * Stops playback and removes notification immediately when user swipes app from Recents.
 */
class MediaPlaybackService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PREV -> AudioPlayerController.skipPrev()
            ACTION_TOGGLE -> AudioPlayerController.togglePlayPause()
            ACTION_NEXT -> AudioPlayerController.skipNext(fromCompletion = false)
            ACTION_STOP -> {
                AudioPlayerController.stop()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        val state = AudioPlayerController.state.value
        if (!state.hasActiveTrack) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notif,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIFICATION_ID, notif)
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        AudioPlayerController.stop()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        isRunning = false
        super.onDestroy()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Phát nhạc DT Studio", NotificationManager.IMPORTANCE_LOW).apply {
                        setShowBadge(false)
                        enableVibration(false)
                        setSound(null, null)
                    }
                )
            }
        }
    }

    private fun buildNotification(): Notification {
        val state = AudioPlayerController.state.value
        val track = state.currentTrack
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        fun actionPending(action: String, reqCode: Int): PendingIntent =
            PendingIntent.getService(
                this,
                reqCode,
                Intent(this, MediaPlaybackService::class.java).setAction(action),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(track?.title ?: "DT Studio")
            .setContentText(track?.artist ?: if (state.isPlaying) "Đang phát" else "Đã tạm dừng")
            .setContentIntent(openApp)
            .setOngoing(state.isPlaying)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(android.R.drawable.ic_media_previous, "Trước", actionPending(ACTION_PREV, 1))
            .addAction(
                if (state.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (state.isPlaying) "Tạm dừng" else "Phát",
                actionPending(ACTION_TOGGLE, 2)
            )
            .addAction(android.R.drawable.ic_media_next, "Tiếp", actionPending(ACTION_NEXT, 3))
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Đóng", actionPending(ACTION_STOP, 4))
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "dt_media_playback"
        private const val NOTIFICATION_ID = 4102
        const val ACTION_UPDATE = "com.audiodt.app.media.UPDATE"
        const val ACTION_PREV = "com.audiodt.app.media.PREV"
        const val ACTION_TOGGLE = "com.audiodt.app.media.TOGGLE"
        const val ACTION_NEXT = "com.audiodt.app.media.NEXT"
        const val ACTION_STOP = "com.audiodt.app.media.STOP"

        @Volatile
        private var isRunning = false

        fun startOrUpdate(context: Context) {
            val intent = Intent(context, MediaPlaybackService::class.java).setAction(ACTION_UPDATE)
            runCatching { ContextCompat.startForegroundService(context, intent) }
        }

        fun updateIfRunning(context: Context) {
            if (!isRunning) return
            startOrUpdate(context)
        }

        fun stop(context: Context) {
            if (!isRunning) return
            runCatching { context.stopService(Intent(context, MediaPlaybackService::class.java)) }
        }
    }
}
