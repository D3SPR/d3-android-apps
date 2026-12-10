import darkfield.GenerateDarkfieldTokens
import darkfield.Sdk
import darkfield.SyncDarkfieldTokens

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.d3spr.darkfield.design"
    compileSdk = Sdk.COMPILE
    defaultConfig { minSdk = Sdk.MIN }
    buildFeatures { compose = true }
    // Screenshot tests render on the JVM (Robolectric native graphics).
    testOptions { unitTests { isIncludeAndroidResources = true } }
}

// Darkfield's tokens: caspian's Theme.qml + matugen -> tokens/darkfield.json -> DarkfieldTokens.kt. The accent isn't synced: the phone picks its own.
// Point -Pdarkfield.dotfiles at another checkout if dotfiles lives elsewhere.
val home = providers.systemProperty("user.home").get()
val dotfiles = providers.gradleProperty("darkfield.dotfiles").getOrElse("$home/projects/dotfiles")
val themeQml = file("$dotfiles/home/.config/quickshell/atoll/config/Theme.qml")
val wallColors = file("$home/.cache/d3hud/colors.json")
val tokensJson = layout.projectDirectory.file("tokens/darkfield.json")

val syncDarkfieldTokens = tasks.register<SyncDarkfieldTokens>("syncDarkfieldTokens") {
    group = "darkfield"
    description = "Export Darkfield's colours and sizes from dotfiles into tokens/darkfield.json."
    if (themeQml.exists()) theme.set(themeQml)
    if (wallColors.exists()) wallpaperColors.set(wallColors)
    tokensFile.set(tokensJson)
}

val generateDarkfieldTokens = tasks.register<GenerateDarkfieldTokens>("generateDarkfieldTokens") {
    group = "darkfield"
    description = "Generate DarkfieldTokens.kt from tokens/darkfield.json."
    dependsOn(syncDarkfieldTokens)
    tokensFile.set(tokensJson)
    packageName.set("dev.d3spr.darkfield.design.tokens")
    outputDir.set(layout.buildDirectory.dir("generated/darkfield-tokens/kotlin"))
    resDir.set(layout.buildDirectory.dir("generated/darkfield-tokens/res"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.kotlin?.addGeneratedSourceDirectory(generateDarkfieldTokens, GenerateDarkfieldTokens::outputDir)
        variant.sources.res?.addGeneratedSourceDirectory(generateDarkfieldTokens, GenerateDarkfieldTokens::resDir)
    }
}

dependencies {
    // The picked accent lives in a JsonStore.
    api(project(":core"))
    api(platform(libs.compose.bom))
    api(libs.compose.ui)
    api(libs.compose.foundation)
    api(libs.compose.material3)
    api(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}
