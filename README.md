# YouTV

Lightweight **GeckoView**-based Android TV app for watching YouTube full screen with built-in ad/tracker filtering (`youtv-adblock`) and D-pad remote navigation.

## Features

- **Full-screen TV shell**: Supports the Leanback launcher, modern immersive mode (`WindowInsetsControllerCompat`), remote media keys, and a D-pad-friendly error/recovery overlay when loading fails or the content process stops.
- **Built-in ad & tracker blocking**:
  - GeckoView Enhanced Tracking Protection (`ACCEPT_NON_TRACKERS` + `EtpLevel.DEFAULT`).
  - Built-in WebExtension (`app/src/main/assets/youtv-adblock`) blocking ad/tracker domains from EasyList & EasyPrivacy with `@@` exception support, 15-second fetch timeouts (`AbortController`), and offline retry backoff.
  - Auto-skips video ads without hiding the skip button or SSAI countdown overlay.
  - On YouTube pages, DOM cleanup is triggered only by inserted ad-renderer elements rather than every page mutation, reducing background work on low-memory TV boxes.
- **Video recommendations drawer (`ArrowDown`)**:
  - Active only on `/watch` and `/shorts/` while video is playing (does not interfere with the home feed or search input).
  - Deduplicates recommendations by video ID, excludes the currently playing video, and displays channel name and duration.
  - Uses GeckoView Native Messaging (`youtv`) for JS ↔ Android communication.

## Remote Controls

| Key | Action |
|---|---|
| `ArrowDown` (while playing on `/watch`) | Open the **More videos** drawer |
| `ArrowUp` / `ArrowDown` (inside drawer) | Move focus through recommended videos |
| `OK` / `Enter` | Play the focused video |
| `ArrowLeft` / `Back` (inside drawer) | Close the drawer (`ArrowRight` is consumed to prevent seeking behind the drawer) |
| `Back` | Close drawer → exit fullscreen → go back → exit app |
| Media keys (`Play/Pause`, `FF`, `RW`, `Next/Prev`) | Forwarded directly to the YouTube player |

## Development Requirements

- **JDK 25** (matching `gradle/gradle-daemon-jvm.properties`)
- **Android SDK** `compileSdk 37` (`minorApiLevel = 2`, `minSdk 28`, `targetSdk 37`)
- **Node.js 22+** (for WebExtension unit tests)
- Network access to Google Maven, Maven Central, and Mozilla Maven (`https://maven.mozilla.org/maven2/`)

## Project Structure

```text
app/src/main/java/com/patrickbuhagiar/youtv/
  YouTVApplication.java   # Singleton GeckoRuntime & built-in extension setup
  MainActivity.java       # TV shell, native messaging, error/crash UI, Back & media keys
  UrlPolicy.java          # Navigation rules (YouTube, Google Sign-In, external links)
app/src/main/assets/youtv-adblock/
  manifest.json           # MV2 manifest (bump version whenever assets change!)
  filter-core.js          # Filter parser & matcher (shared with Node tests)
  background.js           # EasyList/EasyPrivacy sync & webRequest blocker
  video-core.js           # URL helpers, recommendation dedupe, D-pad guards (shared with Node tests)
  video.js                # Lightweight DOM observers, auto-skip, TV drawer & native messaging
  video.css               # Cosmetic filters & TV drawer styles
  _locales/en/            # English localization strings
tests/
  filter-core.test.js     # Node unit tests for filter-core.js
  video-core.test.js      # Node unit tests for video-core.js
```

> **Important:** `WebExtensionController.ensureBuiltIn()` does not reinstall a built-in extension if its `version` in `manifest.json` is unchanged. Always bump `version` when modifying files under `app/src/main/assets/youtv-adblock/`.

## Amlogic p291 compatibility

The supplied Device Info HW report identifies this target as Android 9 / API 28 with the
`armeabi-v7a` userspace ABI, 1 GB RAM, and OpenGL ES 2.0. The build now packages the
32-bit ARM ABI explicitly; a 64-bit-capable Cortex-A53 CPU does **not** mean this device
can load 64-bit-only APKs. The existing `minSdk = 28` matches its reported Android API.

Build the debug APK and install it over ADB (replace the address with the box's LAN IP):

```bash
./gradlew :app:assembleDebug
adb connect <device-ip>:5555
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

If wireless ADB is disabled, enable network debugging in the box's developer settings,
or connect over USB and omit `adb connect`. Launch **YouTV** from the TV launcher after
installation. The app requires internet access and GeckoView downloads/initializes its
runtime on first launch. With only 1 GB RAM and an ES 2.0 GPU, performance may be limited;
close other apps if playback is unstable. YouTube may also change its site requirements
independently of this app.

## Build & Testing

```bash
# WebExtension unit tests (no Android SDK required)
node --test tests/*.test.js

# JVM unit tests, lint, and debug APK build
./gradlew testDebugUnitTest lintDebug assembleDebug
```

## Release Signing

Release keystore configuration is intentionally not stored in the repository. To build signed release APKs, provide a `keystore.properties` file (ignored by Git) or CI environment variables wired into `signingConfigs` in `app/build.gradle.kts`.
