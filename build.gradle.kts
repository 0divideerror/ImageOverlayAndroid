import org.gradle.api.attributes.Bundling
import org.gradle.api.attributes.Category
import org.gradle.api.attributes.LibraryElements
import org.gradle.api.attributes.Usage

// Temporary build-tool classpath overrides for the vulnerable AGP/Kotlin transitives.
// Keep these outside app dependencies. Remove when the plugin graph selects patched versions itself.
buildscript {
    configurations.named("classpath") {
        resolutionStrategy.force(
            "com.google.guava:guava:33.8.0-jre", // GHSA-xxph-c9ww-hj94
            "org.apache.commons:commons-lang3:3.22.0", // GHSA-j288-q9x7-2f5v
            "org.bitbucket.b_c:jose4j:0.9.7", // GHSA-3677-xxcr-wjqv
            "org.jdom:jdom2:2.0.6.1", // GHSA-2363-cqg2-863c
            // Keep the provider, PKIX and utility modules on the same patched release.
            "org.bouncycastle:bcprov-jdk18on:1.87",
            "org.bouncycastle:bcpkix-jdk18on:1.87",
            "org.bouncycastle:bcutil-jdk18on:1.87",
        )
    }
}

plugins {
    id("com.android.application") version "9.3.0" apply false
    id("org.jetbrains.kotlin.android") version "2.4.21" apply false
}

// Keep the formatter and its transitive dependencies off the APK classpath.
val ktlint by configurations.creating {
    isCanBeConsumed = false
    attributes.attribute(Bundling.BUNDLING_ATTRIBUTE, objects.named(Bundling.EXTERNAL))
    attributes.attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
    attributes.attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
    attributes.attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.JAR))
}

dependencies {
    ktlint("com.pinterest.ktlint:ktlint-cli:1.8.0")
    // Replace the CLI’s vulnerable Logback 1.3.16 only on the formatter classpath.
    ktlint("ch.qos.logback:logback-classic:1.6.10")
    ktlint("ch.qos.logback:logback-core:1.6.10")
}

val kotlinPatterns =
    listOf(
        "android/app/src/**/*.kt",
        "android/ui-driver/src/**/*.kt",
        "*.gradle.kts",
        "android/app/*.gradle.kts",
        "android/ui-driver/*.gradle.kts",
    )

listOf("ktlintCheck", "ktlintFormat").forEach { taskName ->
    tasks.register<JavaExec>(taskName) {
        group = "verification"
        mainClass.set("com.pinterest.ktlint.Main")
        classpath = ktlint
        if (taskName == "ktlintFormat") args("-F")
        args(kotlinPatterns)
    }
}
