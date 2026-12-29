# For AI agents

Quiet is a home screen for Android TV and Google TV: Kotlin, Jetpack Compose, no other framework. `install.sh` puts it on a TV
over ADB and turns the stock launcher off, reversibly. Asked to put it on a TV? Read the next section. Asked to change the code?
Start at [Build and test](#build-and-test).

## Set Quiet up for someone

Follow these steps in order. You run the commands; the user does what happens on the TV. A TV is in someone's living room: ask
before you wake it, switch inputs or change its settings.

**1. Ask what you're missing.** Which TV or box it is (Android TV or Google TV, version 9 or newer; Samsung, LG, Roku, Fire TV and
Apple TV won't work, so stop there), and its IP address (on the TV: Settings, *Network & Internet*).

**2. Check the computer.** You need `git`, `bash`, `curl` and `adb`. If `adb` is missing, offer to install it: `brew install
android-platform-tools` on macOS, `sudo apt install adb` on Debian and Ubuntu. On Windows work in WSL. Then:

```sh
git clone https://github.com/yurasmetanka/quiet.git && cd quiet
```

**3. Ask the user to turn on debugging.** You can't do this for them. On the TV: Settings, *Device Preferences* (or *System*),
*About*, press OK on *Build* seven times, go back, open *Developer options*, turn on *USB debugging*.

**4. Show what will happen.** `./install.sh <ip> --dry-run` changes nothing. While it connects, the TV asks *Allow USB debugging?*:
have the user tick *Always allow* and accept. Tell them in plain words which apps will be turned off, and that it can be undone.
If they use one of those apps, remove its line from `BLOAT` in `install.sh`. Go on when they agree.

**5. Install and check.**

```sh
./install.sh <ip>          # safe to run again
./install.sh --status      # must say: Home screen: app.quiet.launcher/.MainActivity
```

Without an Android SDK this downloads the latest release; with one it builds from source. Ask the user to press Home on the
remote and say what they see.

**6. Offer the extras.** Each is optional. They go in `~/.config/quiet/quiet.env`, one `KEY=value` per line; then run `./install.sh`
again.

| The user wants | Put in the file | Where it comes from |
|---|---|---|
| Weather for another place | `CITY` | Ask. Without it Quiet uses the TV's location or time zone |
| Lights, heating and scenes | `HA_URL`, `HA_TOKEN`, and `HA_AREA` or `HA_ENTITIES` | Their Home Assistant. Use its IP address, not a local name |
| Picture, sound, Ambilight, sleep timer (Philips) | `JOINTSPACE_USER`, `JOINTSPACE_PASSWORD` | Home Assistant's Philips TV integration, which pairs with the TV |

Tokens and passwords: ask the user to type them into the file themselves. Never put one in the chat, on a command line, in a
commit or in your output. `./install.sh --status` lists the names that reached the TV, not the values.

**7. Tell them about updates.** The TV asks when there's a new version; they choose *Update now* or *Later*. This works for releases
(`./install.sh --release`, the default without an Android SDK), not for a Quiet built from source.

**8. Tell them how to undo it.** `./install.sh --revert` puts everything back; `--uninstall` also removes Quiet. Don't turn apps
off or on by hand: `install.sh` records what it turned off so it can restore exactly that.

**When it fails**

| Message | What to do |
|---|---|
| `no answer from the TV` | Is the TV on, on the same network, with debugging on? Check the address |
| `unauthorized`, or it waits and gives up | The prompt on the TV wasn't accepted. Run it again with the user at the TV |
| The TV wants a pairing code | *Wireless debugging* on the TV, `adb pair <ip>:<port>` with the code, then `./install.sh <ip>:<port>` |
| `signed with another key` | A release and a self-built Quiet can't replace each other: `./install.sh --uninstall`, then install |
| `Quiet didn't become the home screen` | The maker blocks other home screens. The TV is as it was; say so, don't force it |
| The stock home screen is back | A system update did it. Run `./install.sh` again |

## Build and test

- JDK 21+ and the Android SDK (platform `android-37.1`, build-tools `37.0.0`); set `JAVA_HOME` and `ANDROID_HOME`.
- `./gradlew testDebugUnitTest`: unit tests (Robolectric), and every screen at 1920x1080 in `app/build/outputs/roborazzi/`. Open
  the pictures of the screens you changed. `tools/screenshots.sh` refreshes the README's ones.
- `./gradlew assembleRelease`: the APK the installer ships.
- `tools/test-install.sh` and `shellcheck install.sh tools/*.sh` for the scripts.
- CI runs all of these on every pull request.

## How the code is laid out

- `LauncherModel`: all state, one instance per process. Features fill its StateFlows (`weather`, `continueWatching`,
  `nowPlaying`, ...) and hooks (`playPause`, ...). Background work starts in `start()` and ends in `stop()`; work that may only
  run while the launcher is in front (dim when idle) goes in `resume()` / `pause()`.
- `ui/`: the screens (`HomeScreen`, `AppsScreen`, `ControlsScreen`), shared components, and `Theme.kt` with every colour, size
  and timing. Each screen's focus is a small state class with `onKey(Dpad)`. Keys are handled in plain code, not by Compose's
  focus system, so the D-pad map in DESIGN §3.1 holds exactly. `NavigationTest` covers it.
- `controls/`: one file per Controls category. A builder returns a `Category`, or null to hide it.
- `data/`: one file per feature. `JointSpace.kt` is the client for a Philips TV's own API (digest auth, pinned certificate, one
  request at a time, never polled: the TV's server is fragile). `TvSettings.kt` finds settings in that TV's menu by `context`,
  because node ids differ per model.
- `data/Updates.kt` and `ui/UpdateScreen.kt`: new versions (DESIGN §6.4). Only release builds look for them (`-Pquiet.updates`).
- `Oled.kt`: dim when idle and pixel shift (DESIGN §9).
- `ConfigProvider`: secrets that `install.sh` pushes. Read them with `ConfigProvider.secret(context, "HA_TOKEN")` each time you
  use them, because a re-run replaces them while Quiet runs. If one is missing, the feature hides or says it can't connect.
- `install.sh`: `GRANTS` is where a feature's permissions go, `BLOAT` what gets turned off, `PROTECTED` what never does.
- Units: inside the UI `1.dp` is one design px on a 1920x1080 canvas (`QuietCanvas`), so use the spec's numbers as they are.

## Rules

- No new features unless the owner asks: doing little is the point. Bug fixes and support for more TVs are welcome.
- Be minimal. Use platform APIs and small, well-known libraries. No dependency injection, navigation library or database.
- [docs/DESIGN.md](docs/DESIGN.md) is the spec; the code cites it as "DESIGN §x". Keep the D-pad map (§3.1) and focus rules (§5.4).
- OLED care (§9) is a requirement: true black in Dark, nothing bright and still, never keep the screen awake.
- Animate only what the spec animates.
- Hide what can't work on a TV; don't fake it.
- Never commit secrets or a signing key.
