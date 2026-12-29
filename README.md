<p align="center"><img src="docs/banner.svg" width="320" alt="Quiet"></p>

<p align="center">A calm home screen for Android TV and Google TV.<br>No ads, no recommendations. Just your apps, on true black.</p>

![Home: a large clock, the weather, favourite apps by name and what you were watching](docs/screenshots/dark-home.png)

Your TV's own home screen is mostly there to sell you something to watch. Quiet replaces it with the few things you turn the
TV on for: your apps, the show you were halfway through, and what's playing. It's all text, made to be read from the sofa and
driven with five buttons. One command installs it, and one command puts everything back.

## What it does

Quiet is three screens. Press ↑ or ↓ to move between them.

**Home** has the clock, the weather, your favourite apps, *Continue watching* from all your streaming apps in one row, and
a small player for whatever is on. Hold OK on a favourite to move it.

**Apps** lists everything on the TV, A to Z. Hold OK to add an app to Home.

![Apps: every app by name in columns, a dot next to those on Home](docs/screenshots/dark-apps.png)

**Controls** has the things you'd otherwise dig through menus for:

- **Sound & picture**: sound output, picture mode, sleep timer, and turning the screen off while music plays
- **Watch from**: your HDMI inputs by name, with which ones are on
- **Living room**: lights, heating and scenes from Home Assistant
- **Now playing**: what's on, with previous, pause and next
- **Appearance**: light, dark or automatic by sunset

![Controls: living room lights, a lamp, the heater and scenes](docs/screenshots/dark-controls-living-room-slider.png)

**It looks after OLED panels.** The dark theme is true black, so those pixels are off. The picture dims after 2 idle minutes and
shifts by a few pixels every few minutes. The light theme is a soft paper colour instead of white. Quiet never keeps the TV awake.

| Light | Colour from what's on (optional) |
|---|---|
| ![Home in the light theme](docs/screenshots/light-home.png) | ![Home with a soft red glow under Netflix](docs/screenshots/dark-colour-home.png) |

The pictures come straight from the code. What they show as playing is made up.

## Quiet and the stock launcher

On a real TV, a Philips 65OLED907 with Android TV 11, signed in and in normal use:

| | Quiet | Stock launcher |
|---|---|---|
| Memory, a minute after opening | **44 MB** | 112 MB |
| Storage, with its data | **7 MB** | 51 MB |
| Permissions it asks for | **10** | 24 |
| Ads and recommendations | none | yes |

The stock launcher is two apps, the home screen and the one that fetches its recommendations, counted together here (except for
permissions, which are the home screen's). Google TV's launcher is bigger again: a 43 MB app on Google TV 14, against
Quiet's 1.9 MB. To compare on your own TV, run
[`tools/measure.sh`](tools/measure.sh) before and after installing.

What you give up: the search bar and the recommendation rows on the home screen. Voice search, casting, the Play Store and the
TV's settings all stay on.

## Will it work on my TV?

It needs **Android TV or Google TV, version 9 or newer**: many TVs from Philips, Sony, TCL, Hisense and Xiaomi, and boxes such
as Chromecast with Google TV and NVIDIA Shield. It doesn't work on Samsung (Tizen), LG (webOS), Roku, Apple TV, Titan OS or
Fire TV.

| | Philips Android TV | Other Android TV and Google TV |
|---|---|---|
| Home, Apps, weather, themes, OLED care | ✓ | ✓ |
| Continue watching, Now playing, Living room | ✓ | ✓ |
| Watch from (HDMI inputs) | ✓ | TVs yes, hidden on boxes |
| Sound output, picture mode | changed in Quiet | open the TV's own settings page |
| Ambilight, sleep timer | ✓ | hidden |

So far it's used every day on one TV, a Philips 65OLED907, and passes its checks on emulated Android TV 9 and 11 and Google TV 13,
14 and 16. [COMPATIBILITY.md](docs/COMPATIBILITY.md) says what has been
checked and how, and what it takes to support another brand. If you try it on yours, please send a
[TV report](../../issues/new?template=tv-report.yml).

## Install

**Let an AI agent do it.** Paste this into Claude Code, Codex, Cursor or another agent that can run commands on your computer:

> Set up Quiet on my TV. Follow the steps in https://github.com/yurasmetanka/quiet/blob/main/AGENTS.md, show me what will be
> turned off before you change anything, and tell me what I need to do on the TV.

**Or do it yourself.** You need a computer on the same network with `adb` (part of Android's
[platform-tools](https://developer.android.com/tools/releases/platform-tools)) and bash. macOS and Linux have bash; on Windows
use WSL.

**1. On the TV,** open Settings, then *Device Preferences* (or *System*), then *About*. Press OK on *Build* seven times. Go back,
open *Developer options* and turn on *USB debugging*. Note the TV's IP address under *Network & Internet*.

**2. On the computer:**

```sh
git clone https://github.com/yurasmetanka/quiet.git && cd quiet
./install.sh 192.168.1.50 --dry-run    # your TV's address; shows what would happen, changes nothing
./install.sh 192.168.1.50              # install
```

**3. On the TV,** accept *Allow USB debugging* (tick *Always allow*). Quiet opens when the installer is done.

The installer downloads the latest release, or builds Quiet from source if you have the Android SDK. It makes Quiet the home
screen, then turns off the stock launcher and a short list of preinstalled extras: recommendation rows, Play Games, YouTube
Music, Play Movies and a few more. The list is `BLOAT` at the top of [`install.sh`](install.sh); edit it if you use one of them.

### Update

When there's a new version, the TV asks: *Update now* or *Later*. Later keeps it in *Controls*, under *Update*. Your favourites and
settings stay. Before Android 12, Android asks you to confirm once more.

Version 1.0.0 can't do this yet, so update it from the computer once: `git pull && ./install.sh --release`. The same goes for a
Quiet you built yourself, which never looks for updates. If it was signed with your own key, `./install.sh --uninstall` comes first.

### Undo

```sh
./install.sh --revert       # the stock launcher and every app it turned off are back
./install.sh --uninstall    # the same, and Quiet is removed
./install.sh --status       # what's on and what's off
```

Apps are only disabled, never deleted, and the installer records each one so it can restore exactly those. It never touches
the TV's tuner and inputs, settings, Play Store, keyboards, remote, casting or the app that owns your Wi-Fi network.

## Set up the extras

All optional. Put settings in a file on your computer and run `./install.sh` again. They go to the TV over ADB, and only Quiet
can read them there. A line is `KEY=value`; comments go on their own line.

```sh
# ~/.config/quiet/quiet.env

# Weather for this city. Without it, Quiet uses the TV's location or its time zone.
CITY=Kraków

# Living room: your Home Assistant, and a long-lived token from your profile's Security page
HA_URL=http://192.168.1.2:8123
HA_TOKEN=...

# Philips TVs: picture mode, sound output, Ambilight and sleep timer without leaving Quiet
JOINTSPACE_USER=...
JOINTSPACE_PASSWORD=...
```

<details>
<summary><b>Living room: choosing what it shows</b></summary>

Quiet shows the lights, switches, heating and scenes of the Home Assistant area called "Living room" (or "Lounge", "Salon",
"Pokój dzienny"). If there's no such area, it shows the whole house. To choose yourself, add one of these:

```sh
# another area
HA_AREA=Bedroom
# or exactly these, in this order; a temperature sensor goes in the line under the title
HA_ENTITIES=light.tv_left,light.tv_right,climate.heater,scene.movie_night,sensor.salon_temperature
```

Only an administrator's token can read areas. A token from an ordinary user is safer to keep on a TV; it works with `HA_ENTITIES`.
Use an IP address in `HA_URL`, because many TVs can't look up local names. Quiet asks Home Assistant only while Living room is
on screen.
</details>

<details>
<summary><b>Philips TVs: getting the user and password</b></summary>

Philips Android TVs have their own API on the local network and give out a user and password when you pair with them. Home
Assistant's Philips TV integration does that pairing, and its saved entry holds both values. Without them, *Sound output* and
*Picture mode* open the TV's settings pages, and *Ambilight* and *Sleep timer* are hidden.

After a factory reset the TV has a new certificate: run `./install.sh` again so Quiet trusts it.
</details>

## If something goes wrong

- **`no answer from the TV`**: check that it's on, that USB debugging is on, and the address. Some TVs turn debugging off
  after an update.
- **Google TV asks for a pairing code**: turn on *Wireless debugging*, run `adb pair <ip>:<port>` with the code on screen, then
  `./install.sh <ip>:<port>` with the port shown under *Wireless debugging*.
- **The stock home screen came back**, for example after a system update: run `./install.sh` again.
- **Play Protect asks about the app**: choose *Install anyway*.
- **Anything else**: `adb logcat -s Quiet QuietContinue` shows what Quiet says, without tokens or passwords.

## Privacy

Quiet has no account, analytics or ads. It talks to [Open-Meteo](https://open-meteo.com) for the weather (your approximate
coordinates or city name), and to your own Home Assistant and TV if you set them up. With *Colour from what's on* turned on, it
also loads the artwork of the item you're on, from the address the app gave Android. Once a day it asks GitHub whether there's a
new version, sending nothing about you or the TV beyond what any request shows (its IP address). That's all.

## For developers and agents

```sh
./gradlew testDebugUnitTest    # tests, and a picture of every screen: no TV or emulator needed
./gradlew assembleRelease      # the APK
```

Quiet isn't getting new features: doing little is the whole point. Bug fixes are welcome, and so is getting it to work on more
TVs. [CONTRIBUTING.md](CONTRIBUTING.md) has the setup and everyday commands, [docs/DESIGN.md](docs/DESIGN.md) the design.

**AI agents:** start with [AGENTS.md](AGENTS.md). It has the steps for setting Quiet up on someone's TV, and how the code is laid out.

## Licence

[MIT](LICENSE). The font is [Manrope](licenses/Manrope-OFL.txt), under the SIL Open Font License. Weather data by
[Open-Meteo](https://open-meteo.com) (CC BY 4.0). App and film names in the pictures belong to their owners; Quiet isn't
affiliated with them.
