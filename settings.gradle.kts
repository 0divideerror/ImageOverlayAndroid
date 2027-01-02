pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "ImageOverlayAndroid"
include(":app")
project(":app").projectDir = file("android/app")
// Keep instrumentation dependencies out of application and release builds.
if (providers.gradleProperty("uiDriver").isPresent) {
    include(":ui-driver")
    project(":ui-driver").projectDir = file("android/ui-driver")
}
