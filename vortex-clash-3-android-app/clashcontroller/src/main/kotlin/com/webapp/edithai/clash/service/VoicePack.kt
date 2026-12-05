package com.webapp.edithai.clash.service

import android.content.Context
import android.net.Uri
import com.webapp.edithai.clash.core.PackInstaller
import java.io.File
import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The offline voice packs (Vosk models). A pack can be
 *  - bundled into the APK at build time (Gradle task downloadVoskModel -> assets/model-en-us), or
 *  - downloaded on the phone from the setup screen into app storage (no rebuild needed).
 */
object VoicePack {
    data class Pack(val id: String, val label: String, val sizeMb: Int, val urls: List<String>, val hint: String)

    val PACKS = listOf(
        Pack(
            "en-us", "English (US)", 40,
            listOf("https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"),
            "best general choice",
        ),
        Pack(
            "en-in", "English (India)", 36,
            listOf("https://alphacephei.com/vosk/models/vosk-model-small-en-in-0.4.zip"),
            "better for Indian accents",
        ),
    )

    sealed interface Source {
        data class Installed(val pack: Pack, val dir: File) : Source
        object Bundled : Source
        object None : Source
    }

    fun packById(id: String): Pack = PACKS.firstOrNull { it.id == id } ?: PACKS.first()

    fun dir(context: Context, id: String): File = File(context.filesDir, "voice/$id")

    fun isInstalled(context: Context, id: String): Boolean = PackInstaller.looksLikeVoskModel(dir(context, id))

    fun isBundled(context: Context): Boolean = VoskSpeechEngine.isModelBundled(context)

    /** Which model the Vosk engine will use right now: the chosen pack if installed, else any installed pack, else the APK's. */
    fun resolve(context: Context, preferredId: String): Source {
        val order = listOf(packById(preferredId)) + PACKS.filter { it.id != preferredId }
        for (p in order) if (isInstalled(context, p.id)) return Source.Installed(p, dir(context, p.id))
        return if (isBundled(context)) Source.Bundled else Source.None
    }

    fun describe(context: Context, preferredId: String): String = when (val s = resolve(context, preferredId)) {
        is Source.Installed -> "Vosk offline voice, ${s.pack.label}, installed on this phone"
        Source.Bundled -> "Vosk offline voice, English (US), built into the app"
        Source.None -> "no Vosk voice pack yet"
    }

    fun delete(context: Context, id: String) { dir(context, id).deleteRecursively() }

    /**
     * Where the model bundled in the APK is copied to (Vosk needs real files, not APK assets). The copy is redone only
     * when the APK carries a different model, which the build marks with the asset file "uuid".
     * Call from a background thread. Returns the folder, or throws.
     */
    fun unpackBundled(context: Context): File {
        val assets = context.assets
        val root = VoskSpeechEngine.ASSET_DIR
        val out = File(context.filesDir, "voice/bundled")
        val stamp = File(out, ".stamp")
        val want = runCatching { assets.open("$root/uuid").use { it.readBytes().toString(Charsets.UTF_8).trim() } }.getOrDefault("")
        if (PackInstaller.looksLikeVoskModel(out) && stamp.isFile && stamp.readText() == want) return out
        out.deleteRecursively()
        copyAssetDir(context, root, out)
        if (!PackInstaller.looksLikeVoskModel(out)) {
            out.deleteRecursively()
            throw java.io.IOException("the voice model inside the app is incomplete (rebuild the app or install a pack)")
        }
        stamp.writeText(want)
        return out
    }

    private fun copyAssetDir(context: Context, assetPath: String, dest: File) {
        val names = context.assets.list(assetPath) ?: emptyArray()
        if (names.isEmpty()) {
            // A file (or an empty folder): copy it as a file.
            dest.parentFile?.mkdirs()
            try {
                context.assets.open(assetPath).use { input -> dest.outputStream().use { input.copyTo(it) } }
            } catch (e: java.io.FileNotFoundException) {
                dest.mkdirs()   // an empty folder, not a file
            }
            return
        }
        dest.mkdirs()
        for (n in names) copyAssetDir(context, "$assetPath/$n", File(dest, n))
    }

    /**
     * Installs a Vosk model zip the user picked (from Downloads, Drive...) without internet. [uri] comes from the
     * system file picker. Delivered on the main thread like [download].
     */
    fun importZip(context: Context, pack: Pack, uri: Uri, onDone: (PackInstaller.Result) -> Unit) {
        val app = context.applicationContext
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        Thread({
            val work = File(app.cacheDir, "voice-import")
            val res = try {
                work.deleteRecursively(); work.mkdirs()
                val copy = File(work, "picked.zip")
                val input: InputStream = app.contentResolver.openInputStream(uri) ?: throw java.io.IOException("could not open that file")
                input.use { i -> copy.outputStream().use { i.copyTo(it) } }
                PackInstaller.install(listOf(copy.toURI().toString()), dir(app, pack.id), File(work, "run"))
            } catch (t: Throwable) {
                PackInstaller.Result.Failed("${t.javaClass.simpleName}: ${t.message}")
            } finally {
                work.deleteRecursively()
            }
            main.post { onDone(res) }
        }, "clash-voiceimport").start()
    }

    /** Handle for a running download; call [cancel] to stop it. */
    class Job { internal val flag = AtomicBoolean(false); fun cancel() = flag.set(true) }

    /**
     * Downloads and installs [pack] on a background thread. [onProgress] (bytes, total or -1) and [onDone] are
     * delivered on the main thread.
     */
    fun download(
        context: Context,
        pack: Pack,
        onProgress: (Long, Long) -> Unit,
        onDone: (PackInstaller.Result) -> Unit,
    ): Job {
        val app = context.applicationContext
        val job = Job()
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        Thread({
            val res = try {
                PackInstaller.install(
                    pack.urls, dir(app, pack.id), File(app.cacheDir, "voice-download"),
                    { d, t -> main.post { onProgress(d, t) } }, job.flag,
                )
            } catch (t: Throwable) {
                PackInstaller.Result.Failed("${t.javaClass.simpleName}: ${t.message}")
            }
            main.post { onDone(res) }
        }, "clash-voicepack").start()
        return job
    }
}
