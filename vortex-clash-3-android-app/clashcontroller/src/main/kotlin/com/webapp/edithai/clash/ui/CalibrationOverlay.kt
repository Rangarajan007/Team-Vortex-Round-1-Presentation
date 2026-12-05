package com.webapp.edithai.clash.ui

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Build
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.webapp.edithai.clash.core.Pt
import com.webapp.edithai.clash.core.ScreenLayout
import com.webapp.edithai.clash.service.ClashRuntime
import kotlin.math.hypot

/**
 * One-time (per phone) alignment screen drawn over Clash Royale. Drag the markers onto:
 *  - the centre of each BRIDGE (on the river line) - these two fix the whole arena grid,
 *  - the centre of the four hand cards, and the small "next" card,
 *  - the two ends of the elixir bar.
 * The faint grid and the dots for the towers show where the controller THINKS the arena is; if the dots
 * sit on your real towers, placements will land where you say them.
 */
class CalibrationOverlay(
    private val service: AccessibilityService,
    private val onClosed: () -> Unit,
) {
    private val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var container: FrameLayout? = null

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, service.resources.displayMetrics)

    private fun realSize(): Pair<Int, Int> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = wm.maximumWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(dm)
            dm.widthPixels to dm.heightPixels
        }

    fun show() {
        val (w, h) = realSize()
        if (w > h) {
            ClashRuntime.postInfo("Rotate to portrait (Clash Royale's normal orientation) and calibrate again")
            onClosed(); return
        }
        val saved = ClashRuntime.settings.layout
        val start = if (saved != null && saved.screenW == w && saved.screenH == h) saved else ScreenLayout.placeholder(w, h)
        val view = HandlesView(service, start)

        val kit = Ui(service)
        val panelBg = android.graphics.drawable.GradientDrawable().apply {
            setOrientation(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM)
            setColors(intArrayOf(0xEE1B1040.toInt(), 0xEE0A0B1E.toInt()))
            setCornerRadius(kit.dp(18).toFloat())
            setStroke(kit.dp(1), 0x44FFFFFF)
        }
        val info = kit.text(
            "Drag the dots. BRIDGE-L / BRIDGE-R: the middle of each bridge, on the river. 1-4: your four cards. " +
                "NEXT: the small next-card. E-L / E-R: the two ends of the pink elixir bar. " +
                "The red dots should sit on the towers; if they don't, use Taller / Shorter.",
            12.5f, Palette.MUTED_2,
        ).also { it.setLineSpacing(0f, 1.15f) }
        val bar = LinearLayout(service).apply { orientation = LinearLayout.HORIZONTAL }
        fun add(label: String, style: Ui.Style, onClick: () -> Unit) {
            bar.addView(kit.button(label, style, onClick).also { it.setPadding(kit.dp(6), kit.dp(10), kit.dp(6), kit.dp(10)); it.setMinimumHeight(kit.dp(40)) }, kit.weighted(left = 6))
        }
        add("Save", Ui.Style.PRIMARY) {
            ClashRuntime.settings.layout = view.toLayout(w, h)
            ClashRuntime.postInfo("Calibration saved")
            dismiss()
        }
        add("Taller", Ui.Style.SECONDARY) { view.stretch(+0.02f) }
        add("Shorter", Ui.Style.SECONDARY) { view.stretch(-0.02f) }
        add("Cancel", Ui.Style.SECONDARY) { dismiss() }
        val top = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            background = panelBg
            setPadding(kit.dp(14), kit.dp(12), kit.dp(14), kit.dp(12))
            addView(info, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(bar, kit.lp(top = 10))
        }
        // Transparent margin around the panel. (Never pad the full-screen FrameLayout: the handles are drawn in raw screen coordinates.)
        val topWrap = LinearLayout(service).apply {
            setPadding(kit.dp(10), kit.dp(30), kit.dp(10), 0)
            addView(top, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val box = FrameLayout(service).apply {
            addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(topWrap, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        }
        val lp = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        wm.addView(box, lp)
        container = box
    }

    fun dismiss() {
        container?.let { runCatching { wm.removeView(it) } }
        container = null
        onClosed()
    }

    // ------------------------------------------------------------------------------------------

    private class Handle(val label: String, var x: Float, var y: Float, val color: Int)

    private inner class HandlesView(context: Context, initial: ScreenLayout) : View(context) {
        private val handles = ArrayList<Handle>()
        private var aspect = initial.tileAspect
        private var dragging: Handle? = null
        private val loc = IntArray(2)

        private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textSize = dp(11f); setShadowLayer(4f, 0f, 0f, Color.BLACK)
        }
        private val radius = dp(15f)

        init {
            fun add(label: String, p: Pt, color: Int) = handles.add(Handle(label, p.x, p.y, color))
            add("BRIDGE-L", initial.bridgeLeft, 0xFFFFB300.toInt())
            add("BRIDGE-R", initial.bridgeRight, 0xFFFFB300.toInt())
            initial.slots.forEachIndexed { i, p -> add("${i + 1}", p, 0xFF00E5FF.toInt()) }
            add("NEXT", initial.nextCard ?: Pt(initial.screenW * 0.11f, initial.screenH * 0.915f), 0xFF00E5FF.toInt())
            add("E-L", initial.elixirLeft, 0xFFFF4DD2.toInt())
            add("E-R", initial.elixirRight, 0xFFFF4DD2.toInt())
        }

        private fun h(label: String) = handles.first { it.label == label }

        fun stretch(delta: Float) { aspect = (aspect + delta).coerceIn(0.8f, 1.25f); invalidate() }

        fun toLayout(w: Int, hgt: Int) = ScreenLayout(
            screenW = w, screenH = hgt,
            bridgeLeft = Pt(h("BRIDGE-L").x, h("BRIDGE-L").y), bridgeRight = Pt(h("BRIDGE-R").x, h("BRIDGE-R").y),
            slots = (1..4).map { Pt(h("$it").x, h("$it").y) },
            nextCard = Pt(h("NEXT").x, h("NEXT").y),
            elixirLeft = Pt(h("E-L").x, h("E-L").y), elixirRight = Pt(h("E-R").x, h("E-R").y),
            tileAspect = aspect, calibrated = true,
        )

        private fun current(): ScreenLayout = toLayout(width, height)

        override fun onDraw(c: Canvas) {
            getLocationOnScreen(loc)
            c.save()
            c.translate(-loc[0].toFloat(), -loc[1].toFloat())   // draw in raw screen coordinates
            val lay = current()

            // grid
            line.color = 0x55FFFFFF
            for (col in 0..18) {
                val a = lay.tileToScreen(col.toFloat(), 0f); val b = lay.tileToScreen(col.toFloat(), 32f)
                c.drawLine(a.x, a.y, b.x, b.y, line)
            }
            for (row in 0..32) {
                val a = lay.tileToScreen(0f, row.toFloat()); val b = lay.tileToScreen(18f, row.toFloat())
                line.strokeWidth = if (row == 16) 5f else 2f
                line.color = if (row == 16) 0xCC29B6F6.toInt() else 0x44FFFFFF
                c.drawLine(a.x, a.y, b.x, b.y, line)
            }
            line.strokeWidth = 2f

            // where the controller expects the towers to be
            dot.color = 0xFFFF5252.toInt()
            for ((col, row) in listOf(3.5f to 6.5f, 14.5f to 6.5f, 9f to 3f, 3.5f to 25.5f, 14.5f to 25.5f, 9f to 29f)) {
                val p = lay.tileToScreen(col, row)
                c.drawCircle(p.x, p.y, dp(7f), dot)
            }

            // sampled crops and the elixir line
            line.color = 0xAA00E5FF.toInt()
            val hw = lay.slotSpacing * 0.30f; val hh = lay.slotSpacing * 0.34f
            for (p in lay.slots) c.drawRect(p.x - hw, p.y - hh, p.x + hw, p.y + hh, line)
            line.color = 0xFFFF4DD2.toInt()
            c.drawLine(lay.elixirLeft.x, lay.elixirLeft.y, lay.elixirRight.x, lay.elixirRight.y, line)

            // handles
            for (hd in handles) {
                dot.color = hd.color
                c.drawCircle(hd.x, hd.y, radius, dot)
                c.drawText(hd.label, hd.x - text.measureText(hd.label) / 2f, hd.y - radius - 6f, text)
            }
            c.restore()
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragging = handles.minByOrNull { hypot(it.x - e.rawX, it.y - e.rawY) }
                        ?.takeIf { hypot(it.x - e.rawX, it.y - e.rawY) < radius * 3.2f }
                    return dragging != null
                }
                MotionEvent.ACTION_MOVE -> dragging?.let { it.x = e.rawX; it.y = e.rawY; invalidate() }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragging = null
            }
            return true
        }
    }
}
