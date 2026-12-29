#!/usr/bin/env bash
# Tests install.sh without a TV: a fake adb on PATH answers like a Philips 65OLED907/12 (Android TV 11)
# and keeps its state (installed, disabled packages, settings, home app) in files. CI runs this.
#   tools/test-install.sh
set -euo pipefail
cd "$(dirname "$0")/.."
T=$(mktemp -d); trap 'stop_adbd; rm -rf "$T"' EXIT
stop_adbd() { kill "$(cat "$T/adbd" 2>/dev/null)" 2>/dev/null || true; rm -f "$T/adbd"; }   # the fake adb's server
mkdir -p "$T/bin" "$T/sdk"
export FAKE=$T/tv HOME=$T/home ANDROID_HOME=$T/sdk PATH=$T/bin:$PATH WAIT=20
# shellcheck disable=SC2016  # a literal $ and ' on purpose: values must survive quoting untouched
SECRET='s3cr3t-t0ken.with$pecial'\''chars'
STATE=$HOME/.config/quiet/state-FZ1A_2B3C
touch "$T/quiet.apk"

cat >"$T/bin/adb" <<'EOF'
#!/usr/bin/env bash
# Fake adb: one Philips Android TV 11 at 192.168.1.50:5555. Unknown commands fail and land in $FAKE/../unexpected.
# Failures on demand: FLAKY_DISABLE (disables, then the connection drops), REFUSE_DISABLE=<pkg>, FAIL_ENABLE=<pkg>,
# OUTRANKED (the stock launcher wins Home while it's on, as Google's do), STUCK (a protected app wins it after that),
# FAIL_GET, FAIL_PUT, FAIL_WRITE (config), NO_WIFI_OWNERS (networks without creators), ETHERNET (no saved networks).
set -euo pipefail
F=$FAKE
printf '%s\n' "$*" >>"$F/argv"
read -r pid 2>/dev/null <"$F/../adbd" || pid=''
if ! kill -0 "$pid" 2>/dev/null; then                           # no server: start one, like adb. Like adb's, it
  sleep 300 </dev/null >/dev/null 2>&1 & echo $! >"$F/../adbd"   # outlives us, and holds every other fd it gets
fi
[[ $1 != -s ]] || shift 2
pkgs() { cat "$F/packages"; [[ ! -f $F/installed ]] || echo app.quiet.launcher; }
on()   { pkgs | grep -xF "$1" | grep -qvxF -f "$F/disabled"; }
uid()  { pkgs | awk -v p="$1" '$0 == p { print 10000 + NR }'; }
case $1 in
  start-server) exit ;;
  devices) echo 'List of devices attached'
    [[ -f $F/connected ]] || exit 0
    n=$(cat "$F/unauthorized"); echo $((n > 0 ? n - 1 : 0)) >"$F/unauthorized"
    if ((n > 0)); then printf '192.168.1.50:5555\tunauthorized\n'; else printf '192.168.1.50:5555\tdevice\n'; fi
    exit ;;
  connect) [[ -n ${NO_TV:-} ]] || touch "$F/connected"; echo "connected to $2"; exit ;;
  disconnect) rm -f "$F/connected"; exit ;;
  install) [[ $2 == -r && -f $3 ]]
    if [[ -n ${OTHER_KEY:-} ]]; then echo 'Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE: signatures do not match]'; exit 1; fi; touch "$F/installed"; echo Success; exit ;;
  uninstall) rm -f "$F/installed"; echo Success; exit ;;
  shell) shift ;;
esac
eval "set -- $*"                       # parse quotes like the TV's shell does
case "$*" in
  'getprop ro.product.model') echo '2021/22 Philips UHD Android TV' ;;
  'getprop ro.build.version.release') echo 11 ;;
  'getprop ro.serialno') echo 'FZ1A 2B3C' ;;
  'pm list features') echo feature:android.hardware.wifi; [[ -n ${NOT_TV:-} ]] || echo feature:android.software.leanback ;;
  'pm list packages') pkgs | sed 's/^/package:/' ;;
  'pm list packages -e') { pkgs | grep -vxF -f "$F/disabled" || true; } | sed 's/^/package:/' ;;
  'pm list packages -d') { pkgs | grep -xF -f "$F/disabled" || true; } | sed 's/^/package:/' ;;
  'pm list packages -U') pkgs | awk '{ printf "package:%s uid:%d\n", $0, 10000 + NR }' ;;
  'cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME')
    echo 'activities found:'
    for c in com.google.android.tvlauncher/.MainActivity org.droidtv.home/.HomeActivity \
             com.android.tv.settings/.FallbackHome app.quiet.launcher/.MainActivity; do
      if on "${c%%/*}"; then printf '  Activity:\n    priority=0 preferredOrder=0 match=0x108000\n    %s\n' "$c"; fi
    done ;;
  'cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME')
    echo 'priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=true'
    h=$(cat "$F/home" 2>/dev/null || echo com.google.android.tvlauncher/.MainActivity)
    if [[ -n ${OUTRANKED:-} ]] && on com.google.android.tvlauncher; then h=com.google.android.tvlauncher/.MainActivity; fi
    if [[ -n ${STUCK:-} ]]; then h=org.droidtv.home/.HomeActivity; fi
    if on "${h%%/*}"; then echo "$h"; elif on app.quiet.launcher; then echo app.quiet.launcher/.MainActivity
    else echo com.android.tv.settings/.FallbackHome; fi ;;
  'cmd package set-home-activity '*) if on "${4%%/*}"; then echo "$4" >"$F/home"; echo Success; else echo 'Error: Failed to set default home.'; exit 255; fi ;;
  'cmd role add-role-holder android.app.role.HOME app.quiet.launcher') echo "cmd: Can't find service: role"; exit 20 ;;   # Android 9
  'pm disable-user --user 0 '*) if [[ $5 == "${REFUSE_DISABLE:-}" ]]; then echo 'Error: java.lang.SecurityException'; exit 1; fi
    on "$5"; echo "$5" >>"$F/disabled"
    if [[ -n ${FLAKY_DISABLE:-} ]]; then echo 'error: closed' >&2; exit 1; fi; echo "Package $5 new state: disabled-user" ;;
  'pm enable --user 0 '*) if [[ $5 == "${FAIL_ENABLE:-}" ]]; then echo "Error: can't enable $5"; exit 1; fi
    grep -vxF "$5" "$F/disabled" >"$F/d" || true; mv "$F/d" "$F/disabled"; echo "Package $5 new state: enabled" ;;
  'settings get global '*) if [[ -n ${FAIL_GET:-} ]]; then echo 'error: closed' >&2; exit 1; fi
    cat "$F/global.$4" 2>/dev/null || echo null ;;
  'settings put global '*) if [[ -n ${FAIL_PUT:-} ]]; then echo 'error: closed' >&2; exit 1; fi; echo "$5" >"$F/global.$4" ;;
  'settings delete global '*) rm -f "$F/global.$4"; echo 'Deleted 1 rows' ;;
  'settings get secure enabled_input_methods') echo 'com.google.android.leanback.ime/.LeanbackImeService' ;;
  'settings get secure enabled_notification_listeners') cat "$F/listeners" 2>/dev/null || echo null ;;
  'cmd notification allow_listener '*) echo "$4" >>"$F/listeners" ;;
  'pm grant app.quiet.launcher '*) [[ -f $F/installed ]] || { echo "Unknown package: $3"; exit 1; }; echo "$4" >>"$F/grants" ;;
  'appops set app.quiet.launcher REQUEST_INSTALL_PACKAGES allow') [[ -f $F/installed ]] || { echo 'Error: No UID for app.quiet.launcher'; exit 1; }; touch "$F/may-update" ;;
  'dumpsys wifi') echo 'WifiConfigManager - Log Begin ----'; echo ' SSID: "Neighbour" scan result'
    echo 'WifiConfigManager - Configured networks Begin ----'
    if [[ -n ${NO_WIFI_OWNERS:-} ]]; then echo ' ID: 0 SSID: "Home"'
    elif [[ -z ${ETHERNET:-} ]]; then printf '%s\n' \
    ' ID: 0 SSID: "Home" PROVIDER-NAME: null BSSID: null FQDN: null' ' cuid=1000 cname=android.uid.system:1000 luid=1000 lname=android.uid.system:1000' \
    ' ID: 1 SSID: "Promo"' " cuid=$(uid com.zeasn.whalelive) cname=com.zeasn.whalelive luid=1000 lname=android.uid.system:1000" \
    ' ID: 2 SSID: "Music"' " cuid=$(uid com.google.android.youtube.tvmusic) cname=null luid=1000 lname=null"; fi
    echo 'WifiConfigManager - Configured networks End ----' ;;
  'dumpsys power') echo "  mWakefulness=${WAKE:-Asleep}" ;;
  'input keyevent KEYCODE_HOME') [[ ${WAKE:-} == Awake ]] || touch "$F/woken"; touch "$F/home-pressed" ;;
  'dumpsys package app.quiet.launcher') if [[ -f $F/installed ]]; then echo '    versionName=0.1.0'
    sed 's/$/: granted=true/; s/^/        /' "$F/grants" 2>/dev/null || true; else echo 'Unable to find package: app.quiet.launcher'; fi ;;
  'content write --uri content://app.quiet.launcher.config')   # ConfigProvider, simulated
    in=$(cat); [[ -z ${FAIL_WRITE:-} ]] || { echo 'Error while accessing provider:app.quiet.launcher.config' >&2; exit 0; }
    end=$(grep -v '^$' <<<"$in" | tail -n 1); [[ $end =~ ^#push\ ([A-Za-z0-9]+)$ ]] || exit 0
    echo "${BASH_REMATCH[1]}" >"$F/push"; grep -E '^[A-Z][A-Z0-9_]*=.' <<<"$in" >"$F/prefs" || true ;;
  'content call --uri content://app.quiet.launcher.config --method keys')
    if [[ -f $F/installed ]]; then
      echo "Result: Bundle[{keys=$(cut -d= -f1 "$F/prefs" 2>/dev/null | sort | paste -sd' ' -), push=$(cat "$F/push" 2>/dev/null)}]"
    else echo 'Error while accessing provider:app.quiet.launcher.config'; fi ;;
  *) echo "$*" >>"$F/../unexpected"; echo "fake adb: unexpected: $*" >&2; exit 1 ;;
esac
EOF
cat >"$T/bin/curl" <<'EOF'
#!/usr/bin/env bash
# Fake curl for --release: writes an "APK" to -o, unless NO_RELEASE.
[[ -z ${NO_RELEASE:-} ]] || exit 22
printf '%s\n' "${@: -1}" >"$FAKE/downloaded"; echo apk >"$3"
EOF
chmod +x "$T/bin/adb" "$T/bin/curl"
export TMPDIR=$T

fresh_tv() {   # a TV straight from the shop, its address known, and a Home Assistant token
  rm -rf "$FAKE" "$HOME"; mkdir -p "$FAKE" "$HOME/.config/quiet"
  printf '%s\n' android com.android.vending com.android.tv.settings com.google.android.gms \
    com.google.android.tvlauncher com.google.android.tvrecommendations com.google.android.leanback.ime \
    com.google.android.katniss com.google.android.play.games com.google.android.youtube.tvmusic \
    com.google.android.videos com.google.android.youtube.tv android.autoinstalls.config.tpv.device \
    com.zeasn.whalelive com.netflix.ninja org.droidtv.playtv org.droidtv.home >"$FAKE/packages"
  echo com.google.android.videos >"$FAKE/disabled"   # turned off by the user, not by Quiet
  echo 0 >"$FAKE/unauthorized"
  echo 192.168.1.50 >"$HOME/.config/quiet/tv"
  printf '# Home Assistant\nHA_URL=http://192.168.1.2:8123\nHA_TOKEN="%s"\n' "$SECRET" >"$HOME/.config/quiet/ha.env"
}
run() { if ./install.sh "$@" >"$T/out" 2>&1; then rc=0; else rc=$?; fi; }
fails=0
check() {
  local name=$1; shift
  if "$@"; then echo "ok   $name"; else echo "FAIL $name"; sed 's/^/     | /' "$T/out"; fails=$((fails + 1)); fi
}
out()  { grep -qF -- "$1" "$T/out"; }
is()   { [[ $(cat "$1" 2>/dev/null) == "$2" ]]; }
none() { local f; for f; do [ ! -e "$f" ] || return 1; done; }
before() { awk -v a="$1" -v b="$2" 'index($0, a) && !x { x = NR } index($0, b) && !y { y = NR } END { exit !(x && x < y) }' "$FAKE/argv"; }
QUIET=app.quiet.launcher/.MainActivity STOCK=com.google.android.tvlauncher/.MainActivity
OFF=com.google.android.tvlauncher,com.google.android.tvrecommendations,com.google.android.play.games,android.autoinstalls.config.tpv.device
WRITES='^-s [^ ]+ (install|uninstall|shell (pm (disable-user|enable|grant)|settings (put|delete)|cmd (package set-home|notification|role)|input|am|content write))'

echo '# --dry-run changes nothing'
fresh_tv; run --dry-run --apk "$T/quiet.apk"
check 'succeeds' [ $rc = 0 ]
check 'prints the install' out "would run: adb install -r $T/quiet.apk"
check 'prints the home switch' out "would run: adb shell cmd package set-home-activity $QUIET"
check 'prints the disables' out 'would run: adb shell pm disable-user --user 0 com.google.android.tvlauncher'
check 'prints the grant' out 'would run: adb shell cmd notification allow_listener app.quiet.launcher/app.quiet.launcher.media.MediaListener'
check 'prints the location grant' out 'would run: adb shell pm grant app.quiet.launcher android.permission.ACCESS_FINE_LOCATION'
check 'prints the permission grant' out 'would run: adb shell pm grant app.quiet.launcher android.permission.READ_TV_LISTINGS'
check 'sends no change to the TV' bash -c "! grep -qE '$WRITES' '$FAKE/argv'"
check 'writes no state, sends no config' none "$STATE" "$FAKE/prefs"
check 'never prints the token' bash -c "! grep -qF -- \"\$1\" '$T/out'" _ "$SECRET"
check 'says nothing changed' out 'Dry run: nothing was changed.'

echo '# install: waits for authorization, screen on'
fresh_tv; echo 2 >"$FAKE/unauthorized"; WAKE=Awake run --apk "$T/quiet.apk"
check 'succeeds' [ $rc = 0 ]
check 'asks to allow debugging' out "Accept 'Allow USB debugging' on the TV (tick Always allow)"
check 'prints model and OS' out 'TV: 2021/22 Philips UHD Android TV, Android 11'
check 'installs' [ -f "$FAKE/installed" ]
check 'makes Quiet the home screen' is "$FAKE/home" "$QUIET"
check 'turns off the stock launcher and installed bloat only' is "$FAKE/disabled" "$(printf 'com.google.android.videos\n%s' "${OFF//,/$'\n'}")"
check 'keeps protected packages' out 'keep org.droidtv.home (protected)'
check 'keeps a Wi-Fi network owner (by name)' out 'keep com.zeasn.whalelive (owns a saved Wi-Fi network'
check 'keeps a Wi-Fi network owner (by uid)' out 'keep com.google.android.youtube.tvmusic (owns a saved Wi-Fi network'
check 'records on the TV' is "$FAKE/global.quiet_disabled" "$OFF"
check 'records the stock home' is "$FAKE/global.quiet_home" "$STOCK"
check 'records locally' is "$STATE" "$(printf 'home=%s\ndisabled=%s' "$STOCK" "$OFF")"
check 'grants media access' is "$FAKE/listeners" app.quiet.launcher/app.quiet.launcher.media.MediaListener
check 'grants precise location (Wi-Fi name)' grep -qxF android.permission.ACCESS_FINE_LOCATION "$FAKE/grants"
check 'lets Quiet update itself' test -f "$FAKE/may-update"
check 'grants Continue watching' grep -qxF android.permission.READ_TV_LISTINGS "$FAKE/grants"
check 'delivers the config' is "$FAKE/prefs" "$(printf 'HA_URL=http://192.168.1.2:8123\nHA_TOKEN=%s' "$SECRET")"
check 'config and grants before Quiet first shows up' before 'content write' 'set-home-activity'
check '...grants too' before 'allow_listener' 'set-home-activity'
check 'token on no command line' bash -c "! grep -qF -- \"\$1\" '$FAKE/argv'" _ "$SECRET"
check 'never prints the token' bash -c "! grep -qF -- \"\$1\" '$T/out'" _ "$SECRET"
check 'presses Home on a screen that is on' [ -f "$FAKE/home-pressed" ]

echo '# a stock launcher that outranks the chosen home screen, as on most TVs'
fresh_tv; OUTRANKED=1 run --apk "$T/quiet.apk"
check 'succeeds' [ $rc = 0 ]
check 'says why the launcher goes off first' out 'holds on to Home, so it goes off first'
check 'turns off the same apps' is "$FAKE/global.quiet_disabled" "$OFF"
check 'makes Quiet the home screen' is "$FAKE/home" "$QUIET"
OUTRANKED=1 run --revert
check 'revert succeeds' [ $rc = 0 ]
check 'revert restores exactly what was off' is "$FAKE/disabled" com.google.android.videos
fresh_tv; OUTRANKED=1 REFUSE_DISABLE=com.google.android.tvlauncher run --apk "$T/quiet.apk"
check 'fails if the TV refuses to turn it off' [ $rc = 1 ]
check '...and leaves everything on' is "$FAKE/disabled" com.google.android.videos
check '...and says so' out 'nothing was turned off'
fresh_tv; STUCK=1 run --apk "$T/quiet.apk"
check 'fails if a protected app holds Home' [ $rc = 1 ]
check '...and turns nothing off' is "$FAKE/disabled" com.google.android.videos

echo '# again, screen off'
fresh_tv; run --apk "$T/quiet.apk"
rm -f "$FAKE/home-pressed"; run --apk "$T/quiet.apk"
check 'succeeds' [ $rc = 0 ]
check 'turns nothing else off' is "$FAKE/global.quiet_disabled" "$OFF"
check 'keeps the stock home on record' is "$FAKE/global.quiet_home" "$STOCK"
check 'never wakes the TV' none "$FAKE/woken" "$FAKE/home-pressed"

echo '# --status'
run --status
check 'succeeds' [ $rc = 0 ]
check 'shows the version' out 'Quiet: 0.1.0'
check 'shows the home screen' out "Home screen: $QUIET"
check 'shows media access' out 'Media: allowed'
check 'shows Continue watching access' out 'Continue watching: allowed'
check 'shows what is off' out "Turned off by Quiet: $OFF"
check 'shows the config names' out 'Config on the TV: HA_TOKEN HA_URL'

echo '# --revert --dry-run, then --revert'
n=$(wc -l <"$FAKE/argv"); run --revert --dry-run
check 'dry run sends no change to the TV' bash -c "! tail -n +$((n + 1)) '$FAKE/argv' | grep -qE '$WRITES'"
run --revert
check 'succeeds' [ $rc = 0 ]
check 're-enables exactly what Quiet turned off' is "$FAKE/disabled" com.google.android.videos
check 'gives Home back to the stock launcher' is "$FAKE/home" "$STOCK"
check 'clears the records' none "$FAKE/global.quiet_disabled" "$FAKE/global.quiet_home" "$STATE"
check 'leaves Quiet installed' [ -f "$FAKE/installed" ]

echo '# --uninstall from the local record alone (TV record lost)'
fresh_tv; run --apk "$T/quiet.apk"; rm "$FAKE"/global.*; run --uninstall
check 'succeeds' [ $rc = 0 ]
check 're-enables from the local record' is "$FAKE/disabled" com.google.android.videos
check 'gives Home back' is "$FAKE/home" "$STOCK"
check 'uninstalls' [ ! -e "$FAKE/installed" ]

echo '# --revert with no stock home on record'
fresh_tv; run --apk "$T/quiet.apk"; rm "$FAKE/global.quiet_home"; sed -i 's/^home=.*/home=/' "$STATE"; run --revert
check 'succeeds' [ $rc = 0 ]
check 'gives Home to the stock launcher it finds' is "$FAKE/home" "$STOCK"

echo '# a disable that fails half-way is still on record'
fresh_tv; FLAKY_DISABLE=1 run --apk "$T/quiet.apk"
check 'warns' out "couldn't turn off com.google.android.tvlauncher"
check 'records it anyway' is "$FAKE/global.quiet_disabled" "$OFF"
run --revert
check '--revert brings it back' is "$FAKE/disabled" com.google.android.videos

echo '# --uninstall keeps Quiet when the stock launcher cannot come back'
fresh_tv; run --apk "$T/quiet.apk"; FAIL_ENABLE=com.google.android.tvlauncher run --uninstall
check 'keeps Quiet installed' [ -f "$FAKE/installed" ]
check 'says why' out 'not uninstalling Quiet'
check 'keeps what is still off on record' is "$FAKE/global.quiet_disabled" com.google.android.tvlauncher
run --uninstall
check 'and finishes the next time' is "$FAKE/home" "$STOCK"
check 'uninstalls then' none "$FAKE/installed" "$FAKE/global.quiet_disabled"

echo "# stops before changing anything if it can't read the TV's record"
fresh_tv; FAIL_GET=1 run --apk "$T/quiet.apk"
check 'stops' [ $rc != 0 ]
check 'says why' out "can't read the TV's record"
check 'changed nothing' none "$FAKE/installed" "$STATE"

echo '# unknown Wi-Fi network owners: only the stock launcher'
fresh_tv; NO_WIFI_OWNERS=1 run --apk "$T/quiet.apk"
check 'succeeds' [ $rc = 0 ]
check 'says why' out "can't tell which apps own the saved Wi-Fi networks"
check 'turns off only the stock launcher' is "$FAKE/global.quiet_disabled" com.google.android.tvlauncher

echo '# an adb failure half-way explains itself'
fresh_tv; FAIL_PUT=1 run --apk "$T/quiet.apk"
check 'stops' [ $rc != 0 ]
check 'with a message' out 'error: stopped'
check 'local record written first' is "$STATE" "$(printf 'home=%s\ndisabled=' "$STOCK")"

echo '# config: a failed push warns, empty values clear'
fresh_tv; run --apk "$T/quiet.apk"; FAIL_WRITE=1 run --apk "$T/quiet.apk"
check 'a failed push warns, even with the same keys on the TV' out "Quiet didn't take the config"
printf 'HA_TOKEN=\n' >"$HOME/.config/quiet/ha.env"; run --apk "$T/quiet.apk"
check 'empty values clear the TV' is "$FAKE/prefs" ''
check 'without a warning' bash -c "! grep -qF \"didn't take\" '$T/out'"

echo '# a refused disable is not on record'
fresh_tv; REFUSE_DISABLE=com.google.android.play.games run --apk "$T/quiet.apk"
check 'warns' out "couldn't turn off com.google.android.play.games"
check 'leaves it off the record' is "$FAKE/global.quiet_disabled" "${OFF/,com.google.android.play.games/}"

echo '# a TV on Ethernet (no saved networks) is de-bloated too'
fresh_tv; ETHERNET=1 run --apk "$T/quiet.apk"
check 'turns off the bloat' is "$FAKE/global.quiet_disabled" "$(printf '%s,' com.google.android.tvlauncher \
  com.google.android.tvrecommendations com.google.android.play.games com.google.android.youtube.tvmusic \
  android.autoinstalls.config.tpv.device com.zeasn.whalelive | sed 's/,$//')"

echo '# a bad record never reaches the TV shell'
fresh_tv; run --apk "$T/quiet.apk"
echo "$OFF,x;touch $FAKE/pwned" >"$FAKE/global.quiet_disabled"; run --revert
check 'warns' out 'ignoring a bad record entry'
check 'runs nothing from it' none "$FAKE/pwned"
check 'reverts the rest' is "$FAKE/disabled" com.google.android.videos

echo '# refuses what is not an Android TV'
fresh_tv; NOT_TV=1 run --dry-run --apk "$T/quiet.apk"
check 'refuses' [ $rc != 0 ]
check 'says why' out "this isn't an Android TV"
NOT_TV=1 run --dry-run --force --apk "$T/quiet.apk"
check '--force goes ahead' [ $rc = 0 ]

echo '# piped (tee, CI, an agent), it ends: the adb server it starts holds none of its output open'
fresh_tv; stop_adbd
# shellcheck disable=SC2016  # $@ and $0 are the inner bash's
if timeout 20 bash -c 'set -o pipefail; "$@" 2>&1 | cat >"$0"' "$T/out" ./install.sh --apk "$T/quiet.apk"; then rc=0; else rc=$?; fi
check 'ends after Done' [ $rc = 0 ]
check '...having started the server' kill -0 "$(cat "$T/adbd" 2>/dev/null)"
check '...first' before start-server devices
check '...and finished the install' out 'Done: Quiet is the home screen.'

echo '# which TV: the argument, remembered for the next run'
fresh_tv; rm "$HOME/.config/quiet/tv"; run --status
check 'asks when it does not know' out 'which TV?'
run 192.168.1.50 --status
check 'takes the argument' [ $rc = 0 ]
check 'remembers it' is "$HOME/.config/quiet/tv" 192.168.1.50
run --status
check 'and uses it' [ $rc = 0 ]

echo '# without an Android SDK (or with --release): the released APK'
fresh_tv; run
check 'succeeds' [ $rc = 0 ]
check 'downloads it' is "$FAKE/downloaded" https://github.com/yurasmetanka/quiet/releases/latest/download/quiet.apk
check 'installs it' [ -f "$FAKE/installed" ]
fresh_tv; NO_RELEASE=1 run --release
check 'a failed download stops' [ $rc != 0 ]
check '...before touching the TV' none "$FAKE/argv"

echo '# an install signed with another key says what to do'
fresh_tv; OTHER_KEY=1 run --apk "$T/quiet.apk"
check 'stops' [ $rc != 0 ]
check 'says why' out 'signed with another key'

echo '# no TV on the network'
fresh_tv; NO_TV=1 WAIT=1 run --status
check 'gives up' [ $rc != 0 ]
check 'with a clear message' out 'no answer from the TV at 192.168.1.50:5555'

check 'fake adb saw no unexpected command' none "$T/unexpected"
if ((fails)); then echo "$fails failed"; exit 1; fi
echo 'all passed'
