# Personal Google OAuth setup

Youtv uses Google's OAuth 2.0 **device authorization flow**. The TV displays a short code; the account owner completes consent on a separate phone or computer. The Android app receives a short-lived access token and refresh token, and keeps token data encrypted locally with Android Keystore.

## Google Cloud configuration

1. **Create/select a project.** In Google Cloud Console, enable **YouTube Data API v3**.
2. **Set up the OAuth consent screen / Google Auth Platform.** For a personal consumer Google account, choose the consumer-facing **External** audience (not Workspace-only Internal). Keep the app in **Testing** for personal use and add the exact Google account that will sign in as a test user. If the console presents a specific “Personal” audience option for your project, use that single-user option; Google consoles commonly label consumer accounts as External. YouTube's write scope may require additional Google review for public distribution; personal testing should use the test-user flow.
3. **Configure branding and data access.** Give the consent screen an app name and support contact. Add these two YouTube Data API scopes:
   - `https://www.googleapis.com/auth/youtube.readonly` — used for searching the signed-in user's subscriptions and browsing account playlists.
   - `https://www.googleapis.com/auth/youtube.force-ssl` — used only for channel subscribe/unsubscribe and playlist writes (create, add, remove). Youtv asks for this additional permission separately at the point of use.

   The YouTube Data API does not provide a subscription-write-only or playlist-write-only scope; Google describes the second scope as access to manage YouTube videos and playlists. Youtv uses it only for the requested subscription and playlist actions and does not request or read watch history.
4. **Create the device OAuth client.** Under OAuth clients, select the client type named **TVs and Limited Input Devices** (sometimes displayed as TV / limited-input device). Download its JSON file if Google Cloud offers that option. Youtv uses the client ID to request a device code and sends the matching client secret when exchanging the approved code and refreshing tokens. It does not use an embedded password form or redirect URI.
5. **Create an API key** in the same project. Restrict it to **YouTube Data API v3**. For this Youtv version, set Application restrictions to **None**: its HTTP requests do not yet include Android package/certificate identity headers, so an Android-app restriction can reject them.
6. Prepare a combined credentials JSON with the TV OAuth client ID, its matching client secret, and the API key. If you downloaded Google's OAuth JSON, copy `client_id` and `client_secret` into the top-level fields below:

   ```json
   {
     "client_id": "YOUR_TV_CLIENT_ID.apps.googleusercontent.com",
     "client_secret": "YOUR_TV_CLIENT_SECRET",
     "youtube_api_key": "YOUR_API_KEY"
   }
   ```

   Keep this file private. Youtv Settings → **Import credentials JSON** reads these values and saves them in app-private storage. There is no separate API-key field. Youtv also accepts `api_key` as an alias for `youtube_api_key`; for compatibility, it can read `client_id` and `client_secret` nested under `installed` or `web`.
7. Choose **Sign in with Google**, then visit the Google verification URL shown by Youtv on another device and enter the displayed code. Youtv keeps polling until Google approves the code or the expiry time returned by Google is reached. This first sign-in requests read-only access. The first time you subscribe/unsubscribe from a channel or create/edit an account playlist, Youtv starts a separate device authorization for `youtube.force-ssl`; approve that request to enable those write actions.

Youtv reads `youtube_api_key` (or `api_key`) from the root of the combined JSON, and reads the OAuth `client_id` and `client_secret` from the root or standard `installed` / `web` object. It does not import a user token. The file is read through Android's Storage Access Framework, so Youtv does not request broad storage permissions.

Never commit the API key or combined credentials file, a client secret, a signing key, or a user token. The OAuth client ID is an app identifier; the client secret for a native TV app cannot be kept confidential once distributed, but include it only in your own local credentials file and do not publish that file. Do not share the one-time device code with anyone other than the account owner.

Youtv uses Google's standard OAuth device flow. The device-code request returns both the code and its verification URL, and Youtv must display that URL for the code to be valid. SmartTube uses a separate YouTube sign-in service, so `https://yt.be/activate` is not assumed to accept a Google device-flow code.

## Personal testing limitations

- In **Testing**, only listed test users can authorize. Google may expire refresh tokens for External apps left in Testing after a limited period (often seven days for sensitive scopes). If sign-in stops refreshing, repeat the device flow. This is Google's testing-mode behavior, not an app data loss issue.
- Public distribution, a large user audience, or production use may require publishing the consent screen and Google's verification for sensitive scopes. Do not switch to production or request verification just to use the app with one personal account unless your Google Cloud project requires it.
- YouTube Data API quota and policy requirements still apply. Native playback resolves YouTube player responses into Media3-compatible streams (including SABR/UMP where available); availability and client-side restrictions can change, and Youtv does not fall back to an embedded or external player.

## Troubleshooting

- `unauthorized_client` / `invalid_client`: confirm this is the TV / limited-input client ID from the same Google Cloud project and that the OAuth audience includes your account.
- `Invalid device flow scope: https://www.googleapis.com/auth/youtube.force-ssl`: this is returned while requesting the device code, before Google shows a consent page, so the write permission was not granted. In the project that owns the imported TV client, confirm YouTube Data API v3 is enabled and `youtube.force-ssl` is listed under OAuth Data Access. If both are correct and Google still rejects it, the current device-flow client is not accepting that scope; read-only access can remain connected, but Youtv cannot enable write actions until Google accepts the scope.
- `access_denied`: check that the signed-in account is listed as a test user and accepts the requested scope. Subscribe/unsubscribe and playlist writes require approval of the separate `youtube.force-ssl` request.
- A 403 / insufficient-permissions response when subscribing or editing a playlist: confirm both YouTube scopes are configured in Google Cloud, then grant channel-and-playlist write access from Youtv. The write permission is required for subscribe/unsubscribe and create/add/remove actions; browsing uses read-only access.
- `API key not valid` / `accessNotConfigured`: confirm the combined JSON contains the right key, YouTube Data API v3 is enabled in its project, API restrictions allow that API, and Application restrictions remain `None` for this app version.
- `quotaExceeded`: wait for quota reset or review the project's YouTube Data API quota; search requests consume quota.
- If the device code expires, start sign-in again and enter the new code.
