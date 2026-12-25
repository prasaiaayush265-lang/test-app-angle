package com.example.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.example.AngleDragApplication
import com.example.MainActivity
import com.example.R
import com.example.data.AimOriginMode
import com.example.data.AngleDragConfig
import com.example.data.AngleDragRepository
import com.example.data.RuntimeStatus
import com.example.data.SnapTargetMode
import com.example.data.TargetRange
import com.example.data.VisualMatchState
import com.example.domain.PhotoDragMath
import com.example.domain.PhotoDragVector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

class FloatingOverlayService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var windowManager: WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var pillView: View? = null
    private var pillParams: WindowManager.LayoutParams? = null
    private var pillStatusDot: View? = null
    private var pillTitleText: TextView? = null
    private var pillSubText: TextView? = null
    private var modeChipBtn: TextView? = null

    private var dragPadView: CircleButtonSnapPadView? = null
    private var dragPadParams: WindowManager.LayoutParams? = null

    private var visionOverlayView: VisionReticleOverlayView? = null
    private var visionOverlayParams: WindowManager.LayoutParams? = null

    // 0 = INVIS (invisible circle over button + tap-through), 1 = PASS (100% pass-through), 2 = MOVE (visible ring to position circle)
    private var overlayModeIndex = 0

    private val repository: AngleDragRepository
        get() = (application as AngleDragApplication).repository

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        activeInstance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }

        createNotificationChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        val cfg = repository.config.value
        overlayModeIndex = when {
            cfg.overlayPassThroughMode -> 1
            cfg.overlayInvisibleMode -> 0
            else -> 2
        }

        if (pillView == null) {
            attachOverlays()
            observeState()
        }
        repository.updateOverlayRunning(true)
        return START_STICKY
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachOverlays() {
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        // 1. Non-touchable Vision Reticle Layer (renders up to 80 aim hits, block zones, and primary Head lock)
        val reticleView = VisionReticleOverlayView(this)
        val reticleParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        visionOverlayView = reticleView
        visionOverlayParams = reticleParams
        windowManager.addView(reticleView, reticleParams)

        // 2. Single Custom Circle Button Trigger (Invisible tap-through + skips body directly to Head on swipe)
        val padSizePx = dpToPx(repository.config.value.overlayPadSizeDp)
        val pad = CircleButtonSnapPadView(this).apply {
            onDragCompleted = { vector -> dispatchPhotoDragGesture(vector) }
            onFireAndAimDetected = { rawX, rawY, vector -> dispatchFireAndAimGesture(rawX, rawY, vector) }
            onQuickTapDetected = { rawX, rawY -> dispatchTapThroughPad(rawX, rawY) }
            onPadMoved = { lp ->
                lastCircleCenterPx = (lp.x + lp.width / 2f) to (lp.y + lp.height / 2f)
            }
        }
        val basePadFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        val padLayout = WindowManager.LayoutParams(
            padSizePx,
            padSizePx,
            overlayType,
            if (overlayModeIndex == 1) {
                basePadFlags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            } else {
                basePadFlags
            },
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dpToPx(48f)
            y = dpToPx(240f)
        }
        lastCircleCenterPx = (padLayout.x + padLayout.width / 2f) to (padLayout.y + padLayout.height / 2f)
        pad.attachDragMoveHandler(padLayout, windowManager)
        dragPadView = pad
        dragPadParams = padLayout
        windowManager.addView(pad, padLayout)

        // 3. Minimal Draggable Floating Control Pill
        val pill = buildControlPill()
        val pParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dpToPx(16f)
            y = dpToPx(64f)
        }

        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        pill.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = pParams.x
                    initialY = pParams.y
                    touchX = event.rawX
                    touchY = event.rawY
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).roundToInt()
                    val dy = (event.rawY - touchY).roundToInt()
                    if (abs(dx) > 6 || abs(dy) > 6) {
                        pParams.x = initialX + dx
                        pParams.y = initialY + dy
                        windowManager.updateViewLayout(pill, pParams)
                        true
                    } else false
                }
                else -> false
            }
        }

        pillView = pill
        pillParams = pParams
        windowManager.addView(pill, pParams)
    }

    private fun buildControlPill(): View {
        val bg = GradientDrawable().apply {
            setColor(Color.argb(224, 14, 20, 30))
            cornerRadius = dpToPx(18f).toFloat()
            setStroke(dpToPx(1f), Color.parseColor("#22D3EE"))
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = bg
            setPadding(dpToPx(10f), dpToPx(6f), dpToPx(10f), dpToPx(6f))
        }

        val dot = View(this).apply {
            val size = dpToPx(9f)
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                marginEnd = dpToPx(7f)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#F59E0B"))
            }
        }
        pillStatusDot = dot

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dpToPx(8f)
            }
        }

        val title = TextView(this).apply {
            text = "AI•HEAD"
            setTextColor(Color.parseColor("#F1F5F9"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.MONOSPACE
        }
        pillTitleText = title

        val sub = TextView(this).apply {
            text = "Standby"
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
        }
        pillSubText = sub

        textCol.addView(title)
        textCol.addView(sub)

        val modeBtn = TextView(this).apply {
            text = modeLabel(overlayModeIndex)
            setTextColor(Color.parseColor("#031921"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#22D3EE"))
                cornerRadius = dpToPx(10f).toFloat()
            }
            setPadding(dpToPx(8f), dpToPx(5f), dpToPx(8f), dpToPx(5f))
            setOnClickListener {
                overlayModeIndex = (overlayModeIndex + 1) % 3
                serviceScope.launch {
                    when (overlayModeIndex) {
                        0 -> {
                            repository.setOverlayInvisibleMode(true)
                            repository.setOverlayPassThroughMode(false)
                        }
                        1 -> {
                            repository.setOverlayPassThroughMode(true)
                        }
                        else -> {
                            repository.setOverlayInvisibleMode(false)
                            repository.setOverlayPassThroughMode(false)
                        }
                    }
                }
                applyOverlayModeToPad()
            }
        }
        modeChipBtn = modeBtn

        val closeBtn = TextView(this).apply {
            text = "✕"
            setTextColor(Color.parseColor("#EF4444"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dpToPx(8f), dpToPx(4f), dpToPx(2f), dpToPx(4f))
            setOnClickListener { stopSelf() }
        }

        container.addView(dot)
        container.addView(textCol)
        container.addView(modeBtn)
        container.addView(closeBtn)
        return container
    }

    private fun modeLabel(index: Int): String = when (index) {
        0 -> "INVIS"
        1 -> "PASS"
        else -> "MOVE"
    }

    private fun applyOverlayModeToPad() {
        modeChipBtn?.text = modeLabel(overlayModeIndex)
        val pad = dragPadView ?: return
        val lp = dragPadParams ?: return
        pad.isInvisibleMode = (overlayModeIndex == 0)
        pad.isEditMode = (overlayModeIndex == 2)
        if (overlayModeIndex == 1) {
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            pad.visibility = View.GONE
        } else {
            lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            pad.visibility = View.VISIBLE
        }
        runCatching { windowManager.updateViewLayout(pad, lp) }
        pad.invalidate()
    }

    private fun observeState() {
        serviceScope.launch {
            combine(repository.config, repository.runtime) { cfg, rt -> cfg to rt }
                .collect { (cfg, rt) ->
                    updateHudViews(cfg, rt)
                }
        }
    }

    private fun updateHudViews(cfg: AngleDragConfig, rt: RuntimeStatus) {
        val accOk = rt.isAccessibilityEnabled && AngleDragAccessibilityService.instance != null
        val pkgOk = rt.isPackageMatched || !cfg.strictPackageFilter

        val desiredMode = when {
            cfg.overlayPassThroughMode -> 1
            cfg.overlayInvisibleMode -> 0
            else -> 2
        }
        if (desiredMode != overlayModeIndex) {
            overlayModeIndex = desiredMode
            applyOverlayModeToPad()
        }

        val dotColor = when {
            !accOk -> Color.parseColor("#EF4444")
            rt.aiLastError != null -> Color.parseColor("#F97316")
            rt.isAiCalibrating -> Color.parseColor("#A855F7")
            rt.isVisionTrackingRunning && rt.lastMatchState?.endMatch != null -> Color.parseColor("#22D3EE")
            pkgOk -> Color.parseColor("#10B981")
            else -> Color.parseColor("#F59E0B")
        }
        (pillStatusDot?.background as? GradientDrawable)?.setColor(dotColor)

        val fpsText = if (rt.visionFps > 0) "${rt.visionFps}" else "${rt.displayRefreshHz}"
        val hits = rt.lastMatchState?.allAimHits?.size ?: 0
        pillTitleText?.text = when {
            rt.isVisionTrackingRunning && hits > 1 -> "AI•${hits}OBJ ${fpsText}fps"
            rt.isVisionTrackingRunning && cfg.skipBodyToHead -> "AI•HEAD ${fpsText}fps"
            rt.isVisionTrackingRunning -> "AI•PHOTO ${fpsText}fps"
            else -> "CIRCLE•HEAD"
        }

        pillSubText?.text = when {
            !accOk -> "Enable Accessibility"
            rt.aiLastError != null -> "AI Retry (${cfg.objectBank.count { it.enabled }} obj)"
            overlayModeIndex == 1 -> "Pass-Through ON"
            !pkgOk -> "Standby (${rt.currentForegroundPackage.substringAfterLast('.').ifBlank { "Home" }})"
            rt.lastMatchState?.detectedRange == TargetRange.SCOPED_ZOOM -> "SCOPE ZOOM LOCKED"
            rt.isAiCalibrating -> "AI All-Range Scan"
            rt.currentForegroundPackage.isNotBlank() -> rt.currentForegroundPackage.substringAfterLast('.')
            else -> "1 Circle Ready"
        }

        val minDistDp = if (cfg.longSwipeEnabled) cfg.longSwipeDistanceDp else 0f
        val dm = resources.displayMetrics

        dragPadView?.apply {
            distanceMultiplier = cfg.distanceMultiplier
            minSwipeDistancePx = dpToPx(minDistDp).toFloat()
            littleSwipeThresholdPx = cfg.littleSwipeThresholdPx
            padOpacity = if (overlayModeIndex == 0) 0f else cfg.overlayPadOpacity
            isTargetActive = accOk && pkgOk
            isInvisibleMode = (overlayModeIndex == 0)
            isEditMode = (overlayModeIndex == 2)
            useCircleShape = cfg.circleTriggerShape
            instantSnapEnabled = cfg.instantSnapOnCircleDrag
            snapOnFireTap = cfg.snapOnFireTap
            snapTargetMode = cfg.snapTargetMode
            skipBodyToHead = cfg.skipBodyToHead
            aimOriginMode = cfg.aimOriginMode
            autoScopeZoomAdapt = cfg.autoScopeZoomAdapt
            scopeSensitivityScale = cfg.scopeSensitivityScale
            learnedHeadOffsetXRatio = cfg.learnedHeadOffsetXRatio
            learnedHeadOffsetYRatio = cfg.learnedHeadOffsetYRatio
            fallbackWidthPx = dm.widthPixels
            fallbackHeightPx = dm.heightPixels
            latestMatchState = rt.lastMatchState
            invalidate()
        }

        val lp = dragPadParams
        val pad = dragPadView
        if (lp != null && pad != null) {
            val shouldBlockTouches = (overlayModeIndex == 2) || (overlayModeIndex == 0 && pkgOk && accOk)
            val currentlyNotTouchable = (lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0
            if (!shouldBlockTouches && !currentlyNotTouchable) {
                lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                runCatching { windowManager.updateViewLayout(pad, lp) }
            } else if (shouldBlockTouches && currentlyNotTouchable && overlayModeIndex != 1) {
                lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                runCatching { windowManager.updateViewLayout(pad, lp) }
            }

            val desiredSize = dpToPx(cfg.overlayPadSizeDp)
            if (lp.width != desiredSize || lp.height != desiredSize) {
                lp.width = desiredSize
                lp.height = desiredSize
                runCatching { windowManager.updateViewLayout(pad, lp) }
                lastCircleCenterPx = (lp.x + lp.width / 2f) to (lp.y + lp.height / 2f)
            }
        }

        visionOverlayView?.updateMatch(rt.lastMatchState)
    }

    fun allowTemporaryPassThrough(durationMs: Long) {
        val pad = dragPadView ?: return
        val lp = dragPadParams ?: return
        if ((lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0) {
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            runCatching { windowManager.updateViewLayout(pad, lp) }
            mainHandler.postDelayed({ restorePadTouchability() }, durationMs.coerceIn(20L, 400L))
        }
    }

    private fun dispatchTapThroughPad(rawX: Float, rawY: Float) {
        val acc = AngleDragAccessibilityService.instance ?: return
        val pad = dragPadView
        val lp = dragPadParams
        if (pad != null && lp != null) {
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            runCatching { windowManager.updateViewLayout(pad, lp) }
        }
        mainHandler.postDelayed({
            acc.dispatchTap(rawX, rawY) {
                mainHandler.post { restorePadTouchability() }
            }
            mainHandler.postDelayed({ restorePadTouchability() }, 44L)
        }, 2L)
    }

    private fun dispatchFireAndAimGesture(fireX: Float, fireY: Float, vector: PhotoDragVector) {
        val acc = AngleDragAccessibilityService.instance ?: return
        val cfg = repository.config.value
        val rt = repository.runtime.value
        if (cfg.strictPackageFilter && !repository.isPackageAllowed(rt.currentForegroundPackage)) {
            return
        }

        val pad = dragPadView
        val lp = dragPadParams
        if (pad != null && lp != null) {
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            runCatching { windowManager.updateViewLayout(pad, lp) }
        }

        val summary = "Fire+Aim Head ${cfg.dragDurationMs}ms (${vector.distancePx.roundToInt()}px)"
        mainHandler.postDelayed({
            acc.dispatchFireAndAim(
                fireX = fireX,
                fireY = fireY,
                aimStartX = vector.startX,
                aimStartY = vector.startY,
                aimEndX = vector.targetEndX,
                aimEndY = vector.targetEndY,
                durationMs = cfg.dragDurationMs,
                summary = summary
            ) {
                mainHandler.post { restorePadTouchability() }
            }
            mainHandler.postDelayed({ restorePadTouchability() }, cfg.dragDurationMs + 36L)
        }, 2L)
    }

    private fun dispatchPhotoDragGesture(vector: PhotoDragVector) {
        val acc = AngleDragAccessibilityService.instance ?: return
        val cfg = repository.config.value
        val rt = repository.runtime.value
        if (cfg.strictPackageFilter && !repository.isPackageAllowed(rt.currentForegroundPackage)) {
            return
        }

        val pad = dragPadView
        val lp = dragPadParams
        if (pad != null && lp != null) {
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            runCatching { windowManager.updateViewLayout(pad, lp) }
        }

        val label = if (vector.skippedBodyToHead) "Head Snap (Skip Body)" else "Photo Drag"
        mainHandler.postDelayed({
            acc.dispatchDrag(
                startX = vector.startX,
                startY = vector.startY,
                endX = vector.targetEndX,
                endY = vector.targetEndY,
                durationMs = cfg.dragDurationMs,
                summary = "$label ${cfg.dragDurationMs}ms (${vector.distancePx.roundToInt()}px)"
            ) {
                mainHandler.post { restorePadTouchability() }
            }
            mainHandler.postDelayed({ restorePadTouchability() }, cfg.dragDurationMs + 28L)
        }, 2L)
    }

    private fun restorePadTouchability() {
        if (overlayModeIndex == 1) return
        val cfg = repository.config.value
        val rt = repository.runtime.value
        val pkgOk = rt.isPackageMatched || !cfg.strictPackageFilter
        if (overlayModeIndex == 0 && !pkgOk) return
        val pad = dragPadView ?: return
        val lp = dragPadParams ?: return
        if ((lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0) {
            lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            runCatching { windowManager.updateViewLayout(pad, lp) }
        }
    }

    override fun onDestroy() {
        if (activeInstance === this) activeInstance = null
        lastCircleCenterPx = null
        repository.updateOverlayRunning(false)
        pillView?.let { runCatching { windowManager.removeView(it) } }
        dragPadView?.let { runCatching { windowManager.removeView(it) } }
        visionOverlayView?.let { runCatching { windowManager.removeView(it) } }
        pillView = null
        dragPadView = null
        visionOverlayView = null
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun dpToPx(dp: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, resources.displayMetrics).roundToInt()

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.channel_overlay_name),
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, FloatingOverlayService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher_round)
            .setContentTitle("Photo AI Circle Trigger Active")
            .setContentText("All-range scope & skip-body Head snap ready")
            .setContentIntent(openIntent)
            .addAction(0, "Close Overlay", stopIntent)
            .setOngoing(true)
            .build()
    }

    private class CircleButtonSnapPadView(context: Context) : View(context) {
        var distanceMultiplier: Float = 1.0f
        var minSwipeDistancePx: Float = 0f
        var littleSwipeThresholdPx: Float = 5f
        var padOpacity: Float = 0.0f
        var isTargetActive: Boolean = false
        var isInvisibleMode: Boolean = true
        var isEditMode: Boolean = false
        var useCircleShape: Boolean = true
        var instantSnapEnabled: Boolean = true
        var snapOnFireTap: Boolean = true
        var snapTargetMode: SnapTargetMode = SnapTargetMode.SKIP_BODY_TO_HEAD
        var skipBodyToHead: Boolean = true
        var aimOriginMode: AimOriginMode = AimOriginMode.CIRCLE_BUTTON
        var autoScopeZoomAdapt: Boolean = true
        var scopeSensitivityScale: Float = 0.78f
        var learnedHeadOffsetXRatio: Float = 0f
        var learnedHeadOffsetYRatio: Float = -0.14f
        var fallbackWidthPx: Int = 1080
        var fallbackHeightPx: Int = 2400
        var latestMatchState: VisualMatchState? = null

        var onDragCompleted: ((PhotoDragVector) -> Unit)? = null
        var onFireAndAimDetected: ((Float, Float, PhotoDragVector) -> Unit)? = null
        var onQuickTapDetected: ((Float, Float) -> Unit)? = null
        var onPadMoved: ((WindowManager.LayoutParams) -> Unit)? = null

        private var isDragging = false
        private var hasInstantSnappedThisTouch = false
        private var isMovingPad = false
        private var localDownX = 0f
        private var localDownY = 0f
        private var localCurrX = 0f
        private var localCurrY = 0f
        private var rawDownX = 0f
        private var rawDownY = 0f
        private var rawCurrX = 0f
        private var rawCurrY = 0f

        private var lpRef: WindowManager.LayoutParams? = null
        private var wmRef: WindowManager? = null
        private var moveStartLpX = 0
        private var moveStartLpY = 0
        private var moveStartRawX = 0f
        private var moveStartRawY = 0f

        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3.5f
        }
        private val dragLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 5f
            strokeCap = Paint.Cap.ROUND
            color = Color.parseColor("#10B981")
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F1F5F9")
            textSize = 21f
            typeface = Typeface.MONOSPACE
            textAlign = Paint.Align.CENTER
        }

        fun attachDragMoveHandler(lp: WindowManager.LayoutParams, wm: WindowManager) {
            lpRef = lp
            wmRef = wm
        }

        private fun isInsideCircle(x: Float, y: Float): Boolean {
            if (!useCircleShape) return true
            val cx = width / 2f
            val cy = height / 2f
            val r = min(cx, cy)
            return hypot(x - cx, y - cy) <= r
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastUserTouchMs = System.currentTimeMillis()
                    if (!isInsideCircle(event.x, event.y)) {
                        return false
                    }
                    if (isEditMode) {
                        isMovingPad = true
                        moveStartLpX = lpRef?.x ?: 0
                        moveStartLpY = lpRef?.y ?: 0
                        moveStartRawX = event.rawX
                        moveStartRawY = event.rawY
                        return true
                    }
                    isMovingPad = false
                    isDragging = true
                    hasInstantSnappedThisTouch = false
                    localDownX = event.x
                    localDownY = event.y
                    localCurrX = event.x
                    localCurrY = event.y
                    rawDownX = event.rawX
                    rawDownY = event.rawY
                    rawCurrX = event.rawX
                    rawCurrY = event.rawY
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (isMovingPad) {
                        val lp = lpRef
                        val wm = wmRef
                        if (lp != null && wm != null) {
                            lp.x = moveStartLpX + (event.rawX - moveStartRawX).roundToInt()
                            lp.y = moveStartLpY + (event.rawY - moveStartRawY).roundToInt()
                            runCatching { wm.updateViewLayout(this, lp) }
                            onPadMoved?.invoke(lp)
                        }
                        return true
                    }
                    if (isDragging) {
                        lastUserTouchMs = System.currentTimeMillis()
                        localCurrX = event.x
                        localCurrY = event.y
                        rawCurrX = event.rawX
                        rawCurrY = event.rawY

                        val dist = hypot(rawCurrX - rawDownX, rawCurrY - rawDownY)
                        val triggerPx = littleSwipeThresholdPx.coerceIn(3f, 20f)
                        val hasLiveTarget = latestMatchState?.startMatch != null ||
                            latestMatchState?.endMatch != null ||
                            (latestMatchState?.allAimHits?.isNotEmpty() == true)
                        if (instantSnapEnabled &&
                            snapTargetMode != SnapTargetMode.DIRECT_PASS_THROUGH &&
                            hasLiveTarget &&
                            !hasInstantSnappedThisTouch &&
                            dist >= triggerPx
                        ) {
                            hasInstantSnappedThisTouch = true
                            isDragging = false
                            val vector = PhotoDragMath.computeCirclePhotoDrag(
                                circleDownX = rawDownX,
                                circleDownY = rawDownY,
                                circleCurrX = rawCurrX,
                                circleCurrY = rawCurrY,
                                matchState = latestMatchState,
                                snapMode = snapTargetMode,
                                skipBodyToHead = skipBodyToHead,
                                instantSnapEnabled = true,
                                learnedHeadOffsetXRatio = learnedHeadOffsetXRatio,
                                learnedHeadOffsetYRatio = learnedHeadOffsetYRatio,
                                fallbackFrameWidth = fallbackWidthPx,
                                fallbackFrameHeight = fallbackHeightPx,
                                minDistancePx = minSwipeDistancePx,
                                distanceMultiplier = distanceMultiplier,
                                aimOriginMode = aimOriginMode,
                                autoScopeZoomAdapt = autoScopeZoomAdapt,
                                scopeSensitivityScale = scopeSensitivityScale
                            )
                            onDragCompleted?.invoke(vector)
                            invalidate()
                            return true
                        }

                        if (!isInvisibleMode) invalidate()
                    }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (isMovingPad) {
                        isMovingPad = false
                        return true
                    }
                    if (isDragging) {
                        isDragging = false
                        val triggerPx = littleSwipeThresholdPx.coerceIn(3f, 20f)
                        if (!hasInstantSnappedThisTouch && event.actionMasked == MotionEvent.ACTION_UP) {
                            val dist = hypot(rawCurrX - rawDownX, rawCurrY - rawDownY)
                            val hasLiveTarget = latestMatchState?.startMatch != null ||
                                latestMatchState?.endMatch != null ||
                                (latestMatchState?.allAimHits?.isNotEmpty() == true)
                            if (dist < triggerPx) {
                                if (snapOnFireTap &&
                                    isTargetActive &&
                                    snapTargetMode != SnapTargetMode.DIRECT_PASS_THROUGH &&
                                    hasLiveTarget
                                ) {
                                    val vector = PhotoDragMath.computeCirclePhotoDrag(
                                        circleDownX = rawDownX,
                                        circleDownY = rawDownY,
                                        circleCurrX = rawCurrX,
                                        circleCurrY = rawCurrY,
                                        matchState = latestMatchState,
                                        snapMode = snapTargetMode,
                                        skipBodyToHead = skipBodyToHead,
                                        instantSnapEnabled = true,
                                        learnedHeadOffsetXRatio = learnedHeadOffsetXRatio,
                                        learnedHeadOffsetYRatio = learnedHeadOffsetYRatio,
                                        fallbackFrameWidth = fallbackWidthPx,
                                        fallbackFrameHeight = fallbackHeightPx,
                                        minDistancePx = minSwipeDistancePx,
                                        distanceMultiplier = distanceMultiplier,
                                        aimOriginMode = aimOriginMode,
                                        autoScopeZoomAdapt = autoScopeZoomAdapt,
                                        scopeSensitivityScale = scopeSensitivityScale
                                    )
                                    onFireAndAimDetected?.invoke(rawDownX, rawDownY, vector)
                                } else {
                                    onQuickTapDetected?.invoke(rawDownX, rawDownY)
                                }
                            } else {
                                val vector = PhotoDragMath.computeCirclePhotoDrag(
                                    circleDownX = rawDownX,
                                    circleDownY = rawDownY,
                                    circleCurrX = rawCurrX,
                                    circleCurrY = rawCurrY,
                                    matchState = latestMatchState,
                                    snapMode = snapTargetMode,
                                    skipBodyToHead = skipBodyToHead,
                                    instantSnapEnabled = instantSnapEnabled,
                                    learnedHeadOffsetXRatio = learnedHeadOffsetXRatio,
                                    learnedHeadOffsetYRatio = learnedHeadOffsetYRatio,
                                    fallbackFrameWidth = fallbackWidthPx,
                                    fallbackFrameHeight = fallbackHeightPx,
                                    minDistancePx = minSwipeDistancePx,
                                    distanceMultiplier = distanceMultiplier,
                                    aimOriginMode = aimOriginMode,
                                    autoScopeZoomAdapt = autoScopeZoomAdapt,
                                    scopeSensitivityScale = scopeSensitivityScale
                                )
                                onDragCompleted?.invoke(vector)
                            }
                        }
                        invalidate()
                    }
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (isInvisibleMode && !isEditMode) {
                return
            }

            val w = width.toFloat()
            val h = height.toFloat()
            val cx = w / 2f
            val cy = h / 2f
            val radius = min(cx, cy) - 4f

            val alphaInt = ((if (isEditMode) 0.32f else padOpacity) * 255).roundToInt().coerceIn(28, 190)
            bgPaint.color = Color.argb(alphaInt, 12, 18, 30)
            borderPaint.color = if (isEditMode) {
                Color.parseColor("#F59E0B")
            } else if (isTargetActive) {
                Color.parseColor("#10B981")
            } else {
                Color.parseColor("#22D3EE")
            }

            if (useCircleShape) {
                canvas.drawCircle(cx, cy, radius, bgPaint)
                canvas.drawCircle(cx, cy, radius, borderPaint)
            } else {
                val rect = RectF(4f, 4f, w - 4f, h - 4f)
                canvas.drawRoundRect(rect, 32f, 32f, bgPaint)
                canvas.drawRoundRect(rect, 32f, 32f, borderPaint)
            }

            if (isEditMode) {
                canvas.drawText("1 CIRCLE BUTTON", cx, cy - 8f, textPaint)
                canvas.drawText("TAP INVIS WHEN SET", cx, cy + 20f, textPaint)
            }

            if (isDragging && !isInvisibleMode) {
                canvas.drawLine(localDownX, localDownY, localCurrX, localCurrY, dragLinePaint)
            }
        }
    }

    private class VisionReticleOverlayView(context: Context) : View(context) {
        private var state: VisualMatchState? = null

        private val startPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            color = Color.parseColor("#22D3EE")
        }
        private val endPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4.5f
            color = Color.parseColor("#10B981")
        }
        private val secondaryAimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
            color = Color.parseColor("#34D399")
        }
        private val aiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4.5f
            color = Color.parseColor("#A855F7")
        }
        private val guessPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4f
            color = Color.parseColor("#F59E0B")
            pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
        }
        private val blockedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3.5f
            color = Color.parseColor("#EF4444")
        }
        private val tagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F1F5F9")
            textSize = 21f
            typeface = Typeface.MONOSPACE
        }

        fun updateMatch(newState: VisualMatchState?) {
            state = newState
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val s = state ?: return

            // Draw all blocked zones (Body, Legs, Aside Left/Right, explicit Blocks)
            for (blk in s.allBlockHits) {
                val r = RectF(
                    blk.xPx - blk.widthPx / 2f,
                    blk.yPx - blk.heightPx / 2f,
                    blk.xPx + blk.widthPx / 2f,
                    blk.yPx + blk.heightPx / 2f
                )
                canvas.drawRoundRect(r, 10f, 10f, blockedPaint)
                canvas.drawLine(r.left, r.top, r.right, r.bottom, blockedPaint)
                canvas.drawLine(r.right, r.top, r.left, r.bottom, blockedPaint)
                if (blk.label.isNotBlank()) {
                    canvas.drawText(blk.label.uppercase(), r.left, (r.bottom + 18f).coerceAtMost(height - 8f), tagPaint)
                }
            }

            // Draw secondary multi-object hits (up to 80)
            for (hit in s.allAimHits) {
                val r = RectF(
                    hit.xPx - hit.widthPx / 2f,
                    hit.yPx - hit.heightPx / 2f,
                    hit.xPx + hit.widthPx / 2f,
                    hit.yPx + hit.heightPx / 2f
                )
                canvas.drawRoundRect(r, 10f, 10f, secondaryAimPaint)
            }

            val start = s.startMatch
            if (start != null) {
                val r = RectF(
                    start.xPx - start.widthPx / 2f,
                    start.yPx - start.heightPx / 2f,
                    start.xPx + start.widthPx / 2f,
                    start.yPx + start.heightPx / 2f
                )
                canvas.drawRoundRect(r, 12f, 12f, if (start.isAiLocked) aiPaint else startPaint)
                canvas.drawText("START (SKIP)", r.left, (r.top - 6f).coerceAtLeast(24f), tagPaint)
            }

            val end = s.endMatch
            if (end != null) {
                val r = RectF(
                    end.xPx - end.widthPx / 2f,
                    end.yPx - end.heightPx / 2f,
                    end.xPx + end.widthPx / 2f,
                    end.yPx + end.heightPx / 2f
                )
                val p = when {
                    end.isAiLocked -> aiPaint
                    end.isGuessCorrected -> guessPaint
                    else -> endPaint
                }
                canvas.drawRoundRect(r, 12f, 12f, p)
                val tag = when {
                    end.isAiLocked -> "AI HEAD (${s.detectedRange.label})"
                    end.isGuessCorrected -> "HEAD (AUTO-AIM)"
                    else -> "HEAD LOCK"
                }
                canvas.drawText(tag, r.left, (r.top - 6f).coerceAtLeast(24f), tagPaint)
            }
        }
    }

    companion object {
        const val CHANNEL_ID = "angledrag_overlay_channel"
        const val NOTIFICATION_ID = 4401
        const val ACTION_STOP = "com.example.action.STOP_OVERLAY"

        @Volatile
        private var activeInstance: FloatingOverlayService? = null

        @Volatile
        var lastCircleCenterPx: Pair<Float, Float>? = null

        @Volatile
        var lastUserTouchMs: Long = 0L

        fun temporarilyAllowPassThrough(durationMs: Long) {
            activeInstance?.let { svc ->
                svc.mainHandler.post { svc.allowTemporaryPassThrough(durationMs) }
            }
        }
    }
}
