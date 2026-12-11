# Personal Google OAuth setup

Youtv uses Google's OAuth 2.0 **device authorization flow**. The TV displays a short code; the account owner completes consent on a separate phone or computer. The Android app receives a short-lived access token and refresh token, and keeps token data encrypted locally with Android Keystore.

## Google Cloud configuration

1. **Create/select a project.** In Google Cloud Console, enable **YouTube Data API v3**.
2. **Set up the OAuth consent screen / Google Auth Platform.** For a personal consumer Google account, choose the consumer-facing **External** audience (not Workspace-only Internal). Keep the app in **Testing** for personal use and add the exact Google account that will sign in as a test user. If the console presents a specific “Personal” audience option for your project, use that single-user option; Google consoles commonly label consumer accounts as External.
3. **Configure branding and data access.** Give the consent screen an app name and support contact. Add the least-privilege scope `https://www.googleapis.com/auth/youtube.readonly`. Youtv only requests read access to the signed-in account's subscriptions.
4. **Create the device OAuth client.** Under OAuth clients, select the client type named **TVs and Limited Input Devices** (sometimes displayed as TV / limited-input device). This app sends the client ID to Google's device-code and token endpoints. It does not use an embedded password form, redirect URI, or client secret. If Google Cloud offers a JSON download, save the file somewhere the Android device's document picker can access.
5. **Create an API key** for YouTube Data API v3, and restrict it to that API. If applying Android application restrictions, use package name `com.patrickbuhagiar.youtv` and the SHA-1 fingerprint for the certificate that signs the installed build. Debug and release builds have different fingerprints.
6. On the Android device, open **Youtv → Settings**, enter the API key, then choose **Import OAuth client JSON** and select the downloaded file using Android's document picker. Youtv reads and saves only the client ID; any client secret is ignored. Save settings to store the API key.
7. Choose **Sign in with Google**, then visit the Google verification URL shown by Youtv on another device and enter the displayed code.

Youtv reads only the `client_id` field from a selected OAuth client JSON file, whether it is at the root or under the standard `installed` or `web` object. It does not import a user token or save a client secret; the API key remains a separate setting. The file is read through Android's Storage Access Framework, so Youtv does not request broad storage permissions.

Never commit an API key intended to be restricted, a client secret, a signing key, or a user token. The OAuth client ID is an app identifier, not a secret, but it is configured locally rather than bundled here. Do not share the one-time device code with anyone other than the account owner.

Youtv uses Google's standard OAuth device flow. The device-code request returns both the code and its verification URL, and Youtv must display that URL for the code to be valid. SmartTube uses a separate YouTube sign-in service, so `https://yt.be/activate` is not assumed to accept a Google device-flow code.

## Personal testing limitations

- In **Testing**, only listed test users can authorize. Google may expire refresh tokens for External apps left in Testing after a limited period (often seven days for sensitive scopes). If sign-in stops refreshing, repeat the device flow. This is Google's testing-mode behavior, not an app data loss issue.
- Public distribution, a large user audience, or production use may require publishing the consent screen and Google's verification for sensitive scopes. Do not switch to production or request verification just to use the app with one personal account unless your Google Cloud project requires it.
- YouTube Data API quota and policy requirements still apply. Playback uses YouTube's embedded player and is subject to YouTube availability and terms.

## Troubleshooting

- `unauthorized_client` / `invalid_client`: confirm this is the TV / limited-input client ID from the same Google Cloud project and that the OAuth audience includes your account.
- `access_denied`: check that the signed-in account is listed as a test user and accepts the requested scope.
- `API key not valid` / `accessNotConfigured`: confirm the key belongs to the project with YouTube Data API v3 enabled. Check API-key restrictions and the certificate fingerprint.
- `quotaExceeded`: wait for quota reset or review the project's YouTube Data API quota; search requests consume quota.
- If the device code expires, start sign-in again and enter the new code.
