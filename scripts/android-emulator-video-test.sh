#!/usr/bin/env bash
set -euo pipefail
APK="$1"
PLAYER_APK="$2"
API_KEY="$LIVESUB_API_KEY"
SERVER="$LIVESUB_SERVER_URL"
VIDEO_URL="$VIDEO_TEST_URL"
PKG="com.livesub.app"
PLAYER_PKG="com.livesub.testplayer"
OUT="$RUNNER_TEMP/livesub-emulator-test"
mkdir -p "$OUT"
if [ -z "$API_KEY" ]; then echo "FAIL: GitHub Actions secret LIVESUB_API_KEY is missing."; exit 1; fi

adb wait-for-device
adb install -r "$APK"
adb install -r "$PLAYER_APK"
adb shell pm grant "$PKG" android.permission.RECORD_AUDIO
# Notification permission is not defined on every Android system image.
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
adb shell appops set "$PKG" SYSTEM_ALERT_WINDOW allow
adb shell am force-stop "$PKG"
adb shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null
sleep 3

dump_ui() {
  adb shell uiautomator dump /sdcard/livesub-ui.xml >/dev/null 2>&1 || true
  adb pull /sdcard/livesub-ui.xml "$OUT/ui.xml" >/dev/null 2>&1 || true
}
tap_text() {
  local needle="$1"
  for attempt in $(seq 1 20); do
    dump_ui
    if python3 - "$OUT/ui.xml" "$needle" <<'PY' > "$OUT/point"
import sys, xml.etree.ElementTree as ET, re
try:
    root=ET.parse(sys.argv[1]).getroot()
except Exception:
    raise SystemExit(1)
needle=sys.argv[2].lower()
for node in root.iter("node"):
    label=(node.attrib.get("text","")+" "+node.attrib.get("content-desc","")).lower()
    if needle in label and node.attrib.get("clickable")=="true":
        m=re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]",node.attrib.get("bounds",""))
        if m:
            a,b,c,d=map(int,m.groups())
            print((a+c)//2,(b+d)//2)
            raise SystemExit(0)
raise SystemExit(1)
PY
    then
      read -r x y < "$OUT/point"
      adb shell input tap "$x" "$y"
      sleep 1
      return 0
    fi
    sleep 2
  done
  echo "FAIL: UI control not found after retries: $needle" | tee -a "$OUT/result.txt"
  cat "$OUT/ui.xml" >> "$OUT/result.txt" 2>/dev/null || true
  return 1
}
type_text() { adb shell input text "$(printf '%s' "$1" | sed 's/ /%s/g; s/[&<>]//g')"; }

tap_text "Configure LiveSub AI server"
dump_ui
python3 - "$OUT/ui.xml" <<'PY' > "$OUT/edit-bounds"
import sys,xml.etree.ElementTree as ET,re
root=ET.parse(sys.argv[1]).getroot()
for n in root.iter("node"):
    if n.attrib.get("class","").endswith("EditText"):
        m=re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]",n.attrib.get("bounds",""))
        if m:
            a,b,c,d=map(int,m.groups())
            print((a+c)//2,(b+d)//2)
PY
if [ "$(wc -l < "$OUT/edit-bounds")" -lt 2 ]; then
  echo "FAIL: Could not locate LiveSub server and API-key fields." | tee "$OUT/result.txt"
  exit 1
fi
read -r x y < "$OUT/edit-bounds"; adb shell input tap "$x" "$y"; type_text "$SERVER"
read -r x y < <(sed -n '2p' "$OUT/edit-bounds"); adb shell input tap "$x" "$y"; type_text "$API_KEY"
tap_text "Save"

adb shell input swipe 520 850 520 250 450 || true
adb shell input swipe 520 850 520 250 450 || true
tap_text "Translate audio from video apps"
tap_text "Allow and continue"
for attempt in $(seq 1 15); do
  if tap_text "Start now" 2>/dev/null || tap_text "Start recording" 2>/dev/null; then break; fi
  sleep 1
done
sleep 4

# The helper is a separate Android package with USAGE_MEDIA, so playback capture
# tests real inter-app audio rather than microphone or same-process audio.
adb shell am start -n "$PLAYER_PKG/.MainActivity" --es url "$VIDEO_URL"
sleep 35

adb logcat -d -v time > "$OUT/logcat.txt"
adb shell dumpsys activity services "$PKG" > "$OUT/services.txt"
adb shell dumpsys window windows > "$OUT/windows.txt"
adb shell screencap -p /sdcard/livesub-test.png
adb pull /sdcard/livesub-test.png "$OUT/livesub-emulator.png" >/dev/null
dump_ui

if ! grep -qi "$PKG" "$OUT/windows.txt"; then
  echo "FAIL: LiveSub overlay/service window was not found." | tee "$OUT/result.txt"
  exit 1
fi
if ! grep -q "Real human-speech video prepared" "$OUT/logcat.txt"; then
  echo "FAIL: separate test player did not start the speech video." | tee "$OUT/result.txt"
  exit 1
fi
if ! grep -q "Audio chunk submitted" "$OUT/logcat.txt"; then
  echo "FAIL: video played, but LiveSub captured no playback-audio chunks." | tee "$OUT/result.txt"
  exit 1
fi
if ! grep -q "Translated subtitle" "$OUT/logcat.txt"; then
  echo "FAIL: playback audio reached LiveSub, but no translated subtitle returned from the AI server." | tee "$OUT/result.txt"
  exit 1
fi
echo "PASS: real human-speech video played in a separate app; LiveSub captured audio and received a translated subtitle." | tee "$OUT/result.txt"
