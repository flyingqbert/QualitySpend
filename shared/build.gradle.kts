plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    jvmToolchain(21)

    // The backend consumes the JVM target. Android and iOS targets get added
    // when those apps are created (androidTarget(), iosArm64(), iosSimulatorArm64()).
    jvm()

    sourceSets {
        commonMain.dependencies {
            api(libs.serialization.json)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}
