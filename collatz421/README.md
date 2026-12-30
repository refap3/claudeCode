# 421

Android app for a riddle: take any positive whole number. Even? Divide by 2. Odd? Multiply by 3 and add 1.
Repeat. So far every number tried has ended at 1 (and then loops 4 → 2 → 1). Nobody has proved that it always does:
this is the [Collatz conjecture](https://en.wikipedia.org/wiki/Collatz_conjecture).

## Use

- Type or paste a number and tap **Run**, tap **Random** (2 to 999 999), or pick a famous number.
  Spaces and thousands separators are fine (`1.000.000`, `1,000,000`), decimals and negatives are refused.
- The run plays step by step and stops at the first 1. Controls: play/pause/replay, skip to end, speed (1 to 500 steps per second).
- **Graph** shows the path, on a log scale or a linear one. **Steps** lists every number; drag it to look back,
  scroll to the bottom to follow again.
- The clock icon opens the history: the last 100 different start numbers that reached 1. Tap one to run it again.

Colours follow the wallpaper (Android 12+) and the system's light/dark mode. The app needs no permissions and no network.

**Limit:** 10 000 digits for the start number. There is no overflow at any size; the limit only keeps time and memory reasonable.
Numbers longer than 18 digits are shown shortened (`777777…777777 (900 digits)`).

## Build

Needs JDK 17 and the Android SDK (`brew install openjdk@17 android-commandlinetools android-platform-tools`), Android 8+ on the phone.

```bash
./build            # release APK -> app/build/outputs/apk/release/app-release.apk
./build install    # build + adb install -r on the connected phone
./build test       # unit tests
```

The APK is signed with this Mac's debug key; a build from another machine needs an uninstall first.

## Code

| File | Content |
|---|---|
| `Collatz.kt` | Input parsing, the sequence (`Run`), number formatting. No Android code, unit-tested |
| `CollatzModel.kt` | State: input, current run, playback, settings, history |
| `Screen.kt` | Compose UI |
| `Graph.kt` | The graph |
| `History.kt` | History file |

`Run` stores only every 64th value and recomputes the ones between, because a 10 000-digit start takes about 240 000 steps.
