# Listen

A standalone Android 13+ playlist player. Open a shared YouTube link or paste
one into Library. Follow a playlist, then use More beside an episode to play
it or queue it. For a watch link with a playlist, following or opening the
playlist highlights that video. Long-press a handle in Up Next to drag an
upcoming episode. Tap the speed to cycle from 0.75× to 2×.

Playlists and Downloads hide completed episodes by default. **Show played**
reveals them in gray with a Played label. Tap **Hide played** to filter them
out again. Partially played episodes stay visible with their saved position.
Use **More → Mark unplayed** to put a completed episode back in the list.

The queue holds one entry per video, even when a playlist repeats a video.
Play now moves it to the front and keeps the previous episode in the queue.
The first row is the current episode. Removing it while playing advances to
the next one. Manually marking the current episode pauses it and resets its
position. Subscriptions refresh manually or approximately every 12 hours
while connected.

## Install and update

In Obtainium, choose **Add App**, enter `https://github.com/JohnAZoidberg/YoutubeRSS`,
exclude prereleases and install **Listen**. Stable releases have one universal
APK, [listen.apk](https://github.com/JohnAZoidberg/YoutubeRSS/releases/latest/download/listen.apk).
The [rolling preview](https://github.com/JohnAZoidberg/YoutubeRSS/releases/download/2026-build/listen.apk)
is for manual testing.

Release builds use `app.listen`. Debug builds retain `app.listen.playlisttrial`
so the two can coexist. Their playlists, progress and downloads are separate.
Keep any existing debug installation until you no longer need its data.

## Episode details

Tap an episode title in a playlist, Downloads, Up Next or the mini-player.
The details sheet shows the channel, publication date, duration, view count
and description when available. Tap the channel name for its YouTube page
or **Open in YouTube** for the original video. Opening details leaves the
queue unchanged.

Tap **Play** at the top to start or resume the episode. The current episode
has the same controls as the mini-player, even when paused. The controls
stay in place while you scroll through the description.

The first lookup needs a connection unless playback or a download already
saved the metadata. Details are cached by video ID. Use **Refresh details**
to update them, including the view count.

## Sleep timer

Tap **Sleep 10 min** in the mini-player or the current episode’s details.
Tap **Cancel** beside the countdown to turn it off. The timer counts down
in real time, including pauses and changes of episode or speed. It works
with the screen off. At zero, playback pauses without clearing the queue
or marking the episode played. Tap **Play** to continue.

## Offline listening

Choose **More → Download** beside an episode, or **Download** in the mini-player
or beside a pasted video link. Open **Downloads** to see queued transfers,
progress, file sizes and saved episodes. Downloads can use mobile data.
Use **Cancel download** to stop a transfer or **Retry download** after an error.
Listen requests audio in sequential 1 MiB ranges and checks each response
before publishing the complete file. Interrupted transfers restart from the beginning.

The app keeps one private audio file per video across playlists. Playback
prefers the saved copy and shares the same listening position with streaming.
Files stay on the device after completion. **Delete download** removes the
file and preserves queue membership and progress. Playback then needs a
connection the next time it loads the episode.

## Development

Use a full JDK 17 and Android SDK 36. Set ANDROID_HOME or supply sdk.dir in
local.properties. Run from android/.

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
./gradlew :app:connectedDebugAndroidTest
```

When phones are also connected, target the emulator explicitly.

```sh
./gradlew :app:assembleDebugAndroidTest
adb -s emulator-5554 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5554 install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5554 shell am instrument -w app.listen.playlisttrial.test/app.listen.TestRunner
```

Instrumentation uses in-memory Room storage and a silent PCM fixture. Live
YouTube checks are manual. The debug APK is for local testing. No server
credentials, account cookies, RSS endpoint or Google API key are configured.

## Trial record, 2026-12-25 (Taipei)

Android 15, API 35, BladingTag35 AVD, headless with audio output disabled.
Results refer to Media3 position and track state. Extractor revision
`87dea8c68c654025d6eeb8dea80f1c211c2f5d32`. Test inputs are in PLAN.md.

- Stock NewPipe 0.29.3 opened 72 entries. Background playback, forward seek,
  pause and resume worked with the screen off.
- The initial single-video trial reached 1:06 separately on virtual Wi-Fi
  and HSPA. Both resumed after a 30-second skip. Playback continued through
  a Wi-Fi to HSPA switch. The format was M4A (mp4a.40.2).
- The service build opened 72 entries offline after import. One live stream
  request failed at playback with HTTP 403 after lookup. A manual retry
  succeeded. The app limits automatic refresh to one attempt per rejection
  sequence. The fixture verifies that repeated rejection leaves the queue in place.
- Three episodes survived drag reorder, screen-off media pause and force-stop.
  The first restored paused at 0:23 after a 23.141-second pause, retained
  1.25× speed and resumed. Synthetic pages cover pagination and rollback.
- Both virtual networks share the host uplink. Repeat on physical Wi-Fi and
  carrier data with Bluetooth and audible output before release. The emulator
  run did not include a packet capture, a full periodic worker interval or
  a confirmed multi-page live response.

## Download checks

On a separate Android 15 emulator, canceling the long example transfer
removed its partial file. A short spoken clip finished downloading. With
both Wi-Fi and mobile data disabled, a force-stop and relaunch restored
the paused position at 0:08 and playback resumed from the offline copy.
Instrumentation uses a silent fixture to check local playback without
resolution, deletion and resuming through the source at the saved position.

## Publishing

Pushes to `2026` run the release tests and lint, build the APK and update
the `2026-build` prerelease. For stable releases, increase both versionCode
and versionName in app/build.gradle, commit, push, then push a new tag
matching the versionName, for example `v0.1.0`. GitHub Actions checks the
tag and signing certificate before publishing. Use a new version for every
stable update. Keep the workflow and release tags restricted to trusted
maintainers.

The GitHub Actions repository secrets ANDROID_KEYSTORE_BASE64 and
ANDROID_KEYSTORE_PASSWORD hold the shared Blading Tag PKCS12 and its
password. Keep both backed up outside Git. Access to change signing
workflows can affect every app using that key. The expected SHA-256
certificate fingerprint is
`d8d12ec32789a1def2d51edfb35951bdb2c10b4c2e90eeda048a00f4d8506792`.

To build the unsigned release locally with the same toolchain, install
Android build tools 36.0.0 and run from android/ with JDK 17.

```sh
./gradlew :app:testReleaseUnitTest :app:lintRelease :app:assembleRelease
```

## License and source

Listen is distributed under [GPL-3.0-or-later](LICENSE), without warranty.
The Python project retains its [BSD license](../LICENSE). See [third-party
notices](NOTICE.md). The source archive on each GitHub release contains
the app sources, Gradle wrapper and build files. The release notes link
to the corresponding revision.
