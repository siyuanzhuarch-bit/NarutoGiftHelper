#!/usr/bin/env bash
# End-to-end test on an Android emulator: the helper must really click through the mock gift app.
#   bash tools/emulator-test.sh <test helper apk> <mock apk> <output dir>
# Run 1 (mock + missing): every step of the mock flow, a missing app → clean failure with evidence.
# Run 2 (slow): volume-down must not stop it (the emulator may not deliver the key at all). Run 3 (slow): the on-screen 停止 button must stop it.
set -uo pipefail
apk="$1"; mock="$2"; out="$3"
mkdir -p "$out"
pkg=com.siyuan.giftclaim
svc="$pkg/$pkg.GiftService"

adb wait-for-device
adb shell getprop ro.build.version.release | sed 's/^/Android /'
adb shell wm size; adb shell wm density
# the CI emulator is slow: let the launcher settle and close any "isn't responding" dialog first
adb shell 'while [ "$(getprop sys.boot_completed)" != "1" ]; do sleep 2; done'
sleep 20
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS > /dev/null
adb install -r -t "$apk" || exit 1
adb install -r -t "$mock" || exit 1
adb install -r -t "$(dirname "$mock")/GiftHome.apk" || exit 1
adb shell pm grant com.siyuan.giftmock android.permission.POST_NOTIFICATIONS 2>/dev/null || true
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell settings put secure enabled_accessibility_services "$svc"
adb shell settings put secure accessibility_enabled 1
sleep 8
adb shell dumpsys accessibility | grep -E "Bound services|Enabled services" | head -4 | tee "$out/accessibility.txt"

history_count() {
  adb exec-out run-as $pkg cat files/history.json 2>/dev/null \
    | python3 -c 'import json,sys
try: print(len(json.load(sys.stdin)))
except Exception: print(0)'
}

wait_runs() {  # wait until history has $1 runs, max $2 seconds
  for _ in $(seq 1 "$2"); do
    [[ "$(history_count)" -ge "$1" ]] && return 0
    sleep 1
  done
  return 1
}

vol() { adb shell dumpsys audio | grep -A12 "STREAM_MUSIC" | grep -m1 -oE "streamVolume:[0-9]+|Current: [^ ]*[0-9]+" ; }
echo "== volume key reach check (helper idle)"
echo "music volume before: $(vol)"
adb emu event send EV_KEY:KEY_VOLUMEDOWN:1; sleep 0.2; adb emu event send EV_KEY:KEY_VOLUMEDOWN:0; sleep 2
echo "after emulator key: $(vol)"
adb shell input keyevent KEYCODE_VOLUME_DOWN; sleep 2
echo "after shell keyevent: $(vol)"

# a desktop of our own, with pages and a folder like the tablet's
adb shell cmd package set-home-activity com.siyuan.gifthome/com.siyuan.gifthome.HomeActivity
adb shell input keyevent KEYCODE_HOME; sleep 4
adb logcat -c
echo "== run 1: mock + missing"
adb shell am start -n $pkg/.StartActivity
sleep 20; adb exec-out screencap -p > "$out/during-run1.png"
wait_runs 1 1020 || echo "run 1 did not finish in time"
sleep 3; adb exec-out screencap -p > "$out/after-run1.png"

echo "== run 2: the volume-down key must not stop a run"
adb shell am start -n $pkg/.StartActivity --es only slow
sleep 10
# a real key press through the emulator (shell "input keyevent" skips the accessibility key filter)
adb emu event send EV_KEY:KEY_VOLUMEDOWN:1 || echo "adb emu failed"
sleep 0.2
adb emu event send EV_KEY:KEY_VOLUMEDOWN:0 || true
sleep 2
echo "music volume after the key during the run: $(vol)"
wait_runs 2 120 || echo "run 2 did not finish in time"
sleep 3; adb exec-out screencap -p > "$out/after-run2.png"

echo "== run 3: stop with the on-screen 停止 button"
adb shell am start -n $pkg/.StartActivity --es only slow
sleep 10
pos="$(adb exec-out run-as $pkg cat files/app.log | grep '停止按钮位置' | tail -1 | grep -o '[0-9]*,[0-9]*$')"
echo "stop button at: $pos"
adb exec-out screencap -p > "$out/during-run3.png"
[[ -n "$pos" ]] && adb shell input tap "${pos%,*}" "${pos#*,}"
wait_runs 3 60 || echo "run 3 did not stop in time"

adb logcat -d > "$out/logcat.txt"
adb exec-out run-as $pkg cat files/history.json > "$out/history.json" 2>/dev/null
adb exec-out run-as $pkg cat files/app.log > "$out/app.log" 2>/dev/null
adb exec-out run-as $pkg tar c files/diag > "$out/diag.tar" 2>/dev/null || true
python3 tools/check-emulator-run.py "$out"
