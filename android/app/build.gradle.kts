import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.paparazzi)
}

// Firebase needs android/app/google-services.json (not in the repo yet). Without it the app still
// builds and runs: the Google / Apple / email buttons explain that sign-in isn't configured, and
// debug builds offer "Continue as dev user" (Bearer dev-<name>, accepted by a local backend).
val hasGoogleServices = file("google-services.json").exists()
if (hasGoogleServices) {
    apply(plugin = libs.plugins.google.services.get().pluginId)
}

// Play upload key (TODO.md › Store / release): kept outside the repo, never committed. Default
// ~/.qualityspend/upload-keystore.properties (storeFile, storePassword, keyAlias, keyPassword); another path with
// -PqsUploadKeystore=<file>. Without the file, release builds are unsigned and everything else builds as before.
val uploadKeystoreFile = file(
    providers.gradleProperty("qsUploadKeystore").orNull
        ?: "${System.getProperty("user.home")}/.qualityspend/upload-keystore.properties",
)
val uploadKeystore: Properties? = uploadKeystoreFile.takeIf { it.exists() }?.let { f ->
    Properties().apply { f.inputStream().use { load(it) } }
}

// Play needs a higher versionCode on every upload: the number of commits on HEAD (main only moves forward).
// -PqsVersionCode=<n> overrides it, e.g. for a hotfix built off another branch.
val gitCommitCount: Provider<String> = providers.exec { commandLine("git", "rev-list", "--count", "HEAD") }
    .standardOutput.asText.map { it.trim() }
val appVersionCode: Int = (providers.gradleProperty("qsVersionCode").orNull ?: gitCommitCount.getOrElse("1")).toInt()

android {
    namespace = "com.qualityspend.app"
    compileSdk = libs.versions.androidCompileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.qualityspend.app"
        minSdk = libs.versions.androidMinSdk.get().toInt()
        targetSdk = libs.versions.androidCompileSdk.get().toInt()
        versionCode = appVersionCode
        versionName = "0.1.0"

        buildConfigField("boolean", "FIREBASE_CONFIGURED", hasGoogleServices.toString())
        // Firebase email-link sign-in: the HTTPS link Firebase sends must open the app.
        // TODO(firebase): set to your Firebase Hosting domain once the project exists.
        buildConfigField("String", "EMAIL_LINK_DOMAIN", "\"qualityspend.firebaseapp.com\"")
    }

    signingConfigs {
        if (uploadKeystore != null) {
            create("upload") {
                storeFile = file(uploadKeystore.getProperty("storeFile"))
                storePassword = uploadKeystore.getProperty("storePassword")
                keyAlias = uploadKeystore.getProperty("keyAlias")
                keyPassword = uploadKeystore.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // Emulator → host machine. Overridable at runtime in debug (Sign in → Server settings).
            buildConfigField("String", "API_BASE_URL", "\"http://10.0.2.2:8080\"")
            buildConfigField("boolean", "DEV_AUTH_ENABLED", "true")
        }
        // The real app on a phone: debug-signed (Firebase has the debug key's SHA-1), the production API, real
        // sign-in only. Same applicationId as debug, so installing one replaces the other. Uses main's HTTPS-only
        // network config. ./gradlew :android:app:installCloud
        create("cloud") {
            initWith(getByName("debug"))
            buildConfigField("String", "API_BASE_URL", "\"https://qualityspend.web.app\"")
            buildConfigField("boolean", "DEV_AUTH_ENABLED", "false")
            matchingFallbacks += listOf("debug")
        }
        release {
            buildConfigField("String", "API_BASE_URL", "\"https://qualityspend.web.app\"")
            buildConfigField("boolean", "DEV_AUTH_ENABLED", "false")
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.findByName("upload")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/INDEX.LIST", "/META-INF/io.netty.versions.properties")
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        optIn.addAll(
            "androidx.compose.material3.ExperimentalMaterial3Api",
            "kotlin.time.ExperimentalTime",
        )
    }
}

dependencies {
    implementation(project(":shared"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)

    implementation(platform(libs.koin.bom))
    implementation(libs.koin.android)
    implementation(libs.koin.androidx.compose)

    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    // Push (N2 registration, N3 display); off without google-services.json (FIREBASE_CONFIGURED).
    implementation(libs.firebase.messaging)
    // Notification actions (Mute, Mute all, Undo) run as WorkManager jobs, so they survive the process.
    implementation(libs.androidx.work.runtime.ktx)
    // App lock's system prompt; already on the classpath through credentials.
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services)
    implementation(libs.googleid)

    implementation(libs.plaid.link)
    implementation(libs.zxing.core)
    implementation(libs.code.scanner)
    // Bank logos (core/images/BankLogoLoader): its own no-auth client; same OkHttp as :shared, held by the constraint below.
    implementation(libs.okhttp)

    constraints {
        implementation(libs.okhttp) { version { strictly(libs.versions.okhttp.get()) }; because("okhttp 5.5+ needs compileSdk 37 (AGP 9)") }
    }

    testImplementation(libs.junit4)
    testImplementation(libs.coroutines.test)
    testImplementation(kotlin("test"))
    // Compose UI tests on the JVM (Robolectric): AccountBalanceRowPeekTest. Test-only; versions from the pinned BOM.
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.work.testing)
}

// Robolectric (Compose UI tests) and Paparazzi (layoutlib) each load Android's native runtime, and one JVM can't hold
// both. Tests marked @Category(RobolectricTest::class) run in their own JVM (testDebugRobolectric), which
// testDebugUnitTest (and so verify/recordPaparazziDebug) runs first.
val robolectricCategory = "com.qualityspend.app.RobolectricTest"
val testDebugRobolectric = tasks.register<Test>("testDebugRobolectric") {
    description = "Robolectric Compose UI tests, apart from the Paparazzi JVM."
    group = "verification"
    val unit = tasks.named<Test>("testDebugUnitTest").get()
    testClassesDirs = unit.testClassesDirs
    classpath = unit.classpath
    useJUnit { includeCategories(robolectricCategory) }
    // `--tests` (e.g. recordPaparazziDebug for one snapshot class) applies here too and may match nothing.
    filter.isFailOnNoMatchingTests = false
    // ...but an unfiltered run that finds nothing means the category filter broke: fail rather than pass silently.
    val testFilter = filter as org.gradle.api.internal.tasks.testing.filter.DefaultTestFilter
    val results = reports.junitXml.outputLocation
    doLast {
        val filtered = testFilter.commandLineIncludePatterns.isNotEmpty() || testFilter.includePatterns.isNotEmpty()
        val ran = results.get().asFile.listFiles { f -> f.name.startsWith("TEST-") }.orEmpty()
        if (!filtered && ran.isEmpty()) throw GradleException("testDebugRobolectric ran no tests: check the $robolectricCategory filter")
    }
}
tasks.withType<Test>().configureEach {
    if (name == "testDebugUnitTest") {
        useJUnit { excludeCategories(robolectricCategory) }
        dependsOn(testDebugRobolectric)
    }
}
