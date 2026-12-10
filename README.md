# d3-android-apps

My own basic Android apps, built from scratch in Kotlin and Compose, since the good ones (even on F-Droid) were either missing features I wanted or had a ton I didn't (no shade). They all share one look, **Darkfield**: JetBrains Mono, near-black surfaces and a single accent color, with TUI-inspired decorations.

These are super personalized and some are pretty rough around the edges, but feel free to use them in your projects.

| app | module | what |
| --- | --- | --- |
| Clock | `:app-clock` | alarms, timers, stopwatch, world clock. A `>` prompt parses what you type: `6:30 weekdays gym`, `nap in 20m`, `tea 4m`, etc. |
| Calendar | `:app-calendar` | agenda, quick add by typing (`dinner 18:30 every friday`), reminders, `.ics` import and export, home screen widget |
| Files | `:app-files` | local files plus SFTP and SMB to your own computers over Tailscale, fuzzy search, a trash, file conversions (on the phone: images, audio and video) |
| Photos | `:app-photos` | gallery with editing, and search by what's in the picture (CLIP, offline) |
| Garage | `:app-garage` | talks to a cheap BLE OBD-II dongle: reads and clears engine codes, says what they mean, tracks maintenance and mileage |
| Music | `:app-music` | plays your own folders, laid out how you like. `+` / `−` votes. If `−`, a note box pops up to ask why (mirrored to JSON, so an AI agent can read them and make recommendations), lyric fixes, shuffle exclusions, scrobbling, a widget |

Shared modules:

- `:design`: Darkfield for Compose. Tokens, JetBrains Mono, and the components every app uses.
- `:core`: shared storage (`JsonStore`, device-protected files).

## Build

Needs JDK 21 and the Android SDK (with `ANDROID_HOME` set). Apps target Android 17 (API 37) and run on Android 12 (API 31) and up.

```bash
./gradlew :app-clock:assembleRelease
adb install -r app-clock/build/outputs/apk/release/app-clock-release.apk
```

Swap `app-clock` for any other app. Release builds are minified and signed with your machine's debug key.

Tests are pure logic and don't need a device:

```bash
./gradlew :app-clock:testDebugUnitTest
```

## Notes

- **Tokens.** The design tokens live in `design/tokens/darkfield.json`, and `DarkfieldTokens.kt` is generated from it on every build. On my machine they're synced from my desktop shell's theme first; anywhere else that step is skipped and the committed file is used.
- **Files' remotes** are set in `app-files/.../data/Prefs.kt`: put your own machines and tailnet there. Passwords are kept in the Android Keystore.
- **Clock** rings through `setAlarmClock()` and re-arms after reboots, even before the first unlock. There's no snooze bc I don't use it.

## License

Copyright (C) 2026 D3SPR

[GPL-3.0-or-later](LICENSE): you can use, change and share these apps, as long as anything you distribute built from them is GPL too and comes with its source.

**Additional permission** (GPLv3 section 7): you may link these apps with [junrar](https://github.com/junrar/junrar) and distribute the result, even though junrar's unRAR license isn't GPL-compatible. junrar keeps its own license. JetBrains Mono is under the [SIL Open Font License](design/OFL-JetBrainsMono.txt).
