import darkfield.Sdk

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.d3spr.darkfield.music"
    compileSdk = Sdk.COMPILE

    defaultConfig {
        applicationId = "dev.d3spr.darkfield.music"
        minSdk = Sdk.MIN
        targetSdk = Sdk.TARGET
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Sideloaded onto mobius only, like Clock: the machine's debug key is enough.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    buildFeatures { compose = true }
    // Screenshot tests render the real screens on the JVM (Robolectric native graphics).
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }
    }
}

dependencies {
    implementation(project(":design"))
    implementation(project(":core"))
    implementation(libs.androidx.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.music.media3.exoplayer)
    implementation(libs.music.media3.session)
    // ALAC (and anything else the phone's own decoders refuse). GPL-3, so this APK is GPL-3 too.
    implementation(libs.music.media3.ffmpeg)
    implementation(libs.coil.compose)
    implementation(libs.glance.appwidget)
    implementation(libs.androidx.work)
    debugImplementation(libs.compose.ui.tooling)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}
