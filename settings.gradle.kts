pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "darkfield-android"

include(":design")
include(":core")
include(":app-clock")
include(":app-photos")
include(":app-files")
include(":app-garage")
include(":app-music")
include(":app-calendar")
