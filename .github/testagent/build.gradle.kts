// A stand-in for an AI chat app, only for the UI check on an emulator (never part of a release):
// takes a shared prompt and picture, has a Send button, app shortcuts and a notification to reply to.
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "ql.testagent"
    compileSdk = 36
    defaultConfig {
        applicationId = "ql.testagent"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
