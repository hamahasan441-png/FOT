#!/usr/bin/env bash
# Opens the app on the connected device: a first start, a new activity after the text size changed and a
# start after the app was ended, and one that takes a restored backup. Each time the three screens and Master AI must be there and nothing may have crashed.
# Usage: app_start.sh app-debug.apk
set -euo pipefail
package=com.fot.app
adb install -r "$1"
adb logcat -b crash -c

start() { adb shell am start -W -n "$package/.MainActivity" | tr -d '\r' | grep -E 'Status|LaunchState|TotalTime'; }

main_screens() {
  local page name missing
  for _ in $(seq 1 30); do
    adb shell uiautomator dump /sdcard/fot.xml >/dev/null 2>&1 || true
    page=$(adb shell cat /sdcard/fot.xml 2>/dev/null || true)
    missing=""
    for name in Chart Research Settings "Master AI"; do grep -qE "\"$name( tab)?\"" <<<"$page" || missing="$missing $name;"; done
    if [[ -z "$missing" ]]; then echo "$1: the three screens and Master AI are there"; return 0; fi
    sleep 1
  done
  echo "$1: missing$missing"
  grep -oE '(text|content-desc)="[^"]+"' <<<"$page" | head -40 || true
  return 1
}

no_crash() {
  if adb logcat -d -b crash | grep -F "$package"; then adb logcat -d -b crash | tail -60; return 1; fi
  adb shell pidof "$package" >/dev/null || { echo "$1: the app is not running"; return 1; }
}

start; main_screens "First start"; no_crash "First start"
first=$(adb shell pidof "$package" | tr -d '\r')
adb shell settings put system font_scale 1.15
sleep 3
main_screens "New activity"; no_crash "New activity"
[[ "$first" == "$(adb shell pidof "$package" | tr -d '\r')" ]] || { echo "The process changed"; exit 1; }
adb shell settings put system font_scale 1.0
adb shell am force-stop "$package"
start; main_screens "After a restart"; no_crash "After a restart"

# A restore exchanges the folders of the app when it starts. The unpacked backup is put there by hand.
inside() { adb shell run-as "$package" "$@"; }
adb shell am force-stop "$package"
inside mkdir -p files/fot-restore/new/fot
inside touch files/fot-restore/new/fot/from-the-backup
inside sh -c "'printf take > files/fot-restore/agreed'"
start; main_screens "After a restore"; no_crash "After a restore"
inside ls -d files/fot/from-the-backup files/fot-restore/earlier/fot
if inside ls files/fot-restore/agreed 2>/dev/null; then echo "The restore did not end"; exit 1; fi
adb shell dumpsys meminfo "$package" | grep -E 'TOTAL PSS|TOTAL:' | head -1
echo "APP START OK"
