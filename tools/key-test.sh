#!/usr/bin/env bash
# Do the volume keys work as without the helper? Real key presses (written to the kernel's input device, so they pass the
# accessibility key filter, unlike "input keyevent"), measured with the service off, on and resting, on and working, and
# with the helper's process frozen, as a tablet's power saving does. The version before (1.3.1) is measured the same way.
#   bash tools/key-test.sh <new apk> <old apk> <mock apk> <output dir>
set -uo pipefail
new="$1"; old="$2"; mock="$3"; out="$4"; mkdir -p "$out"
pkg=com.siyuan.giftclaim; svc="$pkg/$pkg.GiftService"
adb wait-for-device
adb shell 'while [ "$(getprop sys.boot_completed)" != "1" ]; do sleep 2; done'
sleep 25
adb root; sleep 5; adb wait-for-device; adb shell id | tee "$out/id.txt"
adb shell locksettings set-disabled true; adb shell svc power stayon true
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS > /dev/null
adb install -r -t "$mock" || exit 1
adb shell pm grant com.siyuan.giftmock android.permission.POST_NOTIFICATIONS 2>/dev/null
dev="$(adb shell getevent -pl | tr -d '\r' | awk '/add device/{d=$NF} /KEY_VOLUMEDOWN/{print d; exit}')"
echo "volume key device: $dev"
log="$out/keys.txt"; : > "$log"
say() { echo "$*" | tee -a "$log"; }
pid() { adb shell pidof $pkg | tr -d '\r' | cut -d' ' -f1; }
history_count() { adb exec-out run-as $pkg cat files/history.json 2>/dev/null | python3 -c 'import json,sys
try: print(len(json.load(sys.stdin)))
except Exception: print(0)'; }
page() { adb shell am start -W -n com.siyuan.giftmock/.MockActivity --es page keys > /dev/null; sleep 3; }
volume() { adb shell settings get system volume_music_speaker | tr -d '\r'; }
key() { adb shell "sendevent $dev 1 $1 1; sendevent $dev 0 0 0; sleep 0.08; sendevent $dev 1 $1 0; sendevent $dev 0 0 0"; }
measure() {   # name; six down and six up, one step each
  local a b c
  adb shell cmd media_session volume --stream 3 --set 9 > /dev/null 2>&1; sleep 5; a="$(volume)"
  adb logcat -c; sleep 1; adb logcat -c
  for _ in 1 2 3 4 5 6; do key 114; sleep 0.5; done; sleep 2.5; b="$(volume)"
  for _ in 1 2 3 4 5 6; do key 115; sleep 0.5; done; sleep 2.5; c="$(volume)"
  say "STATE $1 volume $a $b $c"
  adb logcat -d -s GiftMock | grep -o 'MOCKKEY.*' | tee -a "$log"
}
stutter() {   # name; the process stops answering between press and release
  local a b p; p="$(pid)"
  adb shell cmd media_session volume --stream 3 --set 9 > /dev/null 2>&1; sleep 5; a="$(volume)"
  adb logcat -c; sleep 1; adb logcat -c
  for _ in 1 2 3; do
    adb shell "sendevent $dev 1 114 1; sendevent $dev 0 0 0; kill -STOP $p; sleep 0.08; sendevent $dev 1 114 0; sendevent $dev 0 0 0; sleep 1.2; kill -CONT $p"; sleep 0.6
  done; sleep 2; b="$(volume)"
  say "STATE $1 volume $a $b"
  adb logcat -d -s GiftMock | grep -o 'MOCKKEY.*' | tee -a "$log"
}
power() {     # name; the power key must switch the screen off and on again
  local r=""; for _ in 1 2; do key 116; sleep 2; r="$r $(adb shell dumpsys power | grep -m1 -o 'mWakefulness=[A-Za-z]*' | cut -d= -f2 | tr -d '\r')"; done
  say "POWER $1$r"; adb shell input keyevent KEYCODE_WAKEUP; adb shell wm dismiss-keyguard; sleep 1; page
}
load() {      # name; what the process costs while other apps are used for 40 s
  local p a b; p="$(pid)"; a="$(adb shell cat /proc/$p/stat | awk '{print $14+$15}')"
  adb shell am start -W -a android.settings.SETTINGS > /dev/null
  for _ in $(seq 1 20); do adb shell "input swipe 640 900 640 300 200; input swipe 640 300 640 900 200"; sleep 1; done
  b="$(adb shell cat /proc/$p/stat | awk '{print $14+$15}')"
  say "LOAD $1 cpu_ms $(( (b - a) * 10 )) pss_kb $(adb shell dumpsys meminfo $pkg | grep -m1 -E 'TOTAL( PSS)?:?' | grep -oE '[0-9]+' | head -1) threads $(adb shell ls /proc/$p/task | wc -l)"
  adb shell dumpsys meminfo $pkg > "$out/meminfo-$1.txt"
  page
}
service() {   # name; what the system says about the service
  say "SERVICE $1 $(adb shell dumpsys accessibility | tr -d '\r' | grep -m1 'Service\[' | cut -c1-600)"
}
on() {
  adb shell settings put secure enabled_accessibility_services "$svc"; adb shell settings put secure accessibility_enabled 1; sleep 8
}
version() {   # old|new: all states with the service on
  local v="$1" n
  service "$v-idle"; page; measure "$v-idle"; power "$v-idle"
  adb shell kill -STOP "$(pid)"; sleep 1; measure "$v-frozen"; adb shell kill -CONT "$(pid)"; sleep 2
  stutter "$v-stutter"
  n="$(history_count)"
  adb shell am start -n $pkg/.StartActivity --es only busy > /dev/null; sleep 6; page
  service "$v-working"; measure "$v-working"; power "$v-working"
  say "RUNNING $v before=$n during=$(history_count)"
  for _ in $(seq 1 120); do [[ "$(history_count)" -gt "$n" ]] && break; sleep 1; done
  sleep 4; service "$v-after"; page; measure "$v-after"; load "$v-after"
}

adb install -r -t "$old" || exit 1
adb shell cmd media_session volume --stream 3 --set 8 > /dev/null 2>&1
page; key 114; sleep 1; key 115; sleep 2; measure off
on; version old
echo "== update over the old version, service left on (as on the tablet)"
adb install -r -t "$new" || exit 1; sleep 12
version new
adb shell settings put secure accessibility_enabled 0; adb shell settings delete secure enabled_accessibility_services > /dev/null; sleep 4
page; measure off-again
adb exec-out run-as $pkg cat files/app.log > "$out/app.log" 2>/dev/null
adb shell dumpsys input | grep -i "filter" | head -5 | tee -a "$log"
python3 tools/check-key-run.py "$log"
