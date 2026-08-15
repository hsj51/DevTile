#!/usr/bin/env bash
#
# DevTile setup — installs the APK sitting next to this script and grants the
# permission the app cannot ask for itself.
#
#   ./setup.sh              install + grant
#   ./setup.sh --grant-only skip the install, just (re)grant
#   ./setup.sh --location   also grant location, for per-Wi-Fi proxy names
#
set -euo pipefail

PACKAGE="dev.hrutvik.devtile"
PERMISSION="android.permission.WRITE_SECURE_SETTINGS"
GRANT_ONLY=0
WITH_LOCATION=0

for arg in "$@"; do
  case "$arg" in
    --grant-only) GRANT_ONLY=1 ;;
    --location)   WITH_LOCATION=1 ;;
    -h|--help)    sed -n '2,10p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "Unknown option: $arg" >&2; exit 2 ;;
  esac
done

say()  { printf '  %s\n' "$1"; }
fail() { printf '\n  %s\n' "$1" >&2; exit 1; }

printf '\nDevTile setup\n\n'

# ---- adb -------------------------------------------------------------------
command -v adb >/dev/null 2>&1 || fail \
  "adb not found. Install Android platform-tools and put adb on your PATH:
    macOS    brew install --cask android-platform-tools
    Linux    sudo apt install android-tools-adb
    Windows  https://developer.android.com/tools/releases/platform-tools"

# ---- device ----------------------------------------------------------------
adb start-server >/dev/null 2>&1 || true

# Counted into scalars rather than an array: macOS still ships bash 3.2, which
# has no mapfile, and trips over ${#arr[@]} on an empty array under `set -u`.
DEVICE_LIST=$(adb devices | awk 'NR>1 && $2=="device" {print $1}')
DEVICE_COUNT=$(printf '%s' "$DEVICE_LIST" | grep -c . || true)
FIRST_DEVICE=$(printf '%s\n' "$DEVICE_LIST" | head -1)

if [ "$DEVICE_COUNT" -eq 0 ]; then
  UNAUTHORIZED=$(adb devices | awk 'NR>1 && $2=="unauthorized" {print $1}' | head -1)
  if [ -n "$UNAUTHORIZED" ]; then
    fail "Device $UNAUTHORIZED is connected but not authorised.
  Unlock the phone and accept the 'Allow USB debugging' prompt, then re-run."
  fi
  fail "No device. Connect the phone over USB with USB debugging enabled,
  or pair it with 'adb connect <ip>:<port>' first."
fi

if [ "$DEVICE_COUNT" -gt 1 ] && [ -z "${ANDROID_SERIAL:-}" ]; then
  printf '  More than one device is attached:\n'
  printf '%s\n' "$DEVICE_LIST" | sed 's/^/    /'
  fail "Set ANDROID_SERIAL to pick one, e.g. ANDROID_SERIAL=$FIRST_DEVICE ./setup.sh"
fi

SERIAL="${ANDROID_SERIAL:-$FIRST_DEVICE}"
MODEL=$(adb -s "$SERIAL" shell getprop ro.product.model 2>/dev/null | tr -d '\r')
RELEASE=$(adb -s "$SERIAL" shell getprop ro.build.version.release 2>/dev/null | tr -d '\r')
say "Device: ${MODEL:-unknown} (Android ${RELEASE:-?}) — $SERIAL"

# ---- install ---------------------------------------------------------------
if [ "$GRANT_ONLY" -eq 0 ]; then
  HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
  # Prefer an APK beside the script, then one in the working directory.
  APK=$(ls -1 "$HERE"/*.apk 2>/dev/null | head -1 || true)
  [ -n "$APK" ] || APK=$(ls -1 ./*.apk 2>/dev/null | head -1 || true)

  if [ -z "$APK" ]; then
    fail "No .apk found next to this script or in $(pwd).
  Download DevTile.apk into this folder, or run with --grant-only."
  fi

  say "Installing $(basename "$APK")"
  if ! OUTPUT=$(adb -s "$SERIAL" install -r "$APK" 2>&1); then
    if printf '%s' "$OUTPUT" | grep -q "INSTALL_FAILED_UPDATE_INCOMPATIBLE\|signatures do not match"; then
      fail "An existing DevTile is signed with a different key, so this build
  can't update it. Uninstalling first will drop the permission grant and any
  saved networks:
      adb -s $SERIAL uninstall $PACKAGE && ./setup.sh"
    fi
    printf '%s\n' "$OUTPUT" >&2
    fail "Install failed."
  fi
  say "Installed"
fi

# ---- the permission it can't ask for itself --------------------------------
adb -s "$SERIAL" shell pm grant "$PACKAGE" "$PERMISSION" 2>/dev/null || true

if adb -s "$SERIAL" shell dumpsys package "$PACKAGE" 2>/dev/null \
     | grep -q "$PERMISSION: granted=true"; then
  say "WRITE_SECURE_SETTINGS granted"
else
  fail "Could not grant $PERMISSION.
  Some OEM builds (MIUI/HyperOS, ColorOS, One UI) gate pm grant for secure
  settings. Check the app's own setup screen for the root alternative."
fi

# ---- optional: Wi-Fi names for the proxy feature ---------------------------
if [ "$WITH_LOCATION" -eq 1 ]; then
  for perm in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION; do
    adb -s "$SERIAL" shell pm grant "$PACKAGE" "android.permission.$perm" 2>/dev/null || true
  done
  say "Location granted — needed only to show Wi-Fi names; matching works without it"
fi

printf '\n  Done. Open DevTile, or add its tiles from Quick Settings.\n\n'
