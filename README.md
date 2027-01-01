# Podcasts

Podcasts: a simple podcast player for Android, with an app for Wear OS watches.

## Build and test

You need JDK 21 and the Android SDK (`ANDROID_HOME`, or `sdk.dir` in `local.properties`).

| What | Command |
| --- | --- |
| Install on a connected phone | `./gradlew :app:installDebug` |
| Unit, journey and screenshot tests | `./gradlew verifyRoborazziDebug` |
| Journey tests on an emulator or phone, with real playback | `./gradlew :app:connectedDebugAndroidTest` |
| Journey tests on a Mac's own emulator, started and shut down for you | `./journeys` |
| Only the journeys with "trimSilence" in their name | `./journeys trimSilence` |
| Save new screenshots after an intended change | `./gradlew recordRoborazziDebug` |

The journey tests in `app/src/sharedTest` tap through the app the way a person does. The same tests run on simulated
Android, where the player is silent, and on an emulator, where it is real. They bring their own podcast feeds and audio,
so they never use the internet.

`./journeys` needs the Android 16 image, `system-images;android-36;default;arm64-v8a` on an Apple silicon Mac, and at
least 10 GB of free storage. It takes about 5 minutes for every journey, and under a minute for one with `--keep`, which
leaves the emulator on between runs.

GitHub runs every check on each pull request, and again on `master` after a merge. It splits the journeys across four
emulators.

## The signing key

Android installs an update only if it is signed with the same key as the installed app. That key is private and never goes
in this repository. It is a folder with `podcasts.p12` and `password.txt`, kept in `~/.podcasts-signing` on the owner's Mac,
and `~/.gradle/gradle.properties` there tells the build where it is:

    podcastsSigning=/Users/<you>/.podcasts-signing

`./build-apks <folder>` builds the phone app with that key and checks the result, and `./build-apks --watch <folder>` the
watch app. Cloud sessions and GitHub have no such folder, so they get the key as `SIGNING_KEYSTORE_BASE64`, which is
`podcasts.p12` as one line of base64, and `SIGNING_PASSWORD`. In the cloud these are environment variables in the settings
of the cloud environment, and every session that uses it can read them. On GitHub they are secrets.

Secrets can't be read back, so keep a copy of the folder somewhere safe. Without the key, a build uses the machine's own
debug key. That is fine for tests and the emulator, but the result can't update the app on your phone or talk to the watch
app.

To see which key signed an APK, run `apksigner verify --print-certs` on it. The right one has this SHA-256 fingerprint, which
is public:

    655799eb7595fe5bbb7208ad0bd96b2a0997fd4c58b4a071bb888ea60d84b8bf

## Releases

When every check on `master` passes, GitHub publishes the apps it tested on the repository's Releases page. A new version of
the phone app is tagged `v<version>` and has both apps attached. If only the watch app has a new version, the tag is
`watch-v<version>`. A merge that changes no version publishes nothing. If another merge comes before the checks finish, they
start again on that one, so only the newer version is published. `publish-release` does this, and only with APKs that have
the right signing key.

## Updates

Both apps look for new versions in these releases twice a day and whenever you open them, and the phone app also in Settings.
A new one puts a dot on the Settings tab and is at the bottom of Settings and in a notification, or on the watch's home screen.
A tap downloads and installs it. Nothing installs by itself. `Updater` in `shared` does the work.

- The apps need to be allowed to install apps once. The phone asks at the first update. A watch can't ask, so its app opens the
  setting instead. From a computer, some seconds after the install below, this does the same:
  `adb shell appops set io.github.pahwaranger.podcasts REQUEST_INSTALL_PACKAGES allow`.
- That permission is probably why Google's Play Protect calls the phone app harmful. Taking it out would mean downloading each
  update in the browser.
- Android skips a second question only from Android 12 on, and only while `targetSdk` is recent enough. The documentation of
  `setRequireUserAction` lists what each Android version needs.
- Android refuses an update that is signed with another key, so a build without the private key can't update itself.
- The apps find their files by name, `podcasts-<version>.apk` and `podcasts-watch-<version>.apk`, so keep `publish-release`
  naming them like that.
- The watch downloads over Wi-Fi only, because the phone's Bluetooth connection would take far too long.

## The watch app

`wear` is the watch app, `app` the phone app, and `shared` what both use. The watch controls the phone while it is near.
While the watch charges on Wi-Fi it saves the next episodes of the queue, and it plays those by itself when the phone isn't
there. `Messages.kt` in `shared` describes what the two tell each other.

From Wear OS 7.1 on, the watch opens this app for what plays on the phone, in place of its own media controls. Older watches
show their own, which control the phone app's `PlaybackService` through the watch's app on the phone.

They only find each other if both have the same app id and are signed with the same key, so both use
the key described above. The watch app has a version of its own, which goes up only when the watch app changes.

`PodcastsComplication` puts Podcasts on the watch face: how many episodes are in the queue, counting the one in the player, how
far that one is while it plays, and a dot if the inbox has episodes or the watch app has a new version. The watch face decides
how it looks, and colours the icon and its dot alike. It also moves the progress on by itself, so the app only speaks up when
something changes.

Build it with `./gradlew :wear:assembleRelease`, because a debug build is slow on a watch. A watch has no way to open an
APK, so it is installed from a computer: turn on Developer options and Wireless debugging in the watch's settings, connect
with `adb pair` and `adb connect`, and run `adb install -r wear/build/outputs/apk/release/wear-release.apk`.

The tests stand in for the other device, so try a change to the connection, charging or headphones on a real watch and phone.

## Casting

The Cast button plays on speakers and TVs through Google's Default Media Receiver, which needs no server or sign-up. The
speaker streams the episode itself, so it can't use downloads, trim silence or go faster than 2x. Shows can send it a copy with
other adverts than the download has, so the app looks up the address of its own copy and sends that. `Casting.kt` holds what the app
adds to Media3's `CastPlayer`: whether an episode ended or failed, and what the phone does when the connection breaks.

The tests stand in for the speaker, so try a change to casting with a real one. An emulator can't find speakers.

## Android Auto

A car lists an app that didn't come from the Play Store only after you allow it once: in Android Auto's settings on the
phone, tap the version ten times to get the developer settings, and turn on "Unknown sources" there. `CarTest` asks the
app for what a car asks it for, but Google draws the screens, so look at a change to them in a car or on Google's
Desktop Head Unit.
