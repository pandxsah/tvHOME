# Changes from tvOS Launcher 2.0.6

- Renamed to TV Home; package `com.pandxsah.tvhome` (source moved to `src/com/pandxsah/tvhome`).
- Automatic and manual update checks disabled (they pointed at the original project's releases).
- Build script replaced: `build.sh` uses aapt2 + javac (Java 8) + a lambda desugarer (tools/desugar) + dx at minSdk 26, signed with `tvhome.keystore`.
- Setup/About credit line now reads "Based on tvOS Launcher by techgenius (Apache 2.0)".

## Added in TV Home

- Auto music widget: appears while a chosen music app plays, with previous, play/pause and next buttons (Left/Right to choose, OK to press); choose apps in Settings.
- Removed the Prayer times, Football and Most watched widgets.
- Bing Daily Wallpaper as an online wallpaper source.
- Custom app widgets; hold OK on a widget to remove it.
- Customize home screen hub; Down on the dock opens all apps; extra home-screen focus stop between widgets and the top-right buttons.
- Update check and install re-enabled, pointed at https://github.com/pandxsah/tvHOME/releases (automatic checks off by default).
- On-screen crash report shown at the next launch after a crash.
- Lambda desugarer so the app runs on Android 11 without Gradle/D8; signing key password read from the environment.

## 1.5.0 release candidates (in progress)

- Version now comes from `version.properties` (single source); `tools/check.sh` runs the build checks. Candidates use codes 21-39; final 1.5.0 is reserved at code 40.
- Updater: release candidates sort below the final release (`1.5.0-rc2` < `1.5.0`); a release with no APK now reports an error instead of falling back to a missing file; the downloaded APK must be this app and newer before install.
- Backup v2: allow-listed settings only, no sign-in tokens, pairing tokens or ADB state; validated and checksummed; a snapshot is kept before every restore and rolled back if a write fails. Old v1 files still import through the same filter.
- Profiles: dashboard widgets, scene/look settings and the music widget memory are now per profile (the first profile keeps its existing files).
- Edit home screen: full-screen D-pad editor for dock order, More apps and widgets with explicit Save / Cancel (gear sheet, or Settings > Customize home screen).

Planned: phone remote (HTTPS prototype first), sports widget, screensaver (DreamService), control center additions.
