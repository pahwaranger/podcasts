plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "io.github.pahwaranger.podcasts.shared"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(libs.serialization.json)
    api(libs.media3.exoplayer)
    api(libs.media3.session)
    api(libs.okhttp)
    api(libs.coroutines.guava)
    api(libs.coroutines.play.services)
    implementation(libs.androidx.core)
    implementation(libs.play.services.wearable)

    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}
