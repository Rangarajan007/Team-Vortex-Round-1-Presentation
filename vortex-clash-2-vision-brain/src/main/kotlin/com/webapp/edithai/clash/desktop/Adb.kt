package com.webapp.edithai.clash.desktop

import com.webapp.edithai.clash.core.GesturePlan
import com.webapp.edithai.clash.core.TapMode
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class AdbException(message: String) : Exception(message)

/** What the controller needs from a running emulator: a screenshot, and a way to run a shell command on it. */
interface Emulator {
    val name: String
    /** A PNG screenshot of the emulator's screen. Throws [AdbException] with a readable reason. */
    fun screenshotPng(): ByteArray
    /** Runs one Android shell command (for example "input swipe ..."). True when it was delivered and finished. */
    fun shell(command: String): Boolean
    fun close() {}
}

/** The Android `input` commands for a gesture. Pure, so the exact text is unit-tested. */
object InputCommands {
    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Int): String =
        "input swipe ${x1.toInt()} ${y1.toInt()} ${x2.toInt()} ${y2.toInt()} $durationMs"

    fun tap(x: Float, y: Float): String = "input tap ${x.toInt()} ${y.toInt()}"

    /** Tap the card, wait a moment, tap the arena: one shell line, so the pause is on the emulator, not on the PC. */
    fun tapTap(plan: GesturePlan, gapMs: Int = 120): String {
        val gap = "0.%03d".format(gapMs.coerceIn(10, 900))
        return "${tap(plan.from.x, plan.from.y)} && sleep $gap && ${tap(plan.to.x, plan.to.y)}"
    }

    fun forPlan(plan: GesturePlan, swipeMs: Int): String = when {
        plan.selectOnly -> tap(plan.from.x, plan.from.y)
        plan.mode == TapMode.DRAG -> swipe(plan.from.x, plan.from.y, plan.to.x, plan.to.y, swipeMs)
        else -> tapTap(plan)
    }
}

/** Plain adb plumbing: run the command-line tool, read its answers. */
object Adb {
    class Result(val exit: Int, val out: ByteArray, val err: String) {
        val text: String get() = out.toString(Charsets.UTF_8)
        val ok: Boolean get() = exit == 0
    }

    class DeviceEntry(val serial: String, val state: String) {
        val online: Boolean get() = state == "device"
    }

    /** Starts [cmd], collects everything it prints, and gives up after [timeoutMs]. Never throws. */
    fun run(cmd: List<String>, timeoutMs: Long): Result {
        val p = try {
            ProcessBuilder(cmd).start()
        } catch (e: IOException) {
            return Result(-1, ByteArray(0), "could not start ${cmd.first()}: ${e.message}")
        }
        runCatching { p.outputStream.close() }
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val t1 = thread(isDaemon = true, name = "adb-out") { runCatching { p.inputStream.copyTo(out) } }
        val t2 = thread(isDaemon = true, name = "adb-err") { runCatching { p.errorStream.copyTo(err) } }
        if (!p.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
            p.destroyForcibly()
            t1.join(500); t2.join(500)
            return Result(-2, ByteArray(0), "timed out after ${timeoutMs / 1000}s")
        }
        t1.join(3000); t2.join(3000)
        return Result(p.exitValue(), out.toByteArray(), err.toString(Charsets.UTF_8))
    }

    /** Parses the output of `adb devices`. */
    fun parseDevices(text: String): List<DeviceEntry> =
        text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("List of devices") && !it.startsWith("*") }
            .mapNotNull { line ->
                val parts = line.split(Regex("\\s+"), limit = 2)
                if (parts.size == 2) DeviceEntry(parts[0], parts[1].trim().substringBefore(' ')) else null
            }
            .toList()

    /** `adb connect` prints "connected to ..." or "already connected to ..." on success, "failed"/"cannot" otherwise. */
    fun connectSucceeded(text: String): Boolean {
        val t = text.lowercase()
        return t.contains("connected to") && !t.contains("cannot") && !t.contains("failed") && !t.contains("unable")
    }

    fun isPng(b: ByteArray): Boolean =
        b.size > 8 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte() && b[3] == 'G'.code.toByte()

    fun devices(adbExe: String): List<DeviceEntry> {
        val r = run(listOf(adbExe, "devices"), 10_000)
        return if (r.ok) parseDevices(r.text) else emptyList()
    }

    fun connect(adbExe: String, hostPort: String): Boolean {
        val r = run(listOf(adbExe, "connect", hostPort), 6_000)
        return r.ok && connectSucceeded(r.text)
    }
}

/**
 * An Android emulator reached through adb. Taps and swipes go through ONE long-lived `adb shell` (so each play
 * does not pay for starting a new adb client); if that shell ever breaks, a one-off `adb shell` is used instead.
 */
class AdbEmulator(private val adbExe: String, val serial: String) : Emulator {
    override val name: String get() = serial
    private var session: ShellSession? = null

    override fun screenshotPng(): ByteArray {
        val r = Adb.run(listOf(adbExe, "-s", serial, "exec-out", "screencap", "-p"), 20_000)
        if (!r.ok) throw AdbException("adb screenshot failed: ${r.err.trim().ifBlank { "exit code ${r.exit}" }}")
        if (!Adb.isPng(r.out)) throw AdbException("adb gave ${r.out.size} bytes that are not a PNG image")
        return r.out
    }

    @Synchronized
    override fun shell(command: String): Boolean {
        val s = session ?: ShellSession.open(adbExe, serial)?.also { session = it }
        if (s != null) {
            if (s.exec(command, 6_000)) return true
            s.close(); session = null
        }
        val r = Adb.run(listOf(adbExe, "-s", serial, "shell", command), 10_000)
        return r.ok
    }

    @Synchronized
    override fun close() { session?.close(); session = null }
}

/** One long-running `adb shell`. A marker line tells us when each command has finished. */
class ShellSession private constructor(private val process: Process) {
    private val lines = LinkedBlockingQueue<String>()
    private val stdin = process.outputStream.bufferedWriter()

    init {
        thread(isDaemon = true, name = "adb-shell-out") {
            runCatching { process.inputStream.bufferedReader().forEachLine { lines.put(it) } }
        }
        thread(isDaemon = true, name = "adb-shell-err") { runCatching { process.errorStream.copyTo(java.io.OutputStream.nullOutputStream()) } }
    }

    fun exec(command: String, timeoutMs: Long): Boolean {
        if (!process.isAlive) return false
        lines.clear()
        try {
            stdin.write("$command; echo $MARKER\n")
            stdin.flush()
        } catch (e: IOException) {
            return false
        }
        val end = System.nanoTime() + timeoutMs * 1_000_000
        while (true) {
            val left = (end - System.nanoTime()) / 1_000_000
            if (left <= 0) return false
            val line = lines.poll(minOf(left, 100L), TimeUnit.MILLISECONDS)
            if (line == null) {
                if (!process.isAlive && lines.isEmpty()) return false   // the shell died: stop waiting, the caller falls back
                continue
            }
            if (line.trim() == MARKER) return true
        }
    }

    fun close() {
        runCatching { stdin.write("exit\n"); stdin.flush() }
        runCatching { process.destroy() }
    }

    companion object {
        private const val MARKER = "__CLASH_DONE__"

        fun open(adbExe: String, serial: String): ShellSession? = try {
            ShellSession(ProcessBuilder(adbExe, "-s", serial, "shell").start())
        } catch (e: IOException) {
            null
        }
    }
}
