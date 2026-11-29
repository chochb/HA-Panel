plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "io.github.chochb.hapanel"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.chochb.hapanel"
        minSdk = 24
        targetSdk = 36
        versionCode = 224
        versionName = "2.23"
        // ab 1.94 (HP-085): Mel-Frontend fürs Aktivwort als native Bibliothek; X2/XL 32 Bit, X2i 64 Bit
        ndk { abiFilters += listOf("armeabi-v7a", "arm64-v8a") }
        externalNativeBuild { cmake { cppFlags("-std=c++17") } }
    }
    externalNativeBuild {
        cmake {
            path("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    // Modelle (.tflite) unkomprimiert, damit LiteRT sie direkt abbilden kann
    androidResources { noCompress += "tflite" }
    // Fester Signierschlüssel (= bisheriger Debug-Schlüssel von Jarvis, SHA-256 B9:2C:23:54…B7:74, gültig bis 2056).
    // Ein anderer Schlüssel verhindert Updates und ändert die Gerätekennung (ANDROID_ID). Sicherung: /mnt/user/backup/hapanel/
    signingConfigs {
        create("panel") {
            storeFile = file(System.getProperty("user.home") + "/.android/hapanel-signing.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    buildTypes {
        getByName("debug") { signingConfig = signingConfigs.getByName("panel") }
    }
    // ab 1.90: Version aus versionName (BuildConfig) statt Konstante, die beim Hochzählen vergessen wurde
    buildFeatures { buildConfig = true }
    // Unit-Tests (app/src/test) laufen auf der JVM: android.jar nur als Attrappe, org.json echt (siehe dependencies)
    testOptions { unitTests.isReturnDefaultValues = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

dependencies {
    implementation(platform(libs.okhttpbom))
    implementation(libs.okhttp)
    // ab 1.94 (HP-085): Aktivwort-Modelle (microWakeWord) über LiteRT
    implementation(libs.litert)
    // ab 2.15 (HP-064): Kamera live per HLS. Der Android-Player (NuPlayer) kann die fMP4-Segmente von HA nicht lesen
    // (Android 8.1: „Unable to parse ID3 tag“, Fehler -1007), Media3/ExoPlayer schon
    implementation(libs.media3exo)
    implementation(libs.media3hls)
    testImplementation(libs.junit)
    // Android liefert org.json nur als Attrappe ohne Funktion; für Tests die echte Bibliothek
    testImplementation(libs.orgjson)
}
