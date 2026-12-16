# Youtv — Android YouTube player

Youtv is a lightweight, remote-friendly Android app for searching YouTube videos, viewing a signed-in account's subscriptions, and playing videos with YouTube's official embedded player. It is intended for the uploaded Amlogic p291 TV box report (Android 9 / API 28, 32-bit ARM, 1 GB RAM).

The app is deliberately **bring-your-own Google Cloud project**: no API key, OAuth client ID, or client secret is included in the source. Google sign-in uses the OAuth 2.0 device authorization flow so a user can approve access on a phone or computer without typing a password into the TV.

This branch keeps Youtv directly at the repository root. Yousub is maintained independently on the `yousub` branch.

## Features

- YouTube Data API v3 video search (up to 12 results per query).
- Google OAuth device-code sign-in and a personal account's YouTube subscriptions and playlists. Playlists can be browsed, created, and edited; playlist management asks for separate Google consent when first needed.
- A home feed of recent public uploads from subscribed channels, fetched through the official YouTube Data API; it is not YouTube's personalized recommendation feed. It checks 20 channels at a time, loads further subscription pages on demand, and caches the feed locally for 15 minutes.
- A device-local **Watch later** list that can save videos from Home or Search without requesting extra Google permissions.
- Feed and saved-video cards show relative upload dates; the feed also shows when it was last updated.
- Official YouTube embedded playback in Android WebView; the app does not download or extract video streams.
- D-pad / keyboard-focusable controls, TV launcher category, and a TV banner; the UI also works on touch screens.
- Import one combined Google credentials JSON file containing the YouTube Data API key plus the matching OAuth client ID and client secret. These values are stored in app-private preferences; OAuth access/refresh tokens are encrypted with an AES-GCM key held by Android Keystore.
- No analytics, backend, advertising SDK, or bundled credentials.

## Target-device choices

- `minSdk 28`; `targetSdk 33`; Java 17 source compatibility; Android Gradle Plugin 8.6.1 / Gradle 8.9.
- Compiles against Android SDK 35 but is designed to run on Android 9 / API 28.
- No native libraries or large media files; uses the device's existing Android System WebView and hardware video decoder.
- Search results are capped to 12 to keep memory and network use modest on 1 GB RAM.

See [`docs/DEVICE_SPEC.md`](docs/DEVICE_SPEC.md) for the uploaded report summary, [`docs/OAUTH_PERSONAL.md`](docs/OAUTH_PERSONAL.md) for the Google Cloud setup, and [`docs/FLICKY.md`](docs/FLICKY.md) for installing from Youtv's self-hosted F-Droid-compatible repository in Flicky.

## Configure Google Cloud (one time)

1. Create or select a Google Cloud project and enable **YouTube Data API v3**.
2. Create an API key in the same project. Restrict it to **YouTube Data API v3**. For this Youtv version, set Application restrictions to **None**; its HTTP requests do not yet include Android package/certificate identity headers, so an Android-app restriction can reject them.
3. Configure the OAuth audience for personal testing (External audience for a consumer Google account; add the account as a test user). Add `https://www.googleapis.com/auth/youtube.readonly` for browsing and `https://www.googleapis.com/auth/youtube.force-ssl` for playlist creation and edits. Youtv requests the playlist-management scope only when you first create a playlist, add a video, or remove a playlist item. It does not request watch-history access.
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

Requirements: JDK 17 and Android SDK Platform 35. `local.properties` is generated by Android Studio and should not be committed.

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

- Use the remote's D-pad to focus a search result; press OK/Enter to play it. Choose **Save** on a card to add it to **Watch later**; the list is stored only on this device. Choose **Add to playlist** to save a video to a playlist in the signed-in YouTube account. The two lists are separate. Back/Escape returns to the previous list.
- Open **My playlists** to browse the signed-in account's playlists. You can create playlists, add videos, and remove playlist items after granting the additional YouTube playlist-management permission. Newly created playlists are private by default. Youtv does not access watch history.
- **Load more channels** checks the next page of subscriptions only when requested, which makes additional Data API calls and consumes quota.
- Search needs a valid API key imported in the combined credentials JSON and YouTube Data API v3 enabled in its Google Cloud project.
- Subscription access needs a valid TV/limited-input OAuth client ID and a connected Google account. OAuth audience `Testing` has Google's normal test-user and token-expiry limitations; see the OAuth guide.
- If embedded playback is blank, update Android System WebView / Chrome on the box, check its date/time and network access, and verify YouTube can be reached. WebView/firmware support varies across third-party TV boxes.
- API quota, video availability, age/region restrictions, and YouTube's player policies are controlled by Google and the content owner.
