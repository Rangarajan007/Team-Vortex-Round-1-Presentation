package com.webapp.edithai.clash.desktop

import com.webapp.edithai.clash.core.ArenaGeometry
import com.webapp.edithai.clash.core.Pt
import com.webapp.edithai.clash.core.Resolved
import com.webapp.edithai.clash.core.ScreenLayout
import com.webapp.edithai.clash.vision.PixelSource
import java.awt.BasicStroke
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Dimension
import java.awt.Frame
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import javax.swing.BorderFactory
import javax.swing.JComponent
import javax.swing.JDialog
import javax.swing.JPanel
import javax.swing.SwingUtilities
import javax.swing.SwingWorker

/**
 * One-time setup: a screenshot of BlueStacks appears and you click, in order, the two bridges, your four hand cards,
 * the next-card box (optional) and the two ends of the pink elixir bar. Do it during a Training Camp battle so the
 * elixir bar is on screen. Once both bridges are clicked the arena outline is drawn so you can see it fits.
 */
class CalibrationDialog(owner: Frame?, private val rt: DesktopRuntime, private val onSaved: () -> Unit) : JDialog(owner, "Calibrate on the BlueStacks screen", true) {

    private class Step(val key: String, val title: String, val help: String, val optional: Boolean = false)

    private val steps = listOf(
        Step("bl", "Left bridge", "Click the middle of the LEFT bridge, right on the river."),
        Step("br", "Right bridge", "Click the middle of the RIGHT bridge, on the same river line."),
        Step("s1", "Card 1", "Click the centre of the FIRST card in your hand (leftmost)."),
        Step("s2", "Card 2", "Click the centre of the SECOND card."),
        Step("s3", "Card 3", "Click the centre of the THIRD card."),
        Step("s4", "Card 4", "Click the centre of the FOURTH card (rightmost)."),
        Step("next", "Next card", "Click the small NEXT-card box, or press Skip.", optional = true),
        Step("el", "Elixir bar, left end", "Click the LEFT end of the pink elixir bar (during a match, with some elixir)."),
        Step("er", "Elixir bar, right end", "Click the RIGHT end of the pink elixir bar (where it would be full)."),
    )

    private val points = HashMap<String, Pt>()
    private var skippedNext = false
    private var image: BufferedImage? = null
    private var shotW = 0
    private var shotH = 0
    private val status = label("Taking a screenshot of BlueStacks...", 13f)
    private val help = note("", 560, Palette.MUTED, 12f)
    private val saveButton = FlatButton("Save", ButtonStyle.PRIMARY) { save() }
    private val skipButton = FlatButton("Skip", ButtonStyle.SECONDARY) { skipNext() }
    private val canvas = Canvas()

    private fun current(): Step? = steps.firstOrNull { it.key !in points && !(it.key == "next" && skippedNext) }

    init {
        defaultCloseOperation = DISPOSE_ON_CLOSE
        contentPane.background = Palette.BG
        val top = vbox().also { it.border = BorderFactory.createEmptyBorder(14, 18, 6, 18) }
        top.add(label("Calibrate", 18f, Palette.TEXT, bold = true))
        top.addRow(status, 6)
        top.addRow(help, 2)
        add(top, BorderLayout.NORTH)
        add(canvas, BorderLayout.CENTER)
        val bottom = JPanel().also { it.isOpaque = false; it.border = BorderFactory.createEmptyBorder(8, 18, 14, 18) }
        bottom.add(FlatButton("Retake screenshot", ButtonStyle.SECONDARY) { takeScreenshot() })
        bottom.add(FlatButton("Undo", ButtonStyle.SECONDARY) { undo() })
        bottom.add(skipButton)
        bottom.add(saveButton)
        add(bottom, BorderLayout.SOUTH)
        takeScreenshot()
        updateUi()
    }

    private fun takeScreenshot() {
        status.text = "Taking a screenshot of BlueStacks..."
        val prevW = shotW
        val prevH = shotH
        object : SwingWorker<BufferedImage?, Unit>() {
            var error: String? = null
            override fun doInBackground(): BufferedImage? = try {
                val shot: PixelSource = rt.grabScreenshot()
                shotW = shot.width; shotH = shot.height
                val img = BufferedImage(shotW, shotH, BufferedImage.TYPE_INT_RGB)
                for (y in 0 until shotH) for (x in 0 until shotW) img.setRGB(x, y, shot.argb(x, y))
                img
            } catch (e: Exception) { error = e.message; null }

            override fun done() {
                val img = get()
                if (img == null) { status.text = "Could not take a screenshot: ${error ?: "unknown error"}"; return }
                image = img
                // The saved points belong to one screen size: starting a new screenshot at a different size starts over.
                if (points.isNotEmpty() && prevW != 0 && (img.width != prevW || img.height != prevH)) { points.clear(); skippedNext = false }
                preferWindowSize()
                updateUi()
            }
        }.execute()
    }

    private fun preferWindowSize() {
        val maxH = 760
        val scale = minOf(1.0, maxH.toDouble() / shotH, 720.0 / shotW)
        canvas.preferredSize = Dimension((shotW * scale).toInt(), (shotH * scale).toInt())
        pack()
        setLocationRelativeTo(owner)
    }

    private fun updateUi() {
        val c = current()
        val img = image
        if (img != null && shotW > shotH) {
            status.text = "This screenshot is landscape (${shotW}x$shotH). Open Clash Royale in BlueStacks (it is portrait), then press Retake screenshot."
            status.foreground = Palette.WARN
        } else {
            status.foreground = Palette.TEXT
            status.text = if (c != null) "Step ${steps.indexOf(c) + 1} of ${steps.size}: ${c.title}" else "All set. Check that the outline fits the arena, then Save."
        }
        help.text = wrap(c?.help ?: "The pink outline is the arena the controller will use. The cross is where \"middle\" will land. If they look wrong, press Undo and click again.", 560)
        skipButton.isVisible = c?.optional == true
        saveButton.isEnabled = c == null
        canvas.repaint()
    }

    private fun undo() {
        val last = steps.lastOrNull { it.key in points || (it.key == "next" && skippedNext) } ?: return
        if (last.key == "next" && skippedNext) skippedNext = false else points.remove(last.key)
        updateUi()
    }

    private fun skipNext() { skippedNext = true; updateUi() }

    private fun layoutSoFar(): ScreenLayout? {
        val bl = points["bl"] ?: return null
        val br = points["br"] ?: return null
        val base = ScreenLayout.placeholder(shotW, shotH)
        return base.copy(
            bridgeLeft = bl, bridgeRight = br,
            slots = listOf("s1", "s2", "s3", "s4").mapIndexed { i, k -> points[k] ?: base.slots[i] },
            nextCard = points["next"] ?: base.nextCard,
            elixirLeft = points["el"] ?: base.elixirLeft, elixirRight = points["er"] ?: base.elixirRight,
        )
    }

    private fun save() {
        val l = layoutSoFar() ?: return
        if (current() != null) return
        rt.settings.layout = l.copy(nextCard = points["next"], calibrated = true)
        onSaved()
        dispose()
    }

    private inner class Canvas : JComponent() {
        init {
            preferredSize = Dimension(400, 600)
            addMouseListener(object : MouseAdapter() {
                override fun mousePressed(e: MouseEvent) {
                    val step = current() ?: return
                    if (image == null || !SwingUtilities.isLeftMouseButton(e)) return
                    val s = scale()
                    val x = ((e.x - offX()) / s).toFloat().coerceIn(0f, shotW - 1f)
                    val y = ((e.y - offY()) / s).toFloat().coerceIn(0f, shotH - 1f)
                    points[step.key] = Pt(x, y)
                    updateUi()
                }
            })
        }

        private fun scale(): Double = if (shotW == 0) 1.0 else minOf(width.toDouble() / shotW, height.toDouble() / shotH)
        private fun offX(): Double = (width - shotW * scale()) / 2
        private fun offY(): Double = (height - shotH * scale()) / 2

        override fun paintComponent(g: Graphics) {
            val g2 = g.create() as Graphics2D
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.color = Palette.BG; g2.fillRect(0, 0, width, height)
            val img = image ?: run { g2.dispose(); return }
            val s = scale(); val ox = offX(); val oy = offY()
            g2.drawImage(img, ox.toInt(), oy.toInt(), (shotW * s).toInt(), (shotH * s).toInt(), null)
            fun px(p: Pt) = Pair((ox + p.x * s).toInt(), (oy + p.y * s).toInt())

            layoutSoFar()?.let { l ->
                // arena outline: tile (0,0) to (18,32) from the two bridges
                val a = l.tileToScreen(0f, 0f); val b = l.tileToScreen(18f, 32f)
                val (x0, y0) = px(a); val (x1, y1) = px(b)
                g2.color = Color(0xE040A0); g2.stroke = BasicStroke(2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, floatArrayOf(8f, 6f), 0f)
                g2.drawRect(minOf(x0, x1), minOf(y0, y1), Math.abs(x1 - x0), Math.abs(y1 - y0))
                val mid = ArenaGeometry.toScreen(l, Resolved(ArenaGeometry.CENTER_COL, 21.5f))
                val (mx, my) = px(mid)
                g2.stroke = BasicStroke(2f); g2.color = Color(0x34D399)
                g2.drawLine(mx - 9, my, mx + 9, my); g2.drawLine(mx, my - 9, mx, my + 9)
            }
            g2.stroke = BasicStroke(2f)
            for ((key, p) in points) {
                val (x, y) = px(p)
                g2.color = Color(0xFBBF24); g2.drawOval(x - 8, y - 8, 16, 16)
                g2.font = uiFont(11f, true); g2.drawString(key.uppercase(), x + 10, y - 6)
            }
            g2.dispose()
        }
    }
}
