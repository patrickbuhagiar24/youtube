# Install Youtv through Flicky

Flicky is an Android TV client for F-Droid-compatible repositories. It does not publish an APK by itself. Youtv is published in the self-hosted repository below; it is not (at this time) listed in the official F-Droid repository.

## Repository address

After the first successful GitHub Pages deployment, add this repository in Flicky:

```text
https://patrickbuhagiar24.github.io/youtube/fdroid/repo
```

The repository's SHA-256 signing-certificate fingerprint will be published at:

```text
https://patrickbuhagiar24.github.io/youtube/fdroid/repo-key-fingerprint.txt
```

When Flicky displays the repository signing key, compare its SHA-256 fingerprint with that file before trusting the repo. The repo URL and fingerprint are public; do not publish the private keystore or its passwords.

## One-time release signing setup

Android updates must be signed with the same long-lived key as the initial install. If the key is lost or replaced, existing installations cannot receive updates from this repository. Keep an offline backup of the keystore and its passwords.

1. On a trusted computer, run this outside the repository checkout and create a JKS keystore with alias `youtv`:

   ```sh
   keytool -genkeypair -v -storetype JKS -keystore youtv-release.jks \
     -alias youtv -keyalg RSA -keysize 2048 -validity 10000
   ```

   Use a strong store password and key password. The two passwords may be the same. Store the `.jks` file and passwords in a secure offline backup; never commit them to Git or send them in chat.

2. In the GitHub repository settings, open **Secrets and variables → Actions** and create these repository secrets:
   - `YOUTV_RELEASE_KEYSTORE_BASE64`: output of `base64 -w0 youtv-release.jks` (on macOS use `base64 < youtv-release.jks | tr -d '\n'`).
   - `YOUTV_RELEASE_STORE_PASSWORD`: the keystore password.
   - `YOUTV_RELEASE_KEY_PASSWORD`: the `youtv` alias password.

   Alternatively, on Linux Mint with GitHub CLI connected, set the keystore secret without putting its value in shell history:

   ```sh
   base64 -w0 youtv-release.jks | gh secret set YOUTV_RELEASE_KEYSTORE_BASE64 \
     --repo patrickbuhagiar24/youtube
   ```

   Set the two password secrets through GitHub's secret form or `gh secret set`; never put password values directly in a command-line argument.

3. After the secrets exist, rerun the **Publish Yousub APT and Youtv F-Droid repositories** workflow run on the `youtv` branch (or push a Youtv release update). The workflow builds a release-signed APK, generates the F-Droid v1/v2 indexes with `fdroidserver`, and deploys the combined site while retaining Yousub's APT repository. If the first automatic run happened before secrets were added, use **Re-run all jobs** on that run.

The workflow also needs the existing Yousub publishing secrets used by the APT publisher (`YOUSUB_CRX_PRIVATE_KEY`, `GPG_PRIVATE_KEY`, and `GPG_PASSPHRASE`). Youtv's build is optional for the APT publisher: if its signing secrets are missing or its build fails, Yousub can still publish, and the workflow retains the last published F-Droid repository when one exists. A new Youtv repository is deployed only after the APK and F-Droid indexes are signed and verified. The first Youtv publication requires the three Youtv secrets above.

## Update Youtv

Increment `versionCode` and `versionName` in `app/build.gradle.kts` for each new release. Keep the same signing keystore. The Youtv-branch Pages workflow will rebuild the signed APK and refresh the F-Droid indexes. Never change the repository URL or signing key after users have added the repository, unless you plan an explicit key migration.

## User setup inside Youtv

Installing the APK does not supply Google's API credentials. Each user must enter their own YouTube Data API v3 key and TV / limited-input OAuth client ID in Youtv Settings, then connect a Google account using the one-time device code. See [`OAUTH_PERSONAL.md`](OAUTH_PERSONAL.md).
