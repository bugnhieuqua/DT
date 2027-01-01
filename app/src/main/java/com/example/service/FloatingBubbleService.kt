package com.example.service

import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.example.BubblePanelActivity
import com.example.MainActivity
import com.example.NhacApplication
import com.example.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Messenger-style floating DT Studio bubble overlay.
 * - Auto-hides while MainActivity or BubblePanelActivity is visible.
 * - Snaps smoothly to left/right edges on release.
 * - Drag into the bottom '×' target to disable and persist bubbleEnabled = false.
 */
class FloatingBubbleService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var windowManager: WindowManager
    private lateinit var notificationManager: NotificationManager

    private var bubbleView: FrameLayout? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var dismissTargetView: FrameLayout? = null
    private var dismissCircleBg: GradientDrawable? = null
    private var dismissParams: WindowManager.LayoutParams? = null
    private var snapAnimator: ValueAnimator? = null

    private var bubbleSizePx = 0
    private var edgeMarginPx = 0
    private var topSafePx = 0
    private var bottomSafePx = 0
    private var dismissSizePx = 0
    private var dismissBottomOffsetPx = 0
    private var dismissRadiusPx = 0f
    private var touchSlopPx = 0

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WindowManager::class.java)
        notificationManager = getSystemService(NotificationManager::class.java)

        bubbleSizePx = dp(58f)
        edgeMarginPx = dp(10f)
        topSafePx = dp(48f)
        bottomSafePx = dp(64f)
        dismissSizePx = dp(64f)
        dismissBottomOffsetPx = dp(76f)
        dismissRadiusPx = dp(76f).toFloat()
        touchSlopPx = ViewConfiguration.get(this).scaledTouchSlop

        createChannel()
        startForegroundCompat(buildNotification())

        if (!canDrawOverlays(this)) {
            stopSelf()
            return
        }

        setupDismissTarget()
        setupBubbleView()

        val app = application as NhacApplication
        serviceScope.launch {
            app.isBubblePanelVisible.collectLatest { panelVisible ->
                // Stay visible inside MainActivity so user sees the bubble is ON; hide only while BubblePanelActivity shows its docked top bubble
                bubbleView?.visibility = if (panelVisible) View.GONE else View.VISIBLE
                if (panelVisible) hideDismissTarget()
            }
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep the bubble alive in the background when the user swipes DT Studio away from Recents
        super.onTaskRemoved(rootIntent)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_FROM_USER) {
            disableAndStop()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val params = bubbleParams ?: return
        val view = bubbleView ?: return
        val (sw, sh) = screenSize()
        params.x = BubbleMath.snapToEdgeX(params.x, bubbleSizePx, sw, edgeMarginPx)
        params.y = BubbleMath.clampY(params.y, bubbleSizePx, sh, topSafePx, bottomSafePx)
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    override fun onDestroy() {
        snapAnimator?.cancel()
        bubbleView?.let { runCatching { windowManager.removeView(it) } }
        dismissTargetView?.let { runCatching { windowManager.removeView(it) } }
        bubbleView = null
        dismissTargetView = null
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun setupBubbleView() {
        val (sw, sh) = screenSize()
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val prefs = getSharedPreferences("dt_bubble_pos", MODE_PRIVATE)
        val savedRight = prefs.getBoolean("on_right", true)
        val savedYRatio = prefs.getFloat("y_ratio", 0.34f).coerceIn(0.08f, 0.85f)

        val params = WindowManager.LayoutParams(
            bubbleSizePx,
            bubbleSizePx,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = if (savedRight) sw - bubbleSizePx - edgeMarginPx else edgeMarginPx
            y = (sh * savedYRatio).toInt().coerceIn(topSafePx, (sh - bubbleSizePx - bottomSafePx).coerceAtLeast(topSafePx))
        }
        bubbleParams = params

        // Render bubble + soft drop shadow into a single transparent Bitmap (zero WindowManager
        // elevation / surfaceInsets, avoiding opaque black boxes on Android 14-16 / gfxstream).
        val bubbleBitmap = createBubbleBitmap(bubbleSizePx)
        val container = FrameLayout(this).apply {
            contentDescription = "DT Studio bong bóng"
            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            val img = ImageView(context).apply {
                setImageBitmap(bubbleBitmap)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            addView(img, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }

        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var isDragging = false
        var insideDismiss = false

        container.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    snapAnimator?.cancel()
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    isDragging = false
                    insideDismiss = false
                    v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(90L).start()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!isDragging && (abs(dx) > touchSlopPx || abs(dy) > touchSlopPx)) {
                        isDragging = true
                        showDismissTarget()
                    }
                    if (isDragging) {
                        val (curSw, curSh) = screenSize()
                        params.x = (startX + dx.toInt()).coerceIn(-bubbleSizePx / 3, curSw - (bubbleSizePx * 2) / 3)
                        params.y = BubbleMath.clampY(startY + dy.toInt(), bubbleSizePx, curSh, topSafePx / 2, dp(16f))
                        runCatching { windowManager.updateViewLayout(container, params) }

                        val cx = params.x + bubbleSizePx / 2f
                        val cy = params.y + bubbleSizePx / 2f
                        val nowInside = BubbleMath.isInsideDismissZone(
                            bubbleCenterX = cx,
                            bubbleCenterY = cy,
                            screenWidthPx = curSw,
                            screenHeightPx = curSh,
                            bottomMarginPx = dismissBottomOffsetPx + dismissSizePx / 2,
                            zoneRadiusPx = dismissRadiusPx
                        )
                        if (nowInside != insideDismiss) {
                            insideDismiss = nowInside
                            updateDismissHighlight(nowInside)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(120L).start()
                    if (isDragging) {
                        hideDismissTarget()
                        if (insideDismiss) {
                            disableAndStop()
                        } else {
                            snapToNearestEdge()
                        }
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        v.performClick()
                        openFloatingPanel()
                    }
                    true
                }
                else -> false
            }
        }

        val app = application as NhacApplication
        container.visibility = if (app.isBubblePanelVisible.value) View.GONE else View.VISIBLE
        bubbleView = container
        runCatching { windowManager.addView(container, params) }
    }

    private fun setupDismissTarget() {
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val params = WindowManager.LayoutParams(
            dismissSizePx,
            dismissSizePx,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dismissBottomOffsetPx
        }
        dismissParams = params

        val circle = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor("#B3111113"))
            setStroke(dp(2f), Color.parseColor("#CCFFFFFF"))
        }
        dismissCircleBg = circle

        val target = FrameLayout(this).apply {
            background = circle
            visibility = View.GONE
            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            val label = TextView(context).apply {
                text = "×"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
            }
            addView(label, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        dismissTargetView = target
        runCatching { windowManager.addView(target, params) }
    }

    private fun showDismissTarget() {
        dismissTargetView?.apply {
            alpha = 0f
            scaleX = 0.7f
            scaleY = 0.7f
            visibility = View.VISIBLE
            animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(150L).start()
        }
    }

    private fun hideDismissTarget() {
        updateDismissHighlight(false)
        dismissTargetView?.visibility = View.GONE
    }

    private fun updateDismissHighlight(active: Boolean) {
        dismissCircleBg?.setColor(
            if (active) Color.parseColor("#E11D48") else Color.parseColor("#B3111113")
        )
        val scale = if (active) 1.18f else 1f
        dismissTargetView?.animate()?.scaleX(scale)?.scaleY(scale)?.setDuration(120L)?.start()
    }

    private fun snapToNearestEdge() {
        val params = bubbleParams ?: return
        val view = bubbleView ?: return
        val (sw, sh) = screenSize()
        val targetX = BubbleMath.snapToEdgeX(params.x, bubbleSizePx, sw, edgeMarginPx)
        val targetY = BubbleMath.clampY(params.y, bubbleSizePx, sh, topSafePx, bottomSafePx)
        getSharedPreferences("dt_bubble_pos", MODE_PRIVATE).edit()
            .putBoolean("on_right", targetX > sw / 2)
            .putFloat("y_ratio", (targetY.toFloat() / sh.coerceAtLeast(1)).coerceIn(0.08f, 0.85f))
            .apply()
        val fromX = params.x
        val fromY = params.y
        snapAnimator?.cancel()
        snapAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 200L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                params.x = (fromX + (targetX - fromX) * f).toInt()
                params.y = (fromY + (targetY - fromY) * f).toInt()
                runCatching { windowManager.updateViewLayout(view, params) }
            }
            start()
        }
    }

    private fun openFloatingPanel() {
        val intent = Intent(this, BubblePanelActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        startActivity(intent)
    }

    private fun disableAndStop() {
        val repo = (application as NhacApplication).preferencesRepository
        CoroutineScope(Dispatchers.IO).launch {
            runCatching { repo.setBubbleEnabled(false) }
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createBubbleBitmap(sizePx: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val shadowPad = dp(4f).toFloat()
        val cx = sizePx / 2f
        val cy = sizePx / 2f - dp(1f).toFloat()
        val r = (sizePx / 2f) - shadowPad

        // Soft drop shadow drawn first (avoids shader+shadow quirks on older Skia/API 24+)
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E11D48")
            setShadowLayer(dp(3.5f).toFloat(), 0f, dp(1.5f).toFloat(), Color.argb(100, 0, 0, 0))
        }
        canvas.drawCircle(cx, cy, r, shadowPaint)

        // Berry Rose - Coral Pink linear gradient matching the app header
        val gradientPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                cx - r, cy - r, cx + r, cy + r,
                Color.parseColor("#E11D48"),
                Color.parseColor("#FB7185"),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, r, gradientPaint)

        // Subtle translucent white rim so the bubble reads cleanly over any wallpaper
        val strokeW = dp(1.5f).toFloat()
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokeW
            color = Color.argb(120, 255, 255, 255)
        }
        canvas.drawCircle(cx, cy, r - strokeW / 2f, ringPaint)

        // Centered 3D DT monogram
        val rawLogo = BitmapFactory.decodeResource(resources, R.drawable.ic_dtstudio_logo_3d)
        if (rawLogo != null) {
            val targetW = (r * 1.44f)
            val ratio = rawLogo.height.toFloat() / rawLogo.width.coerceAtLeast(1).toFloat()
            val targetH = targetW * ratio
            val dst = RectF(cx - targetW / 2f, cy - targetH / 2f, cx + targetW / 2f, cy + targetH / 2f)
            canvas.drawBitmap(rawLogo, null, dst, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            rawLogo.recycle()
        }
        return bmp
    }

    private fun screenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = windowManager.currentWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val dm = resources.displayMetrics
            dm.widthPixels to dm.heightPixels
        }
    }

    private fun dp(value: Float): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics
    ).toInt()

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notificationManager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Bong bóng DT Studio", NotificationManager.IMPORTANCE_MIN).apply {
                    description = "Giữ bong bóng truy cập nhanh DT Studio hoạt động"
                    setShowBadge(false)
                }
            )
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, FloatingBubbleService::class.java).apply { action = ACTION_STOP_FROM_USER },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("Bong bóng DT Studio đang bật")
            .setContentText("Chạm bong bóng nổi để mở nhanh cửa sổ DT Studio")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openIntent)
            .addAction(0, "Tắt bong bóng", stopIntent)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "dtstudio_bubble_channel"
        private const val NOTIFICATION_ID = 3011
        private const val ACTION_STOP_FROM_USER = "com.example.action.STOP_BUBBLE"

        fun canDrawOverlays(context: Context): Boolean {
            return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)
        }

        fun start(context: Context) {
            if (!canDrawOverlays(context)) return
            val intent = Intent(context, FloatingBubbleService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FloatingBubbleService::class.java))
        }
    }
}
