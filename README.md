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

## Server

- Default server: `http://100.102.154.63:8095` (mony's Tailscale address).
  Reachable from the phone when on the tailnet or the home LAN.
- Token: the one printed by `scripts/provision-app-token.sh` in the
  nixos-symbiote repo (also in `~/.config/ado-orchestrator/token` on mony).
