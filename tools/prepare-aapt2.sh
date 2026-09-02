#!/usr/bin/env bash
# NixOS fix for AGP's aapt2.
#
# The Maven-shipped aapt2 (com.android.tools.build:aapt2) is a dynamically
# linked generic-Linux binary whose ELF interpreter is
# /lib64/ld-linux-x86-64.so.2 — a NixOS stub that refuses to run. Patching
# the copy in the Gradle transform cache does not work: Gradle treats the
# transform output as content-addressed and re-extracts the pristine binary.
#
# Instead we use AGP's documented aapt2FromMavenOverride property: extract
# the binary once into $ANDROID_HOME/aapt2/, patchelf it against the nix
# glibc, and point local.properties at it. Idempotent.
#
# Run from the android dev shell (nix develop /home/jan/android-dev-flake)
# before gradle builds. CI (generic Linux) does not need it.
set -euo pipefail

: "${GLIBC_DIR:?run inside the android dev shell}"
: "${LIBGCC_DIR:?run inside the android dev shell}"
: "${PATCHELF_BIN:?run inside the android dev shell}"
: "${ANDROID_HOME:?run inside the android dev shell}"

DEST_DIR="$ANDROID_HOME/aapt2"
DEST="$DEST_DIR/aapt2"
INTERP="$GLIBC_DIR/ld-linux-x86-64.so.2"
RPATH="$GLIBC_DIR:$LIBGCC_DIR"

# 1. Find the maven artifact (re-locate across AGP upgrades) and extract.
jar=$(find "$HOME"/.gradle/caches/modules-2/files-2.1/com.android.tools.build/aapt2 -name "aapt2-*-linux.jar" 2>/dev/null | head -1)
if [ ! -x "$DEST" ] || [ -z "${jar:-}" ]; then
  if [ -z "${jar:-}" ]; then
    echo "prepare-aapt2: no aapt2 maven jar found — run a gradle build once first" >&2
    exit 1
  fi
  rm -rf "$DEST_DIR"
  mkdir -p "$DEST_DIR"
  python3 -m zipfile -e "$jar" "$DEST_DIR"
  chmod +x "$DEST_DIR/aapt2"
  echo "extracted aapt2 from $jar"
fi

# 2. Patch interpreter + rpath (idempotent).
cur=$("$PATCHELF_BIN" --print-interpreter "$DEST" 2>/dev/null || true)
if [ "$cur" != "$INTERP" ]; then
  "$PATCHELF_BIN" --set-interpreter "$INTERP" --set-rpath "$RPATH" "$DEST"
  echo "patched $DEST -> $INTERP"
fi

# 3. Point the project at it (local.properties is gitignored).
proj="${1:-$(pwd)}"
lp="$proj/local.properties"
if ! grep -q "aapt2FromMavenOverride" "$lp" 2>/dev/null; then
  echo "aapt2FromMavenOverride=$DEST" >> "$lp"
  echo "wrote override into $lp"
fi

# 4. Smoke test.
"$DEST" version | head -1
