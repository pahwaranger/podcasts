# Podcasts

Podcasts: a simple podcast player for Android.

## Build and test

You need JDK 21 and the Android SDK (`ANDROID_HOME`, or `sdk.dir` in `local.properties`).

| What | Command |
| --- | --- |
| Install on a connected phone | `./gradlew installDebug` |
| Unit, journey and screenshot tests | `./gradlew verifyRoborazziDebug` |
| Journey tests on an emulator or phone, with real playback | `./gradlew connectedDebugAndroidTest` |
| Save new screenshots after an intended change | `./gradlew recordRoborazziDebug` |

The journey tests in `app/src/sharedTest` tap through the app the way a person does. The same tests run on simulated
Android, where the player is silent, and on an emulator, where it is real. They bring their own podcast feeds and audio,
so they never use the internet.
