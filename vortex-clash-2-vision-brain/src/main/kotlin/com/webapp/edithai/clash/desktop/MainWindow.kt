package com.webapp.edithai.clash.desktop

import com.webapp.edithai.clash.voice.VoiceListener
import com.webapp.edithai.clash.voice.Microphones
import com.webapp.edithai.clash.voice.VoskDesktopEngine
import com.webapp.edithai.clash.voice.DesktopVoicePack
import com.webapp.edithai.clash.core.*
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Dimension
import java.awt.GradientPaint
import java.awt.Graphics
import java.awt.Graphics2D
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.BorderFactory
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JFileChooser
import javax.swing.JFrame
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JSpinner
import javax.swing.JTextArea
import javax.swing.JTextField
import javax.swing.SpinnerNumberModel
import javax.swing.SwingUtilities
import javax.swing.SwingWorker
import javax.swing.Timer
import javax.swing.filechooser.FileNameExtensionFilter

/**
 * The control window. Left: set-up steps (BlueStacks, deck, voice, calibration, options). Right: the big next-step
 * card, Start/Stop, what it heard and played, elixir and hand, the health lights, a box to type commands, and a log.
 */
class MainWindow(private val rt: DesktopRuntime) {
    private val settings = rt.settings
    private val catalog = CardCatalog.default()
    val frame = JFrame("Clash Voice Controller for BlueStacks")

    // ---- hero
    private val heroState = label("", 12f, Color.WHITE, bold = true)
    private val heroTitle = label("", 20f, Color.WHITE, bold = true)
    private val heroBody = note("", 330, Color(0xE6FFFFFF.toInt()), 13f)
    private val heroTip = note("", 330, Color(0xCCFFFFFF.toInt()), 12f)
    private var heroButton: FlatButton? = null
    private var heroAction: () -> Unit = {}

    // ---- step 1: BlueStacks
    private val bsStatus = note("Not connected yet.", 330, Palette.MUTED, 12f)
    private val adbField = JTextField(settings.adbPath)
    private var finding = false
    private var bsProblem = ""

    // ---- step 2: deck
    private val deckField = JTextField(settings.deck.mapNotNull { catalog.byId(it)?.name }.joinToString(", "))
    private val deckNote = note("", 330, Palette.MUTED, 12f)

    // ---- step 3: voice
    private val packCombo = JComboBox(DesktopVoicePack.PACKS.map { it.label }.toTypedArray())
    private val voiceStatus = note("", 330, Palette.MUTED, 12f)
    private val packButton = FlatButton("", ButtonStyle.PRIMARY) { onPackButton() }
    private val packMeter = MeterBar(24, Palette.VIOLET)
    private val micCombo = JComboBox<String>()
    private val micLevel = MeterBar(20, Palette.OK)
    @Volatile private var level = 0f
    private val smartBox = JCheckBox("Smart listening (prefers your cards and commands)", settings.smartVoice)
    private val micTestButton = FlatButton("Test microphone (10 s)", ButtonStyle.SECONDARY) { onMicTest() }
    private val micOut = note("", 330, Palette.MUTED, 13f)
    private val fixes = JTextArea(settings.wordFixes, 3, 20)
    private var downloadCancel: AtomicBoolean? = null
    private var importing = false
    private var downloadError: String? = null
    private var voiceEngine: VoskDesktopEngine? = null
    private var micTestEngine: VoskDesktopEngine? = null
    private var micTestTimer: Timer? = null

    // ---- options
    private val tapCombo = JComboBox(arrayOf("Drag (one swipe)", "Tap, then tap"))
    private val policyCombo = JComboBox(arrayOf("Wait for elixir", "Refuse", "Tap anyway"))
    private val streamBox = JCheckBox("React to words as I speak (fastest)", settings.streaming)
    private val swipeSpinner = JSpinner(SpinnerNumberModel(settings.swipeMs, 60, 600, 10))

    // ---- right side
    private val startButton = FlatButton("Start", ButtonStyle.PRIMARY) { toggleRun() }
    private val notice = note("", 330, Palette.BAD, 12f)
    private val heard = label("listening...", 13f, Palette.MUTED)
    private val action = label("", 13f, Palette.TEXT, bold = true)
    private val elixirBar = MeterBar(10)
    private val elixirText = label("-", 13f, Palette.TEXT, bold = true)
    private val handLabels = List(4) { label("?", 12f, Palette.TEXT, bold = true) }
    private val nextLabel = label("next: ?", 12f, Palette.MUTED)
    private val lights = vbox()
    private val commandField = JTextField()
    private val explainOut = JTextArea(4, 20)
    private val logView = JTextArea(7, 20)
    private var tick = 0

    init {
        styleField(adbField); styleField(deckField); styleField(commandField)
        styleArea(fixes); styleArea(explainOut); styleArea(logView)
        listOf(packCombo, micCombo, tapCombo, policyCombo).forEach { it.font = uiFont(12f) }
        listOf(smartBox, streamBox).forEach { it.isOpaque = false; it.foreground = Palette.TEXT; it.font = uiFont(12f); it.alignmentX = 0f }
        packCombo.selectedIndex = DesktopVoicePack.PACKS.indexOfFirst { it.id == settings.voicePack }.coerceAtLeast(0)
        tapCombo.selectedIndex = settings.tapMode.ordinal
        policyCombo.selectedIndex = settings.elixirPolicy.ordinal
        explainOut.isEditable = false; logView.isEditable = false
        logView.font = java.awt.Font(java.awt.Font.MONOSPACED, java.awt.Font.PLAIN, 11)
        explainOut.font = java.awt.Font(java.awt.Font.MONOSPACED, java.awt.Font.PLAIN, 12)

        frame.defaultCloseOperation = JFrame.DO_NOTHING_ON_CLOSE
        frame.addWindowListener(object : java.awt.event.WindowAdapter() {
            override fun windowClosing(e: java.awt.event.WindowEvent) { stopAll(); rt.shutdown(); frame.dispose(); System.exit(0) }
        })
        frame.contentPane.background = Palette.BG
        frame.layout = BorderLayout()
        val left = Column().also { it.border = BorderFactory.createEmptyBorder(16, 16, 16, 8) }
        left.addRow(buildBlueStacks(), 0); left.addRow(buildDeck(), 12); left.addRow(buildVoice(), 12)
        left.addRow(buildCalibrate(), 12); left.addRow(buildOptions(), 12)
        val right = Column().also { it.border = BorderFactory.createEmptyBorder(16, 8, 16, 16) }
        right.addRow(buildHero(), 0); right.addRow(buildLive(), 12); right.addRow(buildHealth(), 12); right.addRow(buildTry(), 12)
        frame.add(JPanel(java.awt.GridLayout(1, 2)).also { p ->
            p.isOpaque = false
            p.add(scroller(left)); p.add(scroller(right))
        }, BorderLayout.CENTER)
        frame.size = Dimension(1060, 900)
        frame.setLocationRelativeTo(null)

        rt.eventListeners += { e -> SwingUtilities.invokeLater { onEvent(e) } }
        rt.stateListeners += { s -> SwingUtilities.invokeLater { onState(s) } }
        refreshMics()
        refreshSetup()
        Timer(150) { onTick() }.start()
    }

    fun show() { frame.isVisible = true; findBlueStacks(auto = true) }

    /** A vertical stack that always matches the scroll pane's width, so nothing is ever pushed off to the right. */
    private class Column : JPanel(), javax.swing.Scrollable {
        init { layout = javax.swing.BoxLayout(this, javax.swing.BoxLayout.Y_AXIS); isOpaque = false }
        override fun getPreferredScrollableViewportSize(): Dimension = preferredSize
        override fun getScrollableUnitIncrement(r: java.awt.Rectangle, o: Int, d: Int) = 18
        override fun getScrollableBlockIncrement(r: java.awt.Rectangle, o: Int, d: Int) = r.height - 40
        override fun getScrollableTracksViewportWidth() = true
        override fun getScrollableTracksViewportHeight() = false
    }

    private fun scroller(c: JPanel): JScrollPane = JScrollPane(c).also {
        it.border = null; it.viewport.isOpaque = false; it.isOpaque = false
        it.horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_NEVER
        it.verticalScrollBar.unitIncrement = 18
        it.viewport.background = Palette.BG
    }

    private fun styleField(f: JTextField) {
        f.background = Palette.FIELD; f.foreground = Palette.TEXT; f.caretColor = Palette.TEXT; f.font = uiFont(13f)
        f.border = BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(Palette.CARD_EDGE), BorderFactory.createEmptyBorder(6, 8, 6, 8))
        f.maximumSize = Dimension(Int.MAX_VALUE, 34); f.alignmentX = 0f
    }

    private fun styleArea(a: JTextArea) {
        a.background = Palette.FIELD; a.foreground = Palette.TEXT; a.caretColor = Palette.TEXT; a.font = uiFont(12f)
        a.lineWrap = true; a.wrapStyleWord = true
        a.border = BorderFactory.createEmptyBorder(6, 8, 6, 8)
    }

    private fun framed(a: JTextArea): JScrollPane = JScrollPane(a).also {
        it.border = BorderFactory.createLineBorder(Palette.CARD_EDGE); it.alignmentX = 0f
        it.maximumSize = Dimension(Int.MAX_VALUE, a.preferredSize.height + 8)
    }

    // ------------------------------------------------------------------ build

    private fun buildHero(): JPanel {
        val p = object : JPanel() {
            override fun paintComponent(g: Graphics) {
                val g2 = g.create() as Graphics2D
                g2.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON)
                g2.paint = GradientPaint(0f, 0f, Palette.VIOLET, width.toFloat(), height.toFloat(), Palette.MAGENTA)
                g2.fill(java.awt.geom.RoundRectangle2D.Float(0f, 0f, width.toFloat(), height.toFloat(), 26f, 26f))
                g2.dispose()
            }
            override fun getMaximumSize(): Dimension = Dimension(Int.MAX_VALUE, preferredSize.height)
        }
        p.isOpaque = false; p.layout = javax.swing.BoxLayout(p, javax.swing.BoxLayout.Y_AXIS)
        p.border = BorderFactory.createEmptyBorder(18, 20, 18, 20); p.alignmentX = 0f
        p.add(label("Voice controller · BlueStacks", 24f, Color.WHITE, bold = true))
        p.add(javax.swing.Box.createVerticalStrut(8)); p.add(heroState)
        p.add(javax.swing.Box.createVerticalStrut(12)); p.add(heroTitle)
        p.add(javax.swing.Box.createVerticalStrut(4)); p.add(heroBody)
        val b = FlatButton("", ButtonStyle.LIGHT) { heroAction() }
        heroButton = b
        p.add(javax.swing.Box.createVerticalStrut(14)); p.add(b)
        p.add(javax.swing.Box.createVerticalStrut(8)); p.add(heroTip)
        return p
    }

    private fun buildBlueStacks(): Card {
        val c = Card("1 · BlueStacks")
        c.body.addRow(note("In BlueStacks: Settings > Advanced > switch on Android Debug Bridge, then Save. Keep Clash Royale open.", 330), 0)
        c.body.addRow(FlatButton("Find BlueStacks", ButtonStyle.PRIMARY) { findBlueStacks(auto = false) }, 10)
        c.body.addRow(bsStatus, 8)
        c.body.addRow(label("adb program (optional; leave empty to auto-detect)", 12f, Palette.MUTED), 8)
        c.body.addRow(adbField, 4)
        return c
    }

    private fun buildDeck(): Card {
        val c = Card("2 · Your 8 cards")
        c.body.addRow(note("Type the eight cards you play, separated by commas.", 330), 0)
        c.body.addRow(deckField, 8)
        c.body.addRow(FlatButton("Save deck", ButtonStyle.SECONDARY) { saveDeck() }, 8)
        c.body.addRow(deckNote, 8)
        renderDeckNote()
        return c
    }

    private fun buildVoice(): Card {
        val c = Card("3 · Voice")
        c.body.addRow(voiceStatus, 0)
        c.body.addRow(label("Offline voice model (Vosk)", 12f, Palette.MUTED, bold = true), 10)
        c.body.addRow(packCombo, 4)
        packCombo.addActionListener { settings.voicePack = DesktopVoicePack.PACKS[packCombo.selectedIndex].id; downloadError = null; refreshSetup() }
        c.body.addRow(packButton, 8)
        c.body.addRow(FlatButton("No internet? Use a model .zip I already have", ButtonStyle.SECONDARY) { onImportZip() }, 8)
        c.body.addRow(packMeter, 8)
        c.body.addRow(label("Microphone", 12f, Palette.MUTED, bold = true), 12)
        c.body.addRow(micCombo, 4)
        c.body.addRow(micLevel, 8)
        c.body.addRow(smartBox, 8)
        smartBox.addActionListener { settings.smartVoice = smartBox.isSelected }
        c.body.addRow(micTestButton, 10)
        c.body.addRow(micOut, 6)
        c.body.addRow(label("Words it mishears (one per line:  heard = meant)", 12f, Palette.MUTED, bold = true), 12)
        c.body.addRow(framed(fixes), 4)
        c.body.addRow(FlatButton("Save word fixes", ButtonStyle.SECONDARY) {
            settings.wordFixes = fixes.text; rt.applyWordFixes()
            micOut.text = wrap("Saved ${VoiceCorrector.parseCustom(fixes.text).size} word fix(es).", 330)
        }, 8)
        return c
    }

    private fun buildCalibrate(): Card {
        val c = Card("4 · Calibrate (once)")
        c.body.addRow(note("Start a Training Camp battle in BlueStacks, then press the button and click the bridges, your four cards and the ends of the pink elixir bar.", 330), 0)
        c.body.addRow(FlatButton("Calibrate on the BlueStacks screen", ButtonStyle.SECONDARY) { openCalibration() }, 10)
        return c
    }

    private fun buildOptions(): Card {
        val c = Card("5 · Options")
        c.body.addRow(label("How cards are placed", 12f, Palette.MUTED, bold = true), 0)
        c.body.addRow(tapCombo, 4)
        tapCombo.addActionListener { settings.tapMode = TapMode.values()[tapCombo.selectedIndex] }
        c.body.addRow(label("Not enough elixir", 12f, Palette.MUTED, bold = true), 10)
        c.body.addRow(policyCombo, 4)
        policyCombo.addActionListener { settings.elixirPolicy = ElixirPolicy.values()[policyCombo.selectedIndex] }
        c.body.addRow(streamBox, 10)
        streamBox.addActionListener { settings.streaming = streamBox.isSelected }
        c.body.addRow(label("Drag duration (ms)", 12f, Palette.MUTED, bold = true), 10)
        c.body.addRow(swipeSpinner, 4)
        swipeSpinner.maximumSize = Dimension(110, 30); swipeSpinner.alignmentX = 0f
        swipeSpinner.addChangeListener { settings.swipeMs = swipeSpinner.value as Int }
        c.body.addRow(note("Settings apply the next time you press Start.", 330), 8)
        return c
    }

    private fun buildLive(): Card {
        val c = Card("Live")
        c.body.addRow(startButton, 0)
        c.body.addRow(notice, 6)
        c.body.addRow(heard, 10)
        c.body.addRow(action, 4)
        c.body.addRow(label("Elixir", 12f, Palette.MUTED, bold = true), 12)
        c.body.addRow(hbox(elixirBar, elixirText, gap = 10).also { it.maximumSize = Dimension(Int.MAX_VALUE, 22) }, 4)
        c.body.addRow(label("Your hand", 12f, Palette.MUTED, bold = true), 10)
        c.body.addRow(hbox(*handLabels.toTypedArray(), gap = 14), 4)
        c.body.addRow(nextLabel, 2)
        return c
    }

    private fun buildHealth(): Card {
        val c = Card("Is it working?")
        c.body.addRow(lights, 0)
        c.body.addRow(FlatButton("Test screen reading (8 s)", ButtonStyle.SECONDARY) { rt.testScreen(8000)?.let { notice.text = wrap(it, 330) } }, 12)
        c.body.addRow(FlatButton("Test tap (plays your card 1)", ButtonStyle.SECONDARY) { rt.testTap()?.let { notice.text = wrap(it, 330) } }, 8)
        return c
    }

    private fun buildTry(): Card {
        val c = Card("Try a command")
        c.body.addRow(note("Type what you would say, for example: drop valkyrie in the middle then fireball the right bridge.", 330), 0)
        c.body.addRow(commandField, 8)
        commandField.addActionListener { sendTyped() }
        c.body.addRow(hbox(
            FlatButton("Send (while running)", ButtonStyle.PRIMARY) { sendTyped() },
            FlatButton("Explain only", ButtonStyle.SECONDARY) { explainOut.text = rt.explain(commandField.text) },
        ), 8)
        c.body.addRow(framed(explainOut), 8)
        c.body.addRow(label("Recent activity", 12f, Palette.MUTED, bold = true), 12)
        c.body.addRow(framed(logView), 4)
        c.body.addRow(FlatButton("Forget learned cards", ButtonStyle.SECONDARY) { rt.forgetTemplates() }, 10)
        c.body.addRow(note("Every tap is one you asked for. Games may forbid automation in their terms: use a secondary account.", 330), 10)
        return c
    }

    // ------------------------------------------------------------------ refresh

    private fun onTick() {
        micLevel.value = if (voiceEngine != null || micTestEngine != null) level else 0f
        tick++
        if (tick % 4 == 0) refreshSetup()
        refreshLights()
        val log = Diagnostics.recentLog(7)
        logView.text = if (log.isEmpty()) "(nothing yet)" else log.joinToString("\n")
    }

    private fun refreshLights() {
        lights.removeAll()
        rt.checks().forEachIndexed { i, ck -> lights.addRow(statusRow(ck, 330), if (i == 0) 0 else 8) }
        lights.revalidate(); lights.repaint()
    }

    private fun modelDir(): File? = DesktopVoicePack.resolve(settings.voicePack)

    private fun refreshSetup() {
        val armed = rt.armed
        val deck = settings.deck
        val lay = settings.layout
        val calibrated = lay?.calibrated == true
        val model = modelDir()
        val pack = DesktopVoicePack.packById(settings.voicePack)
        val downloading = downloadCancel != null

        heroState.text = if (armed) "● LISTENING" else "○ STOPPED"
        heroState.foreground = if (armed) Color(0xB9FFD3) else Color.WHITE
        when {
            rt.emulator == null -> hero("Connect to BlueStacks", "Open BlueStacks, switch on Android Debug Bridge in its Settings > Advanced, then press the button.", "Find BlueStacks") { findBlueStacks(false) }
            deck.size != 8 -> hero("Save your 8-card deck", "Type the eight cards you play, separated by commas, then press Save deck.", "Go to my deck") { deckField.requestFocusInWindow() }
            !calibrated -> hero("Calibrate once", "Start a Training Camp battle in BlueStacks first. Then click the bridges, your four cards and the ends of the pink elixir bar.", "Calibrate") { openCalibration() }
            model == null && !armed -> if (downloading) hero("Downloading the voice model", voiceStatus.text.replace(Regex("<[^>]*>"), ""), "Cancel download") { onPackButton() }
                else hero("Install the offline voice model", "Vosk listens without internet and without gaps. One-time download, about ${pack.sizeMb} MB. You can also press Start now and type commands.", "Download ${pack.label.substringBefore(',')}") { onPackButton() }
            armed -> hero("You're live", "Say a card and a place: \"Hog Rider left bridge\", \"Fireball the right tower\", \"slot two middle\". First time in a battle: say \"learn hand\" and the four cards.", "Stop controller") { toggleRun() }
            else -> hero("Ready to play", "Start a battle in Clash Royale in BlueStacks, press Start, then say a card and a place. First time: say \"learn hand\" and your four cards, left to right.", "Start") { toggleRun() }
        }
        heroTip.text = wrap(if (armed && model == null) "No voice model installed: type commands in the box below, or install the model." else "", 330)

        startButton.restyle(if (armed) "Stop" else "Start", if (armed) ButtonStyle.DANGER else ButtonStyle.PRIMARY)
        bsStatus.text = wrap(
            rt.emulator?.let { "Connected: ${it.name}" + (if (Diagnostics.frameW > 0) ", screen ${Diagnostics.frameW}x${Diagnostics.frameH}" else "") }
                ?: (if (finding) "Looking for BlueStacks..." else bsProblem.ifBlank { "Not connected yet." }), 330,
        )
        voiceStatus.text = wrap(
            if (model != null) "Voice model ready: ${DesktopVoicePack.packById(model.name).label.substringBefore(',')}." else "No voice model yet. Download it below (typed commands still work).", 330,
        )
        when {
            downloading -> packButton.restyle("Cancel download", ButtonStyle.SECONDARY)
            DesktopVoicePack.isInstalled(pack.id) -> packButton.restyle("${pack.label.substringBefore(',')} installed · click to delete", ButtonStyle.SECONDARY)
            else -> packButton.restyle("Download ${pack.label.substringBefore(',')} (${pack.sizeMb} MB)", ButtonStyle.PRIMARY)
        }
        if (!downloading) { packMeter.value = if (DesktopVoicePack.isInstalled(pack.id)) 1f else 0f }
        downloadError?.let { voiceStatus.text = wrap(it, 330) }
        if (importing) voiceStatus.text = wrap("Installing the model from your file...", 330)
        micTestButton.isEnabled = !armed
        if (armed && micTestEngine == null) micOut.text = wrap("Stop the controller to test the microphone (it is using it).", 330)
    }

    private fun hero(title: String, body: String, button: String, action: () -> Unit) {
        heroTitle.text = title
        heroBody.text = wrap(body, 330)
        heroButton?.restyle(button, ButtonStyle.LIGHT)
        heroAction = action
    }

    // ------------------------------------------------------------------ events

    private fun onEvent(e: HudEvent) {
        when (e) {
            is HudEvent.Heard -> heard.text = (if (e.partial) "… " else "“") + e.text + (if (e.partial) "" else "”") + (e.understood?.let { "   →   $it" } ?: "")
            is HudEvent.Played -> {
                action.foreground = Palette.OK
                action.text = "▶ ${e.cardName} → ${e.where}  ·  ${e.reactionMs} ms" + (if (e.waitedMs > 0) " (+${e.waitedMs} ms for elixir)" else "")
            }
            is HudEvent.Waiting -> { action.foreground = Palette.WARN; action.text = e.message }
            is HudEvent.Rejected -> { action.foreground = Palette.BAD; action.text = e.reason }
            is HudEvent.Info -> { action.foreground = Palette.MUTED; action.text = e.message }
            is HudEvent.Dispatched -> if (!e.ok) { action.foreground = Palette.BAD; action.text = "adb could not deliver the tap: check the BlueStacks light" }
        }
    }

    private fun onState(s: HudState) {
        elixirBar.value = (s.elixir / 10.0).toFloat()
        val age = s.elixirAgeMs
        val estimate = age == null || age > 2500
        elixirText.text = (if (estimate) "≈ " else "") + "%.1f".format(s.elixir)
        s.hand.forEachIndexed { i, id ->
            if (i < handLabels.size) handLabels[i].text = (id?.let { catalog.byId(it)?.name } ?: "?").let { if (it.length > 11) it.take(10) + "…" else it }
        }
        nextLabel.text = "next: " + (s.next?.let { catalog.byId(it)?.name } ?: "?") + (if (s.queued > 0) "   ·   ${s.queued} queued" else "") + (if (s.paused) "   ·   PAUSED" else "")
    }

    // ------------------------------------------------------------------ actions

    private fun findBlueStacks(auto: Boolean) {
        if (finding) return
        finding = true
        if (!auto) notice.text = ""
        settings.adbPath = adbField.text.trim()
        refreshSetup()
        object : SwingWorker<BlueStacks.Search, Unit>() {
            override fun doInBackground(): BlueStacks.Search {
                val env = System.getenv()
                val search = BlueStacks.find(BlueStacks.adbCandidates(settings.adbPath, env), settings.adbSerial.ifBlank { null }, BlueStacks.readConf(env))
                search.found?.let { f ->
                    val emu = AdbEmulator(f.adbExe, f.serial)
                    rt.emulator?.close()
                    rt.emulator = emu
                    settings.adbSerial = f.serial
                    runCatching { Frames.decode(emu.screenshotPng()) }.getOrNull()?.let { Diagnostics.frameOk(it.width, it.height) }
                }
                search.log.forEach { Diagnostics.log(it) }
                return search
            }

            override fun done() {
                finding = false
                val s = runCatching { get() }.getOrNull()
                bsProblem = if (s?.found == null) (s?.problem ?: "Could not look for BlueStacks.") else ""
                if (s?.found == null && !auto) notice.text = wrap(bsProblem, 330)
                refreshSetup()
            }
        }.execute()
    }

    private fun saveDeck() {
        val names = deckField.text.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        val found = names.map { it to catalog.findExact(it) }
        val unknown = found.filter { it.second == null }.map { it.first }
        val ids = found.mapNotNull { it.second?.id }.distinct()
        settings.deck = ids
        renderDeckNote(
            (if (unknown.isNotEmpty()) "Not recognised: ${unknown.joinToString(", ")}. Check the spelling.\n" else "") +
                (if (ids.size != 8) "A deck has 8 cards; you entered ${ids.size}.\n" else ""),
        )
        refreshSetup()
    }

    private fun renderDeckNote(warning: String = "") {
        val cards = settings.deck.mapNotNull { catalog.byId(it) }
        val withCost = cards.filter { it.elixir > 0 }
        val avg = if (withCost.isNotEmpty()) "Average cost %.1f elixir".format(withCost.sumOf { it.elixir }.toDouble() / withCost.size) else ""
        val names = cards.joinToString("  ·  ") { "${it.name} ${it.elixir}" }
        deckNote.text = wrap(listOf(warning.trim(), names, avg).filter { it.isNotEmpty() }.joinToString("\n"), 330)
    }

    private fun openCalibration() {
        if (rt.emulator == null) { notice.text = wrap("Connect to BlueStacks first.", 330); return }
        if (rt.armed) { notice.text = wrap("Stop the controller first.", 330); return }
        CalibrationDialog(frame, rt) { refreshSetup() }.isVisible = true
    }

    private fun toggleRun() {
        if (rt.armed) { stopAll(); refreshSetup(); return }
        notice.text = ""
        val problem = rt.arm()
        if (problem != null) { notice.text = wrap(problem, 330); return }
        val model = modelDir()
        if (model != null) {
            val e = VoskDesktopEngine(model, settings.smartVoice, settings.deck, settings.micName, liveListener)
            voiceEngine = e
            Diagnostics.speechEngine = e.name
            Diagnostics.speechStatus = "starting"
            e.start()
        } else {
            Diagnostics.log("no voice model installed: type commands in the window")
        }
        refreshSetup()
    }

    private fun stopAll() {
        voiceEngine?.stop(); voiceEngine = null
        micTestTimer?.stop(); micTestEngine?.stop(); micTestEngine = null
        Diagnostics.speechEngine = ""
        level = 0f
        rt.disarm()
    }

    private val liveListener = object : VoiceListener {
        override fun onPartial(text: String) { rt.onTranscript(text, false) }
        override fun onFinal(text: String) { rt.onTranscript(text, true) }
        override fun onStatus(message: String) { Diagnostics.speechStatus = message; Diagnostics.log("voice: $message") }
        override fun onFatal(message: String) {
            Diagnostics.speechErrors += 3; Diagnostics.speechStatus = message
            SwingUtilities.invokeLater { notice.text = wrap("Voice stopped: $message", 330); stopAll(); refreshSetup() }
        }
        override fun onLevel(level: Float) { this@MainWindow.level = level }
    }

    private fun sendTyped() {
        val t = commandField.text.trim()
        if (t.isEmpty()) return
        rt.typeCommand(t)
        explainOut.text = rt.explain(t)
        commandField.text = ""
    }

    // ---- voice model

    private fun onPackButton() {
        val pack = DesktopVoicePack.packById(settings.voicePack)
        downloadCancel?.let { it.set(true); return }
        if (DesktopVoicePack.isInstalled(pack.id)) {
            if (rt.armed) { notice.text = wrap("Stop the controller first.", 330); return }
            DesktopVoicePack.dir(pack.id).deleteRecursively(); downloadError = null; refreshSetup(); return
        }
        downloadError = null
        val cancel = AtomicBoolean(false)
        downloadCancel = cancel
        voiceStatus.text = wrap("Connecting...", 330)
        object : SwingWorker<com.webapp.edithai.clash.core.PackInstaller.Result, LongArray>() {
            override fun doInBackground() = DesktopVoicePack.download(pack, { d, t -> publish(longArrayOf(d, t)) }, cancel)
            override fun process(chunks: MutableList<LongArray>) {
                val (d, t) = chunks.last()
                if (t > 0) { packMeter.value = d.toFloat() / t; voiceStatus.text = wrap("%.1f of %.1f MB".format(d / 1_048_576.0, t / 1_048_576.0), 330) }
                else voiceStatus.text = wrap("%.1f MB".format(d / 1_048_576.0), 330)
            }
            override fun done() {
                downloadCancel = null
                when (val r = runCatching { get() }.getOrElse { com.webapp.edithai.clash.core.PackInstaller.Result.Failed(it.message ?: "failed") }) {
                    is com.webapp.edithai.clash.core.PackInstaller.Result.Failed -> downloadError = "Download failed: ${r.reason}. Check your internet, or use a model .zip you already have."
                    else -> downloadError = null
                }
                refreshSetup()
            }
        }.execute()
        refreshSetup()
    }

    private fun onImportZip() {
        if (rt.armed) { notice.text = wrap("Stop the controller first.", 330); return }
        val chooser = JFileChooser().also { it.dialogTitle = "Pick the Vosk model .zip"; it.fileFilter = FileNameExtensionFilter("Zip files", "zip") }
        if (chooser.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) return
        val zip = chooser.selectedFile
        val pack = DesktopVoicePack.packById(settings.voicePack)
        importing = true; downloadError = null
        refreshSetup()
        object : SwingWorker<com.webapp.edithai.clash.core.PackInstaller.Result, Unit>() {
            override fun doInBackground() = DesktopVoicePack.importZip(pack, zip)
            override fun done() {
                importing = false
                val r = runCatching { get() }.getOrNull()
                if (r is com.webapp.edithai.clash.core.PackInstaller.Result.Failed) downloadError = "That file did not work: ${r.reason}. It must be the Vosk model .zip, for example vosk-model-small-en-us-0.15.zip."
                refreshSetup()
            }
        }.execute()
    }

    // ---- microphones

    private fun refreshMics() {
        val mics = runCatching { Microphones.list() }.getOrDefault(emptyList())
        micCombo.removeAllItems()
        micCombo.addItem("Windows default microphone")
        mics.forEach { micCombo.addItem(it) }
        val saved = settings.micName
        micCombo.selectedIndex = if (saved.isBlank()) 0 else (mics.indexOfFirst { it.contains(saved, true) } + 1).coerceAtLeast(0)
        micCombo.addActionListener { settings.micName = if (micCombo.selectedIndex <= 0) "" else micCombo.selectedItem as String }
    }

    private fun onMicTest() {
        if (rt.armed) return
        micTestEngine?.let { micTestTimer?.stop(); it.stop(); micTestEngine = null; micTestButton.restyle("Test microphone (10 s)", ButtonStyle.SECONDARY); return }
        val model = modelDir()
        if (model == null) { micOut.text = wrap("Install the voice model first.", 330); return }
        micOut.text = wrap("Listening... say \"hog rider left bridge\"", 330)
        micTestButton.restyle("Stop test", ButtonStyle.SECONDARY)
        val l = object : VoiceListener {
            override fun onPartial(text: String) { SwingUtilities.invokeLater { micOut.text = wrap("… $text", 330) } }
            override fun onFinal(text: String) {
                val u = rt.understood(text)
                Diagnostics.heard(text)
                SwingUtilities.invokeLater { micOut.text = wrap("Heard: “$text”" + (if (u != null) "\nUnderstood as: “$u”" else ""), 330) }
            }
            override fun onStatus(message: String) {}
            override fun onFatal(message: String) { SwingUtilities.invokeLater { micOut.text = wrap(message, 330); endMicTest() } }
            override fun onLevel(level: Float) { this@MainWindow.level = level }
        }
        val e = VoskDesktopEngine(model, settings.smartVoice, settings.deck, settings.micName, l)
        micTestEngine = e
        e.start()
        micTestTimer = Timer(10_000) { endMicTest() }.also { it.isRepeats = false; it.start() }
    }

    private fun endMicTest() {
        micTestTimer?.stop()
        micTestEngine?.stop(); micTestEngine = null
        level = 0f
        micTestButton.restyle("Test microphone (10 s)", ButtonStyle.SECONDARY)
        if (micOut.text.contains("Listening")) micOut.text = wrap("Nothing was heard. Check the microphone choice and Windows Settings > Privacy > Microphone.", 330)
    }
}
