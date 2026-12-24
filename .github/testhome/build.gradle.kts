// A stand-in for One UI Home, only for the check on an emulator (never part of a release): a Home screen with a
// Finder button that turns it into a search screen, without starting an app, as the real one does.
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "ql.testhome"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.sec.android.app.launcher"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "test"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
