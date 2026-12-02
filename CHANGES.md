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
# 1.5.0-rc2 — local candidate (versionCode 22)

Adds a Windows no-Gradle build, executed backup/version/provider-parser tests, durable backup/editor
recovery, update signer checks, per-profile custom wallpapers, music progress/action checks,
opt-in provider-backed sports, a separate HTTPS phone remote, local cinematic DreamService/preview
and Control Center profile/timer improvements. See docs/v1.5-rc2-testing.md for setup, scope and gates.
Not tested on the Xiaomi; not a stable release. Existing license and upstream credits are retained.

## 1.5.0-rc3

- Phone remote: TLS key now also allows digest-none and RSA PKCS1 encrypt/decrypt, which Conscrypt may need for the handshake (unverified on the TV) (new key alias; the rc2 key is deleted); pairing a ninth phone drops only the soonest-expiring session; the TV shows the last TLS error to help diagnose browser/handshake failures.
- Repo: line-ending rules (`.gitattributes`) so scripts run on Linux.

## 1.5.0-rc4 (code 24)
- Gear sheets (home and over other apps) reduced to four entries: Edit home screen, Launcher settings, TV settings, Home & permissions. "Customize home screen" now lives only inside Launcher settings.
- Control Center: tapping Wi-Fi or Bluetooth opens an inline list instead of system settings (new `ConnectivityPicker`).
  - Wi-Fi: on/off, nearby networks (needs location permission, granted via local ADB), open networks join via local ADB; secured networks open system Wi-Fi settings.
  - Bluetooth: on/off, paired devices with experimental connect/disconnect (hidden API, falls back to system screen), "Pair new device".
  - Every list ends with "Open system settings".
- Manifest: BLUETOOTH, BLUETOOTH_ADMIN (maxSdk 30), BLUETOOTH_CONNECT.

## 1.5.0 (code 40)
Final release. Source identical to 1.5.0-rc4 apart from the version. Includes everything from rc1-rc4: home edit mode, improved music widget, sports widget, phone remote (HTTPS, off by default), per-profile layouts, advanced Control Center with inline Wi-Fi/Bluetooth lists, cinematic screensaver, and versioned backup/restore without credentials.

## 1.5.1 (code 41)
- All dialogs now use one TV Home theme (dark glass card, rounded, white focus highlight) instead of the stock Android dialog.
- Phone remote: "Pair a phone" starts the remote automatically if it is off; larger QR code, large pairing code, clearer layout.
- Scene/wallpaper shuffle can stay up to 15 minutes (adds 5, 10 and 15 min; labels show minutes).
- More default wallpaper sources to tick: wallpaper, WidescreenWallpaper, ImaginaryLandscapes, ExposurePorn, WaterPorn, LakePorn (added to the existing nine).

## 1.5.2 (code 42)
- Phone remote: port 8443 is used by Google Cast on many Android TVs (bind failed: EADDRINUSE). The remote now tries 8443, 8444, 8445, 18443, 28443 and shows the port it actually got in the pairing address and QR code. Address reuse is enabled.
- Menu label "Pair a phone (2 minutes)" is now "Pair a phone"; the 2-minute validity is shown in the pairing dialog.

## 1.5.3 (code 43)
- Phone remote TLS: Safari reported "couldn't establish a secure connection". The Keystore key now allows every digest (SHA-1/224/256/384/512), RSA PKCS1 and PSS signatures and NONE/PKCS1 encryption padding so Conscrypt can complete the handshake whatever the browser prefers. New key alias, random certificate serial, certificate valid 390 days and renewed automatically when it is about to expire. The cause is unconfirmed until tested on the TV; the last handshake error is shown in the Phone web remote popup title.

## 1.5.4 (code 44)
- Phone remote: 1.5.3 failed on the TV with "InvalidAlgorithmParameterException: Randomized encryption (IND-CPA) required but may be violated by padding scheme: NoPadding". The key spec now sets setRandomizedEncryptionRequired(false), which Android requires for NoPadding.

## 1.5.4 (code 44)
- Phone remote: 1.5.3 failed to create its TLS key (InvalidAlgorithmParameterException: Randomized encryption required but may be violated by NoPadding). The key spec now sets setRandomizedEncryptionRequired(false), which Android requires when NoPadding is allowed.

## 1.5.5 (code 45)
- Phone remote page redesigned in the launcher's style: dark glass cards, large round D-pad with OK, Back/Home/Control row, volume (hold to repeat), music row, searchable app grid, toast messages, connected/not paired status. Returns to the pairing view when the session is revoked.
- Volume up/down/mute and music controls now work without TV Home in front. Arrows, OK, apps and Control Center still need TV Home visible; Home/Back outside the launcher need the accessibility service.

## 1.5.6 (code 46)
- Phone remote app grid shows the real app icons, read from the TV on demand (/icon, authenticated, TV-launcher apps only), with the first letter as fallback.

## 1.6.0-beta1 (code 47)
Phone remote v2: tabs Remote / Pad / Send / Customise. Type on the TV from the phone when a text field is focused; trackpad pointer with tap, long-press and scroll (needs accessibility service off/on once); send photos/videos to show on the TV, add to screensaver library or set as wallpaper; play a video link; edit home screen, launcher settings, wallpaper stay time, subreddits and Reddit interval from the phone. Admin pairing ("Pair a phone as admin") is required for uploads and settings. Keep-alive connections for lower latency.

## 1.6.0-beta2 (code 48)
Fixed all uploads failing (temp file name too short). Trackpad click now clicks the item under the pointer through accessibility (touch gesture is the fallback). Typing box is always shown and also finds a text field when the app does not report focus. Removed "Play a link"; its box is now the typing box.

## 1.6.0-beta3 (code 49)
D-pad, OK and Back from the phone now press real keys system-wide through the local ADB connection (same as a physical remote) and work in any app; falls back to in-app keys if ADB is not paired. Trackpad defaults to Navigate mode (slide = D-pad steps, tap = OK, two-finger tap = Back); Pointer mode kept as optional. Typing box falls back to real key input via ADB for apps with their own keyboard; Enter falls back to the Enter key.

## 1.6.0-beta4 (code 50)
Remote page redesigned after the Apple TV remote: touch surface (swipe = D-pad steps, tap = select, two-finger tap = back) with Arrows and Pointer modes, back/home/play-pause/mute buttons, volume rocker, prev/next, Control, keyboard box, separate Apps tab. Pairing is now remembered: the phone keeps its token across tab closes (localStorage) and the TV keeps paired phones across restarts (stored as hashes); remote sessions last 30 days, admin 7 days. Page shows its version and warns when system-wide keys (ADB) are unavailable.

## 1.6.0-beta5 (code 51)
Tap/OK now still acts as play/pause for the active player when system-wide keys (ADB) are unavailable; the play/pause button falls back to the system media key (works for YouTube). Pointer tap clicks the item under the pointer, else presses OK. The page now really tests ADB (runs a command) and shows why it is off.

## 1.6.0-beta6 (code 52)
Staying paired: the phone mirrors its token in a cookie as well as localStorage; the TV reuses the same port every time (saved) so the address does not change; the remote server also starts whenever the accessibility service connects, so it is back after the app is closed or the TV restarts.

## 1.6.0-beta7 (code 53)
The pair screen now says why it is asking again (no saved login for this address, or the TV no longer recognises the phone).

## 1.6.0-beta8
- Trending picks widget (TMDB): three trending movies or shows, limited to installed streaming apps; OK opens the app. Needs your free TMDB key (Settings > Quick & Home > Trending picks).
- Live TV tile next to the HDMI inputs.
- Home Assistant buttons in Control Center (scripts, scenes, lights, switches; locks and alarms excluded). Token excluded from backups. App now allows plain-HTTP traffic so a LAN Home Assistant address works.
- Screen dimming (Off / Low / Medium / High / Auto) in Settings and the phone remote.

## 1.6.0-beta9
- Assistant tile on the Home shelf (starts the system assistant; toggle in Settings > Quick & Home).
- Button mapper: "Add button" now lists every remote button (Home, Assistant/Mic, Search, Menu, colour keys, media keys and more) and asks which one to map; detect-by-pressing is still there. Home can now be mapped (1x/2x/3x); unmapped Home keeps the existing Home-fix behaviour.

## 1.6.0-beta10
- Backdrop follows the focused app: streaming apps show artwork of a title that service carries (from the cached suggestions), other apps a darkened, desaturated blur of their own banner; slow crossfade. Toggle: Settings > Look & Scenes > Backdrop follows focused app. Not shown in the Scenes look.

## 1.6.0-beta11
- Glass info panel on the home shelf: focused app name, plus title/year/genre of the artwork shown (Continue watching or Trending). Only shown when Continue Watching and the dashboard cards are not using the shelf.
- Focused tiles get a thin white ring.
- Games mode (Settings > Look & Scenes): shows game apps (system "game" category, plus GeForce Now, Steam Link, Xbox cloud), the Inputs card and Settings; hides widgets and Continue Watching; turns dimming off and restores it when switched off. If no games are found it shows all apps.

## 1.6.0-beta12

- Icon packs: Settings > Quick & Home > "Icon pack". Works with standard Nova/ADW/Apex packs; apps the pack does not cover keep their own icon or banner.
- Plex / Immich card: new Home card (Settings > "Plex / Immich card"). Plex shows On Deck; Immich shows random photos. Free, self-hosted, direct to your server; token or key stays out of backups.
- Control Panel tile order: Settings > "Control Panel tile order" moves tiles earlier one step at a time, with Reset.

## 1.6.0-beta13

- Home cards (Settings > "Home cards"): Photo frame (rotating pictures from a folder), Bedtime countdown, Rain outlook (from the cached forecast), Home scenes (Home Assistant scene and script buttons). Each is its own card in the Home editor.
- Bedside clock (Settings > "Bedside clock"): large clock on black with date, temperature, next alarm and bedtime countdown. Any key closes it.

## 1.6.0-beta14

- Startup animation: plays once when the launcher starts from scratch (after boot or after the system stopped it). Ring opens outwards, "TV HOME" word mark fades in with a light sweep, then it fades into Home. No blur or bitmaps, so it is light on the GPU. Settings > Quick settings > "Startup animation" turns it on or off; "Preview startup animation" plays it on demand.

## 1.6.0-beta15

- Canvas Home: the top area of Home becomes a 24 x 12 grid where you place the clock, date and any switched-on widget (weather, trending, photo frame, media server, scenes and so on) anywhere, at any size. App icons below are unchanged. Settings > Quick settings > "Canvas Home (design on phone)" turns it on; "Reset canvas layout" returns to the starting layout.
- Design Home on your phone: Phone web remote (pair as admin) > Customise > Design Home. Drag to move, drag the corner to resize, add or remove widgets, Save to TV.
- New /layout route in the phone web remote (admin only, validated, max 16 widgets).

## 1.6.0-beta16: Couch TV features

Ideas and behaviour taken from Couch TV (https://github.com/Seagey/couch-tv, MIT), written again in TV Home's Java.

- Phone remote, Find tab: search a show or film (the same JustWatch search as the TV's Search panel) and tap an app to open it on the TV.
- Phone remote, Ask: "put on Bluey", "open YouTube", "turn it down". Uses your own API key (Claude, OpenAI or compatible, or a model on a home computer), set on Customise > Assistant (admin) and kept on the TV only. Tools: play, find, open app, volume, keys.
- Kids mode: one profile only opens the apps you tick (Customise > Kids mode, admin). Leaving that profile or opening TV Home settings asks for a 4 to 8 digit PIN (stored as a salted hash). With the accessibility service on, any other app that opens goes straight back to TV Home.
- Smart home page on the phone (Customise > Smart home, admin): lights, switches, fans, scenes and scripts, blinds (open/close), air conditioners (temperature, on/off) and sensor readings. Locks, alarms, garages, gates and doors are never listed.
- Doorbell card: pick a Home Assistant doorbell (event, binary sensor or input boolean) and a camera; when it rings a still of the camera shows at the top right over any app for 30 seconds, refreshed every 2 seconds. Needs the TV Home accessibility service. Stills only.
- Not added: Matter (needs Google's Matter libraries), and Couch TV's support for Samsung, LG, Roku and other TVs (not needed on this TV).
- New preference files `kids_mode`, `assistant_secret` and `ha_home` are not in backups.
- GitHub Actions builds every push and, for a version tag, signs with the owner's key (repository secrets) and publishes the release.
- Updater: a beta or rc install now also sees newer prereleases (newest by version among the last 15 releases; old tags like 1.6.0_beta_13 are ignored). Final installs still only see final releases.

## 1.7.0: Couch TV looks, docks and icons

Everything in 1.6.0-beta16, plus these from Couch TV (https://github.com/Seagey/couch-tv, MIT), written again in Java:

- Themes (Settings, Look): Night scenes, **OLED Cinema** (pitch black, a softly glowing clock, everything nudged a few pixels every three minutes against burn-in), **Loop** (four silent, seamless video loops behind the glass clock: rain on a window, fireplace, ocean at dusk, drifting clouds with the hills in front of the clock) and Classic.
- New scenes you can also mix in Look, Scenes: OLED Cinema, the four loops, and **Bing Picture of the Day** (downloaded at most every 6 hours, nothing added to the APK; Night shows until it arrives).
- Dock style (Settings, Look, Dock): Standard, **Mac-style** (the chosen app grows 1.55x and its neighbours 1.45x, 1.25x and 1.05x in a wave on one line, the rest move aside and the tray grows; the name sits in a bubble above; OK presses the icon in and it hops as the app opens) and **App banners** (each app's wide 16:9 TV banner).
- Icon style for Settings and More apps: Standard, Line, Solid, Two tone, Colour tile, Glass, Playful (Couch TV's icon set, drawn from its SVGs into `assets/iconstyles`). Android icon packs for apps can be picked on the same page.
- Glass app icons: each app icon in light glass on a glass tile, its colours back when focused.
- The loop videos are Couch TV's own (drawn from code, MIT); about 4.8 MB in the APK.
- Not taken: Couch TV's 4K scene copies (TV Home draws scenes at 1080p, so they would only add 20 MB), its AI demo photos and its Australian channel logos.

## 2.6.1: About line and update errors

- **About:** the "Based on" line is replaced by **Developed by pandxsah**. (The Apache 2.0 licence and NOTICE files stay in the repository.)
- **Updates now say why they fail.** Before, a failed install showed nothing, or only "Update download failed". Now the real reason appears on screen and under Settings > System > Updates > Last update problem.
- **Install order:** if TV Home is allowed to install apps, it uses Android's installer first, which reports failures. The ADB route is used if that is not allowed, or as a second try after a failure.

## 2.6: virtual remote for the Button mapper

- **Settings, Remote and smart home, Button mapper, Open virtual remote:** a remote is drawn on the TV. Press any button on your real remote and the settings for it open (what 1, 2 or 3 presses do). Mapped buttons are listed on the right.
- **Exit:** only Back pressed three times leaves the screen. While it is open, existing remaps do not run, so a mapped button can be changed safely.
- Arrow keys, OK, volume and power keep their normal job and cannot be remapped (the screen says so when you press one).
- Buttons the TV hands to the accessibility service (Home, app buttons) need the Button Mapper accessibility service switched on.

## 2.5: shorter Settings

Settings goes from 13 sections to 8. Every row is kept; only its place changed.

- **Look:** scenes and themes, clock, dock and icons, weather and location.
- **Home:** layout (customize Home, Games mode, backdrop), widgets and cards, Canvas Home, apps and Continue Watching.
- **People**, **Remote and smart home** (phone remote, Home Assistant, Button mapper), **Screensaver and clock** (with the Bedside clock), **Control Panel**.
- **System:** Language (opens its own list), permissions and startup, Updates, Backup, restore and reset. ADB and security and CleanYourTV (beta) now open as their own pages.
- **About:** version and credits only.
- **Fixed:** the Updates rows (Automatic updates, Check for updates) were not shown in 2.3 and 2.4. They are back, under System.

## 2.4.1: Continue Watching pictures

- **Continue Watching thumbnails:** when an app (JioHotstar and others) supplies several pictures, TV Home now tries each in turn instead of only the first, which may be unreadable.
- **No more black boxes:** a card with no loadable picture shows the app's icon instead.
- Pictures that cannot be loaded are written to the log (tag `TVHomeArt`, host only) so the cause can be traced.

## 2.4: startup animation removed

- **Removed the TV Home welcome animation** (and its two Settings rows). The TV was slow and stuck while booting; the Home screen now appears straight away.

## 2.3: Couch TV style settings, avatars and dock polish

TV Home's own app (1.7 and everything since), released as 2.3 so it installs over the dropped 2.0.0. New in 2.3:

- **Settings rebuilt on Couch TV's model.** The sidebar is now: Look and scenes, Dock and icons, Widgets, Weather, Apps, People, Remote and smart home, Screensaver and startup, Control Panel, Button mapper, Language, System, About. The old "Quick buttons" page (the "V1.5 features" pile) is gone: each row moved to the section its name belongs in. Updates and Advanced are one page, System, and backup appears once.
- **A short line under each main option** saying what it does (Couch TV's Home settings style).
- **Profile avatars** from Couch TV's set (MIT): eight faces, eight patterns and twelve characters, under the profile menu, Change Avatar. Emoji still work.
- **Dock focus as on Couch TV** (Standard dock): the chosen app grows 1.16x, lifts a little and casts a deep soft shadow, with a slightly thinner ring.
- Not done: 4K wallpapers. TV Home draws at the TV's interface size, 1920x1080 on this TV, so 4K pictures would be scaled straight back down while adding about 20 MB.

## 2.3 base: back to TV Home

TV Home 1.7.0 (TV Home's own app, with the Couch TV looks, docks, icons, find and play, assistant, kids mode and smart home added in 1.6.0-beta16 and 1.7.0), released as 2.3 so it installs over the experimental 2.0.0 (the Couch TV based build, now dropped). Same app id and key, so it updates in place.
