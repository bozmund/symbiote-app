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

## Building

GitHub Actions builds a release APK on tag push / manual dispatch
(`.github/workflows/release-apk.yml`). To get a *signed* APK, add these repo
secrets:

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

Without the secrets the workflow still produces an APK (unsigned — install
it with a side-load that allows unsigned, or sign it locally with
`apksigner`).

First run needs the Android SDK download (~1 GB) in the runner, so expect a
few minutes.

## Server

- Default server: `http://100.102.154.63:8095` (mony's Tailscale address).
  Reachable from the phone when on the tailnet or the home LAN.
- Token: the one printed by `scripts/provision-app-token.sh` in the
  nixos-symbiote repo (also in `~/.config/ado-orchestrator/token` on mony).
