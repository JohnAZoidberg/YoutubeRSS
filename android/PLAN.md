# Android plan for listening to YouTube playlists

Build a standalone Android companion to Pocket Casts in this directory. Keep
ordinary podcasts in Pocket Casts for now. The first release should let Daniel
share a YouTube playlist, pick an episode, lock the phone, and resume the same
queue on the train the next day.

The phone fetches playlist metadata, resolves the selected video at play time,
and streams audio directly from YouTube. No home process, Hetzner traffic,
Google API key, account cookies, or Pocket Casts account is required by design.
Leave the existing Python service and its deployment independent. The Android
app should work with that service turned off.

## Decide whether to build after a playback trial

Start with a small Kotlin app using NewPipeExtractor and AndroidX Media3.
Pocket Casts is the reference for listening behavior. NewPipe is the reference
for YouTube integration. Avoid maintaining a whole app fork unless the trial
shows that the standalone extractor misses essential player behavior.

Use [Listen to Later 2024](https://www.youtube.com/playlist?list=PLg8IGmSoNcDr8SwQF15HjLHMKGO7h3ziw)
and video `y3FBkaiQajw` as reproducible inputs. The web feed previously returned
72 entries, but playlist contents can change. A successful lookup alone proves
little. Earlier tests returned valid stream metadata followed by HTTP 403.

1. Try the playlist in stock NewPipe on the Fairphone 6 or Pixel 6a. Record
   whether background audio, seeking and resuming already meet the goal.
2. Create a single Gradle app module under `android/` with a wrapper, Kotlin,
   Compose, coroutines and Media3. Start with Android 13 (API 33) as a proposed
   minimum and confirm the test phones support it. Pin build and library versions.
3. Implement one screen with a video URL, play, pause, seek and a readable
   failure state. Initialize the extractor once with an OkHttp downloader.
   Resolve on an IO dispatcher. Prefer a supported audio-only M4A or Opus
   stream. Check delivery method and codec before handing it to Media3.
   Show an explicit error if only video formats are available.
4. On Wi-Fi and mobile data separately, play for at least 60 seconds, seek
   forward, and resume. Change networks during playback. On expiry or a
   rejected stream, resolve once on the current network and resume at the
   saved position. Stop on repeated rejection. Verify the player has no video
   track selected and no requests reach the RSS host.
5. Record device, Android version, extractor revision, network type, format,
   failure stage and HTTP status. Keep signed URLs, cookies, headers and
   account data out of logs, fixtures and Git.

**Decision.** Proceed if both network tests play and seek. If only stock
NewPipe works, compare its initialization and player integration before
deciding whether to fork it. If both fail, pause app development and document
the upstream issue. Moving resolution onto the phone cannot guarantee access.

## Local source map

These are reference checkouts under `~/clone`, not required build paths.

| Checkout observed | Inspect first | What to learn |
| --- | --- | --- |
| `newpipe` at `da0f329ab` | `gradle/libs.versions.toml`, then `App.kt`, `DownloaderImpl.java`, `util/ExtractorHelper.java` under `app/src/main/java/org/schabi/newpipe/` | Dependency pin, initialization, network adapter and failure handling. The app also registers a separate token provider, so standalone behavior needs testing. |
| `NewPipeExtractor` at `def457368` | Under `extractor/src/main/java/org/schabi/newpipe/extractor/`, read `playlist/PlaylistInfo.java`, `stream/StreamInfo.java` and `stream/AudioStream.java` | Use `getInfo` and `getMoreItems` for playlist pages. Inspect `getAudioStreams()` only for the selected video. |
| `pocket-casts-android` at `ef481eefe` | `UpNextViewModel.kt` in `modules/features/player` and `PlaybackManager.kt`, `PlaybackService.kt` in `modules/services/repositories` | Trace queue edits, player ownership and persistence. Design our own UI and storage without depending on Pocket Casts services. |

Start with NewPipe's pinned JitPack dependency
`com.github.TeamNewPipe:NewPipeExtractor:87dea8c68c654025d6eeb8dea80f1c211c2f5d32`.
The local extractor HEAD differs. Compare it in a separate trial if needed,
and record the working revision. Restrict JitPack to the required modules.
For support below API 33, follow the extractor README's NIO desugaring setup.
Before distributing a build, review the extractor's GPLv3 license, document
the Android project's license and notices separately from the BSD Python
service, and prepare corresponding source. Keep upstream branding out.

## First usable release

### 1. Playlist library

- Accept pasted links and Android text shares. For a watch URL containing
  both `v` and `list`, offer to follow the playlist and highlight that video.
  Normalize by playlist ID so sharing it twice opens the existing subscription.
- Wrap extraction behind `YouTubeSource` with page loading and playback
  resolution as separate operations. Expose app-owned models. Use Room and
  Flow for the UI. Never resolve streams during library refresh.
- Store playlists, videos, ordered playlist entries, listening progress and
  queue entries separately. Key progress by video ID across playlists.
  Preserve repeated occurrences by position. Keep queued videos even if
  removed from the source playlist.
- Fetch all pages into a temporary snapshot, then replace membership in one
  transaction. Preserve the previous snapshot on failure. Show unavailable
  items when identifiable and allow manual refresh. Add periodic WorkManager
  refresh after manual refresh is reliable. Refresh must never reorder Up Next.

**Pass when** the example playlist loads beyond page one, still opens offline,
and a failed second page or repeated import loses no progress or queue entries.

### 2. Background player and resume

- A MediaSessionService owns ExoPlayer and the MediaSession. Compose connects
  via MediaController. Configure audio focus, headset disconnect, media
  notification, lock-screen controls and Bluetooth commands.
- Persist stable video IDs and positions in milliseconds. Resolve a fresh
  stream when an item starts. Never persist temporary playback URLs. Save
  progress periodically and on pause, seek, item change and service shutdown.
  Restore paused after process death. Mark finished on completion and support
  manually marking played or unplayed.
- Show distinct states for offline, unavailable, unsupported format and
  rejected playback. Do not scan the whole queue when YouTube refuses access.

**Pass when** playback continues with the screen locked, Bluetooth pause works,
and reopening after process death resumes within ten seconds of the last position.

### 3. Podcast listening workflow

- Library shows unplayed counts. Playlist detail shows source order, title,
  duration, progress and an unplayed filter. Include a persistent mini-player.
- Provide Play now, Play next and Add to end. Store queue order in Room,
  allow drag reorder and removal, and advance once on completion. Persist
  playback speed and offer 15-second rewind and 30-second skip.
- Keep new playlist items out of the queue until explicitly added. Defer
  channel subscriptions, downloads, sleep timer, sync, RSS import and Android
  Auto until daily listening works.

**Pass when** three episodes can be queued, reordered, interrupted, resumed
and completed across a restart without duplicates or lost progress.

## Verification and maintenance

Use fixture-backed unit tests for URL parsing, pagination, repeated videos,
stream selection, retry bounds and queue transitions. Exercise Room transactions
and service reconnection with instrumentation. Keep live YouTube probes manual
so an upstream outage does not break deterministic tests. Once the wrapper
exists, run from this directory:

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
./gradlew :app:connectedDebugAndroidTest
```

For each extractor update, repeat the first playback trial before shipping.
Use a distinct application ID so test builds coexist with NewPipe and Pocket
Casts. Never bundle the server's `conf.json` or signing credentials.
