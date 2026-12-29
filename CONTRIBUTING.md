# Contributing

**Quiet isn't getting new features.** Doing little is the whole point, so please don't be offended when a feature request is
closed. You're welcome to fork it and make it yours.

**Bug fixes are very welcome**, and so is making what's already here work on more TVs. For a bug, open an issue with your TV's
model, what you did, what happened, and the output of `./install.sh --status`. For a small fix, just send a pull request.

## Set up

You need JDK 21+ and the Android SDK (platform `android-37.1`, build-tools `37.0.0`). Android Studio installs both; so do
the [command-line tools](https://developer.android.com/studio#command-line-tools-only):

```sh
sdkmanager "platform-tools" "platforms;android-37.1" "build-tools;37.0.0"
export JAVA_HOME=/path/to/jdk ANDROID_HOME=/path/to/android-sdk
```

## Everyday commands

| | |
|---|---|
| `./gradlew testDebugUnitTest` | Every test, plus a picture of every screen in `app/build/outputs/roborazzi/`. No TV or emulator needed. |
| `./gradlew testDebugUnitTest --tests '*NavigationTest*'` | One test class |
| `tools/screenshots.sh` | Renders the screens and refreshes the README's pictures |
| `tools/test-install.sh` | Tests `install.sh` against a fake TV |
| `shellcheck install.sh tools/*.sh` | CI runs this too |
| `./gradlew assembleRelease` | The APK, in `app/build/outputs/apk/release/` |
| `./install.sh --dry-run` | What the installer would do to your TV, without doing it |
| `adb logcat -s Quiet QuietContinue` | What the app says on the TV (never tokens or passwords) |

## Sending a fix

- Keep to [the design spec](docs/DESIGN.md), and add a test that fails without your fix.
- If you touch a key, keep the D-pad map (DESIGN §3.1) and add a `NavigationTest` case.
- If the fix can be seen, put before and after pictures in the pull request.
- Add a library only if it replaces more code than it brings.
- If something can't work on a TV, hide it there.

How the code is laid out is in [AGENTS.md](AGENTS.md). Got it running on another TV? Send a
[TV report](../../issues/new?template=tv-report.yml); [COMPATIBILITY.md](docs/COMPATIBILITY.md) says what's known so far.

## Signing

Builds are signed with your computer's Android debug key, which is fine for your own TV. To use your own key, write
`~/.config/quiet/signing.properties` with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`. Android
updates an app in place only when the key is the same, so going from a release to your own build takes an uninstall first.

## Releasing

For the maintainer. The repository needs three secrets, set once: `SIGNING_KEY` (the `.jks` file in base64), `SIGNING_PASSWORD`
and `SIGNING_ALIAS`. Always sign with the same key, and never commit it: TVs only take updates signed with the key they know.

1. Raise `version` in `app/build.gradle.kts` and merge that. The version code follows from it.
2. `git tag v1.2.3 && git push origin v1.2.3`, with the same number.

The *release* workflow tests, builds, signs and publishes `quiet.apk`. To try it without publishing, run it by hand from the
Actions tab. Every TV with Quiet offers the new release within a day of being used, so try the APK on a TV first.
