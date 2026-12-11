# Changelog

Every release of Yousub, newest first. The top entry is the version in `manifest.json`.

## 2.8.0 — 2026-11-26

- Yousub is installed from a GitHub Release instead of a package repository: download the newest release, check it against `checksums.txt`, unpack the ZIP and load that folder in `chrome://extensions`. The `.deb`, the signed APT repository, its signing key and the GitHub Pages site are gone.
- The release workflow reads the version from `manifest.json`, publishes `v<version>` with that version's changelog entry as the notes, and skips a version that is already released. The Debian package, the APT publishing job and every Pages deployment are removed.
- `CHANGELOG.md` keeps the history, converted from the Debian changelog; its newest entry must name the manifest version, and a test enforces that.

## 2.7.9 — 2026-11-26

- The + / − sample in Settings is drawn on one flex line and aligned with the words beside it, instead of being nudged by a fixed baseline offset. The two circles no longer sit higher or lower than the text after them.

## 2.7.8 — 2026-11-26

- The side panel's configuration button sits at the far right of the "unsubscribed" line, level with the count, and shows a folder icon instead of "Configuration file…". Its title and accessible name still say what it opens, and the Drive messages now point at the folder button.
- The summary card is the subscribed count alone. The line under it is gone, with the list status, the updated-at time, the refresh progress and the sign-in hint; the row under the unsubscribed count still reports the sync state and its errors.

## 2.7.7 — 2026-11-26

- The unsubscribe (−) beside YouTube's own button on watch pages and channel headers now looks like the one on the home feed: 34 px, the same border, shadow, strokes and hover, and the same blue. The blue was lost because the rule that protects the copy from YouTube's styles set the "not subscribed" colour with !important and no unsubscribe rule outranked it.

## 2.7.6 — 2026-11-26

- One registration file: Chrome reads the CRX from /usr/share/google-chrome/extensions, and the Chromium directories and the /opt copy are no longer used. Files that 2.7.5 and earlier shipped in those places are removed by dpkg as obsolete on upgrade.
- The maintainer scripts are gone. They were never included in the package (the control archive held only control and md5sums), so their /opt registration and cleanup never ran; dpkg installs, replaces and removes the single registration file by itself, and the build now fails if a script ever reaches DEBIAN.
- The README is shorter and describes Chrome only.

## 2.7.5 — 2026-11-26

- Packaging only: the 2.7.4 changelog entry is rewrapped so that no line exceeds 80 columns (lintian: debian-changelog-line-too-long). The extension and the installed files are identical to 2.7.4.

## 2.7.4 — 2026-11-26

- Packaging only: the extension ID is installed as /usr/share/yousub/extension-id instead of yousub-id.txt. A .txt file under /usr/share/yousub counts as documentation outside /usr/share/doc, which lintian reports as package-contains-documentation-outside-usr-share-doc; the file is data the maintainer scripts read, so it loses the extension. The README points at the new path, and the extension itself is unchanged from 2.7.3.

## 2.7.3 — 2026-11-26

- The side panel is one box and one button lighter: the collapsible "Configuration file and Google account" box and the Sign out button are gone. Configuration file... opens the picker directly and its tooltip holds the file name, the account, the renewal mode and whether a client secret is stored. Access is revoked at myaccount.google.com/permissions, and the extension itself no longer calls Google's revoke endpoint.
- The panel no longer prints "Open youtube.com" or "Waiting for this YouTube tab..." where a status would go; a line with nothing to report stays empty.
- Accessibility: the panel follows the system light/dark theme, every control shows a keyboard focus ring (the YouTube + and - buttons get a white ring with a dark halo), and hover/scale transitions are dropped when the system asks for reduced motion.
- Shorter panel text: the summary reads "subscribed", the history row reads "unsubscribed", display modes are "Outline + button", "Button only", "Dim subscribed", "Unsubscribed only" and "Hide unsubscribed", the colour labels are "unsubscribed" and "history", sorting is "Unsubscribed first & hide duplicates" with "Auto-load for sorting", and the links are "Export CSV" and "YouTube". The + and - button tooltips say "Subscribe" and "Unsubscribe", and the toast says "Subscribed:" / "Unsubscribed:".
- Fewer automatic Drive syncs: the 15-minute alarm, the pull on the first YouTube page load, and the sync at browser start are gone, and the alarms permission is no longer requested. The history is sent 3 seconds after a local unsubscribe and once on install/update; choosing the configuration file still signs in and syncs once.

## 2.7.2 — 2026-11-26

- Development tooling only: the extension behaves exactly as 2.7.1. The build ships the same files; this release adds the checks around them.
- Coverage now measures the shipped scripts instead of only the test files. Every test harness names the file it loads, so V8 attributes executed lines to drive.js, content/content.js, popup/popup.js and the rest, and npm run coverage enforces line, branch and function minimums.
- ESLint (flat config) and tsc --noEmit with checkJs run in CI, so an undefined cross-file global, a misspelled chrome.* API or a property that does not exist fails the build. types/yousub.d.ts is type-only and never reaches the CRX, the ZIP or the .deb.
- Fixes found by the new checks: a thrown error keeps its original cause, an unnecessary escape was removed from the subscribe-label regex, and a click handler no longer depends on short-circuit evaluation.

## 2.7.1 — 2026-11-25

- Keep the saved Google sign-in across extension updates: yousubOAuthTokens was missing from the list of storage keys the service worker keeps, so every update deleted the refresh token and stopped the background sync until the person signed in again. A copy kept in the browser session area also restores a sign-in that an earlier build deleted.
- Error messages point at controls that exist: the side panel has no "Sign in" button and no "Client secret" field, so the messages now say to click the configuration-file button and choose the file again, and the consent text no longer quotes the narrower drive.file permission.
- A token that Google rejects is discarded before the message asks for a new sign-in, so the same dead token is not replayed on every sync.
- The panel listens to storage changes once instead of three times, and its sign-in record is no longer labelled as an email key.
- The manifest asks only for the hosts the extension contacts: the Drive page and *.googleusercontent.com were never requested by the code.
- Install debian/copyright as /usr/share/doc/yousub/copyright and keep the build's md5sums complete; Policy requires the first, and the publish job refuses a package lintian rejects (no-copyright-file, file-missing-in-md5sums, extra-license-file).
- Stop writing to /etc/opt, which the FHS reserves for add-on software, and declare the Chromium registration in /etc as a configuration file (dir-or-file-in-etc-opt, file-in-etc-not-marked-as-conffile).
- Give the 2.7.1 entry its own date and shorten the synopsis so it no longer starts with the package name (latest-changelog-entry-without-new-date, description-starts-with-package-name).

## 2.7.0 — 2026-11-22

- Configuration is one JSON file picked once in the side panel ({"yousub-file", "client_id", "client_secret"}) instead of a folder that was scanned for several files; its contents are cached in the extension storage and are never read again, not even after the browser restarts.
- The Drive scope is now the full auth/drive scope: drive.file cannot open a YouTube.json the user created, which Google answers with 404.
- A client_secret in the configuration keeps a refresh token so the sync runs in the background; without one the implicit flow keeps the token in memory and renews it silently from the Google session.
- Every problem in the configuration file is reported at once, and a file that fails validation never replaces a working configuration.
- Every Google request is bounded to 20 seconds.

## 2.6.0 — 2026-11-22

- Sign in to Google with your own account (OAuth 2.0) instead of a service account: the side panel now takes an OAuth client ID and secret plus the YouTube.json file link, and the history file is read and written with the drive.file scope only.
- The Google settings form replaces the configuration folder picker; a folder holding the OAuth client file is no longer read.
- The archive keeps a single suite (stable) and serves its indices by hash (Acquire-By-Hash) with an advisory Valid-Until date.
- The package control file is generated by dpkg-gencontrol, and CI runs lintian on the built package.

## 2.5.4 — 2026-11-22

- Package metadata: the version is filled in from manifest.json at build time instead of being duplicated in debian/control, and Installed-Size is now recorded so apt can report the disk space the package needs.
- Section and Priority are filed by the archive override file (debian/control.override: web / optional) instead of the built package.
- The changelog uses the published suite name (stable) for every entry.
- CI checks the syntax of every shipped script, and the publish step retries the published-version lookup and revalidates it with a cache-busting query.

## 2.5.3 — 2026-11-22

- Remove the configuration status mark from the unsubscribe row: the folder picker already reports the state (📁 not configured, 🔁 configured) and a missing file is named on the line under the count.

## 2.5.2 — 2026-11-22

- Move the configuration folder button into the "previously unsubscribed channels" row, at its far right, next to the ✅/❌ mark, and remove the separate "Google Drive sync" box.
- A missing file keeps its warning mark and message until the next successful read, including when the sync status refreshes.

## 2.5.1 — 2026-11-22

- Use the configuration read from the folder from a cache instead of reading the folder again: opening the side panel no longer touches the folder and no longer asks for permissions, which failed because that is not a user action.
- Read only the top level of the chosen folder; sub-folders are not entered.
- Show a single ✅ on the Google Drive row (details in its tooltip) and name the missing file when service-account.json or yousub-google-drive.json is not in the folder.

## 2.5.0 — 2026-11-22

- Configure Google Drive from a folder instead of a manifest file: choose the folder with 📁 and Yousub finds the files it needs by their content (a service account key and a JSON object with a "link"), whatever they are named and also in sub-folders.
- Remember the chosen folder, so its files are re-read when the side panel opens and edits are picked up without choosing it again.
- Remove the manifest format and its loader; the Drive sync itself keeps using the service account exactly as before.

## 2.4.7 — 2026-11-22

- Read a card's channel name from its lockup title instead of the first metadata part: for many cards that part is the @handle, which is how a subscribed channel ended up named "@name".
- Never take a handle or channel ID as a name anywhere the card's channel is derived, including the video-to-channel map.

## 2.4.6 — 2026-11-22

- Never use a bare @handle as a channel name: YouTube renders the handle in the byline of some cards, so the name shown for a subscribed channel could read "@name" instead of the channel's title.
- Read only the title line of a byline (card, video owner area, channel header) and ignore names that are handles or channel IDs.
- Drop handles stored as names in an existing list, keep the handle for matching, and refresh the list once in the background so the real titles come back on their own.
- A later page of the channel list can now improve a title instead of keeping an older, incomplete one.

## 2.4.5 — 2026-11-22

- Use the exact channel name everywhere: for a subscribed channel the name comes from the subscription list, not from the shortened or differently styled title rendered on the card.
- Give the copy beside YouTube's own button a real channel name (from the page world, the subscription list, or the name YouTube shows) instead of a raw UC... ID in the toast and in the saved entry.
- Resolve the channel of a card that has none of its own (the watch page owner area) from that card's own button, so clicking its copy no longer sends a request without a channel ID.

## 2.4.4 — 2026-11-22

- Fix "Could not find this channel ID" when clicking the copy beside YouTube's own button: the tagged element is the button itself, and the page world only searched its children, so it answered with no channel at all.
- Fall back to channel data the page already has (the watch page's video owner, the channel page, the player response) before any request is made.
- Resolve a request sent without an ID from the page itself: the video on a watch page, the address bar on a channel page.

## 2.4.3 — 2026-11-22

- Stop the +/− copy from moving: a row YouTube already lays out horizontally is used unchanged, the copy is inserted once instead of being re-inserted, and it can never resize the row it sits in (contain: layout style).
- Change YouTube's layout only when its own button row stacks its children, and decide that once per row from its computed style instead of re-measuring a layout the change itself had altered.
- Diagnostics: report the layout of that row (6e) before any correction.

## 2.4.2 — 2026-11-22

- Put the +/− copy beside YouTube's button instead of under it: the row that holds the button is laid out on one line (row direction, no wrapping) when YouTube stacks it, and the button may shrink rather than push the copy down.
- Re-check that placement on every scan, so a row measured before YouTube laid it out is repaired instead of staying stacked.
- Only a small wrapper around the button is re-laid out, never a large container.
- Diagnostics: report the layout of that row (6e) to spot a stacked row.

## 2.4.1 — 2026-11-22

- Place the +/− copy beside every YouTube Subscribe/Unsubscribe button that is not inside a video card, instead of guessing which element wraps it: the watch page owner row and the channel header change layout often.
- Buttons already covered by the card pass are skipped, so the copy is never placed twice.
- Resolve that button's channel once per button, then let the subscription list decide the state and colour (including the yellow rule).
- Fix the request tag so that lookup reaches the right button.
- Diagnostics: report buttons outside the cards and whether their copy is beside them (6b–6d).

## 2.4.0 — 2026-11-22

- Show the +/− copy beside YouTube's own Subscribe button on the watch page and the channel header, where the button sits outside the video cards.
- Read the channel of that button in the page world when it is clicked, so the copy works even when the page exposes no channel data for it.
- Read the video owner's channel from its own data instead of searching the whole description first, and never treat the channel header as a video.

## 2.3.9 — 2026-11-22

- Report the reported version in the page (data-yousub-version) and make the diagnostics accurate: a page console cannot see extension APIs, so it now checks the trace the extension leaves in the page instead.

## 2.3.8 — 2026-11-22

- Stop hiding every marker when YouTube's page configuration has not loaded yet: an unknown login state is no longer treated as signed out.
- Mark videos in hidden tabs too, so a page opened in the background is already marked when it is shown.
- Add diagnostics.js to report why markers are missing.

## 2.3.7 — 2026-11-22

- Release without version tags: merging into main builds and publishes the signed package to GitHub Pages in one run, and an unchanged version is skipped instead of being redeployed.

## 2.3.6 — 2026-11-22

- Remove every "press F5 / reload the page" message. A page restored from the back/forward cache is reloaded automatically once, and a failed list refresh retries by itself while the stored list stays usable.

## 2.3.5 — 2026-11-22

- Keep the +/- glyph of the button beside YouTube's own Subscribe button visible: anchor it to the button element itself, never inside a wrapper that can clip it, and fall back to a one-line row when space is tight.

## 2.3.4 — 2026-11-22

- Remove the "Refresh list" and "Sync with Google Drive now" buttons; both happen automatically.
- Write the display name as "Yousub" in the interface, package text, and the Drive file header.
- Trim the README to what an APT user needs and move release details into a short development section.

## 2.3.3 — 2026-11-22

- Show whether Google Drive sync is configured in its side panel row, and turn the folder picker into a replace action once a manifest is loaded.

## 2.3.2 — 2026-11-22

- Remove the "Remove saved configuration" (trash) button and its message handler; the folder-handle store existed only for that button.
- Document how sorting autoload and the unsubscribed/previously unsubscribed marking work.

## 2.3.1 — 2026-11-22

- Leave YouTube's own Subscribe/Unsubscribe button untouched: no extra refresh, dialog, polling, or request is triggered from it.
- Mark previously unsubscribed channels yellow only, without a button.
- Remove the service account key warning text from the docs and side panel.

## 2.3.0 — 2026-11-22

- Add a subscribe and unsubscribe button next to YouTube's own button on watch pages and channel cards.

## 2.2.9 — 2026-11-21

- Reduce scanning and polling, and make sorting autoload configurable.
- Remove periodic subscription list refresh and support local private keys.
- Avoid unnecessary full refreshes after native YouTube actions.

## 2.2.8 — 2026-11-21

- Refresh subscription data after native YouTube button and dialog actions.

## 2.2.7 — 2026-11-21

- Refresh subscriptions after stable native YouTube button changes.

## 2.2.6 — 2026-11-21

- Load Drive settings from a single manifest via a side panel.
- Update subscriptions after successful native YouTube actions.

## 2.2.5 — 2026-11-19

- Clear Drive settings, local history, and the saved folder handle together.
- Share the folder-handle store between the setup tab and service worker.

## 2.2.4 — 2026-11-19

- Remove stale file-picker text and CSS; align docs with folder-only setup.

## 2.2.3 — 2026-11-19

- Replace the Drive menu text with a compact row of icon buttons.

## 2.2.2 — 2026-11-19

- Keep unsubscribe history only while Drive sync is configured; remove it when configuration is absent or cleared.

## 2.2.1 — 2026-11-19

- Remove per-file pickers; configuration is selected by folder only.

## 2.2.0 — 2026-11-19

- Add a one-time folder picker that finds yousub-google-drive.json and service-account.json automatically.
- Rename the link configuration file; the old google-drive.json name is no longer accepted.

## 2.1.4 — 2026-11-19

- Open Drive file pickers in a real extension tab: Linux popups close when a file chooser opens, so their change events never arrived.

## 2.1.3 — 2026-11-19

- Show when a file picker is clicked and when a selected file is being read.

## 2.1.2 — 2026-11-19

- Use visible file inputs in the popup so the file pickers are reliable.

## 2.1.1 — 2026-11-19

- Explain why a Pastex-style folder_url configuration is rejected and require a direct YouTube.json file link in google-drive.json.

## 2.1.0 — 2026-11-19

- Sign the CRX with a dedicated YOUSUB_CRX_PRIVATE_KEY so the extension ID cannot collide with extensions from other repositories.
- Ship the Chrome/Chromium external-extension JSON in the package payload.

## 2.0.2 — 2026-11-19

- Ship the Chrome/Chromium external-extension JSON inside the .deb payload, matching the known-working pastex packaging, with postinst as a fallback.

## 2.0.1 — 2026-11-19

- Register the signed CRX in the Chrome Linux external-extension directory.
- Keep the Chromium registration and earlier paths for compatibility.

## 2.0.0 — 2026-11-19

- Rename the extension to Yousub and remove the command-line program.
- Register the CRX signed with the repository CRX_PRIVATE_KEY secret.
- Configure Google Drive from JSON files selected in the extension popup.
