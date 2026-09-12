# Symbiote app: Claude-style chat for Konsole sessions, GitHub sign-in updates, launcher fix

## Context
Jan wants chats that symbiote runs in Konsole to look, in the phone app, like the Claude
mobile app (normal messages, Markdown, smooth animations) instead of one panel showing a
picture of the terminal screen. He also wants the app to never offer the same or an older
build, and to sign in to GitHub from the app rather than creating a token by hand.

What causes today's behaviour:
1. **Launcher bug** (`modules/symbiote.nix`, tmux wrapper around lines 422-442): it always makes up a
   new session filename, registers it for pi-bridge, and passes `--session <new>` *before* the
   user's arguments. For `--session`/`-c` launches, Pi opens the real chat (the last `--session`
   wins) while pi-bridge mirrors a file that never gets created: the timestamp title and
   "No messages yet". When the app opens the real chat, pi-bridge finds no terminal registered
   for it and spawns its **own** Pi on it, a second writer (pid 513661 right now).
2. **pi-bridge** (`packages/pi-bridge/bridge.mjs`): for Konsole chats, `attachHistory` reads the file
   once, then only `terminal_snapshot` screen text every 200 ms. The existing tail
   (`startWatch` / `pollWatcher`, emits `{t:"watch", entry}`) isn't used for them, and the app ignores `watch`.
3. **Updates**: the only button ("Update app from Mony") installs whatever APK sits in mony's local
   build folder, with no version check; pi-bridge even reports the version from source (10) while
   serving 0.9.0 (9). GitHub releases carry no version. The app has no GitHub login. Unused
   release-listing and rollback code exists in `Updater.kt`.

Decisions: in-app **"Sign in with GitHub"** using GitHub's device login, through a small GitHub App
with read-only access to this one repo. The token is stored encrypted on the phone. The Mony
download path is removed from the app.

Limitation to state up front: Pi writes a message to the chat file only when it's complete, so
Konsole chats show each message when it finishes. An animated "working" indicator covers the
time in between.

## A. Launcher fix: `modules/symbiote.nix`
- Work out which session the user asked for *before* choosing the relay file:
  - `--session <x>` / `--session=<x>`: an absolute path is used as is; otherwise pick the single
    `*.jsonl` in the session dir matching that partial id (none or several: run without the relay).
  - `-c` / `--continue`: take the newest `*.jsonl` and pass it explicitly as `--session <file>`, dropping `-c`.
  - `-r` / `--resume`, `--fork`: the file can't be known up front, so run Pi without the relay.
  - no session flag: current behaviour (a fresh file). Never inject a second `--session`.
- `SYMBIOTE_PI_RELAY_DRYRUN=1` prints the registry JSON and the final command and exits (a test hook).
- For the symbiote running now (tmux `symbiote-pi-6dfdab15…`): rewrite its registry JSON (keep 0600)
  to point at the real Simple Clouds chat, then restart pi-bridge, which removes the stray Pi it
  spawned. Symbiote's TUI keeps running, since tmux isn't touched.

## B. pi-bridge: `packages/pi-bridge/bridge.mjs`
1. **Live messages for Konsole chats**: after `attachHistory`, tail the chat file from its current size.
   Refactor `pollWatcher` into one shared tail used by watchers and terminal sessions, send
   `{v:1, t:"entry", session, entry}` to that session's clients, and stop when the last client leaves.
2. `terminal_snapshot` gains `busy` (Pi's "Working..." / "Elapsed Ns" in the last lines) and `activity`
   (one short line: the current tool header or the elapsed time) for the app's working indicator.
   (The `/app/latest*` routes stay as they are; the app no longer uses them.)

## C. App: `~/symbiote-app` (Kotlin 2.0.20, AGP 8.5.2, Compose BOM 2024.11)
1. **Konsole chats as a normal conversation**: extract the per-entry step of `buildMessages`
   (`PiBridge.kt` around line 734: user, assistant text/thinking/toolCall, toolResult attached to its
   card) and use it for both `history` and the new `entry` events.
2. **Claude-app look and motion** (`PiScreens.kt`):
   - Your messages: right-hand bubble (exists). Symbiote's messages: full-width text **rendered as
     Markdown** (headings, bold, italic, inline code, fenced code blocks that scroll sideways, lists,
     quotes). A small built-in renderer with no new dependency, because the maintained library
     targets a newer Compose and Kotlin.
   - **Animations**: `Modifier.animateItem()` on rows (new messages fade and slide in);
     `AnimatedVisibility` working indicator (three pulsing dots plus "Working… · <activity>" with a
     shimmer); tool cards and thinking expand with `animateContentSize`; the chat follows new
     messages smoothly only when you're near the bottom (exists).
   - **The terminal becomes secondary**: a "Terminal" button in the top bar opens the tidied screen in a bottom sheet.
   - "No messages yet" only appears when there really is no history. **Header**: the chat's name,
     or "Konsole · <first message or time>"; never a raw filename.
3. **GitHub sign-in and updates** (`PiSettings.kt`, `Updater.kt`, new `GitHubAuth.kt`, `SettingsStore.kt`):
   - **Sign in with GitHub** (device login): `POST https://github.com/login/device/code?client_id=…` →
     show the code large, copy it to the clipboard, "Open GitHub" button (verification URL) → poll
     `POST /login/oauth/access_token` (`client_id`, `device_code`, `grant_type=urn:ietf:params:oauth:grant-type:device_code`),
     respecting `interval` and `slow_down`. Store the access token, refresh token and both expiries in the
     existing `EncryptedSharedPreferences`. Refresh with `client_id` + `grant_type=refresh_token` +
     `refresh_token` (GitHub: no client secret is needed for device-flow tokens). If the refresh token
     has expired (6 months), sign in again. Show "Signed in as <login>" (`GET /user`) and Sign out.
   - **Update check** (in Settings, plus a quiet check on app start that shows an "Update available" banner):
     list releases via the API; take the versionCode from the release-notes line `versionCode: N` (see D),
     ignoring releases without one. Offer "Install <version>" only when the newest versionCode is
     **higher** than the installed one (`PackageManager` `longVersionCode`); otherwise "You're on the
     newest version (0.9.x)". Download through the asset API (`GET /repos/…/releases/assets/{id}`,
     `Accept: application/octet-stream`). Before opening the installer (`Updater.install`, existing), check
     that the APK's package name matches and its versionCode is still higher (`getPackageArchiveInfo`).
   - **Removed**: the "Update app from Mony" button, `Updater.downloadFromBridge`, and the rollback path, so an
     older or same build is never offered.
   - The GitHub App's Client ID (public, not a secret) is a constant in the app.
4. Version: versionCode 11, versionName 0.9.2.
5. **Tests**: add a JVM unit-test source set (JUnit) for the Markdown parser, entry-to-message appending,
   the version gate, release-notes parsing, the device-flow state machine (fake HTTP), and `tidyTerminalText`.

## D. CI: `.github/workflows/release-apk.yml`
- Run the unit tests before `assembleRelease`.
- Name releases `Symbiote app <versionName> (<versionCode>) · build <sha>`, start the notes with `versionCode: <n>`,
  and name the asset `symbiote-app-<versionName>-<versionCode>-<sha>.apk`, with values from the build's `output-metadata.json`.

## E. Jan's one-time GitHub App registration (about 2 minutes, can happen while I build)
github.com → Settings → Developer settings → GitHub Apps → **New GitHub App**:
- Name: e.g. "Symbiote updater"; Homepage URL: the symbiote-app repo URL; callback URL empty.
- Webhook: untick **Active**.
- Permissions → Repository → **Contents: Read-only** (Metadata read-only is added automatically). Nothing else.
- Where can it be installed: **Only on this account**. Tick **Enable Device Flow**; leave
  "Expire user authorization tokens" on.
- Create → **Install App** → Only select repositories → **symbiote-app**.
- Send me the **Client ID** (starts with `Iv…`; it's public). No secret or private key is needed.

## Git operations authorized by approving this plan (exactly these)
- nixos-symbiote: one commit (launcher fix and pi-bridge changes) and push. Deploys themselves stay git-free, as you chose.
- symbiote-app: commit and push to `main`, following its own `AGENTS.md` release flow.

## Order
0. Jan registers the GitHub App (E), in parallel.
1. nixos: launcher fix and bridge changes → `nix flake check` → `symbiote-apply` → patch the running symbiote's
   registry → restart pi-bridge (if the deploy hasn't) → commit and push.
2. App: changes and tests → local `assembleDebug` and unit tests (Android dev shell) → add the Client ID → commit and
   push → CI → check the release APK (versionCode 11, the known signer `4a8f7a04…`).
3. **Jan installs 0.9.2 once from the GitHub release page** (0.9.1 can't sign in yet, and its "Update from Mony"
   button would serve the old 0.9.0, so don't use it). Then Settings → Sign in with GitHub. All later updates happen in the app.

## Verification
- **Launcher dry runs**: a new chat, `--session <path>`, `--session=<path>`, `--session <partial id>` and `-c` all register
  exactly the file Pi opens, with exactly one `--session`; `-r` runs with no relay.
- **After deploy, registry patch and bridge restart**: pi-bridge's log shows the terminal attached to the real chat and
  no `spawn` for it; only symbiote's own `pi` process has that chat open.
- **Live messages**: while symbiote works, the app gets `entry` events and new messages appear without reopening the chat.
- **Builds**: unit tests pass locally and in CI; the release title, notes and asset carry 0.9.2 (11); the signer is the known key.
- **Sign-in (Jan)**: the code appears, approving it on GitHub shows "Signed in as bozmund"; after sign-out the token is gone.
- **Version gate**: with 0.9.2 installed, "Check for updates" says you're on the newest version; unit tests cover
  "newer → offered", "same or older → never offered", "release without versionCode → ignored", and refusal of a
  downloaded APK that isn't newer. The real "update offered" path gets exercised at the next release.
- **On the phone (Jan)**: a normal chat with Markdown and animations, the working indicator, the terminal behind its button.

## Not in this plan
- The "repeated instruction" symbiote keeps reporting (no duplicate user messages or job notices since the restart; cause unknown).
- pi-bridge's `/app/latest*` routes (left in place, unused by the app) and rotating the pi-bridge token I exposed earlier.
