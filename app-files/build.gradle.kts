import darkfield.Sdk

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.d3spr.darkfield.files"
    compileSdk = Sdk.COMPILE

    defaultConfig {
        applicationId = "dev.d3spr.darkfield.files"
        minSdk = Sdk.MIN
        targetSdk = Sdk.TARGET
        versionCode = 1
        versionName = "0.1.0"
        // mobius is arm64; the other ABIs only add zstd-jni copies nobody loads.
        ndk { abiFilters += "arm64-v8a" }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Sideloaded onto mobius, like Clock: the machine's debug key signs release too.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    buildFeatures { compose = true }

    // Screenshot tests render the real screens on the JVM (Robolectric native graphics).
    testOptions { unitTests { isIncludeAndroidResources = true } }

    packaging {
        resources.excludes += setOf(
            "META-INF/{AL2.0,LGPL2.1}",
            "META-INF/DEPENDENCIES",
            "META-INF/LICENSE*",
            "META-INF/NOTICE*",
            "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
        )
    }
}

dependencies {
    implementation(project(":design"))
    implementation(project(":core"))

    implementation(libs.androidx.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.work)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.heifwriter)
    implementation(libs.media3.transformer)
    implementation(libs.media3.effect)
    implementation(libs.media3.common)

    // Archives: Commons Compress does zip/tar/gz/xz/7z, zstd-jni brings zstd,
    // junrar reads RAR (extract only, per the unRAR licence).
    implementation(libs.commons.compress)
    implementation(libs.xz)
    implementation(libs.zstd.jni) { artifact { type = "aar" } }
    implementation(libs.junrar)

    // Remote places over Tailscale.
    implementation(libs.jsch)
    implementation(libs.smbj)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
    debugImplementation(libs.compose.ui.tooling)
}
