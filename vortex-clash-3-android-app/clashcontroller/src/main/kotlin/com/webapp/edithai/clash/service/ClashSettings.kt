package com.webapp.edithai.clash.service

import android.content.Context
import android.util.Base64
import com.webapp.edithai.clash.core.*
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder

enum class EnginePref { AUTO, VOSK, ANDROID }

/** Everything the user configures or the app learns, persisted in SharedPreferences. */
class ClashSettings(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("clash_controller", Context.MODE_PRIVATE)

    /** Card ids of the 8-card deck, in any order. */
    var deck: List<String>
        get() = sp.getString("deck", "")!!.split(',').filter { it.isNotBlank() }
        set(v) = sp.edit().putString("deck", v.joinToString(",")).apply()

    /** Per-card elixir cost corrections ("valkyrie" -> 4) for when a balance patch changes a cost. */
    var costOverrides: Map<String, Int>
        get() {
            val o = runCatching { JSONObject(sp.getString("costs", "{}")!!) }.getOrDefault(JSONObject())
            return o.keys().asSequence().associateWith { o.getInt(it) }
        }
        set(v) = sp.edit().putString("costs", JSONObject(v as Map<*, *>).toString()).apply()

    var tapMode: TapMode
        get() = enumOr(TapMode.DRAG, sp.getString("tapMode", null))
        set(v) = sp.edit().putString("tapMode", v.name).apply()

    var elixirPolicy: ElixirPolicy
        get() = enumOr(ElixirPolicy.WAIT, sp.getString("policy", null))
        set(v) = sp.edit().putString("policy", v.name).apply()

    /**
     * What a card named on its own ("hog rider") does. The default recognises the card and waits for a place; the
     * other option plays it at once at its usual spot (attackers at the bridge, spells on the tower, the rest in the middle).
     */
    var bareCardMode: BareCardMode
        get() = enumOr(BareCardMode.WAIT_FOR_LOCATION, sp.getString("bareCard2", null))
        set(v) = sp.edit().putString("bareCard2", v.name).apply()

    /** Read short answers aloud ("Knight selected."). The microphone ignores the phone's own voice while it speaks. */
    var spokenFeedback: Boolean
        get() = sp.getBoolean("spoken", true)
        set(v) { sp.edit().putBoolean("spoken", v).apply() }

    /**
     * Check how sure the recogniser is: unclear sentences are not used, and uncertain ones are confirmed first.
     * Needs finished sentences, so the game reacts after you stop speaking instead of word by word.
     */
    var confidenceChecks: Boolean
        get() = sp.getBoolean("confidence", true)
        set(v) { sp.edit().putBoolean("confidence", v).apply() }

    /** The player's own card aliases, one card per line: `mega knight = big boy, mk` (see CardAliases). */
    var cardAliases: String
        get() = sp.getString("cardAliases", "") ?: ""
        set(v) { sp.edit().putString("cardAliases", v).apply() }

    /** The microphone permission was requested at least once (to tell "never asked" from "denied for good"). */
    var micAsked: Boolean
        get() = sp.getBoolean("micAsked", false)
        set(v) { sp.edit().putBoolean("micAsked", v).apply() }

    /** Language for the Android recogniser: English with an Indian accent model, or a US one. */
    var speechLanguage: String
        get() = sp.getString("speechLang", null) ?: "en-IN"
        set(v) { sp.edit().putString("speechLang", v).apply() }

    var engine: EnginePref
        get() = enumOr(EnginePref.AUTO, sp.getString("engine", null))
        set(v) = sp.edit().putString("engine", v.name).apply()

    /** Which offline voice pack to prefer when more than one is installed (see [VoicePack]). */
    var voicePack: String
        get() = sp.getString("voicePack", null) ?: "en-us"
        set(v) { sp.edit().putString("voicePack", v).apply() }

    /**
     * "Smart" voice: hand Vosk the list of words you are likely to say (your deck + the commands) so it prefers them
     * ("slot" instead of "lot"). Turn it off ("Open") to let Vosk listen for any English word.
     */
    var smartVoice: Boolean
        get() = sp.getBoolean("smartVoice", true)
        set(v) { sp.edit().putBoolean("smartVoice", v).apply() }

    /** The user's own "heard = meant" corrections, one per line (see VoiceCorrector.parseCustom). */
    var wordFixes: String
        get() = sp.getString("wordFixes", "") ?: ""
        set(v) { sp.edit().putString("wordFixes", v).apply() }

    /** The user chose to skip the "install the offline voice pack" step. */
    var voiceSkipped: Boolean
        get() = sp.getBoolean("voiceSkipped", false)
        set(v) { sp.edit().putBoolean("voiceSkipped", v).apply() }

    /** Act on partial speech results (fast) instead of waiting for the recogniser's final result. */
    var streaming: Boolean
        get() = sp.getBoolean("streaming", true)
        set(v) = sp.edit().putBoolean("streaming", v).apply()

    var layout: ScreenLayout?
        get() = sp.getString("layout", null)?.let { runCatching { layoutFromJson(JSONObject(it)) }.getOrNull() }
        set(v) { if (v == null) sp.edit().remove("layout").apply() else sp.edit().putString("layout", layoutToJson(v).toString()).apply() }

    var templates: Map<String, List<FloatArray>>
        get() {
            val raw = sp.getString("templates", null) ?: return emptyMap()
            return runCatching {
                val o = JSONObject(raw)
                o.keys().asSequence().associateWith { id ->
                    val a = o.getJSONArray(id)
                    (0 until a.length()).map { decodeFloats(a.getString(it)) }
                }
            }.getOrDefault(emptyMap())
        }
        set(v) {
            val o = JSONObject()
            for ((id, list) in v) o.put(id, JSONArray(list.map { encodeFloats(it) }))
            sp.edit().putString("templates", o.toString()).apply()
        }

    fun clearTemplates() = sp.edit().remove("templates").apply()

    private inline fun <reified E : Enum<E>> enumOr(default: E, name: String?): E =
        name?.let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: default

    companion object {
        fun layoutToJson(l: ScreenLayout): JSONObject = JSONObject().apply {
            put("w", l.screenW); put("h", l.screenH)
            put("bl", pt(l.bridgeLeft)); put("br", pt(l.bridgeRight))
            put("slots", JSONArray(l.slots.map { pt(it) }))
            l.nextCard?.let { put("next", pt(it)) }
            put("el", pt(l.elixirLeft)); put("er", pt(l.elixirRight))
            put("aspect", l.tileAspect.toDouble()); put("cal", l.calibrated)
        }

        fun layoutFromJson(o: JSONObject): ScreenLayout = ScreenLayout(
            screenW = o.getInt("w"), screenH = o.getInt("h"),
            bridgeLeft = unpt(o.getJSONArray("bl")), bridgeRight = unpt(o.getJSONArray("br")),
            slots = o.getJSONArray("slots").let { a -> (0 until a.length()).map { unpt(a.getJSONArray(it)) } },
            nextCard = o.optJSONArray("next")?.let { unpt(it) },
            elixirLeft = unpt(o.getJSONArray("el")), elixirRight = unpt(o.getJSONArray("er")),
            tileAspect = o.optDouble("aspect", 1.0).toFloat(), calibrated = o.optBoolean("cal", false),
        )

        private fun pt(p: Pt) = JSONArray().put(p.x.toDouble()).put(p.y.toDouble())
        private fun unpt(a: JSONArray) = Pt(a.getDouble(0).toFloat(), a.getDouble(1).toFloat())

        fun encodeFloats(f: FloatArray): String {
            val bb = ByteBuffer.allocate(f.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            for (x in f) bb.putFloat(x)
            return Base64.encodeToString(bb.array(), Base64.NO_WRAP)
        }

        fun decodeFloats(s: String): FloatArray {
            val bb = ByteBuffer.wrap(Base64.decode(s, Base64.NO_WRAP)).order(ByteOrder.LITTLE_ENDIAN)
            return FloatArray(bb.remaining() / 4) { bb.getFloat() }
        }
    }
}
