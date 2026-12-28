#!/usr/bin/env bash
# Measures the home screen that's on now, on a TV or emulator: size on disk, memory while in front, permissions.
#   tools/measure.sh <adb serial>    see: adb devices. Run it before and after installing Quiet to compare.
# Presses Home, waits 20 s, reads; changes no setting. (Opening a launcher any other way can start a second copy of it.)
set -euo pipefail
S=${1:?adb serial, see: adb devices}
sh() { adb -s "$S" shell "$@" </dev/null | tr -d '\r'; }
p=$(sh cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tail -n 1 | cut -d/ -f1)
sh input keyevent KEYCODE_HOME; sleep "${SETTLE:-20}"
printf '%-42s %9s %11s %12s\n' package 'APK, MB' 'memory, MB' permissions
size=$(sh pm path "$p" | sed 's/^package://' | while read -r f; do sh stat -c %s "$f"; done | awk '{ s += $1 } END { printf "%.1f", s / 1048576 }')
mem=$(sh dumpsys meminfo "$p" | awk '/TOTAL PSS:/ { s += $3; n = 1 } /^ *TOTAL +[0-9]/ && !n { t += $2 } END { printf "%.0f", (s ? s : t) / 1024 }')
perms=$(sh dumpsys package "$p" | awk '/requested permissions:/ { on = !n; next } on && /^ *[a-zA-Z0-9_.]+(: .*)?$/ && /\./ { n++; next } { on = 0 } END { print n + 0 }')
printf '%-42s %9s %11s %12s\n' "$p" "$size" "$mem" "$perms"
