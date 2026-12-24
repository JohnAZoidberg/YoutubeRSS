# Listen

A standalone Android 13+ playlist player. Open a shared YouTube link or paste
one into Library. Follow a playlist, then use More beside an episode to play
it or queue it. For a watch link with a playlist, following or opening the
playlist highlights that video. Long-press a handle in Up Next to drag an
upcoming episode. Tap the speed to cycle from 0.75× to 2×.

The queue holds one entry per video, even when a playlist repeats a video.
Play now moves it to the front and keeps the previous episode in the queue.
The first row is the current episode. Removing it while playing advances to
the next one. Manually marking the current episode pauses it and resets its
position. Subscriptions refresh manually or approximately every 12 hours
while connected.

## Episode details

Tap an episode title in a playlist, Downloads, Up Next or the mini-player.
The details sheet shows the channel, publication date, duration, view count
and description when available. Tap the channel name for its YouTube page
or **Open in YouTube** for the original video. Opening details leaves the
queue unchanged.

The first lookup needs a connection unless playback or a download already
saved the metadata. Details are cached by video ID. Use **Refresh details**
to update them, including the view count.

## Offline listening

Choose **More → Download** beside an episode, or **Download** in the mini-player
or beside a pasted video link. Open **Downloads** to see queued transfers,
progress, file sizes and saved episodes. Downloads can use mobile data.
Use **Cancel download** to stop a transfer or **Retry download** after an error.
Interrupted transfers restart from the beginning.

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

## Distribution

The Android build depends on Team NewPipe's NewPipeExtractor (GPL-3.0-or-later).
The Gradle wrapper is from Gradle (Apache-2.0). The Python service is separate.
Before distributing Android binaries, settle the Android source license,
include dependency notices and license texts, and prepare corresponding source.
