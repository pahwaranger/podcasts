# Podcasts

Podcasts: a simple podcast player for Android.

## Build and test

You need JDK 21 and the Android SDK (`ANDROID_HOME`, or `sdk.dir` in `local.properties`).

| What | Command |
| --- | --- |
| Install on a connected phone | `./gradlew installDebug` |
| Unit, journey and screenshot tests | `./gradlew verifyRoborazziDebug` |
| Journey tests on an emulator or phone, with real playback | `./gradlew connectedDebugAndroidTest` |
| Journey tests on a Mac's own emulator, started and shut down for you | `./journeys` |
| Only the journeys with "trimSilence" in their name | `./journeys trimSilence` |
| Save new screenshots after an intended change | `./gradlew recordRoborazziDebug` |

The journey tests in `app/src/sharedTest` tap through the app the way a person does. The same tests run on simulated
Android, where the player is silent, and on an emulator, where it is real. They bring their own podcast feeds and audio,
so they never use the internet.

`./journeys` needs the Android 16 image, `system-images;android-36;default;arm64-v8a` on an Apple silicon Mac, and at
least 10 GB of free storage. It takes about 5 minutes for every journey, and under a minute for one with `--keep`, which
leaves the emulator on between runs. Run it before merging: GitHub runs every check on `master` after a merge, and none
before.
