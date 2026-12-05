package com.webapp.edithai.clash.voice

import org.junit.Assert.*
import org.junit.Test

/** The pieces of the Vosk (offline speech) layer that do not need a microphone or a model. */
class VoiceTest {
    @Test fun readsVoskAnswers() {
        assertEquals("slot two middle", JsonLite.stringField("{\n  \"text\" : \"slot two middle\"\n}", "text"))
        assertEquals("slot", JsonLite.stringField("{ \"partial\" : \"slot\" }", "partial"))
        assertEquals("", JsonLite.stringField("{ \"text\" : \"\" }", "text"))
        assertEquals("say \"hi\"", JsonLite.stringField("{\"text\":\"say \\\"hi\\\"\"}", "text"))
        assertEquals("é", JsonLite.stringField("{\"text\":\"\\u00e9\"}", "text"))
        assertNull(JsonLite.stringField("{\"other\":\"x\"}", "text"))
        assertNull(JsonLite.stringField(null, "text"))
    }

    @Test fun anUnfinishedOrBrokenAnswerNeverThrows() {
        assertNull(JsonLite.stringField("{\"text\" : \"cut off", "text"))
        assertNull(JsonLite.stringField("", "text"))
        assertNull(JsonLite.stringField("not json at all", "text"))
    }

    @Test fun controlEscapesInAnAnswerAreDecoded() {
        assertEquals("a\nb\tc", JsonLite.stringField("{\"text\":\"a\\nb\\tc\"}", "text"))
    }

    @Test fun everyVoicePackIsAnHttpsDownloadOfAVoskModel() {
        for (p in DesktopVoicePack.PACKS) {
            assertTrue(p.id, p.urls.isNotEmpty())
            assertTrue(p.id, p.urls.all { it.startsWith("https://") && it.endsWith(".zip") })
            assertTrue(p.id, p.sizeMb in 10..200)
        }
        assertEquals("pack ids are unique", DesktopVoicePack.PACKS.size, DesktopVoicePack.PACKS.map { it.id }.toSet().size)
    }

    @Test fun anUnknownPackIdFallsBackToTheFirstPack() {
        assertEquals(DesktopVoicePack.PACKS.first().id, DesktopVoicePack.packById("klingon").id)
        assertEquals("en-in", DesktopVoicePack.packById("en-in").id)
    }

    @Test fun nothingIsInstalledInAFreshHomeFolder() {
        val old = System.getProperty("user.home")
        val tmp = java.nio.file.Files.createTempDirectory("clash-home").toFile()
        try {
            System.setProperty("user.home", tmp.path)
            assertFalse(DesktopVoicePack.isInstalled("en-us"))
            assertNull(DesktopVoicePack.resolve("en-us"))
            // an installed pack is found, and a different preferred pack falls back to it
            val dir = DesktopVoicePack.dir("en-in")
            java.io.File(dir, "am").mkdirs(); java.io.File(dir, "conf").mkdirs()
            assertTrue(DesktopVoicePack.isInstalled("en-in"))
            assertEquals(dir, DesktopVoicePack.resolve("en-us"))
        } finally {
            System.setProperty("user.home", old)
            tmp.deleteRecursively()
        }
    }

    @Test fun microphoneLevelIsSilentForSilenceAndCappedForNoise() {
        assertEquals(0f, Microphones.level(ByteArray(2000), 2000), 0f)
        val loud = ByteArray(2000) { if (it % 2 == 0) 0 else 0x7f.toByte() } // little-endian samples near +32512
        assertEquals(1f, Microphones.level(loud, 2000), 0f)
    }
}
