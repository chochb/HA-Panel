plugins {
    alias(libs.plugins.android.application)
}

// Emulator test builds only (-Phapanel.emu=true): additionally x86_64, so the app runs in the x86_64 Android emulator.
// Release builds stay ARM only.
val emulatorBuild = (findProperty("hapanel.emu") as String?) == "true"
val abis = listOf("armeabi-v7a", "arm64-v8a") + (if (emulatorBuild) listOf("x86_64") else emptyList())

android {
    namespace = "io.github.chochb.hapanel"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.chochb.hapanel"
        minSdk = 24
        targetSdk = 36
        versionCode = 655
        versionName = "3.4.12b3"
        // ab 1.94 (HP-085): Mel-Frontend fürs Aktivwort als native Bibliothek; X2/XL 32 Bit, X2i 64 Bit
        // ab 2.25: Architekturen über splits (unten); cmake baut nur diese beiden
        externalNativeBuild { cmake { cppFlags("-std=c++17"); abiFilters(*abis.toTypedArray()) } }
    }
    // ab 2.25: kleinere APKs je Architektur (X2: nur 32 bit, ~45 % kleiner) plus universelle APK (Rückfall).
    // Die Integration wählt per getprop ro.product.cpu.abi (ab 0.56.4); hapanel-build.sh nimmt die universelle als app-debug.apk.
    splits {
        abi {
            isEnable = true
            reset()
            include(*abis.toTypedArray())
            isUniversalApk = true
        }
    }
    packaging {
        // native Bibliotheken komprimiert (Übertragung per WLAN ist am X2 der Engpass); Android entpackt sie bei der Installation
        jniLibs {
            useLegacyPackaging = true
            excludes += "**/libjingle_peerconnection_so.so"
            excludes += if (emulatorBuild) listOf("lib/x86/**") else listOf("lib/x86/**", "lib/x86_64/**")
        }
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
    // ab 2.26: Passwort nicht mehr im Code. Reihenfolge: Umgebung HAPANEL_KEYSTORE_PASSWORD (GitHub-Release),
    // Datei ~/.android/hapanel-signing.properties (Zeile password=…, auf Jarvis in android-home), sonst "android"
    // (Wegwerf-Schlüssel für CI und Beiträge). Pfad überschreibbar mit HAPANEL_KEYSTORE.
    signingConfigs {
        create("panel") {
            val home = System.getProperty("user.home") + "/.android"
            // „java“ ist hier die Gradle-Erweiterung, daher Datei von Hand lesen statt java.util.Properties
            val f = file("$home/hapanel-signing.properties")
            val fromFile = if (f.isFile) f.readLines().map { it.trim() }.firstOrNull { it.startsWith("password=") }
                ?.substringAfter("password=")?.takeIf { it.isNotEmpty() } else null
            val pw = System.getenv("HAPANEL_KEYSTORE_PASSWORD")?.takeIf { it.isNotEmpty() } ?: fromFile ?: "android"
            storeFile = file(System.getenv("HAPANEL_KEYSTORE")?.takeIf { it.isNotEmpty() } ?: "$home/hapanel-signing.keystore")
            storePassword = pw
            keyAlias = "androiddebugkey"
            keyPassword = pw
        }
    }
    buildTypes {
        getByName("debug") { signingConfig = signingConfigs.getByName("panel") }
        // ab 2.35b10: Releases als release-Build (nicht debuggable): ART kompiliert den Code dann voll (JIT/AOT, ohne
        // CheckJNI) – der Debug-Build lief auf X2/X2i spürbar langsamer (JSON-Verarbeitung, GC). Ohne R8 (Reflexion).
        getByName("release") { signingConfig = signingConfigs.getByName("panel"); isMinifyEnabled = false }
    }
    // ab 1.90: Version aus versionName (BuildConfig) statt Konstante, die beim Hochzählen vergessen wurde
    buildFeatures { buildConfig = true }
    // Unit-Tests (app/src/test) laufen auf der JVM: android.jar nur als Attrappe, org.json echt (siehe dependencies)
    testOptions { unitTests.isReturnDefaultValues = true }
    compileOptions {
        // ab 2.53b3 (Int#35): java.time u. a. auch auf Android 7 (X1, API 24/25) – sonst NoClassDefFoundError
        isCoreLibraryDesugaringEnabled = true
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
    coreLibraryDesugaring(libs.desugar)
    implementation(platform(libs.okhttpbom))
    implementation(libs.okhttp)
    implementation("dev.glassworks:sendspin:0.3.0")  // Alpha 3.4.11a3: Sendspin nativ (MIT)
    // ab 1.94 (HP-085): Aktivwort-Modelle (microWakeWord) über LiteRT
    implementation(libs.litert)
    // ab 2.15 (HP-064): Kamera live per HLS. Der Android-Player (NuPlayer) kann die fMP4-Segmente von HA nicht lesen
    // (Android 8.1: „Unable to parse ID3 tag“, Fehler -1007), Media3/ExoPlayer schon
    implementation(libs.media3exo)
    // ab 3.3.4b8 (App#64): JavaScript-Vorlagen [[[ … ]]] der button-card mit echter Engine (QuickJS, MIT, ~1 MB je
    // Architektur) statt des Mini-Auswerters – Benutzer schreiben dort beliebiges JS (const, map/filter, `${…}`, Intl)
    implementation(libs.quickjs)
    implementation(libs.media3hls)
    implementation(libs.webrtc)
    testImplementation(libs.junit)
    // Android liefert org.json nur als Attrappe ohne Funktion; für Tests die echte Bibliothek
    testImplementation(libs.orgjson)
}
