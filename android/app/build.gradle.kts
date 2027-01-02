import org.gradle.testing.jacoco.tasks.JacocoReport
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    jacoco
}
android {
    namespace = "io.github.zerodivideerror.imageoverlay"
    compileSdk = if (providers.gradleProperty("uiPilot").isPresent) 36 else 35
    defaultConfig {
        applicationId = "io.github.zerodivideerror.imageoverlay"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        minSdk = 28
        targetSdk = 35
        versionCode = 15
        providers.gradleProperty("distributionCode").orNull?.let { allocated ->
            versionCode = allocated.toInt().also { require(it in 13..2100000000) }
        }
        versionName = "1.8.1"
        providers.gradleProperty("distributionVersion").orNull?.let { allocated ->
            require(providers.gradleProperty("distributionPreview").orNull == "true")
            require(allocated.matches(Regex("[0-9]+\\.[0-9]+\\.[0-9]+")))
            versionName = allocated
        }
    }
    buildTypes {
        debug {
            applicationIdSuffix = ".preview"
            versionNameSuffix = "-preview"
        }
        release {
            isMinifyEnabled = false
            if (providers.gradleProperty("distributionPreview").orNull == "true") {
                versionNameSuffix = "-preview"
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
dependencies {
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.4.1")
}

// Report the entire application (including currently uncovered Android UI code).
jacoco { toolVersion = "0.8.12" }
tasks.register<JacocoReport>("jacocoDebugUnitTestReport") {
    dependsOn("testDebugUnitTest")
    classDirectories.setFrom(
        fileTree(layout.buildDirectory.dir("tmp/kotlin-classes/debug")) {
            exclude("**/R.class", "**/R\$*.class", "**/BuildConfig.class")
        },
    )
    sourceDirectories.setFrom(files("src/main/java"))
    executionData.setFrom(
        fileTree(layout.buildDirectory) {
            include("jacoco/testDebugUnitTest.exec", "outputs/unit_test_code_coverage/debugUnitTest/*.exec")
        },
    )
    reports {
        xml.required.set(true)
        html.required.set(true)
        csv.required.set(true)
    }
}

// Ensure the APK always includes exactly the authoritative repository license.
val verifyBundledLicense by tasks.registering {
    val source = rootProject.file("LICENSE")
    val bundled = layout.projectDirectory.file("src/main/assets/LICENSE")
    inputs.files(source, bundled)
    doLast {
        check(source.readBytes().contentEquals(bundled.asFile.readBytes())) {
            "Bundled LICENSE differs from the repository LICENSE."
        }
    }
}
tasks.named("preBuild") { dependsOn(verifyBundledLicense) }
