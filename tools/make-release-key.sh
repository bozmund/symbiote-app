#!/usr/bin/env bash
# Makes the app's private release signing key (once) and puts it in the
# repo's GitHub Actions secrets. The key never enters the repo: it lives in
# ~/.local/share/symbiote-app/ (release.jks + release.env, mode 600).
#
#   nix shell nixpkgs#jdk17_headless nixpkgs#gh -c tools/make-release-key.sh
#
# Re-running reuses the existing key and only sets the secrets again.
set -euo pipefail

repo=bozmund/symbiote-app
dir=${SYMBIOTE_KEY_DIR:-$HOME/.local/share/symbiote-app}
ks=$dir/release.jks
envfile=$dir/release.env
alias=symbiote

umask 077
mkdir -p "$dir"

if [ ! -e "$ks" ]; then
  SYMBIOTE_KS_PASS=$(head -c 32 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c 32)
  export SYMBIOTE_KS_PASS
  keytool -genkeypair -noprompt -storetype PKCS12 -keystore "$ks" \
    -alias "$alias" -keyalg RSA -keysize 4096 -validity 10000 \
    -dname "CN=Symbiote" \
    -storepass:env SYMBIOTE_KS_PASS -keypass:env SYMBIOTE_KS_PASS
  printf 'ANDROID_KEYSTORE=%s\nANDROID_KEYSTORE_PASSWORD=%s\nANDROID_KEY_ALIAS=%s\nANDROID_KEY_PASSWORD=%s\n' \
    "$ks" "$SYMBIOTE_KS_PASS" "$alias" "$SYMBIOTE_KS_PASS" > "$envfile"
  echo "Made a new key: $ks"
else
  echo "Using the existing key: $ks"
fi

# shellcheck disable=SC1090
. "$envfile"
# gh reads each value from stdin, so nothing lands in argv or shell history.
base64 -w0 "$ks" | gh secret set ANDROID_KEYSTORE_BASE64 --repo "$repo"
printf '%s' "$ANDROID_KEYSTORE_PASSWORD" | gh secret set ANDROID_KEYSTORE_PASSWORD --repo "$repo"
printf '%s' "$ANDROID_KEY_ALIAS" | gh secret set ANDROID_KEY_ALIAS --repo "$repo"
printf '%s' "$ANDROID_KEY_PASSWORD" | gh secret set ANDROID_KEY_PASSWORD --repo "$repo"
echo "Secrets set on $repo. Back up $dir somewhere safe."
