package com.webapp.edithai.clash.desktop

import java.io.File

/** Finding adb and the BlueStacks emulator on a Windows PC. Pure where it can be, so it is unit-tested. */
object BlueStacks {

    /**
     * adb programs worth trying, best first: the one you saved, BlueStacks' own HD-Adb.exe, the Android SDK's, then
     * whatever "adb" is on the PATH. Using one adb consistently matters: two different adb versions kill each
     * other's background server.
     */
    fun adbCandidates(saved: String?, env: Map<String, String>, exists: (String) -> Boolean = { File(it).isFile }): List<String> {
        val out = LinkedHashSet<String>()
        if (!saved.isNullOrBlank() && exists(saved)) out += saved
        val bases = listOfNotNull(env["ProgramFiles"], env["ProgramFiles(x86)"], "C:\\Program Files")
        for (b in bases) for (dir in listOf("BlueStacks_nxt", "BlueStacks_msi5", "BlueStacks")) {
            val p = File(File(b, dir), "HD-Adb.exe").path
            if (exists(p)) out += p
        }
        val sdk = listOfNotNull(env["ANDROID_HOME"], env["ANDROID_SDK_ROOT"], env["LOCALAPPDATA"]?.let { File(it, "Android\\Sdk").path })
        for (s in sdk) {
            val p = File(File(s, "platform-tools"), "adb.exe").path
            if (exists(p)) out += p
        }
        out += "adb"
        return out.toList()
    }

    /** Where BlueStacks keeps its settings, including the adb port of each instance. */
    fun configPaths(env: Map<String, String>): List<String> {
        val bases = listOfNotNull(env["ProgramData"], "C:\\ProgramData")
        return bases.flatMap { b -> listOf("BlueStacks_nxt", "BlueStacks_msi5").map { File(File(b, it), "bluestacks.conf").path } }
    }

    /** Pulls every `...adb_port="5555"` value out of bluestacks.conf. */
    fun parseConfPorts(text: String): List<Int> =
        Regex("adb_port\\s*=\\s*\"?(\\d{4,5})\"?").findAll(text).mapNotNull { it.groupValues[1].toIntOrNull() }
            .filter { it in 1024..65535 }.distinct().toList()

    /** Ports to try with `adb connect`: the ones BlueStacks wrote down, then the usual first instances (5555, 5565...). */
    fun candidatePorts(fromConfig: List<Int>): List<Int> =
        (fromConfig + listOf(5555, 5565, 5575, 5585, 5556, 5557)).distinct()

    /** Which listed device to use: the one you used last time, else an emulator-looking one, else any online one. */
    fun pickDevice(devices: List<Adb.DeviceEntry>, preferred: String?): Adb.DeviceEntry? {
        val online = devices.filter { it.online }
        if (online.isEmpty()) return null
        online.firstOrNull { it.serial == preferred }?.let { return it }
        online.firstOrNull { it.serial.startsWith("127.0.0.1:") || it.serial.startsWith("localhost:") || it.serial.startsWith("emulator-") }?.let { return it }
        return online.first()
    }

    class Found(val adbExe: String, val serial: String)

    /** Result of a search: what was found, or a plain-English reason and what to try. */
    class Search(val found: Found?, val problem: String?, val log: List<String>)

    /**
     * Finds a running emulator. [adbs] come from [adbCandidates]; [confText] is the contents of bluestacks.conf if it
     * could be read. Runs `adb devices` and, if nothing is listed, `adb connect 127.0.0.1:<port>` for the likely ports.
     */
    fun find(adbs: List<String>, preferredSerial: String?, confText: String?, devicesOf: (String) -> List<Adb.DeviceEntry> = Adb::devices,
             connect: (String, String) -> Boolean = Adb::connect): Search {
        val log = ArrayList<String>()
        val ports = candidatePorts(confText?.let { parseConfPorts(it) } ?: emptyList())
        var sawOffline = false
        for (adb in adbs) {
            var list = devicesOf(adb)
            log += "adb: ${if (adb == "adb") "adb (from PATH)" else adb}: ${list.size} device(s) listed"
            pickDevice(list, preferredSerial)?.let { return Search(Found(adb, it.serial), null, log) }
            if (list.any { !it.online }) sawOffline = true
            for (port in ports) {
                if (connect(adb, "127.0.0.1:$port")) {
                    log += "adb: connected to 127.0.0.1:$port"
                    list = devicesOf(adb)
                    pickDevice(list, "127.0.0.1:$port")?.let { return Search(Found(adb, it.serial), null, log) }
                }
            }
        }
        val reason = when {
            sawOffline -> "BlueStacks is listed but offline. Restart BlueStacks, then press Find BlueStacks again."
            else -> "No emulator found. Open BlueStacks, go to Settings > Advanced, switch on Android Debug Bridge, Save, then press Find BlueStacks again."
        }
        return Search(null, reason, log)
    }

    /** Reads bluestacks.conf if it exists (Windows only; null elsewhere). */
    fun readConf(env: Map<String, String>): String? =
        configPaths(env).map { File(it) }.firstOrNull { it.isFile }?.let { runCatching { it.readText() }.getOrNull() }
}
