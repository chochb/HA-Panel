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
        versionCode = 148
        versionName = "1.47"
    }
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
}
