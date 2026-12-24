import java.time.Duration
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

// Release signing lives outside the repo. The properties naming the key are
// read from -Pkeystore=<file>, else keystore.properties in the repo root, else
// ~/.android/workouttracker-release.properties (next to the key, where backups find it). Without
// any of them the release build is simply unsigned.
val keystoreProps = Properties().apply {
    val f = listOfNotNull(
        providers.gradleProperty("keystore").orNull?.let(::file),
        rootProject.file("keystore.properties"),
        file("${System.getProperty("user.home")}/.android/workouttracker-release.properties"),
    ).firstOrNull { it.exists() }
    f?.inputStream()?.use { load(it) }
}

// The version comes from git: the last tag, such as v0.3.1, and the number of commits after it. The
// tagged commit is version 0.3.1; seven commits later is 0.3.1-dev.7. The version code follows the same
// order (0.3.1 is 301000, 0.3.1-dev.7 is 301007), so a later build is always newer, as updates need,
// and the next release is newer than every build before it. Without a tag: counted from FIRST_VERSION.
val FIRST_VERSION = "0.3.0"

fun git(vararg args: String): String? = runCatching {
    providers.exec {
        workingDir = rootDir
        commandLine("git", *args)
        isIgnoreExitValue = true
    }.standardOutput.asText.get().trim().ifEmpty { null }
}.getOrNull()

val lastTag: String? = git("describe", "--tags", "--abbrev=0", "--match", "v[0-9]*.[0-9]*.[0-9]*")
val releaseVersion: String = lastTag?.removePrefix("v") ?: FIRST_VERSION
val commitsSince: Int = git("rev-list", "--count", if (lastTag != null) "$lastTag..HEAD" else "HEAD")?.toIntOrNull() ?: 0
val appVersionCode: Int = releaseVersion.split('.').map(String::toInt).let { (major, minor, patch) ->
    require(minor < 100 && patch < 100) { "Version $releaseVersion does not fit in a version code" }
    major * 10_000_000 + minor * 100_000 + patch * 1_000 + commitsSince.coerceAtMost(999)
}

android {
    namespace = "dev.johboh.workouttracker"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "dev.johboh.workouttracker"
        minSdk = 26
        targetSdk = 37
        versionCode = appVersionCode
        versionName = if (commitsSince == 0) releaseVersion else "$releaseVersion-dev.$commitsSince"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (keystoreProps.isNotEmpty()) {
            create("release") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        // Debug builds are a separate app, so tests (which uninstall what they test) never touch
        // the release app and its data on the phone.
        debug {
            applicationIdSuffix = ".debug"
            resValue("string", "app_name", "Workout Tracker (debug)")
        }
        release {
            isMinifyEnabled = false
            resValue("string", "app_name", "Workout Tracker")
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        // Plain JVM tests (ApiClientTest) load OkHttp, which probes android.util.Log.
        unitTests.isReturnDefaultValues = true
    }

    // UI tests that run both on the emulator and here on the JVM (Robolectric, the app's own activity).
    sourceSets.getByName("test").kotlin.directories.add("$projectDir/src/sharedTest/kotlin")
    sourceSets.getByName("androidTest").kotlin.directories.add("$projectDir/src/sharedTest/kotlin")

    // The exported Room schemas, for the migration tests.
    sourceSets.getByName("androidTest").assets.directories.add("$projectDir/schemas")
    // The golden workouts, shared with the domain tests.
    sourceSets.getByName("test").resources.directories.add("$rootDir/domain/src/test/resources")
}

room {
    schemaDirectory("$projectDir/schemas")
}

// Live tests (read-only, against a real server) run only with -Plive=true -PserverUrl=<address>.
tasks.withType<Test>().configureEach {
    // A test that hangs fails the build instead of running on.
    timeout = Duration.ofMinutes(15)
    // Two test classes at a time: each JVM has its own app data, and more would strain the machine.
    maxParallelForks = 2
    systemProperty("live", providers.gradleProperty("live").getOrElse("false"))
    providers.gradleProperty("serverUrl").orNull?.let { systemProperty("serverUrl", it) }
    // -Pshots=<dir>: the shared UI tests save pictures of the screens there.
    providers.gradleProperty("shots").orNull?.let { systemProperty("shots", it) }
    testLogging { showStandardStreams = true }
}

dependencies {
    implementation(project(":domain"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    implementation(libs.work.runtime.ktx)
    implementation(libs.datastore.preferences)

    implementation(libs.retrofit)
    implementation(libs.retrofit.kotlinx.serialization)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    // Exercise videos (cached on the device) and GIFs.
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    implementation(libs.media3.database)
    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    implementation(libs.coil.svg)
    implementation(libs.health.connect)
    implementation(libs.glance.appwidget)
    implementation(libs.coil.network.okhttp)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.room.testing)
    testImplementation(libs.work.testing)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.glance.appwidget.testing)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.androidx.test.runner)
    testImplementation(libs.androidx.test.ext.junit)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.room.testing)
    debugImplementation(libs.compose.ui.test.manifest)
}
