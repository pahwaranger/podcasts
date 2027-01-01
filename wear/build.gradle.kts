plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.roborazzi)
}

android {
    namespace = "io.github.pahwaranger.podcasts.wear"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        // The phone and the watch only talk to each other if their apps have the same id and the same key.
        applicationId = "io.github.pahwaranger.podcasts"
        // The first Pixel Watch started with Android 11 and never gets past Android 15.
        minSdk = 30
        targetSdk = 36
        // The watch app has versions of its own, so it only changes when something on the watch does.
        versionCode = 11
        versionName = "0.4.2"
    }

    signingConfigs {
        // The same key as the phone app. See app/build.gradle.kts.
        getByName("debug") {
            providers.gradleProperty("podcastsSigning").orNull?.let { folder ->
                storeFile = file("$folder/podcasts.p12")
                storePassword = file("$folder/password.txt").readText().trim()
                keyAlias = "podcasts"
                keyPassword = storePassword
            }
        }
    }

    buildTypes {
        // This is the one to install. A debug build is slow on a watch.
        release { signingConfig = signingConfigs.getByName("debug") }
    }

    buildFeatures { compose = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Fonts and icons that the phone app has too.
    sourceSets { getByName("main").res.directories.add("../shared/res") }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { it.maxHeapSize = "2g" }
    }
}

roborazzi { outputDir.set(file("src/test/screenshots")) }

dependencies {
    implementation(project(":shared"))
    implementation(platform(libs.compose.bom))
    implementation(libs.wear.compose.material3)
    implementation(libs.wear.compose.foundation)
    implementation(libs.wear.compose.navigation)
    implementation(libs.androidx.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.work)
    implementation(libs.wear.tiles)
    implementation(libs.wear.protolayout.material3)
    implementation(libs.wear.complications)
    implementation(libs.play.services.wearable)
    debugImplementation(libs.compose.ui.test.manifest)
    // Draws the tile in the screenshot tests.
    debugImplementation(libs.wear.tiles.renderer)
    // And the complication.
    debugImplementation(libs.wear.complications.rendering)

    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.junit)
    testImplementation(libs.androidx.junit)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.okhttp.mockwebserver)
    // Works out the complication's moving progress, as a watch face would.
    testImplementation(libs.wear.expression.pipeline)
}
