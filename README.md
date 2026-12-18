# Youtv — Android YouTube player

Youtv is a lightweight, remote-friendly Android app for searching YouTube videos, channels, and playlists; managing subscriptions and account playlists; and playing videos natively with AndroidX Media3. It is intended for the uploaded Amlogic p291 TV box report (Android 9 / API 28, 32-bit ARM, 1 GB RAM).

The app is deliberately **bring-your-own Google Cloud project**: no API key, OAuth client ID, or client secret is included in the source. Google sign-in uses the OAuth 2.0 device authorization flow so a user can approve access on a phone or computer without typing a password into the TV.

This branch keeps Youtv directly at the repository root. Yousub is maintained independently on the `yousub` branch.

## Features

- YouTube Data API v3 search for videos, channels, and playlists (up to 12 results per query), with video duration/statistics and channel/playlist metadata where available.
- Google OAuth device-code sign-in and a personal account's YouTube subscriptions and playlists. Channel cards can check subscription status and subscribe/unsubscribe; playlists can be browsed, created, and edited. Write actions request separate Google consent when first needed.
- A home feed of recent public uploads from subscribed channels, fetched through the official YouTube Data API; it is not YouTube's personalized recommendation feed. It checks 20 channels at a time, loads further subscription pages on demand, and caches the feed locally for 15 minutes.
- A device-local **Watch later** list that can save videos from Home or Search without requesting extra Google permissions.
- Feed and saved-video cards show relative upload dates; the feed also shows when it was last updated.
- Native AndroidX Media3 playback using YouTube player responses and progressive, DASH, HLS, or SABR/UMP streams where available. Playback does not use an IFrame player or launch an external player.
- D-pad / keyboard-focusable controls, TV launcher category, and a TV banner; the UI also works on touch screens.
- Import one combined Google credentials JSON file containing the YouTube Data API key plus the matching OAuth client ID and client secret. These values are stored in app-private preferences; OAuth access/refresh tokens are encrypted with an AES-GCM key held by Android Keystore.
- No analytics, backend, advertising SDK, or bundled credentials.

## Target-device choices

- `minSdk 28`; `targetSdk 33`; Java 17 source compatibility; Android Gradle Plugin 8.10.1 / Gradle 8.11.1.
- Compiles against Android SDK 36 but is designed to run on Android 9 / API 28.
- No bundled video files or custom native decoder; Media3 uses Android's available software/hardware codecs. Codec support and playback performance depend on the device firmware.
- Search results are capped to 12 to keep memory and network use modest on 1 GB RAM.

See [`docs/DEVICE_SPEC.md`](docs/DEVICE_SPEC.md) for the uploaded report summary, [`docs/OAUTH_PERSONAL.md`](docs/OAUTH_PERSONAL.md) for the Google Cloud setup, and [`docs/FLICKY.md`](docs/FLICKY.md) for installing from Youtv's self-hosted F-Droid-compatible repository in Flicky.

## Configure Google Cloud (one time)

1. Create or select a Google Cloud project and enable **YouTube Data API v3**.
2. Create an API key in the same project. Restrict it to **YouTube Data API v3**. For this Youtv version, set Application restrictions to **None**; its HTTP requests do not yet include Android package/certificate identity headers, so an Android-app restriction can reject them.
3. Configure the OAuth audience for personal testing (External audience for a consumer Google account; add the account as a test user). Add `https://www.googleapis.com/auth/youtube.readonly` for browsing and `https://www.googleapis.com/auth/youtube.force-ssl` for channel subscriptions and playlist writes. Youtv requests the write scope only when you first subscribe/unsubscribe, create a playlist, add a video, or remove a playlist item. It does not request watch-history access.
4. Create an OAuth client for **TVs and Limited Input Devices**. Download its JSON file if Google Cloud offers the download.
5. Prepare a flat combined credentials JSON with the TV OAuth client ID, its matching client secret, and the API key. If you downloaded Google's OAuth JSON, copy its `client_id` and `client_secret` into the top-level fields below:

   ```json
   {
     "client_id": "YOUR_TV_CLIENT_ID.apps.googleusercontent.com",
     "client_secret": "YOUR_TV_CLIENT_SECRET",
     "youtube_api_key": "YOUR_API_KEY"
   }
   ```

   Keep the file private. Youtv also accepts `api_key` as an alias for `youtube_api_key`, and can read `client_id` and `client_secret` nested under `installed` or `web`. The client ID and secret must belong to the same TV / limited-input OAuth client.
6. Copy the combined JSON somewhere the TV's document picker can access. In Youtv **Settings**, choose **Import credentials JSON**. The app saves the values on import; there is no separate API-key field. Then select **Sign in with Google** and enter the one-time code at the verification URL Youtv displays.

Follow the detailed steps and testing-mode caveats in [`docs/OAUTH_PERSONAL.md`](docs/OAUTH_PERSONAL.md). Do not put a client secret into the APK or this repository.

## Build and install

Requirements: JDK 17 and Android SDK Platform 36. `local.properties` is generated by Android Studio and should not be committed.

```sh
./gradlew --no-daemon :app:assembleDebug
```

APK output:

```text
app/build/outputs/apk/debug/app-debug.apk
```

Install over USB/ADB (if the box has ADB enabled):

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The `Youtv Android` GitHub Actions workflow builds debug and release variants on the `youtv` branch and uploads the debug APK as an artifact. Release signing is intentionally not configured; create and protect your own signing key before publishing.

## Controls and troubleshooting

- Browse videos in full-width cards; open **Menu** in the top bar for Home, Search, Subscriptions, Watch later, Playlists, and Settings. Use the remote's D-pad to focus a card; press OK/Enter to play it. Search mode chips switch between videos, channels, and playlists. Video and channel cards expose metadata details; channel cards check subscription state before offering subscribe/unsubscribe. Choose **Save** on a video card to add it to **Watch later** on this device, or **Add to playlist** to use a signed-in YouTube playlist. The two lists are separate. Back/Escape returns to the previous screen.
- Playback starts fullscreen. D-pad left/right seeks by 10 seconds, and OK/Enter toggles play/pause. Media3's on-screen controls handle seeking and playback; the on-screen gear or the remote's Menu/Settings key opens quality and speed options.
- Open **Playlists** to browse the signed-in account's playlists. You can create playlists, add videos, and remove playlist items after granting the additional YouTube write permission. Newly created playlists are private by default. Youtv does not access watch history.
- **Load more channels** checks the next page of subscriptions only when requested, which makes additional Data API calls and consumes quota.
- Search needs a valid API key imported in the combined credentials JSON and YouTube Data API v3 enabled in its Google Cloud project.
- Subscription access needs a valid TV/limited-input OAuth client ID and a connected Google account. OAuth audience `Testing` has Google's normal test-user and token-expiry limitations; see the OAuth guide.
- Native playback depends on the stream formats returned for the selected YouTube client profile. Private, age-restricted, region-blocked, or proof-of-origin-protected videos may not resolve; Youtv does not use an IFrame or external-player fallback.
- API quota, video availability, age/region restrictions, stream formats, and YouTube's player policies are controlled by Google and the content owner.
