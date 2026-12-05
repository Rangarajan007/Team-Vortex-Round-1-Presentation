package com.webapp.edithai.clash.core

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Downloads an offline voice model (a Vosk model zip) and installs it into a folder, atomically: the old pack
 * stays usable until the new one is complete and checked. Plain JVM, so it is unit-tested with a local file:// zip.
 */
object PackInstaller {
    sealed interface Result {
        data class Ok(val files: Int) : Result
        data class Failed(val reason: String) : Result
        object Cancelled : Result
    }

    /** A Vosk model folder always has these two sub-folders. */
    fun looksLikeVoskModel(dir: File): Boolean = File(dir, "am").isDirectory && File(dir, "conf").isDirectory

    /**
     * [urls] are tried in order (mirrors). [workDir] holds the partial download and the unpacked staging copy;
     * [target] is replaced only on success. [onProgress] gets (bytesDone, bytesTotal or -1).
     */
    fun install(
        urls: List<String>,
        target: File,
        workDir: File,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
        cancel: AtomicBoolean = AtomicBoolean(false),
    ): Result {
        workDir.mkdirs()
        val zip = File(workDir, "pack.zip.part")
        var lastError = "no download address"
        for (u in urls) {
            if (cancel.get()) return Result.Cancelled
            try {
                download(u, zip, onProgress, cancel)
                if (cancel.get()) { zip.delete(); return Result.Cancelled }
                return unpack(zip, target, workDir)
            } catch (e: CancelledException) {
                zip.delete(); return Result.Cancelled
            } catch (e: Exception) {
                lastError = "${e.javaClass.simpleName}: ${e.message ?: "failed"} (${hostOf(u)})"
                zip.delete()
            }
        }
        return Result.Failed(lastError)
    }

    private class CancelledException : IOException("cancelled")

    private fun hostOf(u: String) = runCatching { URI(u).host ?: "local file" }.getOrDefault(u)

    private fun download(url: String, out: File, onProgress: (Long, Long) -> Unit, cancel: AtomicBoolean) {
        var current = url
        var hops = 0
        while (true) {
            val conn = URI(current).toURL().openConnection()
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            if (conn is HttpURLConnection) {
                conn.instanceFollowRedirects = false
                val code = conn.responseCode
                if (code in 301..308 && code != 304 && code != 305 && code != 306) {
                    val loc = conn.getHeaderField("Location") ?: throw IOException("redirect without a Location")
                    conn.disconnect()
                    if (++hops > 6) throw IOException("too many redirects")
                    current = URI(current).resolve(loc).toString()
                    continue
                }
                if (code != 200) { conn.disconnect(); throw IOException("server answered HTTP $code") }
            }
            val total = conn.contentLengthLong
            var done = 0L
            conn.getInputStream().use { input ->
                out.outputStream().use { sink ->
                    val buf = ByteArray(64 * 1024)
                    var lastReport = 0L
                    while (true) {
                        if (cancel.get()) throw CancelledException()
                        val n = input.read(buf)
                        if (n < 0) break
                        sink.write(buf, 0, n)
                        done += n
                        val now = System.nanoTime()
                        if (now - lastReport > 150_000_000L) { lastReport = now; onProgress(done, total) }
                    }
                }
            }
            if (total > 0 && done != total) throw IOException("download cut off at $done of $total bytes")
            onProgress(done, if (total > 0) total else done)
            return
        }
    }

    private fun unpack(zip: File, target: File, workDir: File): Result {
        val staging = File(workDir, "staging")
        staging.deleteRecursively()
        val files = try {
            ZipUtil.unzipStrippingTop(zip, staging)
        } catch (e: Exception) {
            staging.deleteRecursively(); zip.delete()
            return Result.Failed("the download is not a valid zip file (${e.message})")
        }
        if (!looksLikeVoskModel(staging)) {
            staging.deleteRecursively(); zip.delete()
            return Result.Failed("the download is not a Vosk voice model (no am/ and conf/ folders)")
        }
        target.deleteRecursively()
        target.parentFile?.mkdirs()
        if (!staging.renameTo(target)) {
            // Different file systems: copy instead.
            staging.copyRecursively(target, overwrite = true)
            staging.deleteRecursively()
        }
        zip.delete()
        return Result.Ok(files)
    }
}
