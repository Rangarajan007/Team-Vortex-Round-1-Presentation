package com.webapp.edithai.clash.core

enum class Level { OK, WARN, BAD, OFF }

/** One line of the health list shown on the setup screen and, in short form, on the in-game overlay. */
data class Check(val level: Level, val title: String, val detail: String)

/**
 * Live health numbers plus a short event log, shared by the screen-capture loop, the speech engine, the taps,
 * the overlay and the setup screen. Nothing here touches Android, so it is unit-tested on the JVM.
 *
 * Why it exists: every stage of the pipeline (voice -> understanding -> screen reading -> tap) used to fail
 * silently. Now each stage reports into this object, so one screenshot of the setup screen shows which stage
 * is the broken one.
 */
object Diagnostics {
    @Volatile var nowFn: () -> Long = { System.currentTimeMillis() }
    private fun now() = nowFn()

    // --- screen reading
    @Volatile var framesOk = 0L; private set
    @Volatile var framesFailed = 0L; private set
    @Volatile var lastFrameAt = 0L; private set
    @Volatile var lastFrameError: String? = null; private set
    @Volatile var frameW = 0; private set
    @Volatile var frameH = 0; private set
    @Volatile var frameBlack = false
    @Volatile var sizeMismatch: String? = null
    @Volatile var barVisible = false
    @Volatile var barFraction = 0f
    @Volatile var elixirRead: Double? = null
    @Volatile var handKnown = 0

    // --- voice
    @Volatile var speechEngine = ""
    @Volatile var speechStatus = ""
    @Volatile var lastHeard = ""
    @Volatile var lastHeardAt = 0L
    @Volatile var speechErrors = 0

    // --- taps
    @Volatile var lastTapOk: Boolean? = null; private set
    @Volatile var lastTapMs = 0L; private set
    @Volatile var lastTapAt = 0L; private set

    private val log = ArrayDeque<String>()

    fun reset() {
        framesOk = 0; framesFailed = 0; lastFrameAt = 0; lastFrameError = null; frameW = 0; frameH = 0
        frameBlack = false; sizeMismatch = null; barVisible = false; barFraction = 0f; elixirRead = null; handKnown = 0
        speechEngine = ""; speechStatus = ""; lastHeard = ""; lastHeardAt = 0; speechErrors = 0
        lastTapOk = null; lastTapMs = 0; lastTapAt = 0
        synchronized(log) { log.clear() }
    }

    fun frameOk(w: Int, h: Int) { framesOk++; lastFrameAt = now(); frameW = w; frameH = h; lastFrameError = null }
    fun frameFailed(reason: String) { framesFailed++; lastFrameError = reason }
    fun heard(text: String) { lastHeard = text; lastHeardAt = now() }
    fun tap(ok: Boolean, tookMs: Long) { lastTapOk = ok; lastTapMs = tookMs; lastTapAt = now() }

    fun log(message: String) {
        synchronized(log) {
            log.addLast(message)
            while (log.size > 40) log.removeFirst()
        }
    }

    fun recentLog(max: Int = 12): List<String> = synchronized(log) { log.toList().takeLast(max).reversed() }

    private fun ageText(at: Long): String {
        if (at == 0L) return "never"
        val s = (now() - at) / 1000
        return if (s < 2) "just now" else "${s}s ago"
    }

    /**
     * The health list. [armed] = the controller is running; [a11yOn] = the accessibility service is connected;
     * [canReadScreen] = Android 11+.
     */
    fun checks(armed: Boolean, a11yOn: Boolean, canReadScreen: Boolean = true): List<Check> {
        val out = ArrayList<Check>()
        out += if (a11yOn) Check(Level.OK, "Accessibility service", "connected (this is what taps)")
        else Check(Level.BAD, "Accessibility service", "off: turn it on in Accessibility settings")

        val age = if (lastFrameAt == 0L) Long.MAX_VALUE else now() - lastFrameAt
        out += when {
            !canReadScreen -> Check(Level.WARN, "Screen reading", "needs Android 11+; slot commands still work")
            sizeMismatch != null -> Check(Level.BAD, "Screen reading", sizeMismatch!!)
            frameBlack -> Check(Level.BAD, "Screen reading", "the screenshot is black: the game or phone is blocking screenshots")
            framesOk == 0L && framesFailed > 0 -> Check(Level.BAD, "Screen reading", "failed: ${lastFrameError ?: "unknown error"}")
            framesOk == 0L -> Check(Level.OFF, "Screen reading", if (armed) "waiting for the first frame..." else "starts with the controller (or Test screen)")
            age > 3000 -> Check(Level.WARN, "Screen reading", "no new frame for ${age / 1000}s")
            else -> Check(Level.OK, "Screen reading", "$framesOk frames, ${frameW}x$frameH")
        }

        out += when {
            framesOk == 0L || age > 3000 -> Check(Level.OFF, "Elixir bar", "no screen frames yet")
            barVisible -> Check(Level.OK, "Elixir bar", "reading %.1f".format(elixirRead ?: 0.0))
            else -> Check(Level.WARN, "Elixir bar", "not detected: during a match drag E-L / E-R onto the pink bar and Save")
        }

        out += when {
            framesOk == 0L || age > 3000 -> Check(Level.OFF, "Hand cards", "no screen frames yet")
            handKnown > 0 -> Check(Level.OK, "Hand cards", "$handKnown of 4 recognised")
            else -> Check(Level.WARN, "Hand cards", "none recognised: say \"learn hand\" and the four cards")
        }

        out += when {
            speechEngine.isEmpty() -> Check(Level.OFF, "Voice", "not listening")
            speechErrors >= 3 && lastHeardAt == 0L -> Check(Level.BAD, "Voice", "$speechEngine: $speechStatus")
            lastHeardAt != 0L -> Check(Level.OK, "Voice", "$speechEngine, heard \"${lastHeard.take(40)}\" ${ageText(lastHeardAt)}")
            else -> Check(Level.WARN, "Voice", "$speechEngine: $speechStatus (nothing heard yet)")
        }

        out += when (lastTapOk) {
            null -> Check(Level.OFF, "Last tap", "none yet")
            true -> Check(Level.OK, "Last tap", "accepted by Android in ${lastTapMs} ms, ${ageText(lastTapAt)}")
            false -> Check(Level.BAD, "Last tap", "Android cancelled it ${ageText(lastTapAt)}: try Tap style TAP_TAP")
        }
        return out
    }
}
