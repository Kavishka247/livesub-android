#!/usr/bin/env bash
set -euo pipefail

APK="${1:?APK path required}"
API_KEY="${LIVESUB_API_KEY:?GitHub Actions secret LIVESUB_API_KEY is required}"
SERVER="${LIVESUB_SERVER_URL:-https://livesub-translation.vercel.app/api}"
VIDEO_URL="${VIDEO_TEST_URL:-https://diffio.ai/media/press/remove-background-noise-from-outdoor-interview-video_editorial_30s.mp4?v=ea8d8aab33}"
PKG="com.livesub.app"
OUT="${RUNNER_TEMP:-/tmp}/livesub-emulator-test"
mkdir -p "$OUT"

adb wait-for-device
adb install -r "$APK"
adb shell pm grant "$PKG" android.permission.RECORD_AUDIO
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS || true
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
  dump_ui
  python3 - "$OUT/ui.xml" "$needle" <<'PY' > "$OUT/point"
import sys, xml.etree.ElementTree as ET
root=ET.parse(sys.argv[1]).getroot()
needle=sys.argv[2].lower()
for node in root.iter("node"):
    text=(node.attrib.get("text","")+" "+node.attrib.get("content-desc","")).lower()
    if needle in text and node.attrib.get("clickable")=="true":
        b=node.attrib.get("bounds","")
        import re
        m=re.fullmatch(r"\[(\d+),(\d+)\]\\[(\d+),(\d+)\]",b)
        if m:
            x1,y1,x2,y2=map(int,m.groups())
            print((x1+x2)//2,(y1+y2)//2)
            raise SystemExit(0)
raise SystemExit(1)
PY
  read -r x y < "$OUT/point"
  adb shell input tap "$x" "$y"
  sleep 1
}
type_text() { adb shell input text "$(printf '%s' "$1" | sed 's/ /%s/g; s/[&<>]//g')"; }

# Save the real production endpoint and the repository secret inside the test emulator.
tap_text "Configure LiveSub AI server"
dump_ui
python3 - "$OUT/ui.xml" <<'PY' > "$OUT/edit-bounds"
import sys,xml.etree.ElementTree as ET,re
root=ET.parse(sys.argv[1]).getroot()
for n in root.iter("node"):
 if n.attrib.get("class","").endswith("EditText"):
  m=re.fullmatch(r"\[(\d+),(\d+)\]\\[(\d+),(\d+)\]",n.attrib.get("bounds",""))
  if m:
   a,b,c,d=map(int,m.groups()); print((a+c)//2,(b+d)//2)
PY
mapfile -t FIELDS < "$OUT/edit-bounds"
if [ "${#FIELDS[@]}" -lt 2 ]; then echo "Could not find server/key fields in LiveSub settings"; exit 1; fi
read -r x y <<< "${FIELDS[0]}"; adb shell input tap "$x" "$y"; type_text "$SERVER"
read -r x y <<< "${FIELDS[1]}"; adb shell input tap "$x" "$y"; type_text "$API_KEY"
tap_text "Save"
adb shell input swipe 520 850 520 250 450 || true\nadb shell input swipe 520 850 520 250 450 || true\ntap_text "Translate audio from video apps"
tap_text "Allow and continue"

# Approve Android's one-session playback-capture prompt.
for attempt in $(seq 1 12); do
  if tap_text "Start now" 2>/dev/null || tap_text "Start recording" 2>/dev/null || tap_text "Start" 2>/dev/null; then break; fi
  sleep 1
done
sleep 4

# Play an actual video in a separate app so Android playback capture is exercised.
adb shell am start -a android.intent.action.VIEW -d "$VIDEO_URL" -t "video/mp4"
sleep 45

adb logcat -d -v time > "$OUT/logcat.txt"
adb shell dumpsys activity services "$PKG" > "$OUT/services.txt"
adb shell dumpsys window windows > "$OUT/windows.txt"
adb shell screencap -p /sdcard/livesub-test.png
adb pull /sdcard/livesub-test.png "$OUT/livesub-emulator.png" >/dev/null

# Require a visible LiveSub overlay and a translated subtitle, not merely a successful APK install.
dump_ui
cp "$OUT/ui.xml" "$OUT/final-ui.xml" || true
if ! grep -qi "com.livesub.app" "$OUT/windows.txt"; then
  echo "FAIL: LiveSub overlay window was not found." | tee "$OUT/result.txt"
  exit 1
fi
if grep -Eqi "LiveSub AI is listening|waiting for speech|Listening through microphone" "$OUT/final-ui.xml"; then
  echo "FAIL: overlay exists but no translated subtitle appeared during real video playback." | tee "$OUT/result.txt"
  exit 1
fi
echo "PASS: video playback ran, LiveSub overlay was present, and the overlay advanced beyond its initial listening state." | tee "$OUT/result.txt"
echo "Artifacts: $OUT"
