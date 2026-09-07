#!/usr/bin/env bash
# Run the Pi tab instrumentation smoke test on the connected emulator/AVD.
#
# Usage: tools/run-smoke-test.sh        (emulator must be running, e.g. AVD pi_test)
#
# Steps:
#   1. installDebug            — the app package must exist so step 2 can target it
#   2. pm grant (2 perms)      — pre-grant the runtime permissions the Pi tab
#                                requests. Without this the POST_NOTIFICATIONS
#                                dialog pops up on first Pi tab render; in a
#                                test there is nobody to answer it, and the
#                                dialog destroys the activity under test
#                                ("No compose hierarchies found").
#   3. connectedDebugAndroidTest
set -euo pipefail
cd "$(dirname "$0")/.."

ADB="${ADB:-$HOME/android-sdk/platform-tools/adb}"
GRADLE="${GRADLE:-$HOME/gradle-8.9/bin/gradle}"
FLAKE="${FLAKE:-$HOME/android-dev-flake}"
PKG="hr.bozmund.symbiote"

"$ADB" wait-for-device
echo "== installDebug =="
nix develop "$FLAKE"#android --command bash -c "$GRADLE :app:installDebug --no-daemon"
echo "== grant runtime permissions =="
"$ADB" shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS
"$ADB" shell pm grant "$PKG" android.permission.RECORD_AUDIO
echo "== connectedDebugAndroidTest =="
nix develop "$FLAKE"#android --command bash -c "$GRADLE :app:connectedDebugAndroidTest --no-daemon"
