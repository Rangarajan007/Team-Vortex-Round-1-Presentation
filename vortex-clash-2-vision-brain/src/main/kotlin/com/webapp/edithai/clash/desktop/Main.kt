package com.webapp.edithai.clash.desktop

import com.webapp.edithai.clash.voice.Microphones
import com.webapp.edithai.clash.voice.DesktopVoicePack
import com.webapp.edithai.clash.core.Diagnostics
import javax.swing.SwingUtilities
import javax.swing.UIManager

fun main(args: Array<String>) {
    if (args.contains("--doctor")) { doctor(); return }
    runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
    val settings = DesktopSettings(DesktopSettings.defaultFile())
    val runtime = DesktopRuntime(settings)
    SwingUtilities.invokeLater { MainWindow(runtime).show() }
}

/** `desktop.bat --doctor`: prints what the app can see (adb, BlueStacks, microphones, voice model) without opening a window. */
private fun doctor() {
    val env = System.getenv()
    val settings = DesktopSettings(DesktopSettings.defaultFile())
    println("Java ${System.getProperty("java.version")} on ${System.getProperty("os.name")}")
    val adbs = BlueStacks.adbCandidates(settings.adbPath, env)
    println("adb programs to try: ${adbs.joinToString(" | ")}")
    val conf = BlueStacks.readConf(env)
    println("bluestacks.conf: " + (conf?.let { "found, ports ${BlueStacks.parseConfPorts(it)}" } ?: "not found"))
    val s = BlueStacks.find(adbs, settings.adbSerial.ifBlank { null }, conf)
    s.log.forEach { println("  $it") }
    println(if (s.found != null) "BlueStacks: ${s.found.serial} via ${s.found.adbExe}" else "BlueStacks: NOT FOUND. ${s.problem}")
    println("microphones: ${runCatching { Microphones.list() }.getOrDefault(emptyList())}")
    println("voice model: ${DesktopVoicePack.resolve(settings.voicePack)?.path ?: "not installed"}")
    println("layout: ${settings.layout?.let { if (it.calibrated) "calibrated ${it.screenW}x${it.screenH}" else "not calibrated" } ?: "not calibrated"}; deck: ${settings.deck.size} cards")
    Diagnostics.log("doctor finished")
}
