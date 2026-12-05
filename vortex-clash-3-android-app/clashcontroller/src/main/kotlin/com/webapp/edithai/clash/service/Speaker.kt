package com.webapp.edithai.clash.service

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Spoken feedback (Android TextToSpeech). It is short sentences only ("Knight selected."), and it can be switched off.
 *
 * While the phone is talking the microphone would hear it, so [isBusy] is true during speech and for a moment after;
 * [ClashRuntime] drops any recognised text in that time instead of treating its own voice as a command.
 */
object Speaker {
    private var tts: TextToSpeech? = null
    @Volatile private var ready = false
    @Volatile private var speaking = false
    @Volatile private var lastEndAt = 0L
    private val main = Handler(Looper.getMainLooper())
    private val waiting = ArrayDeque<String>()
    private var counter = 0

    /** The microphone must ignore what it hears right now: we are speaking, or just stopped. */
    fun isBusy(): Boolean = speaking || SystemClock.elapsedRealtime() - lastEndAt < TAIL_MS

    fun init(context: Context) {
        if (tts != null) return
        tts = TextToSpeech(context.applicationContext) { status ->
            main.post {
                val t = tts
                if (status == TextToSpeech.SUCCESS && t != null) {
                    val r = t.setLanguage(Locale.US)
                    ready = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED
                    t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) { speaking = true }
                        override fun onDone(utteranceId: String?) { speaking = false; lastEndAt = SystemClock.elapsedRealtime() }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) { speaking = false; lastEndAt = SystemClock.elapsedRealtime() }
                    })
                    while (ready && waiting.isNotEmpty()) say(waiting.removeFirst())
                } else {
                    ready = false
                    waiting.clear()
                }
            }
        }
    }

    /** Speaks [text] now, replacing anything still being said. Does nothing when speech is not available. */
    fun speak(text: String) {
        val clean = text.trim().take(220)
        if (clean.isEmpty()) return
        main.post {
            when {
                ready -> say(clean)
                tts != null -> { if (waiting.size < 3) waiting.addLast(clean) }   // still starting up
            }
        }
    }

    private fun say(text: String) {
        speaking = true
        val r = tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "clash-${counter++}")
        if (r != TextToSpeech.SUCCESS) { speaking = false; lastEndAt = SystemClock.elapsedRealtime() }
    }

    fun stopNow() {
        main.post { runCatching { tts?.stop() }; speaking = false }
    }

    fun shutdown() {
        main.post {
            runCatching { tts?.stop(); tts?.shutdown() }
            tts = null; ready = false; speaking = false; waiting.clear()
        }
    }

    private const val TAIL_MS = 600L
}
