package com.webapp.edithai.clash.desktop

import com.webapp.edithai.clash.core.*
import com.webapp.edithai.clash.vision.IntArrayFrame
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.util.Random
import javax.imageio.ImageIO

/**
 * The PC app against a pretend `adb` (a small shell script): real processes, real PNG decoding, the real shared
 * vision code and Brain. It proves the chain  screenshot -> hand + elixir -> spoken command -> `input swipe`  without
 * needing BlueStacks. (It needs a Unix shell, so it is skipped on Windows.)
 */
class FakeAdbEndToEndTest {

    private val windows = System.getProperty("os.name").lowercase().contains("windows")
    private val catalog = CardCatalog.default()
    private val deck = listOf("Valkyrie", "Fireball", "Zap", "Hog Rider", "Musketeer", "Ice Spirit", "Cannon", "The Log")
        .map { catalog.findExact(it)!!.id }
    private val hand = listOf("Hog Rider", "Musketeer", "Fireball", "Zap")

    private val lay = ScreenLayout(
        1080, 1920, Pt(270f, 830f), Pt(810f, 830f),
        (0..3).map { Pt(330f + it * 160f, 1680f) }, Pt(120f, 1740f),
        Pt(216f, 1870f), Pt(1050f, 1870f), 1f, true,
    )

    // ---- a synthetic BlueStacks screen (same painter idea as the Android PipelineTest)

    private fun art(id: String): Array<IntArray> {
        val rnd = Random(id.hashCode().toLong())
        return Array(8) { IntArray(6) { (rnd.nextInt(256) shl 16) or (rnd.nextInt(256) shl 8) or rnd.nextInt(256) } }
    }

    private fun drawCard(f: IntArrayFrame, id: String, c: Pt, halfW: Int, halfH: Int) {
        val a = art(id)
        for (y in -halfH until halfH) for (x in -halfW until halfW) {
            f.set((c.x + x).toInt(), (c.y + y).toInt(), (0xFF shl 24) or a[(y + halfH) * 8 / (2 * halfH)][(x + halfW) * 6 / (2 * halfW)])
        }
    }

    private fun battlePng(file: File, bar: Double = 0.95) {
        val w = 1080; val h = 1920
        val f = IntArrayFrame(w, h)
        f.fillRect(0, 0, w, h, 0xFF30506A.toInt())
        val y = lay.elixirLeft.y.toInt(); val x0 = lay.elixirLeft.x.toInt(); val x1 = lay.elixirRight.x.toInt()
        f.fillRect(x0, y - 8, x1, y + 8, 0xFF3A1B5C.toInt())
        f.fillRect(x0, y - 8, x0 + ((x1 - x0) * bar).toInt(), y + 8, 0xFFE040C8.toInt())
        hand.forEachIndexed { i, n -> drawCard(f, catalog.findExact(n)!!.id, lay.slots[i], 62, 72) }
        drawCard(f, catalog.findExact("Valkyrie")!!.id, lay.nextCard!!, 36, 42)
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        img.setRGB(0, 0, w, h, f.pixels, 0, w)
        ImageIO.write(img, "png", file)
    }

    // ---- the pretend adb

    private class Fake(val dir: File, val adb: File, val log: File)

    private fun fake(interactiveShell: Boolean, screenshotOk: Boolean = true): Fake {
        val dir = Files.createTempDirectory("fakeadb").toFile()
        val log = File(dir, "log.txt").also { it.writeText("") }
        val png = File(dir, "screen.png")
        battlePng(png)
        val interactive = if (interactiveShell) """
            while IFS= read -r line; do
              echo "SESSION ${'$'}line" >> "${'$'}LOG"
              case "${'$'}line" in *__CLASH_DONE__*) echo "__CLASH_DONE__";; esac
              [ "${'$'}line" = "exit" ] && exit 0
            done
            exit 0
        """.trimIndent() else "exit 1"
        val screenshot = if (screenshotOk) "cat \"\$PNG\"; exit 0" else "echo 'error: device offline' >&2; exit 1"
        val script = """
            #!/bin/bash
            LOG='${log.path}'
            PNG='${png.path}'
            if [ "${'$'}1" = "-s" ]; then shift 2; fi
            case "${'$'}1" in
              devices) echo "List of devices attached"; printf '127.0.0.1:5555\tdevice\n\n'; exit 0;;
              connect) echo "connected to ${'$'}2"; exit 0;;
              exec-out) $screenshot;;
              shell)
                if [ -n "${'$'}2" ]; then echo "ONESHOT ${'$'}2" >> "${'$'}LOG"; exit 0; fi
                $interactive
                ;;
            esac
            exit 0
        """.trimIndent() + "\n"
        val adb = File(dir, "adb").also { it.writeText(script); it.setExecutable(true) }
        return Fake(dir, adb, log)
    }

    private fun waitFor(ms: Long = 10_000, cond: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (cond()) return true; Thread.sleep(40) }
        return cond()
    }

    private class Rig(val rt: DesktopRuntime, val settingsFile: File)

    private fun runtime(f: Fake, mode: TapMode): Rig {
        Diagnostics.reset()
        val file = File(Files.createTempDirectory("clashset").toFile(), "settings.properties")
        val s = DesktopSettings(file).also { it.deck = deck; it.layout = lay; it.tapMode = mode }
        val rt = DesktopRuntime(s)
        rt.emulator = AdbEmulator(f.adb.path, "127.0.0.1:5555")
        return Rig(rt, file)
    }

    private fun where(spec: TargetSpec, spell: Boolean = false) = ArenaGeometry.toScreen(lay, ArenaGeometry.resolve(spec, spell)!!)

    // ---- tests

    @Test fun learnByVoiceThenPlayByVoiceThroughAdb() {
        assumeTrue(!windows)
        val f = fake(interactiveShell = true)
        val rig = runtime(f, TapMode.DRAG); val rt = rig.rt
        val played = ArrayList<HudEvent.Played>()
        rt.eventListeners += { e -> if (e is HudEvent.Played) synchronized(played) { played += e } }
        try {
            assertNull(rt.arm())
            assertTrue("no screenshot arrived", waitFor { Diagnostics.framesOk > 0 })
            assertEquals(1080, Diagnostics.frameW); assertEquals(1920, Diagnostics.frameH)
            assertTrue("elixir bar not read", waitFor { Diagnostics.barVisible })

            rt.typeCommand("learn hand hog rider musketeer fireball zap")
            assertTrue("hand not learned", waitFor { rt.enrolledCards().size >= 4 })
            assertTrue("templates not saved", waitFor { DesktopSettings(rig.settingsFile).templates.size >= 4 })
            assertTrue(waitFor { Diagnostics.handKnown == 4 })

            rt.typeCommand("hog rider left bridge")
            val to = where(TargetSpec(Horiz.LEFT, Feature.BRIDGE))
            val expected = "SESSION input swipe 330 1680 ${to.x.toInt()} ${to.y.toInt()} 150; echo __CLASH_DONE__"
            assertTrue("no swipe reached adb. Log:\n" + f.log.readText().take(600), waitFor { f.log.readText().contains(expected) })
            assertTrue(waitFor { Diagnostics.lastTapOk == true })
            assertTrue(waitFor { synchronized(played) { played.isNotEmpty() } })
            assertEquals("Hog Rider", played.first().cardName)

            // A word the recogniser often gets wrong still plays the right slot.
            rt.typeCommand("a lot two middle")
            val mid = where(TargetSpec(Horiz.CENTER, Feature.MIDDLE))
            val expected2 = "SESSION input swipe 490 1680 ${mid.x.toInt()} ${mid.y.toInt()} 150; echo __CLASH_DONE__"
            assertTrue("slot two did not play. Log:\n" + f.log.readText().take(800), waitFor { f.log.readText().contains(expected2) })
        } finally { rt.shutdown() }
    }

    @Test fun tapThenTapModeSendsOneShellLine() {
        assumeTrue(!windows)
        val f = fake(interactiveShell = true)
        val rt = runtime(f, TapMode.TAP_TAP).rt
        try {
            assertNull(rt.arm())
            rt.typeCommand("learn hand hog rider musketeer fireball zap")
            assertTrue(waitFor { rt.enrolledCards().size >= 4 })
            assertTrue("hand not read", waitFor { Diagnostics.handKnown == 4 })
            rt.typeCommand("musketeer middle")
            val mid = where(TargetSpec(Horiz.CENTER, Feature.MIDDLE))
            val expected = "SESSION input tap 490 1680 && sleep 0.120 && input tap ${mid.x.toInt()} ${mid.y.toInt()}; echo __CLASH_DONE__"
            assertTrue("log:\n" + f.log.readText().take(600), waitFor { f.log.readText().contains(expected) })
        } finally { rt.shutdown() }
    }

    @Test fun fallsBackToAOneOffShellWhenTheLongShellBreaks() {
        assumeTrue(!windows)
        val f = fake(interactiveShell = false)
        val rt = runtime(f, TapMode.DRAG).rt
        val events = java.util.concurrent.CopyOnWriteArrayList<String>()
        rt.eventListeners += { e -> events += e.toString() }
        rt.stateListeners += { st -> if (events.lastOrNull()?.startsWith("state") != true) events += "state hand=${st.hand} queued=${st.queued}" }
        try {
            assertNull(rt.arm())
            rt.typeCommand("learn hand hog rider musketeer fireball zap")
            assertTrue(waitFor { rt.enrolledCards().size >= 4 })
            assertTrue("hand not read", waitFor { Diagnostics.handKnown == 4 })
            rt.typeCommand("hog rider left bridge")
            assertTrue("adb log:\n" + f.log.readText().take(600) + "\napp log:\n" + Diagnostics.recentLog(25).joinToString("\n") + "\nevents:\n" + events.joinToString("\n") + "\nthreads:\n" + Thread.getAllStackTraces().filter { it.key.name.startsWith("clash-") }.entries.joinToString("\n") { (t, st) -> t.name + " " + t.state + "\n    " + st.take(8).joinToString("\n    ") }, waitFor { f.log.readText().lines().any { it.startsWith("ONESHOT input swipe 330 1680 ") } })
            assertTrue(waitFor { Diagnostics.lastTapOk == true })
        } finally { rt.shutdown() }
    }

    @Test fun reportsAFailingScreenshotInPlainWords() {
        assumeTrue(!windows)
        val f = fake(interactiveShell = true, screenshotOk = false)
        val emu = AdbEmulator(f.adb.path, "127.0.0.1:5555")
        try {
            emu.screenshotPng(); fail("expected an AdbException")
        } catch (e: AdbException) {
            assertTrue(e.message!!, e.message!!.contains("device offline"))
        }
        val rt = runtime(f, TapMode.DRAG).rt
        try {
            assertNull(rt.arm())
            assertTrue(waitFor { Diagnostics.framesFailed > 0 })
            assertTrue(Diagnostics.lastFrameError!!.contains("device offline"))
            val shot = rt.checks().first { it.title == "Screen reading" }
            assertEquals(Level.BAD, shot.level)
        } finally { rt.shutdown() }
    }

    @Test fun refusesToStartUntilSetUp() {
        val s = DesktopSettings(File(Files.createTempDirectory("clashset").toFile(), "s.properties"))
        val rt = DesktopRuntime(s)
        try {
            assertTrue(rt.arm()!!.contains("BlueStacks"))
            rt.emulator = object : Emulator { override val name = "x"; override fun screenshotPng() = ByteArray(0); override fun shell(command: String) = true }
            assertTrue(rt.arm()!!.contains("Calibrate"))
            s.layout = lay
            assertTrue(rt.arm()!!.contains("deck"))
            assertFalse(rt.armed)
            assertEquals(Level.BAD, DesktopRuntime(s).checks().first().level)
        } finally { rt.shutdown() }
    }

    @Test fun showsWhatItUnderstood() {
        val s = DesktopSettings(File(Files.createTempDirectory("clashset").toFile(), "s.properties")).also { it.deck = deck; it.layout = lay }
        val rt = DesktopRuntime(s)
        try {
            assertEquals("slot two", rt.understood("a lot two"))
            assertNull(rt.understood("slot two"))
            s.wordFixes = "jackpot = slot"
            assertEquals("slot three", rt.understood("jackpot three"))
            assertTrue(rt.explain("hog rider middle").isNotBlank())
        } finally { rt.shutdown() }
    }
}
