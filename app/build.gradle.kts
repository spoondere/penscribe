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

    // The Boox pen SDK brings native libraries; if another library ships the same one, keep one copy.
    packaging { jniLibs { pickFirsts += setOf("**/*.so") } }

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

    // Boox fast ink: the e-ink controller draws the pen's line itself while you write.
    // Loaded only on Boox tablets (see BooxInk.kt). Same set-up as Signotes:
    // 1.5.x is needed (1.4 gets no pen events on current firmware); transitive, minus
    // what can't be downloaded any more or isn't needed.
    val onyxExcludes: ExternalModuleDependency.() -> Unit = {
        exclude(group = "pub.devrel")
        exclude(group = "com.android.support")
        exclude(group = "com.tencent", module = "mmkv")
        exclude(group = "com.onyx.android.sdk", module = "onyxsdk-geometry")
    }
    implementation("com.onyx.android.sdk:onyxsdk-pen:1.5.5", onyxExcludes)
    implementation("com.onyx.android.sdk:onyxsdk-device:1.3.6", onyxExcludes)
    implementation("io.reactivex.rxjava2:rxjava:2.2.21")
    implementation("io.reactivex.rxjava2:rxandroid:2.1.1")
    // Lets the Boox pen SDK reach the hidden Android APIs it relies on (used only on Boox).
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:4.3")
}
