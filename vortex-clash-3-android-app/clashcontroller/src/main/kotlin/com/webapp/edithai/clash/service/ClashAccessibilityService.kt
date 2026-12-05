package com.webapp.edithai.clash.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import androidx.annotation.RequiresApi
import com.webapp.edithai.clash.core.Diagnostics
import com.webapp.edithai.clash.core.GesturePlan
import com.webapp.edithai.clash.core.TapMode
import com.webapp.edithai.clash.ui.CalibrationOverlay
import com.webapp.edithai.clash.ui.OverlayHud
import java.util.concurrent.Executors

/**
 * The phone-side "hands and eyes":
 *  - [perform] injects the card drag / taps with dispatchGesture (needs canPerformGestures),
 *  - the capture loop reads the screen with takeScreenshot (Android 11+, needs canTakeScreenshot),
 *  - the HUD and the calibration screen are drawn as accessibility overlays (no "draw over apps" permission).
 *
 * It is declared for com.supercell.clashroyale only (see res/xml/clash_accessibility_service.xml) and
 * it ignores all accessibility events: it never reads other apps' content.
 */
class ClashAccessibilityService : AccessibilityService() {

    private val main = Handler(Looper.getMainLooper())
    private val captureExecutor = Executors.newSingleThreadExecutor()
    @Volatile private var capturing = false
    /** Until this uptime the capture loop runs even though the controller is not armed ("Test screen"). */
    @Volatile private var probeUntil = 0L

    var hud: OverlayHud? = null
        private set
    private var calibration: CalibrationOverlay? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        ClashRuntime.init(applicationContext)
        ClashRuntime.a11y = this
        hud = OverlayHud(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) { /* intentionally unused */ }

    override fun onInterrupt() { /* nothing to interrupt */ }

    override fun onUnbind(intent: Intent?): Boolean {
        ClashRuntime.disarm()
        stopCapture()
        calibration?.dismiss(); calibration = null
        hud?.hide(); hud = null
        if (ClashRuntime.a11y === this) ClashRuntime.a11y = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        captureExecutor.shutdownNow()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ arm / disarm

    fun onArmed() {
        main.post {
            hud?.show()
            startCapture()
        }
    }

    fun onDisarmed() {
        main.post {
            if (SystemClock.uptimeMillis() >= probeUntil) stopCapture()
            hud?.hide()
        }
    }

    /** Reads the screen for [ms] without arming the controller, so the setup screen can show what it sees. */
    fun startProbe(ms: Long) {
        probeUntil = SystemClock.uptimeMillis() + ms
        main.post {
            hud?.show()
            hud?.setTesting(true)
            startCapture()
        }
        main.postDelayed({
            if (!ClashRuntime.armed && SystemClock.uptimeMillis() >= probeUntil) {
                stopCapture()
                hud?.hide()
            }
        }, ms + 100)
    }

    // ------------------------------------------------------------------ calibration

    fun startCalibration(delayMs: Long = 0) {
        main.postDelayed({
            calibration?.dismiss()
            calibration = CalibrationOverlay(this) { calibration = null }.also { it.show() }
        }, delayMs)
    }

    // ------------------------------------------------------------------ taps

    /** Performs the gesture on the main thread and reports back exactly once. */
    fun perform(plan: GesturePlan, done: (ok: Boolean, tookMs: Long) -> Unit) {
        main.post {
            val t0 = SystemClock.uptimeMillis()
            val gesture = try {
                buildGesture(plan)
            } catch (t: Throwable) {
                done(false, 0); return@post
            }
            var reported = false
            val cb = object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (!reported) { reported = true; done(true, SystemClock.uptimeMillis() - t0) }
                }
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (!reported) { reported = true; done(false, SystemClock.uptimeMillis() - t0) }
                }
            }
            if (!dispatchGesture(gesture, cb, null) && !reported) { reported = true; done(false, 0) }
        }
    }

    private fun buildGesture(plan: GesturePlan): GestureDescription {
        val b = GestureDescription.Builder()
        if (plan.selectOnly) {
            // "Select <card>": one tap on the card, nothing else.
            val tap = Path().apply { moveTo(plan.from.x, plan.from.y) }
            b.addStroke(GestureDescription.StrokeDescription(tap, 0, TAP_MS))
            return b.build()
        }
        when (plan.mode) {
            TapMode.DRAG -> {
                // Pick the card up and drop it on the arena in one continuous stroke.
                val p = Path().apply { moveTo(plan.from.x, plan.from.y); lineTo(plan.to.x, plan.to.y) }
                b.addStroke(GestureDescription.StrokeDescription(p, 0, DRAG_MS))
            }
            TapMode.TAP_TAP -> {
                // Tap the card, then tap the arena, as two strokes of ONE gesture so there is no round trip between them.
                val a = Path().apply { moveTo(plan.from.x, plan.from.y) }
                val c = Path().apply { moveTo(plan.to.x, plan.to.y) }
                b.addStroke(GestureDescription.StrokeDescription(a, 0, TAP_MS))
                b.addStroke(GestureDescription.StrokeDescription(c, TAP_MS + TAP_GAP_MS, TAP_MS))
            }
        }
        return b.build()
    }

    // ------------------------------------------------------------------ screen reading

    fun startCapture() {
        if (capturing) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            ClashRuntime.postInfo("Reading the hand/elixir needs Android 11+; use \"slot two\" style commands")
            return
        }
        Diagnostics.log("screen capture started")
        capturing = true
        main.post { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) captureOnce() }
    }

    fun stopCapture() { capturing = false }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun captureOnce() {
        if (!capturing) return
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, captureExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    val at = SystemClock.elapsedRealtime()
                    var soft: Bitmap? = null
                    try {
                        val hw = result.hardwareBuffer
                        val wrapped = Bitmap.wrapHardwareBuffer(hw, result.colorSpace)
                        soft = wrapped?.copy(Bitmap.Config.ARGB_8888, false)
                        wrapped?.recycle()
                        hw.close()
                        if (soft != null) ClashRuntime.processFrame(soft, at)
                        else Diagnostics.frameFailed("Android returned an empty screenshot")
                    } catch (t: Throwable) {
                        Diagnostics.frameFailed("${t.javaClass.simpleName}: ${t.message ?: ""}".trim())
                        Diagnostics.log("screen read failed: ${t.javaClass.simpleName}")
                    } finally {
                        soft?.recycle()
                    }
                    next(if (ClashRuntime.inBattle) FRAME_MS else IDLE_FRAME_MS)
                }

                override fun onFailure(errorCode: Int) {
                    // Too-frequent requests are harmless: just try again shortly. Anything else is a real
                    // problem (e.g. the service lacks the screenshot capability) and goes on the self-test card.
                    if (errorCode != ERR_INTERVAL_TOO_SHORT) {
                        Diagnostics.frameFailed(screenshotError(errorCode))
                        Diagnostics.log("screenshot refused: ${screenshotError(errorCode)}")
                    }
                    next(if (errorCode == ERR_INTERVAL_TOO_SHORT) FRAME_MS else 700L)
                }
            })
        } catch (t: Throwable) {
            Diagnostics.frameFailed("${t.javaClass.simpleName}: ${t.message ?: ""}".trim())
            next(1000)
        }
    }

    private fun screenshotError(code: Int): String = when (code) {
        1 -> "ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR (Android could not take it)"
        2 -> "NO_ACCESSIBILITY_ACCESS: turn the accessibility service off and on again"
        3 -> "taking screenshots too fast"
        4 -> "ERROR_TAKE_SCREENSHOT_INVALID_DISPLAY"
        5 -> "ERROR_TAKE_SCREENSHOT_INVALID_WINDOW"
        else -> "error code $code"
    }

    private fun next(delayMs: Long) {
        if (!capturing || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        // Stop on our own once a probe is over and the controller is not armed.
        if (!ClashRuntime.armed && SystemClock.uptimeMillis() >= probeUntil) { capturing = false; return }
        main.postDelayed({ if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) captureOnce() }, delayMs)
    }

    companion object {
        private const val DRAG_MS = 130L
        private const val TAP_MS = 40L
        private const val TAP_GAP_MS = 45L
        /** The platform refuses screenshots closer together than ~333 ms. */
        private const val FRAME_MS = 360L
        private const val IDLE_FRAME_MS = 1000L
        private const val ERR_INTERVAL_TOO_SHORT = 3
    }
}
