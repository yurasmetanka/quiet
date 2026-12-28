#!/usr/bin/env bash
# Installs Quiet on a real Android TV emulator with install.sh, checks it, compares it with the stock launcher, restarts
# the TV, and reverts. CI runs it on several Android versions (.github/workflows/tv.yml). For emulators, not your TV.
#   tools/test-tv.sh <apk> <out dir>    the emulator is localhost:5555
set -euo pipefail
cd "$(dirname "$0")/.."
APK=$1 OUT=$2; S=localhost:5555; mkdir -p "$OUT"
export HOME; HOME=$(mktemp -d); mkdir -p "$HOME/.config/quiet"   # no config of yours goes to the emulator
echo 'CITY=Oslo' >"$HOME/.config/quiet/quiet.env"
fails=0
sh() { adb -s $S shell "$@" </dev/null | tr -d '\r'; }
note() { echo "$*" | tee -a "$OUT/result.txt"; }
check() { local name=$1; shift; if "$@"; then note "ok   $name"; else note "FAIL $name"; fails=$((fails + 1)); fi; }
home() { sh cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tail -n 1 | cut -d/ -f1; }
front() { grep -qE "ResumedActivity.*$1/" <<<"$(sh dumpsys activity activities)"; }
log() { sh logcat -d -s Quiet QuietContinue AndroidRuntime:E; }
booted() { adb -s $S wait-for-device; until [[ $(sh getprop sys.boot_completed) == 1 ]]; do sleep 2; done; sleep 10; }

adb connect $S >/dev/null; booted
STOCK=$(home)
{ echo "Android $(sh getprop ro.build.version.release) (API $(sh getprop ro.build.version.sdk)), $(sh getprop ro.product.model)"
  echo "stock launcher: $STOCK"
  echo 'home screens:'; sh cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME; } | tee "$OUT/result.txt"
sh input keyevent KEYCODE_HOME; sleep 5; sh screencap -p /sdcard/s.png; adb -s $S pull -q /sdcard/s.png "$OUT/stock.png" >/dev/null || true
{ tools/measure.sh $S || true; } | tee -a "$OUT/result.txt"

{ ./install.sh $S --apk "$APK"; ./install.sh --status; } 2>&1 | tee "$OUT/install.txt"
check 'Quiet is the home screen' [ "$(home)" = app.quiet.launcher ]
sh input keyevent KEYCODE_HOME; sleep 5
check 'Home opens Quiet' front app.quiet.launcher
row='content insert --uri content://android.media.tv/watch_next_program --bind type:i:0 --bind watch_next_type:i:0 --bind title:s:Test --bind last_engagement_time_utc_millis:l:1'
put=$(sh "su 0 $row 2>&1" || true)                                   # before Android 13 only root may add a row for the test
if [[ -n $put ]]; then echo "as root: $put"; put=$(sh "$row 2>&1" || true); fi
sleep 3
if [[ -n $put ]]; then note "skip reads other apps' Watch Next: ADB can't add a row on this image"
else check "reads other apps' Watch Next" grep -qE '[1-9][0-9]* Watch Next rows \(READ_TV_LISTINGS granted\)' <<<"$(log)"; fi
{ tools/measure.sh $S; } | tee -a "$OUT/result.txt"
sh screencap -p /sdcard/s.png; adb -s $S pull /sdcard/s.png "$OUT/quiet.png" >/dev/null
for k in DPAD_DOWN DPAD_DOWN; do sh input keyevent KEYCODE_$k; sleep 1; done
sh screencap -p /sdcard/s.png; adb -s $S pull /sdcard/s.png "$OUT/apps.png" >/dev/null

adb -s $S reboot; sleep 10; adb disconnect $S >/dev/null || true
for _ in $(seq 60); do [[ $(adb connect $S 2>&1) == *connected* ]] && break; sleep 2; done; booted
sh input keyevent KEYCODE_HOME; sleep 5
check 'still the home screen after a restart' front app.quiet.launcher
crashes=$(log | grep -c 'Process: app.quiet.launcher' || true)
check 'no crash' [ "$crashes" = 0 ]
log >"$OUT/log.txt"

./install.sh --revert 2>&1 | tee -a "$OUT/install.txt"
check 'revert gives Home back to the stock launcher' [ "$(home)" = "$STOCK" ]
if ((fails)); then echo "$fails failed"; exit 1; fi
echo 'all passed'
