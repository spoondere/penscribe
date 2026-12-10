import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Release signing comes from environment variables, so no keystore or password is ever
// stored in the repo. The GitHub release workflow sets them from repository secrets.
// Without them, release builds are simply unsigned; debug builds are unaffected.
val releaseKeystore: String? = System.getenv("PENSCRIBE_KEYSTORE_PATH")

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

    signingConfigs {
        releaseKeystore?.let { path ->
            create("release") {
                storeFile = file(path)
                storePassword = System.getenv("PENSCRIBE_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("PENSCRIBE_KEY_ALIAS")
                keyPassword = System.getenv("PENSCRIBE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (releaseKeystore != null) {
                signingConfig = signingConfigs.getByName("release")
            }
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
