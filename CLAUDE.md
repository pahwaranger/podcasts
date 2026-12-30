# Working on this repository

- When a pull request changes how the app looks, show the screens with major changes in its description, usually no more
  than six. Put before and after side by side for a screen that was modified, and show a new screen on its own.
  - Leave out screens where only something small or shared changed, such as the bottom bar, and the dark, large text and
    compact versions, unless they are what the change is about.
  - Link to one Claude page that shows every changed screen, before and after. Nobody should have to open the files one by
    one.
  - The pictures are in `app/src/test/screenshots`, and the watch's in `wear/src/test/screenshots`. "Before" is the same
    file on the base branch. Add new screens to the `README.md` there.
  - After saving a description, read it back. The connection that cloud threads use can turn pictures into text. If that
    happens, ask the coordinator to have the description saved from the owner's Mac, where pictures are kept.
- Open pull requests as drafts, and mark them ready only when the work is finished. GitHub tests nothing before a merge,
  so don't merge until these have passed on the commit to be merged, and say so in the pull request:
  - `./gradlew verifyRoborazziDebug lintDebug`, which runs on any machine with JDK 21.
  - `./journeys`, which needs a Mac with the emulator. While fixing one that fails, use `./journeys <part of its name>`.
    Threads in the cloud have no Mac, so they ask the coordinator to have a commit tested there.
- After a merge, GitHub runs all of it on `master`. If that fails, fixing `master` comes first.

## Merging

Pull requests merge one at a time, so that each version of the app is one step after the last. The `merging` label is the
queue: whoever's open pull request has it is merging, and everyone else waits. Agents manage this themselves.

1. **Take your turn** once the work is ready. If no open pull request has the label, add it to yours, then list them again.
   If two have it, the lower number goes first and the other takes its label off. If a label is on a pull request that
   nobody is working on any more, ask before you remove it.
   Read the labels from `gh pr list --json number,labels`. Filtering with `--label` can miss one that was just added.
2. **Bring in `master`**, then set the version in `app/build.gradle.kts` from what `master` has now, not from what it had
   when you started:
   - `versionCode` is one more than on `master`.
   - `versionName` goes up too: the last number for a fix or a small change (0.7 to 0.7.1), the middle one for a new
     feature (0.7.1 to 0.8).
   - Leave both alone if nothing in the installed app changes, such as when only tests or documents do.
   - The watch app has its own two in `wear/build.gradle.kts`, which follow the same rules for what changes on the watch.
3. **Test that commit** with both commands above. If it fails and the fix will take a while, take the label off so that
   others can go ahead, and start again from step 1.
4. **Merge** only if `master` is still the one you brought in, and only the commit you tested:
   `gh pr merge <number> --squash --match-head-commit <commit>`. Then take the label off.
5. **Hand over the app** if its version changed. It has to be built on the owner's Mac, which has the private signing key (see
   the README): an APK built in the cloud won't install over the last one. Never copy the key or its password off the Mac,
   or print them. Threads in the cloud ask the coordinator to have the merged `master` built there.
   Build it with `./gradlew assembleDebug`, and put `app/build/outputs/apk/debug/app-debug.apk` in the project's shared
   `builds` folder as `podcasts-<versionName>.apk`. Cloud threads can write to it at `/mnt/project-files/builds`. Before
   handing it over, check that `apksigner verify --print-certs` shows the certificate fingerprint given in the README. Tell
   the coordinator, who sends it to the owner.
   If the watch app's version changed, do the same with `./gradlew :wear:assembleRelease` and
   `wear/build/outputs/apk/release/wear-release.apk`, as `podcasts-watch-<versionName>.apk`. A watch can't open an APK, so
   it is installed with `adb` from the owner's Mac, as the README describes.
