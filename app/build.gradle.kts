plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.roborazzi)
}

android {
    namespace = "io.github.pahwaranger.podcasts"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "io.github.pahwaranger.podcasts"
        minSdk = 26
        targetSdk = 36
        versionCode = 44
        versionCode = 45
        versionName = "0.23"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Each journey starts as a fresh install, so none depends on what another left behind.
        testInstrumentationRunnerArguments["clearPackageData"] = "true"
    }

    signingConfigs {
        // The private key, on a machine that has it. Elsewhere this stays the debug key that Android makes for each
        // machine, which is enough for tests, but such a build can't update the installed app. See the README.
        getByName("debug") {
            providers.gradleProperty("podcastsSigning").orNull?.let { folder ->
                storeFile = file("$folder/podcasts.p12")
                storePassword = file("$folder/password.txt").readText().trim()
                keyAlias = "podcasts"
                keyPassword = storePassword
            }
        }
    }

    buildFeatures { compose = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    sourceSets {
        // Fonts and icons that the watch app has too.
        getByName("main").res.directories.add("../shared/res")
        // The journey tests run twice: on simulated Android (test) and on an emulator (androidTest).
        getByName("test").kotlin.directories.add("src/sharedTest/java")
        getByName("androidTest").kotlin.directories.add("src/sharedTest/java")
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4)
            it.maxHeapSize = "2g"
        }
        animationsDisabled = true
        execution = "ANDROIDX_TEST_ORCHESTRATOR"
    }
}

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

roborazzi { outputDir.set(file("src/test/screenshots")) }

dependencies {
    implementation(project(":shared"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.androidx.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.media3.cast)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.okhttp)
    implementation(libs.androidx.work)
    implementation(libs.coroutines.guava)
    implementation(libs.play.services.wearable)
    debugImplementation(libs.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.coil.test)
    androidTestUtil(libs.androidx.test.orchestrator)
    androidTestUtil(libs.androidx.test.services)

    for (tests in listOf("testImplementation", "androidTestImplementation")) {
        tests(platform(libs.compose.bom))
        tests(libs.compose.ui.test.junit4)
        tests(libs.androidx.junit)
        tests(libs.androidx.test.core)
        tests(libs.androidx.test.runner)
        tests(libs.androidx.espresso.intents)
        tests(libs.okhttp.mockwebserver)
        tests(libs.coroutines.test)
    }
}
