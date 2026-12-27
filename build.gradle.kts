plugins {
    alias(libs.plugins.android.application) apply false
    // Not applied anywhere: it sets the Kotlin version that the Android plugin's built-in Kotlin uses.
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.roborazzi) apply false
}
