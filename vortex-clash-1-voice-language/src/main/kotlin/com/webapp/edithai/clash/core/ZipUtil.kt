package com.webapp.edithai.clash.core

import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/** Plain-JVM zip helper (used to install the downloaded offline voice pack; unit-tested on the JVM). */
object ZipUtil {
    /**
     * Extracts [zip] into [dest]. If every entry sits under one common top-level folder (as Vosk model zips do),
     * that folder is removed, so `vosk-model-small-en-us-0.15/am/...` becomes `dest/am/...`.
     * Refuses entries that would escape [dest]. Returns the number of files written.
     */
    @Throws(IOException::class)
    fun unzipStrippingTop(zip: File, dest: File): Int {
        dest.mkdirs()
        val destRoot = dest.canonicalFile
        ZipFile(zip).use { zf ->
            val names = zf.entries().asSequence().map { it.name.replace('\\', '/') }.toList()
            val tops = names.map { it.substringBefore('/', missingDelimiterValue = "") }.toSet()
            val strip = if (tops.size == 1 && tops.first().isNotEmpty() && names.all { it.contains('/') }) tops.first() + "/" else ""
            var files = 0
            for (entry in zf.entries()) {
                var name = entry.name.replace('\\', '/')
                if (strip.isNotEmpty()) name = name.removePrefix(strip)
                if (name.isEmpty()) continue
                val out = File(destRoot, name).canonicalFile
                if (out.path != destRoot.path && !out.path.startsWith(destRoot.path + File.separator)) {
                    throw IOException("unsafe path in zip: ${entry.name}")
                }
                if (entry.isDirectory) { out.mkdirs(); continue }
                out.parentFile?.mkdirs()
                zf.getInputStream(entry).use { input -> out.outputStream().use { input.copyTo(it) } }
                files++
            }
            return files
        }
    }
}
