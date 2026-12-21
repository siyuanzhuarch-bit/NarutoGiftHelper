#!/usr/bin/env bash
# End-to-end test on an Android emulator: the helper must really click through the mock gift app.
#   bash tools/emulator-test.sh <test helper apk> <mock apk> <output dir>
# Run 1 (mock + missing): every step of the mock flow, a missing app → clean failure with evidence.
# Run 2 (slow): volume-down must stop it.
set -uo pipefail
apk="$1"; mock="$2"; out="$3"
mkdir -p "$out"
pkg=com.siyuan.giftclaim
svc="$pkg/$pkg.GiftService"

adb wait-for-device
adb shell getprop ro.build.version.release | sed 's/^/Android /'
adb shell wm size; adb shell wm density
adb install -r -t "$apk" || exit 1
adb install -r -t "$mock" || exit 1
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

adb logcat -c
echo "== run 1: mock + missing"
adb shell am start -n $pkg/.StartActivity
sleep 20; adb exec-out screencap -p > "$out/during-run1.png"
wait_runs 1 240 || echo "run 1 did not finish in time"
sleep 3; adb exec-out screencap -p > "$out/after-run1.png"

echo "== run 2: stop with volume down"
adb shell am start -n $pkg/.StartActivity --es only slow
sleep 10
adb shell input keyevent KEYCODE_VOLUME_DOWN
wait_runs 2 60 || echo "run 2 did not stop in time"
sleep 3; adb exec-out screencap -p > "$out/after-run2.png"

adb logcat -d > "$out/logcat.txt"
adb exec-out run-as $pkg cat files/history.json > "$out/history.json" 2>/dev/null
adb exec-out run-as $pkg cat files/app.log > "$out/app.log" 2>/dev/null
adb exec-out run-as $pkg tar c files/diag > "$out/diag.tar" 2>/dev/null || true
python3 tools/check-emulator-run.py "$out"
