import darkfield.Sdk

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.d3spr.darkfield.core"
    compileSdk = Sdk.COMPILE
    defaultConfig { minSdk = Sdk.MIN }
}

dependencies {
    api(libs.kotlinx.serialization.json)
    api(libs.kotlinx.coroutines.android)
}
