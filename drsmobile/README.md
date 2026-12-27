# drsMOBILE

Android app (phone + Android Auto) for playing a private radio recordings archive
(IIS directory listing behind Cloudflare Access). The server address is not in this repo; it is entered in the app.

Version history: [CHANGELOG.md](CHANGELOG.md)

## Features

- **Continue listening**: first entry in the browse list, on the phone and in Android Auto. Holds the last 20 recordings that
  were started but not finished, last played first; tapping one continues at the saved position. Under 30 s played counts as
  sampling and is not listed; finished recordings drop out. On the phone the rest of this list is queued after the pick, in
  the car the rest of the recording's own folder.
  To tidy up (phone only): long-press entries and tap *Remove from list*, or use the *Remove all* button at the top. The saved
  positions are kept; a removed recording comes back when you play it again.
- **Browse**: Years (2006–2026 → month → tracks), CLONE (year → month → day → tracks), Special (Ilias, special, 1601). Newest first.
- **Select & play**: tapping a track plays its list from that track on. Long-press starts multi-select; the selection bar has
  *Play* (replaces the queue), *Add to queue*, *Download*, *Select all*.
- **Player**: play/pause, next/previous, −15 s / +30 s, seek bar, queue (tap to jump, × to remove). Media notification + lock screen.
- **Buffer indicator**: shows how far playback can go on without the network (RAM buffer + disk cache; a downloaded track counts as 100 %).
  - Phone: the seek bar and the mini player have three shades (played, buffered, not loaded), plus "buffered 34:10 ahead" or
    "fully buffered" in the player.
  - Android Auto and the media notification: Android Auto offers apps no buffer bar, so a round button fills up in eighths.
    A full disc means the track is buffered to its end. Tapping it restarts the prefetch if it isn't running.
- **Search**: case-insensitive partial name match on a cached index, in two separate scopes:
  - **Years**: the 2006–2026 folders
  - **CLONE + Special**: CLONE, Ilias, special, 1601

  Several words must all match (`amy wine`). Umlauts are folded (`gespräch` finds `Gespraech`).
- **Resume**: remembers the position per track (progress bar in lists). Finished tracks are marked *played*.
- **Spotty internet**:
  - the stream goes through a 2 GB disk cache (LRU)
  - a prefetcher downloads the whole current track from the playback position on, then the start of the next track
  - network errors are retried forever with back-off, so a dead spot shows *Buffering* and then playback continues
  - a file the server answers with 404 is skipped; the queue goes on with the next track
- **Download**: a full local copy (*Download* in the selection bar, or *Download whole track* in the player). It plays offline
  and is **deleted automatically once played to the end**. Unplayed downloads older than 30 days are also removed.
  Downloads resume after a connection drop (HTTP Range).
- **Android Auto**: the same Continue listening / Years / CLONE / Special tree, a partly/fully played marker, and voice search
  ("play *Nachtmusik* on drsMOBILE"). If you pick a single track in the car, the rest of its folder is queued too, so next/previous work.

- **Cover art**: each recording gets an image found on the web.
  1. *Names in the title*: capitalised word groups are looked up together on German Wikipedia (also with umlauts and ß restored,
     "Koehlmeier" → "Köhlmeier"). Only articles about a person count. If there is no picture there, the English article is tried.
     Single words ("Kafka") count only for people with at least 100 page views a day, so ordinary words don't match.
  2. *Title search*: German Wikipedia, English Wikipedia, then iTunes. A hit counts only if at least two significant title
     words appear in the page or album title.
  3. Otherwise the Ö1 logo.

  Presenters, directors and translators are ignored ("Gestaltung: …", "On stage mit …", "A spricht mit B" → B, plus a list of
  frequent Ö1 names in `ArtNames.kt`); a title that names only a presenter gets the logo. Only the current and the next track are
  looked up. Results are cached: hits forever, misses for 30 days; a rate limit pauses lookups for 10 min. These requests use a
  separate HTTP client, so the Cloudflare token never leaves for third parties. The art shows in Android Auto, the media
  notification and on the lock screen. Every picture is cropped to a square (centred on a detected face, otherwise the upper middle;
  logos with a transparent background are fitted on white), because Android Auto squeezes other shapes in its lists.
- **Resume after reconnect**: the queue, track and position are saved continuously. A `MediaButtonReceiver` plus
  `onPlaybackResumption` let Android / Android Auto restart playback where it stopped, even after the app process died.
  For the car to resume *by itself* when it connects, enable **Android Auto settings → Start music automatically**.
  Otherwise Android Auto opens its home screen, and the drsMOBILE media card there resumes with one tap.
- **Version**: shown at the bottom of Settings.
- **Titles**: the recorder's `_` substitutes are shown as `:`/`'` ("Gauss: Essayist", "L'Enfance", "15:54").

WMA files (~3,500, mostly 2006–2015) are **hidden**: Android can't decode WMA. Folders that only hold WMA don't appear.
PNG/PDF/TXT are hidden too.

## Setup on the phone

1. Install the APK (sideload: `./build install` with USB/wireless debugging, or copy `app-release.apk` to the phone).
2. On first start you land on **Settings**: enter the server address (Base URL, `https://…`), `CF-Access-Client-Id` and `CF-Access-Client-Secret`, then tap **Save & load index**.
   The full scan takes about 20 s. The secret is stored encrypted with an Android Keystore key; it is not in the APK or the repo.
3. **Android Auto** shows sideloaded apps only after you enable *Unknown sources*: in the Android Auto settings, tap *Version*
   10× to unlock developer mode, then ⋮ → *Developer settings* → **Unknown sources**.

## Try Android Auto without a car (Desktop Head Unit)

```sh
sdkmanager --sdk_root=/opt/homebrew/share/android-commandlinetools "extras;google;auto"   # once
./dhu          # USB direct (recommended): phone on a USB cable, no head unit server needed
./dhu adb      # via adb (USB or wireless): first start the head unit server on the phone
```

- **Head unit server** (only for `./dhu adb`): Android Auto settings → unlock developer mode (tap *Version* 10×) → ⋮ → **Start head unit server**.
- **Black window / immediate disconnect:** Android Auto keeps a stale *"Already connected"* session (visible in logcat as
  `IllegalStateException: Already connected`, `CAR.AUTH … not allowed`). Run
  `adb shell am force-stop com.google.android.projection.gearhead` and try again.
- **Console:** the DHU quits when its stdin closes, so start it from a terminal, or in the background as `tail -f /dev/null | ./dhu &`.

## Index refresh

- The index is cached on the phone, so search and browse work offline.
- Every time the app is opened (also from the background) or Android Auto connects, it scans the **latest month** of the years and
  of CLONE, where new recordings arrive: 2 small requests, at most once a minute. A new month's folder is found by the calendar.
  Without a connection the cached index stays.
- When Android starts the app from scratch, it then also runs a *quick update*: CLONE, the newest year, the special folders and any new top-level folder (a few seconds).
- A full re-scan runs automatically once a week, or on demand under Settings → *Full re-scan*.
- The ⟳ button in Browse runs a quick update.

## Build

Requires JDK 17 + Android SDK (installed via Homebrew, no sudo):

```sh
brew install openjdk@17 android-platform-tools
brew install --cask android-commandlinetools
sdkmanager --sdk_root=/opt/homebrew/share/android-commandlinetools "platforms;android-35" "build-tools;35.0.0" "platform-tools"
```

```sh
./build            # release APK -> app/build/outputs/apk/release/app-release.apk (~2.3 MB)
./build install    # build + adb install -r on the connected phone
./build test       # unit tests (listing parser, path encoding, tree, search scopes, buffered range, names in titles, latest month)

# real cover-art lookups for titles in a file (one per line) -> titles.txt.out: requests, picture URL, title
ART_TITLES=$PWD/titles.txt ./gradlew cleanTestDebugUnitTest testDebugUnitTest --tests '*ArtNamesTest.live'
```

For a new version, raise `versionCode` and `versionName` in `app/build.gradle.kts` and add an entry to `CHANGELOG.md`;
`./build` stops if the entry is missing.

The release build is minified and signed with the local debug key, which is fine for personal sideloading.
Keep using the same Mac, or updates will need an uninstall first because the key changes.

## Architecture

| File | Role |
|---|---|
| `Listing.kt` | IIS listing parser, path decode/encode, `TrackInfo` (title/date/time from `DD-[HHMM-]Title.ext`), search matcher |
| `IndexRepo.kt` | crawls the server (8 parallel requests), persists `index.tsv`, quick/full refresh |
| `Tree.kt` | browse tree + search over an index snapshot; shared by the phone UI and Android Auto |
| `PlaybackService.kt` | Media3 `MediaLibraryService`: ExoPlayer, cache, patient retry policy, resume positions, auto-delete, Android Auto browse/search |
| `Prefetcher.kt` | `CacheWriter` that fills the disk cache ahead of playback |
| `Buffered.kt` | end of the gap-free buffered range, level for the Android Auto indicator |
| `Downloads.kt` | WorkManager download worker (foreground, Range resume) |
| `Artwork.kt` | cover-art cache, rate-limit pause, `ArtMatch` relevance check. Raise `VERSION` when the search changes: old results are dropped |
| `ArtFinder.kt` | the lookup itself: people named in the title → title search (Wikipedia de/en, iTunes) |
| `ArtProvider.kt` | content provider that serves the pictures as cached 512 px squares |
| `ArtNames.kt` | names in a title without credits; list of Ö1 presenters |
| `Settings.kt` | server URL + Cloudflare token (Keystore-encrypted) |
| `ui/` | Compose UI: Browse, Search, Downloads, Settings, mini/full player |

All HTTP is forced to HTTP/1.1. Over HTTP/2 the player's paused stream holds the shared connection window, which starved
the prefetcher to about 150 KB/s. The player reads the cache read-only; the prefetcher is the only writer and commits 2 MB
fragments, so prefetched audio is playable at once. (Media3 honours the fragment size only with
`DataSpec.FLAG_ALLOW_CACHE_FRAGMENTATION`; before v1.3 it was missing, and nothing was readable until the whole file was done.)

The prefetcher stores each file's total length (HEAD request) before its first byte. Without it, a queued track whose start
was already prefetched played with an unknown duration (bug before v1.3). Cache entries without a length are dropped at start.

Every request carries `CF-Access-Client-Id` / `CF-Access-Client-Secret` and the User-Agent `drsMOBILE/1.7 (Android)`.
Cloudflare blocks e.g. Python's default UA. Redirects are not followed: a 302 means Cloudflare wants a login, which is
reported as an error, so the index is never replaced by a login page.

## Known server-side limits

- **FLAC can't be played**: IIS has no MIME type for `.flac` and returns 404. The archive has one such file (`/1601/01/36 - Der Winter…flac`).
  Fix on the server: `<staticContent><mimeMap fileExtension=".flac" mimeType="audio/flac" /></staticContent>` in `web.config`.
- **Speed depends on the Cloudflare tunnel connector, not on the folder.** CLONE and the year folders are on the same local disk
  (~150 MB/s); recordings go to the NAS after 3 months, which is a separate layer. The tunnel has two connectors that share the
  requests about 50:50. Median per complete MP3, from the IIS logs of 2026-12-23 to 25: NAS connector 3.5 MB/s, Raspberry Pi
  Zero 2 W on Wi-Fi 0.15–0.2 MB/s. Files already in Cloudflare's cache (4 h) come at 7–10 MB/s either way.
  Until the slow connector is gone, use *Download* on Wi-Fi for recordings that buffer slowly.
- IIS rejects paths containing `+` (`allowDoubleEscaping=false`): `/2018/05/13-Kraeuterdorf Irschen ++ Salzburg …mp3` returns 404.
  Fix on the server (rename the file, or set `<requestFiltering allowDoubleEscaping="true"/>` in `web.config`).

## WMA → MP3 conversion (server side)

`tools/wma2mp3.ps1` converts the archive's WMA recordings to MP3 next to the originals, so the app (which hides WMA) can play them.
It runs on the archive server (copy to `C:\drstools\`, ffmpeg auto-downloaded to `C:\ffmpeg` if missing):

```powershell
.\wma2mp3.ps1 -DryRun                # count / size / free space, no changes
.\wma2mp3.ps1 -Limit 3               # test 3 files
.\wma2mp3.ps1 -Jobs 2 -DeleteWma     # full run; each WMA deleted only after its MP3 verified (exit 0 + at least 97 % of the WMA's stated length)
```

- CBR bitrate matched to the source: ≤100 kbps WMA (2006–2013, 64 kbps) → 96 kbps MP3, otherwise 128 kbps.
- ffmpeg runs at Idle priority (2-core server also records); resumable (existing MP3s are skipped); stops below 15 GB free.
- Timestamps and tags are copied; log in `T:\tempWMrecordaRECORDINGS\wma2mp3.log`.
- The 2026-12 run is the scheduled task `WMA2MP3` (SYSTEM, at boot +5 min, no time limit), so it survives reboots.
- copyparty (second web server on the same tree, same Cloudflare token) cannot transcode (no ffmpeg on its PATH) and is not used by
  the app. Since 2026-12-24 its `start_copyparty.bat` runs `copyparty-sfx.py -v .::r` (read-only; before: anonymous read+write).
- After it finishes, run **Settings → Full re-scan** in the app: old years are only re-crawled by the weekly full scan.
