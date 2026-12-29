#!/usr/bin/env bash
# Quiet installer: build, install, make Quiet the TV's home screen, turn off the stock launcher and bloat.
#   ./install.sh [TV's IP] [--apk FILE | --release] [--dry-run] [--force]    the IP is remembered for the next runs
#   ./install.sh [TV's IP] --status | --revert | --uninstall
# --release (the default without an Android SDK) downloads the latest released APK; otherwise Quiet is built here.
# --status shows what's on and off, --revert undoes exactly what this script did, --uninstall also removes Quiet.
# No other app is uninstalled: apps are only disabled (pm disable-user), and what was disabled is recorded on the TV
# (settings global quiet_disabled, quiet_home) and in ~/.config/quiet/state-<serial>. --dry-run prints every
# adb command and changes nothing. The KEY=VALUE lines of ~/.config/quiet/*.env go to the app, never printed.
set -euo pipefail
exec 3>&2                                        # --dry-run's listing: never captured with output, never given to adb
stopped() { local rc=$?; [[ -z ${TMP:-} ]] || rm -rf "$TMP"; ((rc == 0)) || [[ -n ${DIED:-} ]] || echo "error: stopped (exit $rc): an adb command failed? ./install.sh --status shows the state" >&2; }
trap stopped EXIT                                # die explains itself; anything else that stops us, here

TV=${TV:-}                                       # the TV's address; also the first argument
REPO=yurasmetanka/quiet                          # GitHub: where --release comes from
WAIT=${WAIT:-120}                                # seconds to wait for "Allow USB debugging" on the TV
PKG=app.quiet.launcher
ACTIVITY=$PKG/.MainActivity
LISTENER=$PKG/$PKG.media.MediaListener           # media sessions
CONFIG=content://$PKG.config                     # ConfigProvider: takes the .env files; only the ADB shell gets in
CONF=$HOME/.config/quiet

# >>> GRANTS: what features need, one `adb shell` command each. Run on every install (idempotent); failures warn.
GRANTS=(
  "cmd notification allow_listener $LISTENER"    # media sessions: mini player, Now playing, play/pause key
  "pm grant $PKG android.permission.ACCESS_FINE_LOCATION"   # Sound & picture › Wi-Fi: the network's name
  "pm grant $PKG android.permission.READ_TV_LISTINGS"   # Continue watching: other apps' Watch Next rows
  "appops set $PKG REQUEST_INSTALL_PACKAGES allow"   # updates from the TV: only after you say yes there
  # "pm grant $PKG android.permission.EXAMPLE"   # runtime permissions other features add go here
)

# Turned off if installed, besides the stock home apps (found on the TV). Add your TV's own bloat here. Philips' promo
# apps (Top Picks, TV Collection, demo mode) are org.droidtv.* and stay protected: they only show inside the stock
# launcher, which Quiet replaces.
BLOAT=(
  com.google.android.tvrecommendations           # stock launcher's rows and channels (and its notification panel)
  com.google.android.play.games                  # Play Games
  com.google.android.youtube.tvmusic             # YouTube Music
  com.google.android.videos                      # Play Movies & TV (closed down)
  android.autoinstalls.config.tpv.device         # Play auto-installs of TP Vision's partner apps
  com.zeasn.whalelive                            # Whale TV: ad-supported channels
)

# Never turned off, whatever the lists above say: checked before every disable.
# Also kept, found on the TV: apps that own a saved Wi-Fi network (Android would forget it) and enabled keyboards.
PROTECTED=(
  'org\.droidtv\..*'                             # Philips TV core: tuner, sources, Ambilight, JointSpace, factory menu
  'com\.(mediatek|mstar|realtek|tpvision)\..*'   # SoC TV services, TP Vision service apps
  'android' 'com\.android\..*'                   # Android core, TV settings, providers, Play Store (com.android.vending)
  'com\.google\.android\.(gms|gsf)(\..*)?'       # Google Play services
  'com\.google\.android\.tv\..*'                 # Android TV system: remote service and pairing, settings, stubs
  'com\.google\.android\.(webview|trichromelibrary|leanback\.ime|inputmethod\..*)'   # WebView, keyboards
  'com\.google\.android\.(katniss|apps\.mediashell|tungsten\.setupwraith|tvsetup)'   # voice, Chromecast, setup
  'com\.google\.android\.(packageinstaller|permissioncontroller|ext\..*|modulemetadata|networkstack.*)'
  'app\.quiet\.launcher'
)
PROTECTED_RE="^($(IFS='|'; echo "${PROTECTED[*]}"))\$"

say()   { printf '%s\n' "$*"; }
warn()  { printf 'warning: %s\n' "$*" >&2; }
die()   { printf 'error: %s\n' "$*" >&2; DIED=1; exit 1; }
show()  { [[ -z $DRY ]] || printf '  %s adb %s\n' "$1" "${*:2}" >&3; }
adb_()  { "$ADB" "$@" 3>&-; }   # every adb call: a server it starts outlives us and would hold fd 3 (our output) open
q()     { show '$' "$@"; adb_ -s "$SERIAL" "$@" </dev/null | tr -d '\r'; }         # reads: run in --dry-run too
w()     { show 'would run:' "$@"; [[ -n $DRY ]] || adb_ -s "$SERIAL" "$@" </dev/null | tr -d '\r'; }    # changes
sq()    { printf "'%s'" "${1//\'/\'\\\'\'}"; }                                    # quote for the TV's shell
has()   { [[ ,$1, == *,"$2",* ]]; }                                             # csv list contains
pkgs()  { q shell pm list packages "$@" | sed 's/^package://'; }
comps() { sed -n 's#^[[:space:]]*\([A-Za-z0-9_.]*/[A-Za-z0-9_.$]*\)[[:space:]]*$#\1#p'; }
holders()  { q shell cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME | comps; }
home_now() { q shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | comps | tail -n 1; }
tv_get()   { local v; v=$(q shell settings get global "$1") || return 1; [[ $v == null ]] && v=; printf '%s' "$v"; }
stock()    { [[ $1 == */* && $1 != "$PKG/"* && $1 != android/* && $1 != *FallbackHome ]]; }   # a real other home

build() {
  if [[ -n $APK ]]; then return; fi
  if [[ -n $RELEASE || ! -d $ANDROID_HOME/platforms ]]; then download; return; fi
  APK=app/build/outputs/apk/release/app-release.apk
  if [[ -n $DRY ]]; then say "  would run: ./gradlew assembleRelease" >&3; return; fi
  [[ ( -n ${JAVA_HOME:-} && -x $JAVA_HOME/bin/java ) ]] || command -v java >/dev/null ||
    die "no JDK: install JDK 21+ and set JAVA_HOME, or use --release"
  say "Building Quiet..."
  ./gradlew --quiet assembleRelease || die "the build failed (see above)"
}

download() {
  local url=https://github.com/$REPO/releases/latest/download/quiet.apk
  APK=quiet.apk
  if [[ -n $DRY ]]; then say "  would download $url" >&3; return; fi
  say "Downloading the latest release..."
  TMP=$(mktemp -d); APK=$TMP/quiet.apk
  curl -fsSL -o "$APK" "$url" || die "can't download $url: use --apk FILE, or install the Android SDK to build it here"
}

connect() {
  [[ -n $TV || ! -f $CONF/tv ]] || TV=$(<"$CONF/tv")
  [[ -n $TV ]] || die "which TV? ./install.sh <its IP address> (on the TV: Settings, Network & Internet, your network)"
  SERIAL=$TV; [[ $SERIAL == *:* ]] || SERIAL=$TV:5555
  local state told='' last=-99 deadline=$((SECONDS + WAIT))
  show '$' start-server   # detached: it outlives us, so it must hold none of our output open (a pipe would never end)
  adb_ start-server </dev/null >/dev/null 2>&1 || die "adb can't start its server: '$ADB start-server' says why"
  while :; do
    show '$' devices; state=$(adb_ devices | tr -d '\r' | awk -v s="$SERIAL" '$1 == s { print $2 }')
    case $state in
      device) [[ -n $DRY ]] || { mkdir -p "$CONF"; printf '%s\n' "$TV" >"$CONF/tv"; }; return ;;
      unauthorized) [[ -n $told ]] || say "Accept 'Allow USB debugging' on the TV (tick Always allow)"; told=1 ;;
      *) if ((SECONDS - last >= 10)); then   # not connected, or offline: (re)connect, at most every 10 s
           show '$' connect "$SERIAL"; last=$SECONDS
           adb_ disconnect "$SERIAL" >/dev/null 2>&1 || true; adb_ connect "$SERIAL" >/dev/null 2>&1 || true
           continue
         fi ;;
    esac
    ((SECONDS < deadline)) || die "no answer from the TV at $SERIAL (${state:-not connected}): is it on, with USB debugging on? See README, Install."
    sleep 2
  done
}

check_tv() {
  local model os sn feats
  model=$(q shell getprop ro.product.model) os=$(q shell getprop ro.build.version.release)
  sn=$(q shell getprop ro.serialno); sn=${sn:-$SERIAL}; STATE=$CONF/state-${sn//[^A-Za-z0-9._-]/_}
  say "TV: $model, Android $os ($SERIAL)"
  feats=$(q shell pm list features)
  [[ $feats == *feature:android.software.leanback* ]] && return
  [[ $MODE != install || -n $FORCE ]] || die "this isn't an Android TV (no leanback feature); --force installs anyway"
  warn "this isn't an Android TV (no leanback feature)"
}

load_state() {   # what earlier runs turned off: the TV's record and the local one together (losing one is worse)
  local file='' p ps=()
  DISABLED=$(tv_get quiet_disabled) || die "can't read the TV's record of what Quiet turned off"
  ORIG_HOME=$(tv_get quiet_home) || die "can't read the TV's record of its stock home screen"; SAVED_HOME=$ORIG_HOME
  [[ ! -f $STATE ]] || file=$(<"$STATE")
  IFS=, read -ra ps <<<"$DISABLED,$(sed -n 's/^disabled=//p' <<<"$file")"; DISABLED=''
  for p in ${ps[@]+"${ps[@]}"}; do   # only package names ever reach the TV's shell
    if [[ ! $p =~ ^[A-Za-z0-9_.]+$ ]]; then [[ -z $p ]] || warn "ignoring a bad record entry: $p"
    elif ! has "$DISABLED" "$p"; then DISABLED=${DISABLED:+$DISABLED,}$p; fi
  done
  [[ -n $ORIG_HOME ]] || ORIG_HOME=$(sed -n 's/^home=//p' <<<"$file")
  [[ $ORIG_HOME =~ ^([A-Za-z0-9_.]+/[A-Za-z0-9_.$]+)?$ ]] || { warn "ignoring a bad stock home record"; ORIG_HOME=''; }
}

save_state() {   # the local record first: it can't fail half-way
  if [[ -n $DRY ]]; then say "  would write $STATE" >&3
  else mkdir -p "$CONF"; printf 'home=%s\ndisabled=%s\n' "$ORIG_HOME" "$DISABLED" >"$STATE"; fi
  if [[ -n $ORIG_HOME && $ORIG_HOME != "$SAVED_HOME" ]]; then
    w shell settings put global quiet_home "$(sq "$ORIG_HOME")" >/dev/null; SAVED_HOME=$ORIG_HOME
  fi
  if [[ -n $DISABLED ]]; then w shell settings put global quiet_disabled "$DISABLED" >/dev/null
  else w shell settings delete global quiet_disabled >/dev/null; fi
}

install_app() {
  local out
  say "Installing $APK"
  out=$(w install -r "$APK" 2>&1) || true
  if [[ $out == *UPDATE_INCOMPATIBLE* ]]; then
    die "the Quiet on this TV was signed with another key (a release and a build of your own differ): ./install.sh --uninstall, then install again"
  fi
  [[ -n $DRY || $out == *Success* ]] || die "adb install failed: $out"
}

find_keep() {   # apps that must stay on, found on the TV: KEEP; and OWNERS, if it could tell who owns the Wi-Fi networks
  local uids
  KEEP=$(q shell dumpsys wifi | sed -n '/Configured networks Begin/,/Configured networks End/p') || KEEP=''
  OWNERS=; [[ -z $KEEP || ( $KEEP != *cuid=* && $KEEP == *SSID* ) ]] || OWNERS=1
  uids=$(grep -oE '(cuid|luid|creatorUid|lastUpdateUid)=[0-9]{5,}' <<<"$KEEP" | cut -d= -f2 | sort -u | paste -sd'|' -) || true
  KEEP=$(grep -oE '(cname|lname|creatorName|lastUpdateName)=[A-Za-z0-9_.]+' <<<"$KEEP" | cut -d= -f2) || true
  [[ -z $uids ]] || KEEP+=$'\n'$(pkgs -U | sed -nE "s/^([^ ]+) uid:($uids)\$/\1/p")
  KEEP+=$'\n'$(q shell settings get secure enabled_input_methods | tr ':' '\n' | cut -d/ -f1)
}

turn_off() {   # one app that's on, unless it must stay. It worked if the app is in DISABLED after
  local p=$1 out
  if [[ $p =~ $PROTECTED_RE ]]; then say "  keep $p (protected)"; return; fi
  if grep -qxF "$p" <<<"$KEEP"; then say "  keep $p (owns a saved Wi-Fi network, or is a keyboard)"; return; fi
  has "$DISABLED" "$p" || DISABLED=${DISABLED:+$DISABLED,}$p
  save_state                                  # on record before it happens, so --revert can't miss it
  out=$(w shell pm disable-user --user 0 "$p" 2>&1) || true
  if [[ -n $DRY || $out == *disabled-user* ]]; then say "  off: $p"; return; fi
  warn "couldn't turn off $p: $out"
  if grep -qxF "$p" <<<"$(pkgs -e)"; then forget "$p"; fi   # still on (refused, not cut off): not Quiet's to turn back on
}

forget() { DISABLED=$(tr , '\n' <<<"$DISABLED" | grep -vxF "$1" | paste -sd, -) || true; save_state; }

is_home() { [[ -n $DRY || $(home_now) == "$PKG/"* ]]; }

make_home() {
  local now p out offs=''
  now=$(home_now)   # the stock home, remembered once for --revert (later runs find Quiet here)
  if [[ -z $ORIG_HOME ]] && stock "$now"; then ORIG_HOME=$now; fi
  save_state
  out=$(w shell cmd package set-home-activity "$ACTIVITY" 2>&1) || true
  is_home || out+=$(w shell cmd role add-role-holder android.app.role.HOME "$PKG" 2>&1) || true
  # Google's launchers outrank every other home screen, chosen or not, for as long as they're on: those go off first.
  is_home || say "The stock launcher holds on to Home, so it goes off first:"
  until is_home; do
    now=$(home_now); p=${now%%/*}
    if stock "$now" && ! has "$offs" "$p"; then turn_off "$p"; fi
    if has "$offs" "$p" || ! has "$DISABLED" "$p"; then
      for p in ${offs//,/ }; do   # no luck: leave the TV as it was
        if [[ $(w shell pm enable --user 0 "$p" 2>&1) == *"new state: enabled"* ]]; then forget "$p"
        else warn "couldn't turn $p back on: ./install.sh --revert tries again"; fi
      done
      die "Quiet didn't become the home screen ($out); $([[ -n $DISABLED ]] && echo "still off: $DISABLED" || echo 'nothing was turned off')"
    fi
    offs+=${offs:+,}$p
    out=$(w shell cmd package set-home-activity "$ACTIVITY" 2>&1) || true
  done
  say "Home screen: Quiet"
}

debloat() {   # the stock home apps and BLOAT, if installed and on, unless protected
  local installed enabled cands p seen=",$PKG"
  installed=$(pkgs) enabled=$(pkgs -e)
  cands=$(holders | cut -d/ -f1) || die "can't list the TV's home screen apps"
  if [[ -n $OWNERS ]]; then cands+=$'\n'$(printf '%s\n' "${BLOAT[@]}")
  else warn "can't tell which apps own the saved Wi-Fi networks, so only the stock launcher is turned off"; fi
  say "Turning off the stock launcher and bloat:"
  while IFS= read -r p; do
    if [[ -z $p ]] || has "$seen" "$p"; then continue; fi; seen+=",$p"
    grep -qxF "$p" <<<"$installed" || continue
    if [[ ! $p =~ $PROTECTED_RE ]] && ! grep -qxF "$p" <<<"$KEEP" && ! grep -qxF "$p" <<<"$enabled"; then continue; fi   # already off
    turn_off "$p"
  done <<<"$cands"
  is_home || die "Quiet isn't the home screen any more; ./install.sh --revert undoes this run"
}

grants() {
  local g out
  for g in ${GRANTS[@]+"${GRANTS[@]}"}; do
    if ! out=$(w shell "$g" 2>&1) || [[ $out == *rror* || $out == *xception* ]]; then warn "grant failed: $g: $out"; fi
  done
}

push_config() {   # *.env -> ConfigProvider (private prefs on the TV), through adb's stdin: on no command line
  local f line k v files='' keys='' lines='' id=$RANDOM$RANDOM i
  for f in "$CONF"/*.env; do
    [[ -f $f ]] || continue; files=1
    while IFS= read -r line || [[ -n $line ]]; do
      [[ $line =~ ^[[:space:]]*(export[[:space:]]+)?([A-Z][A-Z0-9_]*)=(.*)$ ]] || continue
      k=${BASH_REMATCH[2]} v=${BASH_REMATCH[3]%$'\r'}
      if [[ $v == \"*\" || $v == \'*\' ]]; then v=${v:1:${#v}-2}; fi
      [[ -z $v ]] || { lines+="$k=$v"$'\n'; keys+=" $k"; }
    done <"$f"
  done
  [[ -n $files ]] || return 0   # no files: the TV keeps what it has
  say "Config for Quiet:${keys:- none (clears it)}"
  if [[ -n $DRY ]]; then show 'would run:' shell content write --uri "$CONFIG" "< (the lines, never shown)"; return; fi
  printf '%s#push %s\n' "$lines" "$id" | adb_ -s "$SERIAL" shell content write --uri "$CONFIG" >/dev/null 2>&1 || true
  for i in 1 2 3; do   # the app stores them a moment after the pipe closes; the id says it was this push
    if [[ $(config) =~ push=${id}[^A-Za-z0-9] ]]; then return; fi; sleep "$i"
  done
  warn "Quiet didn't take the config; run ./install.sh again"
}

config() { q shell content call --uri "$CONFIG" --method keys 2>&1 || true; }   # "Result: Bundle[{keys=A B, push=id}]"

press_home() {   # only when the screen is on: never wake the TV
  if [[ $(q shell dumpsys power) == *mWakefulness=Awake* ]]; then w shell input keyevent KEYCODE_HOME >/dev/null
  else say "The screen is off, so Home isn't pressed."; fi
}

status() {
  local v c d p ps=()
  d=$(q shell dumpsys package "$PKG")
  v=$(awk -F= '/^ *versionName=/ && !v { v = $2 } END { print v }' <<<"$d")
  say "Quiet: ${v:-not installed}"
  say "Home screen: $(home_now)"
  if [[ $(q shell settings get secure enabled_notification_listeners) == *"$LISTENER"* ]]; then say "Media: allowed"
  else say "Media: not allowed (run ./install.sh)"; fi
  if [[ $d == *"READ_TV_LISTINGS: granted=true"* ]]; then say "Continue watching: allowed"
  else say "Continue watching: not allowed (run ./install.sh)"; fi
  say "Stock home: ${ORIG_HOME:-not recorded}"
  c=$(sed -n 's/.*keys=\([A-Z0-9_ ]*\).*/\1/p' <<<"$(config)"); say "Config on the TV: ${c:-none}"
  say "Turned off by Quiet: ${DISABLED:-nothing}"
  d=$(pkgs -d); IFS=, read -ra ps <<<"$DISABLED"
  for p in ${ps[@]+"${ps[@]}"}; do grep -qxF "$p" <<<"$d" || warn "$p is on again"; done
}

revert() {
  local p h out left='' back='' ps=()
  IFS=, read -ra ps <<<"$DISABLED"
  for p in ${ps[@]+"${ps[@]}"}; do
    out=$(w shell pm enable --user 0 "$p" 2>&1) || true
    if [[ -n $DRY || $out == *"new state: enabled"* || $out == *"nknown package"* ]]; then say "  on: $p"
    else warn "couldn't turn $p back on: $out"; left=${left:+$left,}$p; fi
  done
  if [[ -z $ORIG_HOME ]]; then   # not recorded: the first stock home app that's back
    while IFS= read -r h; do if stock "$h"; then ORIG_HOME=$h; break; fi; done <<<"$(holders)"
  fi
  if [[ -z $ORIG_HOME ]]; then warn "no stock home screen found: the TV will ask which launcher to use"
  elif w shell cmd package set-home-activity "$(sq "$ORIG_HOME")" >/dev/null &&
       { [[ -n $DRY ]] || [[ $(home_now) == "${ORIG_HOME%%/*}/"* ]]; }; then say "Home screen: $ORIG_HOME"; back=1
  else warn "couldn't make $ORIG_HOME the home screen again"; fi
  if [[ -n $UNINSTALL && ( -n $left || -z $back ) ]]; then warn "not uninstalling Quiet: the TV would have no home screen"
  elif [[ -n $UNINSTALL ]]; then out=$(w uninstall "$PKG" 2>&1) || warn "uninstall failed: $out"; fi
  DISABLED=$left
  if [[ -n $left ]]; then save_state; warn "still off: $left (run --revert again)"; else
    w shell settings delete global quiet_disabled >/dev/null; w shell settings delete global quiet_home >/dev/null
    [[ -n $DRY ]] || rm -f "$STATE"
  fi
  press_home
}

MODE=install APK='' RELEASE='' FORCE='' DRY='' UNINSTALL=''
while (($#)); do
  case $1 in
    --apk) APK=${2:?--apk needs a file}; shift ;;
    --release) RELEASE=1 ;;
    --force) FORCE=1 ;;
    --dry-run) DRY=1 ;;
    --status) MODE=status ;;
    --revert) MODE=revert ;;
    --uninstall) MODE=revert UNINSTALL=1 ;;
    -h|--help) sed -n '2,9s/^# \{0,1\}//p' "$0"; exit 0 ;;
    -*) die "unknown option $1 (see --help)" ;;
    *) TV=$1 ;;
  esac
  shift
done
if [[ -n $APK ]]; then [[ -f $APK ]] || die "no such APK: $APK"; APK=$(cd "$(dirname "$APK")" && pwd)/$(basename "$APK"); fi
cd "$(dirname "$0")"
[[ -n ${JAVA_HOME:-} || ! -d $HOME/tools/jdk ]] || export JAVA_HOME=$HOME/tools/jdk
ANDROID_HOME=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}   # else where Android Studio puts it (Linux, macOS), or ~/tools
for d in "$HOME/Android/Sdk" "$HOME/Library/Android/sdk" "$HOME/tools/android-sdk"; do
  [[ -n $ANDROID_HOME || ! -d $d ]] || ANDROID_HOME=$d
done
export ANDROID_HOME
ADB=$ANDROID_HOME/platform-tools/adb
[[ -x $ADB ]] || ADB=$(command -v adb) || die "no adb: install Android's platform-tools (https://developer.android.com/tools/releases/platform-tools)"

[[ $MODE != install ]] || build
connect; check_tv; load_state
case $MODE in
  status) status ;;
  revert) revert ;;
  install)
    install_app; grants; push_config   # before Quiet first shows up (turning off the stock home starts it)
    find_keep; make_home; debloat; press_home
    if [[ -n $DRY ]]; then say "Dry run: nothing was changed."
    else say "Done: Quiet is the home screen.${DISABLED:+ Off: $DISABLED.} Undo everything with ./install.sh --revert"; fi ;;
esac
