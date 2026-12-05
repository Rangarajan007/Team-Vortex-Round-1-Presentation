package com.webapp.edithai.clash.desktop

import com.webapp.edithai.clash.core.Check
import com.webapp.edithai.clash.core.Level
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Font
import java.awt.GradientPaint
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.RoundRectangle2D
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.border.EmptyBorder

object Palette {
    val BG = Color(0x0E0B1E)
    val CARD = Color(0x1A1535)
    val CARD_EDGE = Color(0x2C2552)
    val FIELD = Color(0x120E27)
    val TEXT = Color(0xEDEAFF)
    val MUTED = Color(0x9A93C7)
    val VIOLET = Color(0x7C4DFF)
    val MAGENTA = Color(0xE040A0)
    val OK = Color(0x34D399)
    val WARN = Color(0xFBBF24)
    val BAD = Color(0xF87171)
    val OFF = Color(0x5B5486)

    fun of(level: Level): Color = when (level) {
        Level.OK -> OK; Level.WARN -> WARN; Level.BAD -> BAD; Level.OFF -> OFF
    }
}

fun uiFont(size: Float, bold: Boolean = false): Font =
    Font("Segoe UI", if (bold) Font.BOLD else Font.PLAIN, 1).deriveFont(size)

fun label(text: String, size: Float = 13f, color: Color = Palette.TEXT, bold: Boolean = false): JLabel =
    JLabel(text).also { it.font = uiFont(size, bold); it.foreground = color; it.alignmentX = 0f }

/** A paragraph that wraps at a fixed pixel width (reliable inside BoxLayout, unlike a wrapping text area). */
fun note(text: String, width: Int = 340, color: Color = Palette.MUTED, size: Float = 12f): JLabel =
    JLabel(wrap(text, width)).also { it.font = uiFont(size); it.foreground = color; it.alignmentX = 0f }

fun wrap(text: String, width: Int): String =
    "<html><body style='width:${width}px'>" + text.replace("&", "&amp;").replace("<", "&lt;").replace("\n", "<br>") + "</body></html>"

fun vbox(): JPanel = JPanel().also { it.layout = BoxLayout(it, BoxLayout.Y_AXIS); it.isOpaque = false; it.alignmentX = 0f }

fun hbox(vararg parts: JComponent, gap: Int = 8): JPanel = JPanel().also { p ->
    p.layout = BoxLayout(p, BoxLayout.X_AXIS); p.isOpaque = false; p.alignmentX = 0f
    parts.forEachIndexed { i, c -> if (i > 0) p.add(Box.createHorizontalStrut(gap)); p.add(c) }
}

fun <T : JComponent> JPanel.addRow(c: T, top: Int = 8): T {
    c.alignmentX = 0f
    if (componentCount > 0 && top > 0) add(Box.createVerticalStrut(top))
    add(c)
    return c
}

/** A rounded dark panel with a title; fill [body]. */
class Card(title: String) : JPanel() {
    val body: JPanel = vbox()

    init {
        isOpaque = false
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        border = EmptyBorder(16, 18, 16, 18)
        alignmentX = 0f
        add(label(title, 15f, Palette.TEXT, bold = true))
        add(Box.createVerticalStrut(6))
        add(body)
    }

    override fun getMaximumSize(): Dimension = Dimension(Int.MAX_VALUE, preferredSize.height)

    override fun paintComponent(g: Graphics) {
        val g2 = g.create() as Graphics2D
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        val shape = RoundRectangle2D.Float(0.5f, 0.5f, width - 1f, height - 1f, 22f, 22f)
        g2.color = Palette.CARD; g2.fill(shape)
        g2.color = Palette.CARD_EDGE; g2.stroke = BasicStroke(1f); g2.draw(shape)
        g2.dispose()
        super.paintComponent(g)
    }
}

enum class ButtonStyle { PRIMARY, SECONDARY, DANGER, LIGHT }

class FlatButton(text: String, private var style: ButtonStyle = ButtonStyle.SECONDARY, onClick: () -> Unit) : JButton(text) {
    init {
        isContentAreaFilled = false; isFocusPainted = false; isBorderPainted = false
        font = uiFont(13f, true)
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        border = BorderFactory.createEmptyBorder(9, 16, 9, 16)
        alignmentX = 0f
        addActionListener { onClick() }
        applyStyle()
    }

    fun restyle(text: String, style: ButtonStyle) { this.text = text; this.style = style; applyStyle() }

    private fun applyStyle() { foreground = if (style == ButtonStyle.LIGHT) Color(0x2A1B6B) else Palette.TEXT; repaint() }

    override fun getMaximumSize(): Dimension = Dimension(Int.MAX_VALUE, preferredSize.height)

    override fun paintComponent(g: Graphics) {
        val g2 = g.create() as Graphics2D
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        val shape = RoundRectangle2D.Float(0f, 0f, width.toFloat() - 1, height.toFloat() - 1, 16f, 16f)
        val alpha = if (isEnabled) 1f else 0.4f
        when (style) {
            ButtonStyle.PRIMARY -> g2.paint = GradientPaint(0f, 0f, Palette.VIOLET, width.toFloat(), 0f, Palette.MAGENTA)
            ButtonStyle.DANGER -> g2.paint = GradientPaint(0f, 0f, Color(0xDC2626), width.toFloat(), 0f, Color(0xF97316))
            ButtonStyle.LIGHT -> g2.paint = Color(0xFFFFFF)
            ButtonStyle.SECONDARY -> g2.paint = if (model.isRollover) Color(0x2E2760) else Color(0x241E4A)
        }
        g2.composite = java.awt.AlphaComposite.getInstance(java.awt.AlphaComposite.SRC_OVER, alpha)
        g2.fill(shape)
        if (style == ButtonStyle.SECONDARY) { g2.color = Palette.CARD_EDGE; g2.draw(shape) }
        g2.dispose()
        super.paintComponent(g)
    }
}

/** A row of segments, like the elixir bar in the game; [value] is 0..1. */
class MeterBar(private val segments: Int, private val hot: Color = Palette.MAGENTA) : JComponent() {
    @Volatile var value = 0f
        set(v) { field = v.coerceIn(0f, 1f); repaint() }

    init { preferredSize = Dimension(200, 14); alignmentX = 0f }
    override fun getMaximumSize(): Dimension = Dimension(Int.MAX_VALUE, 14)

    override fun paintComponent(g: Graphics) {
        val g2 = g.create() as Graphics2D
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        val gap = 3f
        val w = (width - gap * (segments - 1)) / segments
        val lit = value * segments
        for (i in 0 until segments) {
            val x = i * (w + gap)
            val fill = (lit - i).coerceIn(0f, 1f)
            g2.color = Palette.FIELD
            g2.fill(RoundRectangle2D.Float(x, 0f, w, height.toFloat(), 8f, 8f))
            if (fill > 0f) {
                g2.color = hot
                g2.fill(RoundRectangle2D.Float(x, 0f, w * fill, height.toFloat(), 8f, 8f))
            }
        }
        g2.dispose()
    }
}

private class Dot(private val color: Color) : JComponent() {
    init { preferredSize = Dimension(14, 14); minimumSize = preferredSize; maximumSize = preferredSize }
    override fun paintComponent(g: Graphics) {
        val g2 = g.create() as Graphics2D
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g2.color = color; g2.fillOval(1, 2, 10, 10)
        g2.dispose()
    }
}

/** One health row: coloured dot, title, detail. */
fun statusRow(c: Check, width: Int = 340): JPanel {
    val text = vbox()
    text.add(label(c.title, 13f, Palette.TEXT, bold = true))
    text.add(note(c.detail, width - 28, Palette.MUTED))
    val row = JPanel().also { it.layout = BoxLayout(it, BoxLayout.X_AXIS); it.isOpaque = false; it.alignmentX = 0f }
    val dotWrap = JPanel(java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 3)).also { it.isOpaque = false; it.maximumSize = Dimension(24, 40); it.preferredSize = Dimension(24, 20) }
    dotWrap.add(Dot(Palette.of(c.level)))
    row.add(dotWrap)
    row.add(text)
    return row
}
