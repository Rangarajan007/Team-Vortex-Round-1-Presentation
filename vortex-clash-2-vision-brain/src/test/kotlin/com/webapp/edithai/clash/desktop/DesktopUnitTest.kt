package com.webapp.edithai.clash.desktop

import com.webapp.edithai.clash.core.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class AdbParsingTest {
    @Test fun parsesDeviceList() {
        val text = "* daemon not running; starting now at tcp:5037\n* daemon started successfully\nList of devices attached\n" +
            "127.0.0.1:5555\tdevice\nemulator-5554\toffline\nABC123\tunauthorized usb:1-1\n\n"
        val d = Adb.parseDevices(text)
        assertEquals(listOf("127.0.0.1:5555", "emulator-5554", "ABC123"), d.map { it.serial })
        assertEquals(listOf(true, false, false), d.map { it.online })
        assertEquals("unauthorized", d[2].state)
        assertTrue(Adb.parseDevices("List of devices attached\n\n").isEmpty())
        assertTrue(Adb.parseDevices("").isEmpty())
    }

    @Test fun readsConnectAnswers() {
        assertTrue(Adb.connectSucceeded("connected to 127.0.0.1:5555"))
        assertTrue(Adb.connectSucceeded("already connected to 127.0.0.1:5555\n"))
        assertFalse(Adb.connectSucceeded("failed to connect to '127.0.0.1:5555': Connection refused"))
        assertFalse(Adb.connectSucceeded("cannot connect to 127.0.0.1:5555: No connection could be made because the target machine actively refused it. (10061)"))
        assertFalse(Adb.connectSucceeded(""))
    }

    @Test fun recognisesPng() {
        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10, 0)
        assertTrue(Adb.isPng(png))
        assertFalse(Adb.isPng("error: device offline".toByteArray()))
        assertFalse(Adb.isPng(ByteArray(0)))
    }

    @Test fun buildsTheExactInputCommands() {
        val plan = GesturePlan(Pt(330.4f, 1680.9f), Pt(540f, 1000f), TapMode.DRAG)
        assertEquals("input swipe 330 1680 540 1000 150", InputCommands.forPlan(plan, 150))
        val tt = GesturePlan(Pt(330f, 1680f), Pt(540f, 1000f), TapMode.TAP_TAP)
        assertEquals("input tap 330 1680 && sleep 0.120 && input tap 540 1000", InputCommands.forPlan(tt, 150))
        assertEquals("input tap 1 2", InputCommands.tap(1.9f, 2.2f))
    }

    @Test fun runReportsAMissingProgramInsteadOfThrowing() {
        val r = Adb.run(listOf("/definitely/not/adb"), 2000)
        assertFalse(r.ok)
        assertTrue(r.err.contains("could not start"))
    }
}

class BlueStacksTest {
    private val env = mapOf(
        "ProgramFiles" to "C:\\Program Files", "LOCALAPPDATA" to "C:\\Users\\me\\AppData\\Local",
        "ProgramData" to "C:\\ProgramData",
    )

    @Test fun prefersTheSavedThenBlueStacksOwnAdbThenPath() {
        val have = setOf(File(File("C:\\Program Files", "BlueStacks_nxt"), "HD-Adb.exe").path, "D:\\tools\\adb.exe")
        val list = BlueStacks.adbCandidates("D:\\tools\\adb.exe", env) { it in have }
        assertEquals("D:\\tools\\adb.exe", list.first())
        assertTrue(list[1].endsWith("HD-Adb.exe"))
        assertEquals("adb", list.last())
        val none = BlueStacks.adbCandidates("", env) { false }
        assertEquals(listOf("adb"), none)
    }

    @Test fun readsAdbPortsFromBlueStacksConfig() {
        val conf = """
            bst.instance.Pie64.adb_port="5555"
            bst.instance.Pie64_1.adb_port="5565"
            bst.instance.Tiramisu64.status.adb_port = "5575"
            bst.instance.Tiramisu64.display_name="BlueStacks App Player"
            bst.feature.something="12"
            bst.instance.X.adb_port="80"
        """.trimIndent()
        assertEquals(listOf(5555, 5565, 5575), BlueStacks.parseConfPorts(conf))
        assertEquals(emptyList<Int>(), BlueStacks.parseConfPorts(""))
        assertEquals(listOf(5575, 5555, 5565, 5585, 5556, 5557), BlueStacks.candidatePorts(listOf(5575, 5555)))
    }

    @Test fun picksTheRightDevice() {
        val d = listOf(Adb.DeviceEntry("R58M123", "device"), Adb.DeviceEntry("127.0.0.1:5565", "device"), Adb.DeviceEntry("emulator-5554", "offline"))
        assertEquals("127.0.0.1:5565", BlueStacks.pickDevice(d, null)!!.serial)
        assertEquals("R58M123", BlueStacks.pickDevice(d, "R58M123")!!.serial)
        assertNull(BlueStacks.pickDevice(listOf(Adb.DeviceEntry("emulator-5554", "offline")), null))
        assertNull(BlueStacks.pickDevice(emptyList(), null))
    }

    @Test fun findsAnEmulatorThatIsAlreadyListed() {
        val s = BlueStacks.find(listOf("adb"), null, null, devicesOf = { listOf(Adb.DeviceEntry("127.0.0.1:5555", "device")) }, connect = { _, _ -> false })
        assertEquals("127.0.0.1:5555", s.found!!.serial)
        assertNull(s.problem)
    }

    @Test fun connectsToTheRightPortWhenNothingIsListed() {
        var connected = false
        val tried = ArrayList<String>()
        val s = BlueStacks.find(
            listOf("HD-Adb.exe"), null, "bst.instance.A.adb_port=\"5565\"",
            devicesOf = { if (connected) listOf(Adb.DeviceEntry("127.0.0.1:5565", "device")) else emptyList() },
            connect = { _, hp -> tried += hp; if (hp.endsWith(":5565")) { connected = true; true } else false },
        )
        assertEquals("127.0.0.1:5565", s.found!!.serial)
        assertEquals("127.0.0.1:5565", tried.first())   // the port BlueStacks wrote down is tried first
    }

    @Test fun explainsWhatToDoWhenNothingIsFound() {
        val s = BlueStacks.find(listOf("adb"), null, null, devicesOf = { emptyList() }, connect = { _, _ -> false })
        assertNull(s.found)
        assertTrue(s.problem!!.contains("Android Debug Bridge"))
        val off = BlueStacks.find(listOf("adb"), null, null, devicesOf = { listOf(Adb.DeviceEntry("emulator-5554", "offline")) }, connect = { _, _ -> false })
        assertTrue(off.problem!!.contains("offline"))
    }
}

class DesktopSettingsTest {
    private fun tmp() = File(Files.createTempDirectory("clashset").toFile(), "settings.properties")

    @Test fun everythingSurvivesARestart() {
        val f = tmp()
        val lay = ScreenLayout(
            1080, 1920, Pt(270f, 830.5f), Pt(810f, 831f),
            listOf(Pt(330f, 1680f), Pt(490f, 1680f), Pt(650f, 1680f), Pt(810f, 1680f)), Pt(120f, 1740f),
            Pt(216f, 1870f), Pt(1050f, 1870f), 1.05f, true,
        )
        DesktopSettings(f).apply {
            deck = listOf("valkyrie", "fireball")
            tapMode = TapMode.TAP_TAP
            elixirPolicy = ElixirPolicy.DROP
            streaming = false
            smartVoice = false
            wordFixes = "lot = slot\nmuskets = musketeer"
            adbPath = "C:\\x\\adb.exe"; adbSerial = "127.0.0.1:5565"; micName = "USB Mic"; voicePack = "en-in"
            swipeMs = 200
            layout = lay
            templates = mapOf("valkyrie" to listOf(floatArrayOf(1f, 2f, 3.5f), floatArrayOf(-1f, 0f)), "zap" to listOf(floatArrayOf(9f)))
        }
        val s = DesktopSettings(f)
        assertEquals(listOf("valkyrie", "fireball"), s.deck)
        assertEquals(TapMode.TAP_TAP, s.tapMode)
        assertEquals(ElixirPolicy.DROP, s.elixirPolicy)
        assertFalse(s.streaming); assertFalse(s.smartVoice)
        assertEquals("lot = slot\nmuskets = musketeer", s.wordFixes)
        assertEquals("C:\\x\\adb.exe", s.adbPath); assertEquals("127.0.0.1:5565", s.adbSerial)
        assertEquals("USB Mic", s.micName); assertEquals("en-in", s.voicePack); assertEquals(200, s.swipeMs)
        assertEquals(lay, s.layout)
        val t = s.templates
        assertEquals(setOf("valkyrie", "zap"), t.keys)
        assertArrayEquals(floatArrayOf(1f, 2f, 3.5f), t["valkyrie"]!![0], 0f)
        assertArrayEquals(floatArrayOf(9f), t["zap"]!![0], 0f)
        s.clearTemplates()
        assertTrue(DesktopSettings(f).templates.isEmpty())
    }

    @Test fun layoutWithoutNextCardAndDamagedValuesAreHandled() {
        val lay = ScreenLayout(720, 1280, Pt(1f, 2f), Pt(3f, 4f), List(4) { Pt(it.toFloat(), 9f) }, null, Pt(5f, 6f), Pt(7f, 8f))
        assertEquals(lay, DesktopSettings.decodeLayout(DesktopSettings.encodeLayout(lay)))
        assertNull(DesktopSettings.decodeLayout("1,2,3"))
        assertNull(DesktopSettings.decodeLayout("not,numbers"))
    }

    @Test fun defaultsWhenNothingIsSaved() {
        val s = DesktopSettings(tmp())
        assertTrue(s.deck.isEmpty()); assertEquals(TapMode.DRAG, s.tapMode); assertEquals(ElixirPolicy.WAIT, s.elixirPolicy)
        assertTrue(s.streaming); assertTrue(s.smartVoice); assertEquals(150, s.swipeMs); assertEquals("en-us", s.voicePack)
        assertNull(s.layout); assertTrue(s.templates.isEmpty())
    }
}
