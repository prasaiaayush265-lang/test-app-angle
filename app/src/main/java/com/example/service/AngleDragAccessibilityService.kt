package com.example.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.hardware.display.DisplayManager
import android.provider.Settings
import android.view.Display
import android.view.Surface
import android.view.accessibility.AccessibilityEvent
import com.example.AngleDragApplication
import com.example.data.AngleDragRepository
import kotlin.math.abs

class AngleDragAccessibilityService : AccessibilityService() {

    private val repository: AngleDragRepository
        get() = (application as AngleDragApplication).repository

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        repository.updatePermissions(
            accessibilityEnabled = true,
            overlayGranted = Settings.canDrawOverlays(this)
        )
        rootInActiveWindow?.packageName?.toString()?.let { pkg ->
            repository.updateForegroundPackage(pkg)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val eventPkg = event?.packageName?.toString()?.takeIf { it.isNotBlank() }
        val windowPkg = runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull()?.takeIf { it.isNotBlank() }
        val pkg = windowPkg ?: eventPkg ?: return
        // Ignore transient systemui/keyboard overlays unless user explicitly added them
        if (pkg == "com.android.systemui" || pkg == "com.google.android.inputmethod.latin") return
        repository.updateForegroundPackage(pkg)
    }

    override fun onInterrupt() {
        repository.updateDispatching(false)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) instance = null
        repository.updatePermissions(
            accessibilityEnabled = false,
            overlayGranted = Settings.canDrawOverlays(this)
        )
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun dispatchTap(
        x: Float,
        y: Float,
        onFinished: (Boolean) -> Unit = {}
    ): Boolean {
        val bounds = getDisplayBounds()
        val tx = x.coerceIn(2f, bounds.first - 3f)
        val ty = y.coerceIn(2f, bounds.second - 3f)
        val path = Path().apply { moveTo(tx, ty) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 16L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()

        val accepted = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    onFinished(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    onFinished(false)
                }
            },
            null
        )
        if (!accepted) onFinished(false)
        return accepted
    }

    fun dispatchDrag(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long,
        summary: String,
        onFinished: (Boolean) -> Unit = {}
    ): Boolean {
        val bounds = getDisplayBounds()
        val sx = startX.coerceIn(2f, bounds.first - 3f)
        val sy = startY.coerceIn(2f, bounds.second - 3f)
        var ex = endX.coerceIn(2f, bounds.first - 3f)
        var ey = endY.coerceIn(2f, bounds.second - 3f)

        if (abs(ex - sx) < 2f && abs(ey - sy) < 2f) {
            ex = (sx + 4f).coerceAtMost(bounds.first - 3f)
            ey = (sy - 4f).coerceAtLeast(2f)
        }

        val path = Path().apply {
            moveTo(sx, sy)
            lineTo(ex, ey)
        }

        val safeDuration = durationMs.coerceIn(8L, 1000L)
        val stroke = GestureDescription.StrokeDescription(path, 0L, safeDuration)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()

        repository.updateDispatching(true)
        val accepted = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    repository.updateDispatching(false)
                    repository.recordDispatchedDrag(summary)
                    onFinished(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    repository.updateDispatching(false)
                    onFinished(false)
                }
            },
            null
        )
        if (!accepted) {
            repository.updateDispatching(false)
            onFinished(false)
        }
        return accepted
    }

    /**
     * Fires at (fireX, fireY) AND puts aim straight onto (aimEndX, aimEndY) in one atomic gesture.
     * Uses a single Fire->Head drag when aim starts on the Fire button, or simultaneous dual-finger
     * strokes (Tap Fire + Drag Crosshair->Head) when aim starts from Screen Crosshair/Body.
     */
    fun dispatchFireAndAim(
        fireX: Float,
        fireY: Float,
        aimStartX: Float,
        aimStartY: Float,
        aimEndX: Float,
        aimEndY: Float,
        durationMs: Long,
        summary: String,
        onFinished: (Boolean) -> Unit = {}
    ): Boolean {
        val bounds = getDisplayBounds()
        val fx = fireX.coerceIn(2f, bounds.first - 3f)
        val fy = fireY.coerceIn(2f, bounds.second - 3f)
        val sx = aimStartX.coerceIn(2f, bounds.first - 3f)
        val sy = aimStartY.coerceIn(2f, bounds.second - 3f)
        var ex = aimEndX.coerceIn(2f, bounds.first - 3f)
        var ey = aimEndY.coerceIn(2f, bounds.second - 3f)

        if (abs(ex - sx) < 2f && abs(ey - sy) < 2f) {
            ex = (sx + 4f).coerceAtMost(bounds.first - 3f)
            ey = (sy - 4f).coerceAtLeast(2f)
        }

        val safeDuration = durationMs.coerceIn(10L, 1000L)
        val sameOriginAsFire = kotlin.math.hypot(sx - fx, sy - fy) < 28f
        val builder = GestureDescription.Builder()

        if (sameOriginAsFire) {
            val combinedPath = Path().apply {
                moveTo(fx, fy)
                lineTo(ex, ey)
            }
            builder.addStroke(GestureDescription.StrokeDescription(combinedPath, 0L, safeDuration))
        } else {
            val firePath = Path().apply { moveTo(fx, fy) }
            val fireStroke = GestureDescription.StrokeDescription(firePath, 0L, safeDuration.coerceAtLeast(18L))
            val aimPath = Path().apply {
                moveTo(sx, sy)
                lineTo(ex, ey)
            }
            val aimStroke = GestureDescription.StrokeDescription(aimPath, 0L, safeDuration)
            builder.addStroke(fireStroke).addStroke(aimStroke)
        }

        repository.updateDispatching(true)
        val accepted = dispatchGesture(
            builder.build(),
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    repository.updateDispatching(false)
                    repository.recordDispatchedDrag(summary)
                    onFinished(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    repository.updateDispatching(false)
                    onFinished(false)
                }
            },
            null
        )
        if (!accepted) {
            repository.updateDispatching(false)
            onFinished(false)
        }
        return accepted
    }

    private fun getDisplayBounds(): Pair<Float, Float> {
        val dm = getSystemService(DisplayManager::class.java)
        val display = dm?.getDisplay(Display.DEFAULT_DISPLAY)
        val metrics = resources.displayMetrics
        if (display != null) {
            val mode = display.mode
            val w = mode.physicalWidth.toFloat()
            val h = mode.physicalHeight.toFloat()
            val rot = display.rotation
            return if (rot == Surface.ROTATION_90 || rot == Surface.ROTATION_270) {
                maxOf(w, h) to minOf(w, h)
            } else {
                minOf(w, h) to maxOf(w, h)
            }
        }
        return metrics.widthPixels.toFloat() to metrics.heightPixels.toFloat()
    }

    companion object {
        @Volatile
        var instance: AngleDragAccessibilityService? = null
            private set
    }
}
