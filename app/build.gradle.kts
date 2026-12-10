import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.penscribe"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.penscribe"
        // Stylus handwriting APIs (InputMethodService ink window, handwriting gestures) arrived in Android 14.
        minSdk = 34
        targetSdk = 35
        versionCode = 1
        versionName = "0.1"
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

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    // On-device handwriting recognition. Language models download once, then work offline.
    implementation("com.google.mlkit:digital-ink-recognition:19.0.0")
}
