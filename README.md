# symbiote-app

Jan's phone app for the ADO work orchestrator on mony.

- **Tasks**: lists the orchestrator's work tasks (state, repo, ADO state),
  auto-refreshes every 30 s while open.
- **Detail**: plan, the generated publish text (commit message / PR title /
  body — exactly what would be posted), build status, PR link, error, note.
- **Approvals**: the seven human taps as buttons (plan, publish, pipeline,
  review fix / draft, merge, "it works" / "broken", unblock) plus discard.
- **Credentials**: sends dev-environment login for the Playwright test wall.
- **Settings**: server URL + API token (EncryptedSharedPreferences).

The app is a companion to ntfy (the ntfy app delivers the push + quick
buttons; this app is for the full picture and the less-frequent taps).

## Download

Latest installable APK (every green build on `main` publishes one):

**<https://github.com/bozmund/symbiote-app/releases/latest>**

Side-load it onto the phone (allow installs from unknown sources).

## In-app updates (and rollback)

Settings → **Updates** has three buttons once a GitHub token is set:

- **Check for updates** — asks the GitHub API for the newest releases
- **Install latest** — downloads the newest APK and opens the system
  installer (one confirmation)
- **Previous build (…)** — the rollback path: installs the release before
  the newest one

If the app crashes, the next start shows a warning ("did not exit cleanly")
and the rollback button is the way back. The token only needs to *read*
this repo: GitHub → Settings → Developer settings → Fine-grained tokens →
repo access: only `symbiote-app` → permission: **Contents: Read**.

## Building

GitHub Actions builds a **signed** release APK on every push to `main` and on
tag push / manual dispatch (`.github/workflows/release-apk.yml`). Each green
build also publishes a **GitHub Release** (APK as an asset), so
<https://github.com/bozmund/symbiote-app/releases/latest> is always the
newest installable APK — no need to dig through Actions artifacts.

The build is always signed: AGP refuses unsigned *release* builds, so the
workflow falls back to a committed throwaway key in `keystores/` when the
personal keystore secrets below are absent. That keeps updates working
between builds; for a stable personal key, add these repo secrets instead:

| Secret | Value |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | `base64 < release.jks` (one line) |
| `ANDROID_KEYSTORE_PASSWORD` | keystore password |
| `ANDROID_KEY_ALIAS` | key alias |
| `ANDROID_KEY_PASSWORD` | key password |

Generate a keystore once (any machine):

```sh
keytool -genkey -v -keystore release.jks -keyalg RSA -keysize 2048 \
  -validity 10000 -alias symbiote \
  -dname "CN=Symbiote, OU=Personal, O=NOBB, L=Oslo, ST=Oslo, C=NO"
```

After a successful run, download the `symbiote-app` artifact (it contains
the APK) and side-load it onto the phone (allow installs from this source).

First run needs the Android SDK download (~1 GB) in the runner, so expect a
few minutes.

### Local build on NixOS (mony) — do this before pushing

A Nix dev shell reproduces CI (JDK 17 + Android SDK 35 + Gradle 8.9). Set it
up once, then build offline-of-CI in ~40 s:

```sh
# One-time (both live outside this repo):
#   - Android SDK into ~/android-sdk (cmdline-tools + sdkmanager
#     "platform-tools" "platforms;android-35" "build-tools;35.0.0")
#   - Gradle 8.9 at ~/gradle-8.9
#   - dev flake at ~/android-dev-flake (JDK 17 + glibc/patchelf; shellHook
#     exports ANDROID_HOME, GLIBC_DIR, LIBGCC_DIR, PATCHELF_BIN)

# One-time NixOS aapt2 fix (AGP's aapt2 is a generic-Linux ELF; NixOS's
# /lib64/ld-linux-x86-64.so.2 is a stub). Extracts + patchelfs a working
# copy and points the user-global gradle.properties at it (CI unaffected).
nix develop ~/android-dev-flake#android --command \
  bash -c 'tools/prepare-aapt2.sh "$PWD"'

# A signed build identical to CI (fallback key, as CI does without secrets):
nix develop ~/android-dev-flake#android --command bash -c '
  export ANDROID_KEYSTORE="$PWD/keystores/fallback-release.jks"
  export ANDROID_KEYSTORE_PASSWORD=symbiote-fallback
  export ANDROID_KEY_ALIAS=symbiote-fallback
  export ANDROID_KEY_PASSWORD=symbiote-fallback
  ~/gradle-8.9/bin/gradle :app:assembleRelease --no-daemon'
# -> app/build/outputs/apk/release/app-release.apk (signed)
```

`tools/prepare-aapt2.sh` is idempotent; re-run it if the AGP (aapt2) version
changes. The aapt2 override lives in `~/.gradle/gradle.properties` (not in
the repo), so CI — where aapt2 runs fine — is untouched.

### Instrumentation smoke test

`app/src/androidTest` has a Pi tab layout smoke test (needs a running
emulator/AVD, e.g. `pi_test` on mony):

```bash
tools/run-smoke-test.sh
```

The script installs the debug app first and pre-grants the two runtime
permissions (`POST_NOTIFICATIONS`, `RECORD_AUDIO`) with `pm grant` — without
that the notification-permission dialog pops up on the first Pi tab render,
and in a test nobody answers it, so it destroys the activity under test
("No compose hierarchies found"). It then runs
`gradle :app:connectedDebugAndroidTest`.

The test asserts the Pi tab renders (unconfigured card / chat layout with the
composer fully visible above the tab bar) — it catches the "screen drops the
outer Scaffold padding" regression.

## Pi tab (pi-bridge)

ChatGPT-style access to the pi sessions on mony through the `pi-bridge`
service (see the nixos-symbiote repo, `modules/pi-bridge.nix`):

- Session list (live sessions tagged), full history with thinking/tool
  output, live streaming of the current turn.
- Send while streaming = steer; Queue = follow-up; Stop = abort.
- Mic: records locally, transcribes on mony (whisper), lands in the composer.
- Local notification when a session settles while the app is backgrounded
  (ntfy pushes remain the primary channel).

Settings → *Pi bridge (the Pi tab)*: URL + token.

- Phone on the tailnet: `http://100.102.154.63:8096`
- From mony itself: `http://127.0.0.1:8096`
- Android emulator: `http://10.0.2.2:8096` (emulator→host loopback)

Token: the SOPS-encrypted `pi-bridge-app-token` on mony
(`/run/secrets/pi-bridge-app-token`). A fresh session is opened on demand for
the first message of a "new chat"; the bridge keeps one pi process per open
session (fan-out to all connected devices).

## Server

- Default server: `http://100.102.154.63:8095` (mony's Tailscale address).
  Reachable from the phone when on the tailnet or the home LAN.
- Token: the one printed by `scripts/provision-app-token.sh` in the
  nixos-symbiote repo (also in `~/.config/ado-orchestrator/token` on mony).
