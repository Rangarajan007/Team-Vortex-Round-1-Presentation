import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm") version "2.1.20"
    application
}

// Needs JDK 17 or newer. The code is compiled for Java 17 whatever newer JDK runs Gradle.
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

// ---------------------------------------------------------------------------------------------------------
// Part 2: screen reading, elixir, geometry, the Brain, and the PC edition that plays inside BlueStacks.
//
// The language and Vosk code (Part 1) comes in as a read-only copy under vendor/, compiled with this code.
// Refresh it with:  python tools/sync_vendor.py voice-language ../vortex-clash-1-voice-language
//
//   ./gradlew test         all tests (a few use a pretend adb and are skipped on Windows)
//   ./gradlew run          start the PC edition
//   ./gradlew distZip      a zip you can unpack and double-click (build/distributions/)
// ---------------------------------------------------------------------------------------------------------
sourceSets.main {
    kotlin.srcDir("vendor/voice-language/src/main/kotlin")
}

dependencies {
    implementation("com.alphacephei:vosk:0.3.45") // offline speech recognition (used by the vendored voice package)
    implementation("net.java.dev.jna:jna:5.13.0")  // Vosk loads its native library through JNA
    testImplementation("junit:junit:4.13.2")
}

application {
    mainClass.set("com.webapp.edithai.clash.desktop.MainKt")
    applicationName = "clash-voice-desktop"
    applicationDefaultJvmArgs = listOf("-Dfile.encoding=UTF-8")
}

// The zip also carries double-click launchers for Windows (no console window, and a "Doctor" that explains problems).
distributions {
    main {
        contents {
            from("launcher") { into("") }
        }
    }
}

tasks.test {
    testLogging { events("failed", "skipped"); showStandardStreams = false }
}
