import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// GitHub builds pass their run number, so each release gets a higher version.
val buildNumber = (System.getenv("BUILD_NUMBER") ?: "1").toInt()

android {
    namespace = "com.trixride"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.trixride"
        minSdk = 33          // Android 13+
        targetSdk = 34
        versionCode = buildNumber
        versionName = "1.$buildNumber"
    }

    // One fixed key for every build (GitHub and Android Studio), so updates always
    // install over the previous version. Fine for a personal sideloaded app.
    signingConfigs {
        getByName("debug") {
            storeFile = file("trixride-debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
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

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    // OpenStreetMap map view (no API key needed)
    implementation("org.osmdroid:osmdroid-android:6.1.20")
}
