package com.webapp.edithai.clash

import com.webapp.edithai.clash.core.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class FixesTest {

    // ------------------------------------------------------------ learn one slot

    private fun learnItem(said: String) = parse(said, *DECK).filterIsInstance<ControlItem>().first { it.kind == ControlKind.LEARN }

    @Test fun learnSlotTeachesJustThatSlot() {
        for ((said, slot) in listOf(
            "learn slot two zap" to 1,
            "learn slot 3 zap" to 2,
            "learn card one zap" to 0,
            "learn position four zap" to 3,
            "learn slot to zap" to 1,          // the recogniser writes "two" as "to"
            "learn slot four zap" to 3,
        )) {
            val l = learnItem(said)
            assertEquals("'$said'", slot, l.learnSlot)
            assertEquals("'$said'", listOf("Zap"), l.cards.map { it.name })
        }
    }

    @Test fun learnSlotKeepsOnlyTheFirstCardHeard() {
        val l = learnItem("learn slot two hog rider musketeer")
        assertEquals(1, l.learnSlot)
        assertEquals(listOf("Hog Rider"), l.cards.map { it.name })
    }

    @Test fun learnHandStillMeansTheWholeHand() {
        val l = learnItem("learn hand hog rider musketeer fireball zap")
        assertNull(l.learnSlot)
        assertEquals(4, l.cards.size)
    }

    // ------------------------------------------------------------ diagnostics

    private fun checks(armed: Boolean = true, a11y: Boolean = true) = Diagnostics.checks(armed, a11y)
    private fun levelOf(title: String, list: List<Check>) = list.first { it.title == title }.level

    @Test fun diagnosticsPointAtTheBrokenStage() {
        var now = 1_000_000L
        Diagnostics.nowFn = { now }
        Diagnostics.reset()

        // Nothing running: accessibility off is the first red line.
        var c = checks(armed = false, a11y = false)
        assertEquals(Level.BAD, levelOf("Accessibility service", c))
        assertEquals(Level.OFF, levelOf("Voice", c))

        // Frames arriving, bar and hand found, voice heard something, a tap worked: all green.
        Diagnostics.frameOk(1080, 2400); Diagnostics.barVisible = true; Diagnostics.elixirRead = 6.5
        Diagnostics.handKnown = 4
        Diagnostics.speechEngine = "Offline voice"; Diagnostics.heard("hog rider left")
        Diagnostics.tap(true, 70)
        c = checks()
        assertTrue(c.all { it.level == Level.OK })

        // Screen blocked: black frame is reported as a screen problem, not as "no elixir bar".
        Diagnostics.frameBlack = true
        assertEquals(Level.BAD, levelOf("Screen reading", checks()))
        Diagnostics.frameBlack = false

        // Calibrated at another size.
        Diagnostics.sizeMismatch = "screenshot is 1080x2340 but you calibrated at 1080x2400"
        assertTrue(checks().first { it.title == "Screen reading" }.detail.contains("calibrated"))
        Diagnostics.sizeMismatch = null

        // Frames stop for 5 s.
        now += 5_000
        assertEquals(Level.WARN, levelOf("Screen reading", checks()))

        // Android cancels taps.
        Diagnostics.tap(false, 0)
        assertEquals(Level.BAD, levelOf("Last tap", checks()))
        Diagnostics.nowFn = { System.currentTimeMillis() }
    }

    @Test fun repeatedRecogniserErrorsWithNothingHeardIsRed() {
        Diagnostics.reset()
        Diagnostics.speechEngine = "Android speech (online)"
        Diagnostics.speechStatus = "the Android recogniser needs internet"
        Diagnostics.speechErrors = 3
        val v = checks().first { it.title == "Voice" }
        assertEquals(Level.BAD, v.level)
        assertTrue(v.detail.contains("internet"))
    }

    @Test fun diagnosticsLogKeepsTheNewestFirstAndIsBounded() {
        Diagnostics.reset()
        for (i in 1..100) Diagnostics.log("line $i")
        val l = Diagnostics.recentLog(5)
        assertEquals(listOf("line 100", "line 99", "line 98", "line 97", "line 96"), l)
    }

    // ------------------------------------------------------------ zip + voice pack installer

    private fun makeZip(dir: File, entries: Map<String, String>, name: String = "pack.zip"): File {
        val f = File(dir, name)
        ZipOutputStream(f.outputStream()).use { z ->
            for ((n, body) in entries) { z.putNextEntry(ZipEntry(n)); z.write(body.toByteArray()); z.closeEntry() }
        }
        return f
    }

    private fun tmp(): File = Files.createTempDirectory("clashtest").toFile()

    @Test fun zipStripsTheSingleTopFolder() {
        val d = tmp()
        val z = makeZip(d, mapOf("vosk-model/am/final.mdl" to "a", "vosk-model/conf/model.conf" to "b"))
        val out = File(d, "out")
        assertEquals(2, ZipUtil.unzipStrippingTop(z, out))
        assertTrue(File(out, "am/final.mdl").isFile)
        assertTrue(File(out, "conf/model.conf").isFile)
    }

    @Test fun zipKeepsLayoutWhenThereIsNoCommonFolder() {
        val d = tmp()
        val z = makeZip(d, mapOf("am/final.mdl" to "a", "conf/model.conf" to "b"))
        val out = File(d, "out")
        ZipUtil.unzipStrippingTop(z, out)
        assertTrue(File(out, "am/final.mdl").isFile)
    }

    @Test fun zipRefusesPathsThatEscape() {
        val d = tmp()
        val z = makeZip(d, mapOf("../evil.txt" to "x", "ok/a.txt" to "y"))
        try { ZipUtil.unzipStrippingTop(z, File(d, "out")); fail("should have refused") } catch (e: java.io.IOException) {
            assertTrue(e.message!!.contains("unsafe"))
        }
        assertFalse(File(d, "evil.txt").exists())
    }

    private val goodModel = mapOf("vosk-model-x/am/final.mdl" to "AM", "vosk-model-x/conf/model.conf" to "CONF", "vosk-model-x/graph/g.fst" to "G")

    @Test fun installerInstallsAValidPackFromAUrl() {
        val d = tmp()
        val z = makeZip(d, goodModel)
        val target = File(d, "voice/en-us")
        var progressCalls = 0
        val r = PackInstaller.install(listOf(z.toURI().toString()), target, File(d, "work"), { _, _ -> progressCalls++ })
        assertEquals(PackInstaller.Result.Ok(3), r)
        assertTrue(PackInstaller.looksLikeVoskModel(target))
        assertTrue(progressCalls >= 1)
        assertFalse("download leftovers are cleaned up", File(d, "work/pack.zip.part").exists())
    }

    @Test fun installerTriesTheNextMirrorWhenTheFirstFails() {
        val d = tmp()
        val z = makeZip(d, goodModel)
        val r = PackInstaller.install(
            listOf(File(d, "missing.zip").toURI().toString(), z.toURI().toString()),
            File(d, "t"), File(d, "w"),
        )
        assertTrue(r is PackInstaller.Result.Ok)
    }

    @Test fun installerRejectsAZipThatIsNotAModelAndKeepsTheOldPack() {
        val d = tmp()
        val target = File(d, "voice/en-us")
        PackInstaller.install(listOf(makeZip(d, goodModel, "good.zip").toURI().toString()), target, File(d, "w"))
        assertTrue(PackInstaller.looksLikeVoskModel(target))

        val bad = makeZip(d, mapOf("top/readme.txt" to "hello"), "bad.zip")
        val r = PackInstaller.install(listOf(bad.toURI().toString()), target, File(d, "w"))
        assertTrue(r is PackInstaller.Result.Failed)
        assertTrue("the working pack is untouched", PackInstaller.looksLikeVoskModel(target))
    }

    @Test fun installerRejectsGarbageThatIsNotAZip() {
        val d = tmp()
        val junk = File(d, "junk.zip").also { it.writeText("<html>404</html>") }
        val r = PackInstaller.install(listOf(junk.toURI().toString()), File(d, "t"), File(d, "w"))
        assertTrue(r is PackInstaller.Result.Failed)
    }

    @Test fun installerCanBeCancelled() {
        val d = tmp()
        val z = makeZip(d, goodModel)
        val cancel = AtomicBoolean(true)
        val r = PackInstaller.install(listOf(z.toURI().toString()), File(d, "t"), File(d, "w"), cancel = cancel)
        assertEquals(PackInstaller.Result.Cancelled, r)
        assertFalse(File(d, "t").exists())
    }
}
