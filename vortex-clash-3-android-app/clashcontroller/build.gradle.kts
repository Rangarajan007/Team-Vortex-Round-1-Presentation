import java.net.HttpURLConnection
import java.net.URI
import java.util.UUID
import java.util.zip.ZipFile

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.webapp.edithai.clash"
    compileSdk = 36

    defaultConfig {
        minSdk = 24 // same as the Edith AI app; screen reading needs Android 11+ and degrades gracefully below
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true }

    testOptions { unitTests.isReturnDefaultValues = true }

    // Parts 1 and 2 come in as read-only copies under /vendor and are compiled together with this module.
    // Refresh them with tools/sync_vendor.py (see vendor/README.md).
    sourceSets {
        getByName("main") {
            java.srcDir("../vendor/voice-language/src/main/kotlin")
            java.srcDir("../vendor/vision-brain/src/main/kotlin")
        }
    }
}

kotlin { jvmToolchain(17) }

// ---------------------------------------------------------------------------------------------------------
// Offline voice pack, bundled into the APK.
//
// Before every build this downloads the small English Vosk model (about 40 MB, Apache-2.0) into
// src/main/assets/model-en-us, once. It NEVER fails the build: with no internet the app still works, and the
// setup screen can download the voice pack on the phone instead ("Install offline voice pack").
//
//   ./gradlew :app:assembleDebug -PvoskModelUrl=https://example.com/other-model.zip   (use another model)
//   ./gradlew :app:assembleDebug -PskipVoskModel=true                                (do not bundle one)
//   ./gradlew :clashcontroller:downloadVoskModel                                     (just fetch the model)
//   No internet in Gradle? Copy the model .zip into clashcontroller/voice-model/ (see the README.txt there).
// ---------------------------------------------------------------------------------------------------------
// A zip you copied into clashcontroller/voice-model/ is used first (works with no internet in Gradle).
val voskLocalZips: List<String> = layout.projectDirectory.dir("voice-model").asFile
    .listFiles { f -> f.isFile && f.extension.equals("zip", ignoreCase = true) }
    ?.sortedBy { it.name }?.map { it.toURI().toString() } ?: emptyList()
val voskModelUrls: List<String> = voskLocalZips + (
    (findProperty("voskModelUrl") as String?)?.let { listOf(it) } ?: listOf(
        "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip",
    )
)
val voskSkip: Boolean = (findProperty("skipVoskModel") as String?) == "true"
val voskAssetsDir: File = layout.projectDirectory.dir("src/main/assets/model-en-us").asFile

val downloadVoskModel by tasks.registering {
    group = "voice"
    description = "Downloads the offline Vosk voice model into src/main/assets (skipped when already there)."
    val urls = voskModelUrls
    val dest = voskAssetsDir
    // Runs when the model is missing, or present without its "uuid" marker (a model copied in by hand).
    onlyIf { !voskSkip && (!File(dest, "am").isDirectory || !File(dest, "uuid").isFile) }
    doLast {
        if (File(dest, "am").isDirectory) {
            File(dest, "uuid").writeText(UUID.randomUUID().toString())
            logger.lifecycle("Voice model already in assets: marked it so the app re-copies it when it changes.")
            return@doLast
        }
        fun hostOf(u: String) = runCatching { URI(u).host ?: "local file" }.getOrDefault(u)
        fun fetch(start: String, out: File) {
            var current = start
            var hops = 0
            while (true) {
                val conn = URI(current).toURL().openConnection()
                conn.connectTimeout = 20_000
                conn.readTimeout = 60_000
                if (conn is HttpURLConnection) {
                    conn.instanceFollowRedirects = false
                    val code = conn.responseCode
                    if (code in 301..303 || code == 307 || code == 308) {
                        val loc = conn.getHeaderField("Location") ?: error("redirect without a Location")
                        conn.disconnect()
                        if (++hops > 6) error("too many redirects")
                        current = URI(current).resolve(loc).toString()
                        continue
                    }
                    if (code != 200) error("HTTP $code")
                }
                val total = conn.contentLengthLong
                var done = 0L
                conn.getInputStream().use { input -> out.outputStream().use { sink ->
                    val buf = ByteArray(64 * 1024)
                    while (true) { val n = input.read(buf); if (n < 0) break; sink.write(buf, 0, n); done += n }
                } }
                if (total > 0 && done != total) error("download cut off at $done of $total bytes")
                return
            }
        }
        val tmp = File(temporaryDir, "model.zip")
        var ok = false
        for (u in urls) {
            try {
                logger.lifecycle("Downloading the offline voice model from ${hostOf(u)} ...")
                fetch(u, tmp)
                val stage = File(temporaryDir, "stage").also { it.deleteRecursively(); it.mkdirs() }
                ZipFile(tmp).use { zf ->
                    val names = zf.entries().asSequence().map { it.name.replace('\\', '/') }.toList()
                    val top = names.map { it.substringBefore('/', "") }.toSet()
                    val strip = if (top.size == 1 && top.first().isNotEmpty() && names.all { it.contains('/') }) top.first() + "/" else ""
                    for (e in zf.entries()) {
                        val n = e.name.replace('\\', '/').removePrefix(strip)
                        if (n.isEmpty()) continue
                        val f = File(stage, n).canonicalFile
                        require(f.path.startsWith(stage.canonicalPath)) { "unsafe path in zip" }
                        if (e.isDirectory) { f.mkdirs(); continue }
                        f.parentFile.mkdirs()
                        zf.getInputStream(e).use { i -> f.outputStream().use { o -> i.copyTo(o) } }
                    }
                }
                require(File(stage, "am").isDirectory && File(stage, "conf").isDirectory) { "not a Vosk model" }
                // VoicePack.unpackBundled re-copies the model on the phone only when this file changes.
                File(stage, "uuid").writeText(UUID.nameUUIDFromBytes(tmp.readBytes()).toString())
                dest.deleteRecursively()
                dest.parentFile.mkdirs()
                stage.copyRecursively(dest, overwrite = true)
                logger.lifecycle("Offline voice model installed into the app (${dest.relativeTo(projectDir)}).")
                ok = true
                break
            } catch (e: Exception) {
                logger.warn("Could not get the voice model from ${hostOf(u)}: ${e.message}")
            }
        }
        tmp.delete()
        if (!ok) {
            logger.warn(
                "\nNOTE: the offline voice model was NOT bundled (no internet from Gradle?). The build continues.\n" +
                    "      In the app, tap \"Install offline voice pack\" on the setup screen to download it onto the phone.\n",
            )
        }
    }
}

tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(downloadVoskModel) }

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")

    // The screen is Jetpack Compose (Material 3 widgets, no icon library). The BOM keeps the Compose versions in step.
    val composeBom = platform("androidx.compose:compose-bom:2025.04.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // Offline streaming speech recognition. Remove these two lines and SpeechEngines.kt's VoskSpeechEngine
    // if you only want the built-in Android recogniser.
    implementation("com.alphacephei:vosk-android:0.3.47")
    implementation("net.java.dev.jna:jna:5.13.0@aar")

    testImplementation("junit:junit:4.13.2")
}
