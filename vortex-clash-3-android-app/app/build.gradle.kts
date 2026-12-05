// Stand-alone host so the feature can be built and tried on its own.
// To ship it inside Edith AI, add the :clashcontroller module to Edith's project instead (see README).
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.webapp.edithai.clash.standalone"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.webapp.edithai.clash.standalone"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation(project(":clashcontroller"))
}
