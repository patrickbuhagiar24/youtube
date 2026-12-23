# YouTV

Minimal **GeckoView**-based Android TV shell for YouTube, tuned for low-memory ARMv7 devices such as the Amlogic p291. The app keeps Google account pages in the in-app session so YouTube sign-in can work, and removes the app's background add-on and tracking-protection work.

## Features

- **YouTube and Google sign-in**: `youtube.com` and the required Google account/consent domains remain in-app; the app does not clear GeckoView cookies between launches.
- **Lean TV shell**: Leanback launcher, immersive mode, remote media keys, D-pad navigation, and a small error/recovery overlay.
- **Reduced background work**: No built-in ad-block extension, remote filter-list downloads, recommendation drawer, or custom tracking-protection configuration is initialized. YouTube's own site and video player still require substantial memory and processing; this change reduces app-side overhead, not YouTube's.

## Remote Controls

| Key | Action |
|---|---|
| `OK` / `Enter` | Activate the focused YouTube control |
| `Back` | Exit fullscreen → go back → exit app |
| Media keys (`Play/Pause`, `FF`, `RW`, `Next/Prev`) | Forwarded directly to the YouTube player |

## Development Requirements

- **JDK 25** (matching `gradle/gradle-daemon-jvm.properties`)
- **Android SDK** `compileSdk 37` (`minorApiLevel = 2`, `minSdk 28`, `targetSdk 37`)
- **Node.js 22+** (for the retained JavaScript helper unit tests)
- Network access to Google Maven, Maven Central, and Mozilla Maven (`https://maven.mozilla.org/maven2/`)

## Project Structure

```text
app/src/main/java/com/patrickbuhagiar/youtv/
  YouTVApplication.java   # Minimal GeckoRuntime holder
  MainActivity.java       # TV shell, error/crash UI, Back & media keys
  UrlPolicy.java          # Navigation rules (YouTube, Google Sign-In, external links)
app/src/main/assets/youtv-adblock/
  # Legacy extension sources retained for helper unit tests; not installed or initialized by the app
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
