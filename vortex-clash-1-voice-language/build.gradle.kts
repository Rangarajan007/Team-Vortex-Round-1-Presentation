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

dependencies {
    implementation("com.alphacephei:vosk:0.3.45") // offline speech recognition
    implementation("net.java.dev.jna:jna:5.13.0")  // Vosk loads its native library through JNA
    testImplementation("junit:junit:4.13.2")
}

// ./gradlew run --args="hog rider left bridge"      explain one sentence
// ./gradlew run                                     type sentences
// ./gradlew run --args="--download"                 fetch the offline voice model once (about 40 MB)
// ./gradlew run --args="--mic"                      speak instead of typing
application {
    mainClass.set("com.webapp.edithai.clash.demo.LanguageDemoKt")
    applicationName = "vortex-language-demo"
    applicationDefaultJvmArgs = listOf("-Dfile.encoding=UTF-8")
}
tasks.named<JavaExec>("run") { standardInput = System.`in` }

tasks.test {
    testLogging { events("failed", "skipped"); showStandardStreams = false }
}
