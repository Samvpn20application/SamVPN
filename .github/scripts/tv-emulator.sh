#!/usr/bin/env bash
# Android TV emulator smoke test: installs the x86_64 debug APK, skips the first-run screens, then drives the
# app with D-pad key events like a remote and records screenshots + the focused node (uiautomator) per step.
set -uo pipefail
PKG=com.samvpn.app.debug
ACT=dev.cluvex.zedsecure.MainActivity
OUT=${OUT:-tv-emulator}
mkdir -p "$OUT"
APK=$(ls app/build/outputs/apk/debug/*x86_64*.apk 2>/dev/null | head -1)
[ -n "$APK" ] || APK=$(ls app/build/outputs/apk/debug/*universal*.apk | head -1)
echo "APK: $APK"
adb wait-for-device
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0
adb shell getprop ro.build.characteristics | sed 's/^/characteristics: /'
adb shell pm list features | grep -E 'leanback|touchscreen|camera|telephony' | sed 's/^/feature: /'
adb install -r -g "$APK" || { echo "::error::install failed"; exit 1; }

# First-run state: onboarding done, intro seen, no update check, so the remote lands on Home.
adb shell am start -W -n "$PKG/$ACT" >/dev/null; sleep 6; adb shell am force-stop "$PKG"
adb shell "run-as $PKG sh -c 'cat shared_prefs/zed_settings.xml'" > "$OUT/zed_settings.orig.xml" 2>/dev/null || true
python3 - "$OUT/zed_settings.orig.xml" > /tmp/zed_settings.xml <<'PY'
import sys, re
try: s = open(sys.argv[1]).read()
except Exception: s = ""
if "<map" not in s: s = "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n</map>\n"
s = re.sub(r'\s*<int name="onboarding_version"[^>]*/>', '', s)
s = re.sub(r'\s*<boolean name="auto_check_updates"[^>]*/>', '', s)
s = s.replace("</map>", '    <int name="onboarding_version" value="2" />\n    <boolean name="auto_check_updates" value="false" />\n</map>')
print(s)
PY
printf "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n    <string name=\"sam_intro_v1\">1</string>\n</map>\n" > /tmp/samvpn_extra.xml
adb push /tmp/zed_settings.xml /data/local/tmp/zed_settings.xml >/dev/null
adb push /tmp/samvpn_extra.xml /data/local/tmp/samvpn_extra.xml >/dev/null
adb shell "run-as $PKG sh -c 'mkdir -p shared_prefs && cp /data/local/tmp/zed_settings.xml shared_prefs/zed_settings.xml && cp /data/local/tmp/samvpn_extra.xml shared_prefs/samvpn_extra.xml'"
adb logcat -c

STEP=0
shot() { # name
  STEP=$((STEP + 1))
  local n; n=$(printf '%02d-%s' "$STEP" "$1")
  sleep 1.2
  adb exec-out screencap -p > "$OUT/$n.png"
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb shell cat /sdcard/ui.xml > "$OUT/$n.xml" 2>/dev/null
  python3 - "$OUT/$n.xml" "$n" <<'PY' | tee -a "$OUT/focus-log.txt"
import sys, xml.etree.ElementTree as ET
try:
    r = ET.parse(sys.argv[1]).getroot()
except Exception as e:
    print(f"{sys.argv[2]}: no ui dump ({e})"); raise SystemExit
f = [n for n in r.iter("node") if n.get("focused") == "true"]
if not f:
    print(f"{sys.argv[2]}: focused=<none>")
for n in f[-1:]:
    texts = [c.get("text") or c.get("content-desc") for c in n.iter("node") if (c.get("text") or c.get("content-desc"))]
    print(f"{sys.argv[2]}: focused bounds={n.get('bounds')} text={' | '.join(texts)[:120]!r}")
PY
}
key() { adb shell input keyevent "$1"; sleep 0.5; }

adb shell am start -W -n "$PKG/$ACT" >/dev/null; sleep 8
shot home
for i in 1 2 3 4; do key KEYCODE_DPAD_DOWN; done; shot home-down4
key KEYCODE_DPAD_CENTER; shot home-tab-ok

# Settings root: from the bar, UP into the list, then DOWN item by item.
adb shell am start -W -n "$PKG/$ACT" --es samvpn_open_settings Root >/dev/null; sleep 3
shot settings
key KEYCODE_BACK; shot settings-back-to-bar
key KEYCODE_DPAD_UP; shot settings-up
for i in $(seq 1 14); do key KEYCODE_DPAD_DOWN; shot "settings-down$i"; done

for page in TvHub TvReceive Security Faq About; do
  adb shell am start -W -n "$PKG/$ACT" --es samvpn_open_settings "$page" >/dev/null; sleep 3
  shot "$page"
  for i in 1 2 3; do key KEYCODE_DPAD_DOWN; done
  shot "$page-down3"
done

adb logcat -d > "$OUT/logcat.txt"
if grep -E "FATAL EXCEPTION|AndroidRuntime: Process: $PKG" "$OUT/logcat.txt" >/dev/null; then
  echo "::error::the app crashed on the TV emulator"; grep -A30 "FATAL EXCEPTION" "$OUT/logcat.txt" | head -60
  exit 1
fi
echo "no crash in logcat"
