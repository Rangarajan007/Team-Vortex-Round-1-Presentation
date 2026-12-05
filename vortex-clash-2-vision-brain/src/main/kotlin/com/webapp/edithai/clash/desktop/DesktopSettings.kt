package com.webapp.edithai.clash.desktop

import com.webapp.edithai.clash.core.ElixirPolicy
import com.webapp.edithai.clash.core.Pt
import com.webapp.edithai.clash.core.ScreenLayout
import com.webapp.edithai.clash.core.TapMode
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.Properties

/** Everything you set up or the app learns, kept in one small text file (default: ~/.clash-voice/settings.properties). */
class DesktopSettings(private val file: File) {
    private val props = Properties()

    init {
        if (file.isFile) runCatching { file.inputStream().use { props.load(it) } }
    }

    @Synchronized private fun put(key: String, value: String?) {
        if (value == null) props.remove(key) else props.setProperty(key, value)
        flush()
    }

    @Synchronized private fun flush() {
        file.parentFile?.mkdirs()
        runCatching { file.outputStream().use { props.store(it, "Clash voice controller (PC) settings") } }
    }

    private fun get(key: String): String? = props.getProperty(key)

    var deck: List<String>
        get() = (get("deck") ?: "").split(',').filter { it.isNotBlank() }
        set(v) = put("deck", v.joinToString(","))

    var tapMode: TapMode
        get() = enumOr(TapMode.DRAG, get("tapMode"))
        set(v) = put("tapMode", v.name)

    var elixirPolicy: ElixirPolicy
        get() = enumOr(ElixirPolicy.WAIT, get("policy"))
        set(v) = put("policy", v.name)

    var streaming: Boolean
        get() = get("streaming")?.toBooleanStrictOrNull() ?: true
        set(v) = put("streaming", v.toString())

    var smartVoice: Boolean
        get() = get("smartVoice")?.toBooleanStrictOrNull() ?: true
        set(v) = put("smartVoice", v.toString())

    var wordFixes: String
        get() = get("wordFixes") ?: ""
        set(v) = put("wordFixes", v)

    /** The adb program to use (empty = look for BlueStacks' own, then the PATH). */
    var adbPath: String
        get() = get("adbPath") ?: ""
        set(v) = put("adbPath", v)

    /** Last emulator that worked, such as 127.0.0.1:5555. */
    var adbSerial: String
        get() = get("adbSerial") ?: ""
        set(v) = put("adbSerial", v)

    /** Part of the microphone's name (empty = Windows default microphone). */
    var micName: String
        get() = get("micName") ?: ""
        set(v) = put("micName", v)

    var voicePack: String
        get() = get("voicePack") ?: "en-us"
        set(v) = put("voicePack", v)

    /** How long a card drag takes, in milliseconds. */
    var swipeMs: Int
        get() = (get("swipeMs")?.toIntOrNull() ?: 150).coerceIn(60, 600)
        set(v) = put("swipeMs", v.coerceIn(60, 600).toString())

    var layout: ScreenLayout?
        get() = get("layout")?.let { decodeLayout(it) }
        set(v) = put("layout", v?.let { encodeLayout(it) })

    var templates: Map<String, List<FloatArray>>
        get() = props.stringPropertyNames().filter { it.startsWith("tpl.") }.associate { k ->
            k.removePrefix("tpl.") to (get(k) ?: "").split(';').filter { it.isNotBlank() }.mapNotNull { runCatching { decodeFloats(it) }.getOrNull() }
        }
        set(v) {
            props.stringPropertyNames().filter { it.startsWith("tpl.") }.forEach { props.remove(it) }
            for ((id, list) in v) props.setProperty("tpl.$id", list.joinToString(";") { encodeFloats(it) })
            flush()
        }

    fun clearTemplates() { templates = emptyMap() }

    private inline fun <reified E : Enum<E>> enumOr(default: E, name: String?): E =
        name?.let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: default

    companion object {
        fun defaultFile(): File = File(System.getProperty("user.home"), ".clash-voice/settings.properties")

        fun encodeLayout(l: ScreenLayout): String {
            val n = l.nextCard
            val nums = ArrayList<Number>()
            nums += l.screenW; nums += l.screenH
            nums += l.bridgeLeft.x; nums += l.bridgeLeft.y; nums += l.bridgeRight.x; nums += l.bridgeRight.y
            for (s in l.slots) { nums += s.x; nums += s.y }
            nums += if (n != null) 1 else 0
            nums += n?.x ?: 0f; nums += n?.y ?: 0f
            nums += l.elixirLeft.x; nums += l.elixirLeft.y; nums += l.elixirRight.x; nums += l.elixirRight.y
            nums += l.tileAspect
            nums += if (l.calibrated) 1 else 0
            return nums.joinToString(",")
        }

        fun decodeLayout(s: String): ScreenLayout? = runCatching {
            val v = s.split(',').map { it.trim().toDouble() }
            require(v.size == 23)
            fun pt(i: Int) = Pt(v[i].toFloat(), v[i + 1].toFloat())
            ScreenLayout(
                screenW = v[0].toInt(), screenH = v[1].toInt(),
                bridgeLeft = pt(2), bridgeRight = pt(4),
                slots = listOf(pt(6), pt(8), pt(10), pt(12)),
                nextCard = if (v[14] > 0.5) pt(15) else null,
                elixirLeft = pt(17), elixirRight = pt(19),
                tileAspect = v[21].toFloat(), calibrated = v[22] > 0.5,
            )
        }.getOrNull()

        fun encodeFloats(f: FloatArray): String {
            val bb = ByteBuffer.allocate(f.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            for (x in f) bb.putFloat(x)
            return Base64.getEncoder().encodeToString(bb.array())
        }

        fun decodeFloats(s: String): FloatArray {
            val bb = ByteBuffer.wrap(Base64.getDecoder().decode(s)).order(ByteOrder.LITTLE_ENDIAN)
            return FloatArray(bb.remaining() / 4) { bb.getFloat() }
        }
    }
}
