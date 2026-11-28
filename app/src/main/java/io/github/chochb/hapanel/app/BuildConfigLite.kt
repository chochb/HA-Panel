package io.github.chochb.hapanel

/** ab 1.90: folgt versionName aus build.gradle.kts (bis 1.89 feste Konstante; 1.89 meldete deshalb „1.88“). */
object BuildConfigLite { val VERSION: String get() = BuildConfig.VERSION_NAME }
