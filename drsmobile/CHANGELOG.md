# drsMOBILE version history

Newest first. The installed version is shown at the bottom of the app's Settings.
Every new version gets an entry here in the same commit; `./build` stops if the current version has none.

## 1.7.1 (2026-12-28)

- **Changed:** Settings shows "… playable MP3 tracks"; the note about hidden WMA files is gone, since all are converted.

## 1.7.0 (2026-12-27)

- **New:** every time the app is opened, or Android Auto connects, it checks the latest month (years and CLONE) for new
  recordings. Before, this only happened when Android had to start the app from scratch, not when it was still in the background.

## 1.6.1 (2026-12-25)

- **Changed:** the server address is no longer built into the app. It is entered in Settings, like the access token.
  Existing installs keep their saved address.

## 1.6.0 (2026-12-25)

- **New:** Settings shows the app version.
- **Fixed:** distorted pictures in Android Auto lists. All pictures are now cropped to a square, around the face if one is found.

## 1.5.0 (2026-12-25)

- **New:** remove some or all entries from "Continue listening". The saved position is kept, and a recording
  returns to the list when it is played again.

## 1.4.1 (2026-12-25)

Includes 1.4.0, which was not published separately.

- **New:** cover art is searched by the names of people in the title. If only the presenter is named, the Ö1 logo is shown.
- **Fixed:** after a playback error, the failing track could push itself back into a newly picked queue.
- **Fixed:** files missing on the server (404/410) are skipped instead of being retried forever.

## 1.3.0 (2026-12-25)

- **New:** buffer indicator in the seek bar and mini player, and as a pie icon in Android Auto and the media notification.
- **Fixed:** queued tracks showed their total time only after many minutes.
- **Fixed:** prefetched audio can be used at once, not only when the whole file has been loaded.

## 1.2.0 (2026-12-25)

- **New:** "Continue listening" folder on the phone and in Android Auto, with the last 20 unfinished recordings.

## 1.1.0 (2026-12-24)

- **New:** cover art from the web, found by the recording's title, with the Ö1 logo as fallback.
- **New:** playback can resume where it stopped after the car reconnects, even if the app was closed.
- **Changed:** titles show `:` and `'` where the recorder had written `_`.

## 1.0.0 (2026-12-23)

First version, for phone and Android Auto.

- Browse Years, CLONE and Special, newest first; select several recordings to play, queue or download.
- Search in two scopes: Years, or CLONE + Special.
- Resume position per recording.
- Streaming with prefetch to a 2 GB cache; downloads are deleted after playing to the end.
- Access token entered in the app and stored encrypted.

## Tools (not part of the app)

- **2026-12-28:** `tools/wma2mp3.ps1` removed: all WMA recordings are converted.
- **2026-12-27:** `tools/wma2mp3.ps1` accepts an MP3 with at least 97 % of the WMA's stated length (was: within 2 s). Damaged WMAs
  state a longer duration than they contain, so complete conversions were rejected.
- **2026-12-25:** `tools/wma2mp3.ps1` no longer rejects good conversions because of the WMA start offset, and handles names containing `[ ]`.
- **2026-12-24:** `tools/wma2mp3.ps1` added: converts the archive's WMA recordings to MP3 on the server.
- **2026-12-23:** `dhu` added: starts the Android Auto Desktop Head Unit for testing without a car.
