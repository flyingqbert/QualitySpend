import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFramework

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.android.library)
    alias(libs.plugins.skie)
}

kotlin {
    jvmToolchain(21)

    // The backend consumes the JVM target (DTOs); the Android app consumes androidTarget().
    jvm()
    androidTarget {
        compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
    }
    // The SwiftUI app consumes a static "Shared" framework; Kotlin/Native iOS builds need macOS (skipped on Linux).
    // `./gradlew :shared:assembleSharedXCFramework` -> shared/build/XCFrameworks/{debug,release}/Shared.xcframework
    val xcf = XCFramework("Shared")
    listOf(iosX64(), iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "Shared"
            isStatic = true
            xcf.add(this)
        }
    }

    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
        optIn.add("kotlin.time.ExperimentalTime")
    }

    sourceSets {
        commonMain.dependencies {
            api(libs.serialization.json)
            api(libs.coroutines.core)
            api(libs.kotlinx.datetime)
            api(libs.koin.core)
            implementation(libs.ktor.client.core)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.ktor.client.mock)
            implementation(libs.coroutines.test)
        }
        jvmMain.dependencies {
            implementation(libs.ktor.client.cio)
        }
        androidMain.dependencies {
            implementation(libs.ktor.client.okhttp)
            // okhttp-android 5.5.1 (from Ktor 3.6.2) needs compileSdk 37 / AGP 9; stay on 5.4.0 until we can move.
            implementation(libs.okhttp.get().module.toString()) { version { strictly(libs.versions.okhttp.get()) } }
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
        }
    }
}

// SKIE: Swift-friendly Flows (AsyncSequence), sealed classes (exhaustive `onEnum(of:)`) and suspend funcs (async/await).
skie {
    analytics {
        enabled.set(false)       // no build telemetry to Touchlab
        disableUpload.set(true)
    }
}

android {
    namespace = "com.qualityspend.shared"
    compileSdk = 36
    defaultConfig {
        minSdk = 26
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// Web golden files (web/PLAN.md §8): :shared's display strings, error words and fake data as JSON for the TypeScript
// ports' parity tests. WebGoldenTest (jvmTest) fails when the checked-in files are stale.
tasks.register<JavaExec>("exportWebGolden") {
    group = "verification"
    description = "Writes web/test/golden/*.json and web/test/fixtures/*.json from :shared."
    val test = kotlin.jvm().compilations.getByName("test")
    dependsOn(test.compileTaskProvider)
    classpath = files(test.output.allOutputs, test.runtimeDependencyFiles)
    mainClass.set("com.qualityspend.shared.web.WebGoldenKt")
    args(rootProject.projectDir.absolutePath)
}
