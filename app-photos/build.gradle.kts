import darkfield.FetchSearchAssets
import darkfield.Sdk

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.d3spr.darkfield.photos"
    compileSdk = Sdk.COMPILE

    defaultConfig {
        applicationId = "dev.d3spr.darkfield.photos"
        minSdk = Sdk.MIN
        targetSdk = Sdk.TARGET
        versionCode = 1
        versionName = "0.1.0"
        // ONNX Runtime's native library is ~35 MB per ABI; mobius is arm64.
        ndk { abiFilters += "arm64-v8a" }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    // The search models are memory-mapped straight out of the APK's assets.
    androidResources { noCompress += listOf("onnx", "bin") }

    buildFeatures { compose = true }
    testOptions { unitTests { isIncludeAndroidResources = true } }
}

dependencies {
    implementation(project(":design"))
    implementation(project(":core"))
    implementation(libs.androidx.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.work)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui.compose)
    implementation(libs.coil.compose)
    implementation(libs.coil.video)
    implementation(libs.onnxruntime.android)
    debugImplementation(libs.compose.ui.tooling)
    testImplementation(libs.junit)
    testImplementation(libs.orgjson)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}

// CLIP, PaddleOCR and the GeoNames place table, fetched once into ~/.cache and
// bundled as assets under search/.
val searchAssets = tasks.register<FetchSearchAssets>("fetchSearchAssets") {
    cacheDir.set(File(System.getProperty("user.home"), ".cache/darkfield-photos"))
    outputDir.set(layout.buildDirectory.dir("generated/searchAssets"))
}

androidComponents {
    onVariants { it.sources.assets?.addGeneratedSourceDirectory(searchAssets, FetchSearchAssets::outputDir) }
}

// Unit tests read the generated assets straight from the build directory.
tasks.withType<Test>().configureEach { dependsOn(searchAssets) }
