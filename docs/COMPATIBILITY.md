# Compatibility

Quiet is an ordinary Android app plus an installer that uses ADB, so it should run on any Android TV or Google TV device with
Android 9 or newer. This page separates what has been checked from what should work.

**Tried Quiet on your TV?** A [TV report](../../../issues/new?template=tv-report.yml) is the most useful thing you can send.

## What has been checked

| Device | Android | How | Result |
|---|---|---|---|
| Philips 65OLED907/12 (2022) | Android TV 11 | In daily use | Home, Apps, Continue watching, themes and the installer work |
| Google's Android TV image | Android TV 9 | Emulator, by [`tools/test-tv.sh`](../tools/test-tv.sh) | Installing, the Home button, Continue watching access, a restart and undoing all pass |
| Google's Android TV image | Android TV 11 | Emulator, by [`tools/test-tv.sh`](../tools/test-tv.sh) | The same, except Continue watching: this image doesn't let a test add an item. It works on the Philips above, which has the same version |
| Google's Google TV image | Google TV 13 | Emulator, by [`tools/test-tv.sh`](../tools/test-tv.sh) | Installing, the Home button, Continue watching access, a restart and undoing all pass |
| Google's Google TV image | Google TV 14 | Emulator, by [`tools/test-tv.sh`](../tools/test-tv.sh) | Installing, the Home button, Continue watching access, a restart and undoing all pass |
| Google's Google TV image | Google TV 16 | Emulator, by [`tools/test-tv.sh`](../tools/test-tv.sh) | Installing, the Home button, Continue watching access, a restart and undoing all pass |

An emulator has no HDMI inputs, no maker's extras and no streaming apps you're signed in to, so those parts still need a real TV.
CI repeats the emulator checks when the installer changes.

## Which devices

| | Should it work? | Why |
|---|---|---|
| Philips Android TV and Google TV, models up to 2025 | Yes, with the most features | Quiet speaks to the TV's own API for picture, sound, Ambilight and the sleep timer |
| Sony, TCL, Hisense, Xiaomi, Panasonic and others with Google TV | Yes | Everything except the Philips-only rows. Some of these brands also sell TVs with another system: look for *Google TV* on the box |
| Boxes and sticks: Chromecast with Google TV, Google TV Streamer, NVIDIA Shield, Xiaomi TV Stick | Yes | No HDMI inputs, so *Watch from* is hidden |
| Fire TV (Fire OS) | No | Fire OS is based on Android, but Amazon [blocks other home screens](https://www.aftvnews.com/amazon-patches-fire-tv-exploit-that-allows-custom-launchers-disabling-updates-and-more/). Newer sticks run Vega OS, which has no Android apps |
| Philips from 2026 and others with Titan OS | No | [Not Android](https://www.androidauthority.com/philips-google-tv-titan-os-3651035/) |
| Samsung (Tizen), LG (webOS), Hisense VIDAA, Roku, Apple TV | No | Not Android |
| Android TV 8 and older | No | Quiet needs Android 9 (API 28) |

## What each feature relies on

| Feature | Uses | Works where |
|---|---|---|
| Being the home screen | Android's own home-screen setting, plus turning the stock launcher off over ADB. Google's launchers outrank that setting while they're on, so the installer turns them off first | Android TV and Google TV. A maker can block it; the installer then puts everything back and says so |
| Continue watching | Android TV's *Watch Next* list and the `READ_TV_LISTINGS` permission, which the installer grants | The rule that lets Quiet read it is the same in Android's source from 9 to 16. Only apps that publish to *Watch Next* appear |
| Now playing | Media sessions, through notification access that the installer grants | Everywhere |
| Watch from | Android's TV input framework | TVs that list their HDMI inputs there. The row hides when there are none |
| Sound output, Picture mode | The Philips API, or else the TV's settings page | Everywhere |
| Ambilight, Sleep timer | The Philips API | Philips, with a paired user. Hidden elsewhere |
| Wi-Fi name | Location permission, which the installer grants | Everywhere; shows "Connected" if location is off |
| Living room | Home Assistant on your network | Everywhere |
| Updates from the TV | Android's package installer, which the installer script lets Quiet use | Everywhere; Android asks once more before version 12 |

## Adding a brand

Most of Quiet needs nothing. Three places know about brands:

1. **What to turn off.** Add the maker's preinstalled extras to `BLOAT` in [`install.sh`](../install.sh), and anything the TV needs to
   run (tuner, inputs, remote, setup) to `PROTECTED`. The stock launcher itself is found on the TV, so it needs no entry. List a
   TV's packages with `adb shell pm list packages`.
2. **Picture, sound and sleep timer.** `TvSettingsRepository` in
   [`TvSettings.kt`](../app/src/main/kotlin/app/quiet/launcher/data/TvSettings.kt) fills a small map of setting → current value and
   options. Another brand is another class that fills the same map; the rows appear on their own. Sony is the best next candidate:
   its TVs have a [documented local API](https://pro-bravia.sony.net/remote-display-control/rest-api/guide/) with a key you set on the TV.
3. **Switching inputs.** `InputsRepository` uses Android's standard request first. A TV that ignores it needs a fallback, as Philips
   has.

A brand counts as supported once someone has run it on a real TV: post the `./install.sh --status` output and say which rows work.

## Known limits

- The interface is in English.
- System updates can turn the stock launcher back on. Running `./install.sh` again fixes that.
- Quiet draws at 1920x1080 and Android scales it, as most TV apps do.
