package com.example.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.Surface
import androidx.core.app.NotificationCompat
import com.example.AngleDragApplication
import com.example.MainActivity
import com.example.R
import com.example.data.AimOriginMode
import com.example.data.AngleDragRepository
import com.example.data.TargetRange
import com.example.data.VisualMatchState
import com.example.domain.AiTrackingEngine
import com.example.domain.LiveTargetTracker
import com.example.domain.PhotoDragMath
import com.example.domain.TemplateMatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private const val TAG = "ScreenTrackingService"

class ScreenTrackingService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var aiContinuousJob: Job? = null

    private var frameThread: HandlerThread? = null
    private var frameHandler: Handler? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    private val isProcessingFrame = AtomicBoolean(false)
    private val aiWantsFrame = AtomicBoolean(true)

    @Volatile
    private var lastFrameProcessMs: Long = 0L

    @Volatile
    private var minFrameIntervalMs: Long = 8L

    @Volatile
    private var lastTriggerMs: Long = 0L

    @Volatile
    private var lastSavedRatioMs: Long = 0L

    @Volatile
    private var fpsWindowStartMs: Long = 0L
    private var fpsCounter: Int = 0

    private val liveTracker = LiveTargetTracker()

    @Volatile
    private var latestAiMatch: VisualMatchState? = null

    @Volatile
    private var latestScreenFrameForAi: Bitmap? = null
    private val aiFrameLock = Any()

    @Volatile
    private var currentDisplayW: Int = 1080

    @Volatile
    private var currentDisplayH: Int = 2400

    @Volatile
    private var currentDensityDpi: Int = 320

    @Volatile
    private var currentRotation: Int = Surface.ROTATION_0

    @Volatile
    private var liveAiHeadPatch: Bitmap? = null

    @Volatile
    private var liveAiBodyPatch: Bitmap? = null
    private val aiPatchLock = Any()

    @Volatile
    private var lastHintStart: Pair<Float, Float>? = null

    @Volatile
    private var lastHintEnd: Pair<Float, Float>? = null

    private val repository: AngleDragRepository
        get() = (application as AngleDragApplication).repository

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopTracking()
            stopSelf()
            return START_NOT_STICKY
        }

        createNotificationChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val dataIntent: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_DATA_INTENT, Intent::class.java)
        } else {
            intent?.getParcelableExtra(EXTRA_DATA_INTENT)
        }

        if (resultCode != Activity.RESULT_OK || dataIntent == null) {
            stopTracking()
            stopSelf()
            return START_NOT_STICKY
        }

        startProjectionAndLoop(resultCode, dataIntent)
        return START_REDELIVER_INTENT
    }

    private fun acquireWakeLock() {
        runCatching {
            val pm = getSystemService(PowerManager::class.java)
            if (wakeLock == null) {
                wakeLock = pm?.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "PhotoAiDrag::ContinuousAiVisionLock"
                )?.apply {
                    setReferenceCounted(false)
                }
            }
            if (wakeLock?.isHeld == false) {
                wakeLock?.acquire(12 * 60 * 60 * 1000L)
            }
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
    }

    private fun startProjectionAndLoop(resultCode: Int, dataIntent: Intent) {
        stopTracking()
        acquireWakeLock()
        liveTracker.reset()
        latestAiMatch = null
        lastHintStart = null
        lastHintEnd = null
        fpsWindowStartMs = SystemClock.elapsedRealtime()
        fpsCounter = 0

        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = mpm.getMediaProjection(resultCode, dataIntent)
        if (projection == null) {
            stopTracking()
            stopSelf()
            return
        }
        mediaProjection = projection

        val mainHandler = Handler(Looper.getMainLooper())
        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stopTracking()
                stopSelf()
            }
        }, mainHandler)

        val dm = getSystemService(DisplayManager::class.java)
        val defaultDisplay = dm?.getDisplay(Display.DEFAULT_DISPLAY)
        val (width, height, densityDpi, rot) = resolveDisplayGeometry(defaultDisplay)
        currentDisplayW = width
        currentDisplayH = height
        currentDensityDpi = densityDpi
        currentRotation = rot

        val cfg = repository.config.value
        liveTracker.seedPortableRatio(
            frameWidth = width,
            frameHeight = height,
            offsetXRatio = cfg.learnedHeadOffsetXRatio,
            offsetYRatio = cfg.learnedHeadOffsetYRatio
        )

        val refreshHz = (defaultDisplay?.mode?.refreshRate ?: 120f).roundToInt().coerceIn(60, 240)
        repository.updateDisplayRefreshHz(refreshHz)
        minFrameIntervalMs = 4L // Fast ASF 240 FPS frame processing

        val ht = HandlerThread("PhotoAiDragFrameThread", Process.THREAD_PRIORITY_URGENT_DISPLAY).apply {
            start()
        }
        frameThread = ht
        val fHandler = Handler(ht.looper)
        frameHandler = fHandler

        val reader = createFrameReader(width, height, fHandler)
        imageReader = reader

        virtualDisplay = projection.createVirtualDisplay(
            "PhotoAiDragVision",
            width,
            height,
            densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            fHandler
        )

        repository.updateVisionRunning(true)

        // Continuous, ultra-fast non-sleeping AI whole-screen loop (Fast ASF)
        aiContinuousJob = serviceScope.launch(Dispatchers.IO) {
            while (isActive) {
                aiWantsFrame.set(true)
                runContinuousAiWholeScreenScan(densityDpi)
                delay(8L) // Blazing fast back-to-back AI scan loop
            }
        }
    }

    private suspend fun runContinuousAiWholeScreenScan(densityDpi: Int) {
        val cfg = repository.config.value
        val runtime = repository.runtime.value
        if (!cfg.aiSemanticTrackingEnabled) {
            delay(200L)
            return
        }
        val activePkg = runtime.currentForegroundPackage.ifBlank {
            runCatching { AngleDragAccessibilityService.instance?.rootInActiveWindow?.packageName?.toString() }.getOrNull().orEmpty()
        }
        if (cfg.strictPackageFilter && !repository.isPackageAllowed(activePkg)) {
            delay(120L)
            return
        }

        val frameCopy = synchronized(aiFrameLock) {
            val src = latestScreenFrameForAi
            if (src != null && !src.isRecycled) {
                src.copy(Bitmap.Config.ARGB_8888, false)
            } else null
        } ?: run {
            delay(45L)
            return
        }

        repository.updateAiCalibrating(true)
        val startElapsed = SystemClock.elapsedRealtime()
        try {
            val displayW = currentDisplayW.coerceAtLeast(frameCopy.width)
            val displayH = currentDisplayH.coerceAtLeast(frameCopy.height)
            val nearRadiusPx = cfg.nearMeRadiusDp * (densityDpi / 160f)
            val savedCues = cfg.savedAiProfile?.let { p ->
                "${cfg.aiTrackPrompt}. Shape cues: ${p.skinInvariantCues}"
            } ?: cfg.aiTrackPrompt

            val rawAiResult = AiTrackingEngine.locateTargetsOnWholeScreen(
                screenFrame = frameCopy,
                startReference = repository.startTemplateBitmap.value,
                endReference = repository.endTemplateBitmap.value,
                trackPrompt = savedCues,
                blockPrompt = cfg.aiBlockPrompt,
                customAiDirective = cfg.customAiDirective,
                activeRange = cfg.activeRange,
                autoScopeZoomAdapt = cfg.autoScopeZoomAdapt,
                objectBank = cfg.objectBank,
                objectBitmaps = repository.objectBankBitmaps.value,
                enforceEndAboveStart = cfg.enforceEndAboveStart,
                blockBodyAndLegsAlways = cfg.blockBodyAndLegsAlways,
                blockAllRegionsAsideTarget = cfg.blockAllRegionsAsideTarget,
                nearMeRadiusPx = nearRadiusPx * (frameCopy.width.toFloat() / displayW.toFloat())
            )
            val latency = (SystemClock.elapsedRealtime() - startElapsed).coerceAtLeast(1L)
            repository.recordAiScanTelemetry(latencyMs = latency, error = null)

            // Crop live Head & Body patches in frameCopy coords BEFORE scaling to full display coords
            // so 60/120 FPS TemplateMatcher follows moving/jumping/crouching characters between AI scans
            val rawHead = rawAiResult.endMatch
            val rawBody = rawAiResult.startMatch
            synchronized(aiPatchLock) {
                liveAiHeadPatch = rawHead?.let { cropLivePatch(frameCopy, it.xPx, it.yPx, it.widthPx) }
                liveAiBodyPatch = rawBody?.let { cropLivePatch(frameCopy, it.xPx, it.yPx, it.widthPx) }
            }

            // CRITICAL: Scale AI normalized results from compact snap size back to full display pixels!
            val aiResult = scaleMatchStateToDisplay(rawAiResult, displayW, displayH, nearRadiusPx)
            latestAiMatch = aiResult
            aiResult.startMatch?.let { lastHintStart = it.xPx to it.yPx }
            aiResult.endMatch?.let { lastHintEnd = it.xPx to it.yPx }

            repository.updateVisualMatch(aiResult)
            val s = aiResult.startMatch
            val e = aiResult.endMatch
            if (s != null && e != null && aiResult.frameWidth > 0 && aiResult.frameHeight > 0) {
                val nowMs = SystemClock.elapsedRealtime()
                if (nowMs - lastSavedRatioMs > 2500L) {
                    lastSavedRatioMs = nowMs
                    repository.updateLearnedHeadOffsetRatio(
                        dxRatio = (e.xPx - s.xPx) / aiResult.frameWidth.toFloat(),
                        dyRatio = (e.yPx - s.yPx) / aiResult.frameHeight.toFloat()
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "AI continuous scan error", e)
            repository.recordAiScanTelemetry(
                latencyMs = 0L,
                error = e.localizedMessage ?: "AI scan error"
            )
            delay(250L)
        } finally {
            frameCopy.recycle()
            repository.updateAiCalibrating(false)
        }
    }

    private data class DisplayGeom(val width: Int, val height: Int, val densityDpi: Int, val rotation: Int)

    private fun resolveDisplayGeometry(display: Display?): DisplayGeom {
        val metrics = resources.displayMetrics
        val density = metrics.densityDpi.coerceAtLeast(160)
        if (display != null) {
            val mode = display.mode
            val rot = display.rotation
            val pw = mode.physicalWidth.coerceAtLeast(360)
            val ph = mode.physicalHeight.coerceAtLeast(360)
            val isLandscape = (rot == Surface.ROTATION_90 || rot == Surface.ROTATION_270)
            val w = if (isLandscape) maxOf(pw, ph) else minOf(pw, ph)
            val h = if (isLandscape) minOf(pw, ph) else maxOf(pw, ph)
            return DisplayGeom(w, h, density, rot)
        }
        return DisplayGeom(
            metrics.widthPixels.coerceAtLeast(360),
            metrics.heightPixels.coerceAtLeast(360),
            density,
            Surface.ROTATION_0
        )
    }

    private fun createFrameReader(width: Int, height: Int, handler: Handler): ImageReader {
        return ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3).apply {
            setOnImageAvailableListener({ r ->
                val nowMs = SystemClock.elapsedRealtime()
                if (nowMs - lastFrameProcessMs < minFrameIntervalMs) {
                    runCatching { r.acquireLatestImage()?.close() }
                    return@setOnImageAvailableListener
                }
                if (!isProcessingFrame.compareAndSet(false, true)) {
                    runCatching { r.acquireLatestImage()?.close() }
                    return@setOnImageAvailableListener
                }
                lastFrameProcessMs = nowMs
                try {
                    checkAndHandleRotationChange()
                    processLatestImage(r, currentDisplayW, currentDisplayH, currentDensityDpi)
                } finally {
                    isProcessingFrame.set(false)
                }
            }, handler)
        }
    }

    private fun checkAndHandleRotationChange() {
        val dm = getSystemService(DisplayManager::class.java) ?: return
        val display = dm.getDisplay(Display.DEFAULT_DISPLAY) ?: return
        val geom = resolveDisplayGeometry(display)
        if (geom.width != currentDisplayW || geom.height != currentDisplayH || geom.rotation != currentRotation) {
            currentDisplayW = geom.width
            currentDisplayH = geom.height
            currentDensityDpi = geom.densityDpi
            currentRotation = geom.rotation
            val handler = frameHandler ?: return
            val vd = virtualDisplay ?: return
            val oldReader = imageReader
            val newReader = createFrameReader(geom.width, geom.height, handler)
            imageReader = newReader
            vd.setSurface(newReader.surface)
            vd.resize(geom.width, geom.height, geom.densityDpi)
            oldReader?.setOnImageAvailableListener(null, null)
            oldReader?.close()
            liveTracker.reset()
            lastHintStart = null
            lastHintEnd = null
            synchronized(aiPatchLock) {
                liveAiHeadPatch = null
                liveAiBodyPatch = null
            }
        }
    }

    private fun processLatestImage(reader: ImageReader, screenW: Int, screenH: Int, densityDpi: Int) {
        val cfg = repository.config.value
        val runtime = repository.runtime.value
        val startBmp = repository.startTemplateBitmap.value
        val endBmp = repository.endTemplateBitmap.value
        val blockBmp = repository.blockTemplateBitmap.value
        val objBitmaps = repository.objectBankBitmaps.value

        val image = runCatching { reader.acquireLatestImage() }.getOrNull() ?: return

        val activePkg = runtime.currentForegroundPackage.ifBlank {
            runCatching { AngleDragAccessibilityService.instance?.rootInActiveWindow?.packageName?.toString() }.getOrNull().orEmpty()
        }
        if (cfg.strictPackageFilter && !repository.isPackageAllowed(activePkg)) {
            image.close()
            return
        }

        var frameBmp: Bitmap? = null
        try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * screenW
            val paddedWidth = screenW + rowPadding / pixelStride

            val rawBmp = Bitmap.createBitmap(paddedWidth, screenH, Bitmap.Config.ARGB_8888)
            rawBmp.copyPixelsFromBuffer(buffer)
            frameBmp = if (paddedWidth != screenW) {
                Bitmap.createBitmap(rawBmp, 0, 0, screenW, screenH).also { rawBmp.recycle() }
            } else {
                rawBmp
            }
        } catch (_: Throwable) {
            frameBmp?.recycle()
            frameBmp = null
        } finally {
            image.close()
        }

        val bmp = frameBmp ?: return
        try {
            fpsCounter++
            val elapsedNow = SystemClock.elapsedRealtime()
            val fpsDelta = elapsedNow - fpsWindowStartMs
            if (fpsDelta >= 1000L) {
                val measuredFps = ((fpsCounter * 1000f) / fpsDelta.toFloat()).roundToInt()
                repository.updateVisionFps(measuredFps)
                fpsCounter = 0
                fpsWindowStartMs = elapsedNow
            }

            if (cfg.aiSemanticTrackingEnabled && aiWantsFrame.compareAndSet(true, false)) {
                val targetAiSide = when (cfg.activeRange) {
                    TargetRange.LONG_RANGE, TargetRange.SCOPED_ZOOM, TargetRange.ALL_RANGES -> 960
                    else -> 800
                }
                val maxSide = maxOf(bmp.width, bmp.height)
                val snap = if (maxSide > targetAiSide) {
                    val s = targetAiSide.toFloat() / maxSide.toFloat()
                    Bitmap.createScaledBitmap(
                        bmp,
                        (bmp.width * s).roundToInt().coerceAtLeast(32),
                        (bmp.height * s).roundToInt().coerceAtLeast(32),
                        true
                    )
                } else {
                    bmp.copy(Bitmap.Config.ARGB_8888, false)
                }
                synchronized(aiFrameLock) {
                    latestScreenFrameForAi?.recycle()
                    latestScreenFrameForAi = snap
                }
            }

            val nearRadiusPx = cfg.nearMeRadiusDp * (densityDpi / 160f)
            val densityScale = densityDpi / 160f
            val minLongSwipePx = if (cfg.longSwipeEnabled) cfg.longSwipeDistanceDp * densityScale else 0f
            val hasBankVisuals = cfg.objectBank.any { it.enabled && objBitmaps[it.id] != null }
            val aiRecent = latestAiMatch?.takeIf {
                System.currentTimeMillis() - it.timestampMs < 2600L &&
                    (it.startMatch != null || it.endMatch != null || it.allAimHits.isNotEmpty())
            }
            val (liveHeadTpl, liveBodyTpl) = if (aiRecent != null) {
                synchronized(aiPatchLock) { liveAiHeadPatch to liveAiBodyPatch }
            } else {
                null to null
            }

            val effectiveStartTpl = liveBodyTpl ?: startBmp
            val effectiveEndTpl = liveHeadTpl ?: endBmp

            val refined: VisualMatchState = if ((effectiveStartTpl != null && effectiveEndTpl != null) || effectiveEndTpl != null || hasBankVisuals) {
                val rawMatch = TemplateMatcher.matchWithExclusions(
                    frameBitmap = bmp,
                    startTemplate = effectiveStartTpl,
                    endTemplate = effectiveEndTpl,
                    blockTemplate = blockBmp,
                    objectBank = cfg.objectBank,
                    objectBitmaps = objBitmaps,
                    activeRange = cfg.activeRange,
                    threshold = if (liveHeadTpl != null) (cfg.visionMatchThreshold - 0.08f).coerceAtLeast(0.42f) else cfg.visionMatchThreshold,
                    nearMeRadiusPx = nearRadiusPx,
                    enforceEndAboveStart = cfg.enforceEndAboveStart,
                    blockLowerZoneRatio = cfg.blockLowerZoneRatio,
                    blockBodyAndLegsAlways = cfg.blockBodyAndLegsAlways,
                    blockAllRegionsAsideTarget = cfg.blockAllRegionsAsideTarget,
                    skinInvariantMode = cfg.bypassAllSkins,
                    hintStartPx = lastHintStart,
                    hintEndPx = lastHintEnd
                )

                val merged = if (aiRecent != null) {
                    val combinedAims = (rawMatch.allAimHits + aiRecent.allAimHits).distinctBy {
                        "${(it.xPx / 18f).roundToInt()}_${(it.yPx / 18f).roundToInt()}"
                    }
                    val combinedBlocks = (rawMatch.allBlockHits + aiRecent.allBlockHits).distinctBy {
                        "${(it.xPx / 18f).roundToInt()}_${(it.yPx / 18f).roundToInt()}"
                    }
                    // When live AI patch tracked the Head at 60 FPS, keep its real-time position; otherwise keep AI Head lock
                    val chosenEnd = rawMatch.endMatch?.copy(
                        isAiLocked = liveHeadTpl != null,
                        label = if (liveHeadTpl != null) "AI•60FPS Head" else rawMatch.endMatch.label
                    ) ?: aiRecent.endMatch
                    rawMatch.copy(
                        startMatch = rawMatch.startMatch ?: aiRecent.startMatch,
                        endMatch = chosenEnd,
                        blockedMatch = rawMatch.blockedMatch ?: aiRecent.blockedMatch,
                        allAimHits = combinedAims,
                        allBlockHits = combinedBlocks,
                        activeObjectCount = maxOf(rawMatch.activeObjectCount, aiRecent.activeObjectCount),
                        detectedRange = if (cfg.activeRange == TargetRange.ALL_RANGES) aiRecent.detectedRange else cfg.activeRange,
                        aiStatusNote = aiRecent.aiStatusNote
                    )
                } else {
                    rawMatch
                }

                liveTracker.refine(
                    raw = merged,
                    enableGuessCorrection = cfg.enableGuessCorrection,
                    enforceEndAboveStart = cfg.enforceEndAboveStart,
                    nearMeRadiusPx = nearRadiusPx
                )
            } else {
                val baseAi = aiRecent ?: latestAiMatch ?: VisualMatchState(
                    activeObjectCount = cfg.objectBank.count { it.enabled },
                    detectedRange = cfg.activeRange,
                    frameWidth = screenW,
                    frameHeight = screenH,
                    timestampMs = System.currentTimeMillis()
                )
                liveTracker.refine(
                    raw = baseAi,
                    enableGuessCorrection = cfg.enableGuessCorrection,
                    enforceEndAboveStart = cfg.enforceEndAboveStart,
                    nearMeRadiusPx = nearRadiusPx
                )
            }

            if (refined.startMatch != null) lastHintStart = refined.startMatch.xPx to refined.startMatch.yPx
            if (refined.endMatch != null) lastHintEnd = refined.endMatch.xPx to refined.endMatch.yPx
            repository.updateVisualMatch(refined)

            val startPt = refined.startMatch
            val endPt = refined.endMatch
            val now = System.currentTimeMillis()
            // CRITICAL: Bypass user manual drag (if user dragged on leg/body, AI overrides and snaps straight to Head)
            val forceOverrideUserDrag = true
            if (cfg.autoTriggerOnMatch &&
                endPt != null &&
                (forceOverrideUserDrag || refined.isNearMe || endPt.isAiLocked || startPt == null) &&
                (now - lastTriggerMs) >= 0L
            ) {
                val acc = AngleDragAccessibilityService.instance ?: return

                val circleCenter = FloatingOverlayService.lastCircleCenterPx
                val originX: Float
                val originY: Float
                when (cfg.aimOriginMode) {
                    AimOriginMode.SCREEN_CROSSHAIR -> {
                        originX = screenW / 2f
                        originY = screenH / 2f
                    }
                    AimOriginMode.BODY_START -> {
                        originX = startPt?.xPx ?: (screenW / 2f)
                        originY = startPt?.yPx ?: (screenH * 0.70f)
                    }
                    AimOriginMode.CIRCLE_BUTTON -> {
                        originX = circleCenter?.first ?: (screenW / 2f)
                        originY = circleCenter?.second ?: (screenH * 0.70f)
                    }
                }

                val errDist = kotlin.math.hypot(endPt.xPx - originX, endPt.yPx - originY)
                // Continuous aggressive uncompromised head locking regardless of user/enemy position
                val deadzone = 0f
                if (errDist >= deadzone) {
                    lastTriggerMs = now
                    val damping = 1.0f
                    val vector = PhotoDragMath.computeDirectDrag(
                        startX = originX,
                        startY = originY,
                        endX = endPt.xPx,
                        endY = endPt.yPx,
                        distanceMultiplier = cfg.distanceMultiplier * damping,
                        minDistancePx = minLongSwipePx,
                        skippedBodyToHead = cfg.skipBodyToHead,
                        detectedRange = refined.detectedRange,
                        autoScopeZoomAdapt = cfg.autoScopeZoomAdapt,
                        scopeSensitivityScale = cfg.scopeSensitivityScale,
                        antiRecoilPx = 16f
                    )

                    FloatingOverlayService.temporarilyAllowPassThrough(cfg.dragDurationMs + 28L)

                    val tag = when {
                        endPt.isAiLocked -> "Crosshair AI Head (${refined.detectedRange.name})"
                        endPt.isGuessCorrected -> "Auto-Aim Guess"
                        else -> "Photo Aim"
                    }
                    acc.dispatchDrag(
                        startX = vector.startX,
                        startY = vector.startY,
                        endX = vector.targetEndX,
                        endY = vector.targetEndY,
                        durationMs = cfg.dragDurationMs,
                        summary = "$tag ${cfg.dragDurationMs}ms (${vector.distancePx.roundToInt()}px)"
                    )
                }
            }
        } finally {
            bmp.recycle()
        }
    }

    private fun cropLivePatch(frame: Bitmap, cx: Float, cy: Float, boxPx: Float): Bitmap? {
        if (frame.isRecycled || frame.width < 24 || frame.height < 24) return null
        val size = boxPx.roundToInt().coerceIn(24, minOf(frame.width, frame.height) / 2)
        val left = (cx - size / 2f).roundToInt().coerceIn(0, frame.width - size)
        val top = (cy - size / 2f).roundToInt().coerceIn(0, frame.height - size)
        return runCatching { Bitmap.createBitmap(frame, left, top, size, size) }.getOrNull()
    }

    private fun scaleMatchStateToDisplay(
        state: VisualMatchState,
        displayW: Int,
        displayH: Int,
        nearMeRadiusPx: Float
    ): VisualMatchState {
        val srcW = state.frameWidth.coerceAtLeast(1)
        val srcH = state.frameHeight.coerceAtLeast(1)
        if (srcW == displayW && srcH == displayH) return state
        val sx = displayW.toFloat() / srcW.toFloat()
        val sy = displayH.toFloat() / srcH.toFloat()
        fun com.example.data.MatchedPoint.scaled() = copy(
            xPx = xPx * sx,
            yPx = yPx * sy,
            widthPx = widthPx * sx,
            heightPx = heightPx * sy
        )
        val scaledStart = state.startMatch?.scaled()
        val scaledEnd = state.endMatch?.scaled()
        val scaledBlocked = state.blockedMatch?.scaled()
        val scaledAims = state.allAimHits.map { it.scaled() }
        val scaledBlocks = state.allBlockHits.map { it.scaled() }
        val distBetween = if (scaledStart != null && scaledEnd != null) {
            kotlin.math.hypot(scaledEnd.xPx - scaledStart.xPx, scaledEnd.yPx - scaledStart.yPx)
        } else 0f
        val dcx = displayW / 2f
        val dcy = displayH / 2f
        val isNear = if (scaledEnd != null) {
            val dEnd = kotlin.math.hypot(scaledEnd.xPx - dcx, scaledEnd.yPx - dcy)
            val dStart = scaledStart?.let { kotlin.math.hypot(it.xPx - dcx, it.yPx - dcy) } ?: Float.MAX_VALUE
            minOf(dStart, dEnd) <= nearMeRadiusPx || (scaledStart != null && distBetween <= nearMeRadiusPx * 1.4f)
        } else false

        return state.copy(
            startMatch = scaledStart,
            endMatch = scaledEnd,
            blockedMatch = scaledBlocked,
            allAimHits = scaledAims,
            allBlockHits = scaledBlocks,
            distanceBetweenPx = distBetween,
            isNearMe = isNear,
            frameWidth = displayW,
            frameHeight = displayH
        )
    }

    private fun stopTracking() {
        aiContinuousJob?.cancel()
        aiContinuousJob = null
        imageReader?.setOnImageAvailableListener(null, null)
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        mediaProjection?.stop()
        mediaProjection = null
        frameHandler?.removeCallbacksAndMessages(null)
        frameHandler = null
        frameThread?.quitSafely()
        frameThread = null
        synchronized(aiFrameLock) {
            latestScreenFrameForAi?.recycle()
            latestScreenFrameForAi = null
        }
        synchronized(aiPatchLock) {
            liveAiHeadPatch = null
            liveAiBodyPatch = null
        }
        latestAiMatch = null
        lastHintStart = null
        lastHintEnd = null
        liveTracker.reset()
        releaseWakeLock()
        repository.updateAiCalibrating(false)
        repository.updateVisionRunning(false)
    }

    override fun onDestroy() {
        stopTracking()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.channel_vision_name),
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
            1,
            Intent(this, ScreenTrackingService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher_round)
            .setContentTitle("Photo AI Drag Running Non-Stop")
            .setContentText("All-range scope & 80-object head tracker active")
            .setContentIntent(openIntent)
            .addAction(0, "Stop AI", stopIntent)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "angledrag_vision_channel"
        const val NOTIFICATION_ID = 4402
        const val ACTION_STOP = "com.example.action.STOP_VISION"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_DATA_INTENT = "extra_data_intent"
    }
}
