# The launcher

[Back to the README](../README.md)

A native home screen for Android TV and Google TV, in plain Java, built for TVs with 1 GB of RAM. This
page has the details the README leaves out: settings, languages, remote keys and building it yourself.
Every key a theme can set is in [`themes/README.md`](../themes/README.md#keys), and the opt-in switches
with their screenshots are in [`docs/switches.md`](switches.md). What the app does over the network has
its own pages: [advertising](advertising.md), and [its own updates and the usage report](updates.md).

The official app, whether downloaded from [ownyourtv.com/install](https://ownyourtv.com/install/) or made as a
[verified rebuild](building.md#reproducing-and-verifying-a-published-release), is `com.ownyourtv.launcher`.
Any other build from this repository is a community build, `com.ownyourtv.launcher.community`. The commands
on this page use the community id; if your TV runs the official app, use its id instead.

## Which TVs

The **TV** needs Android 8.0 (API 26) or newer: `minSdk` is a compile-time floor in
[`launcher/app/build.gradle`](../launcher/app/build.gradle), and the install script asks the TV for
`ro.build.version.sdk` before it builds, so an older set is told both numbers instead of failing at
`pm install` (see [Troubleshooting](TROUBLESHOOTING.md) for what is left on such a set).

## Build it yourself

It needs a full JDK, 17 through 22, and Android SDK platform 34. On macOS: `brew install openjdk@17 android-commandlinetools`
and `sdkmanager "platforms;android-34" "build-tools;34.0.0"`. On Linux the install script finds
`~/Android/Sdk` and the `java` on your PATH. What the build makes, and what it fetches, is in
[`docs/building.md`](building.md).

## Configure

[`config.xml`](../launcher/app/src/main/res/values/config.xml) sets:

- the dock order, hidden apps and the Live TV package;
- columns (tiles shrink from 5 up) and rows under the dock;
- an optional VPN app for the network pill;
- `reduced_motion`, for TVs whose GPU cannot keep up.

Themes set the same keys plus a background colour and a wallpaper.

## Launcher settings and the default home

Click **Settings** for the TV's own settings. Hold OK on it for its menu:

- **Launcher settings**. With `launcher_settings_button` a click opens those instead, and the menu
  leaves the row out.
- **Native settings**, where the TV ships a settings app of its own beside Android's - Xiaomi China,
  TCL/FFALCON and Fire OS are in `settings_fallback_components` - because that app holds pages
  Android's has no row for, such as Xiaomi's Account & Security with the ADB switch.
- **Module cards**, with `module_cards`.
- **Edit dock**, with `dock_row`.
- **Reorder apps**: OK picks an app up, the arrows move it, Back places it, and Back again finishes.
  With `tile_menu` (on by default), holding OK on a tile offers **Move**, which picks that app up straight away.
  The same menu has **App info**, and **Remove from Home** while the [app library](app-library.md) is on
  (`app_library`, off by default). With `tile_menu` off, holding OK opens the app's App info page.
- **Restart…** while `HomeKeyService` runs, which opens the system power menu (a launcher may not
  restart the TV itself).

The launcher's own page has these rows, top to bottom:

- **Home layout**: **Clean** (the default) or **Rich**, a 4:1 sponsored banner across the screen and
  a "Your applications" heading above the dock. While there is no banner, the big app
  name shows above the heading. Rich has its own **Apps per row** and **Rows below dock**: the same two rows below
  edit Rich's choices while Rich is chosen and Clean's while Clean is, so a trip through Rich leaves Clean's choices
  as they were. Rich's default is six apps per row and no rows below the dock. The rest of Rich's layout is fixed:
  a dock row, no single row, no app library, no cinematic shelf, no race or game-day panel. Follow theme and a theme push leave this choice as it is.
  - While ads are on, the ad has one fixed size per template, whatever **Apps per row** and **Rows below dock**
    say: Clean's 16:9 tile is 736×414 px at 1080p, and Rich's 4:1 banner always spans the full width, 1596×399 px.
    The dock sits under the ad, and the rows below it that do not fit go below the fold and scroll in on Down, so
    with the ad on, a higher **Rows below dock** shows little more at once; that is intended, not a fault. The dock
    row always stays whole on screen, and the ad is made smaller only where the screen cannot hold both.
- **Advertising** appears in builds that support ads. Choose **Off**, **Light**, **Balanced** or **Increased**.
  [Ads](advertising.md) stay off until you choose a level that shows ads, confirm you're at least 18 and
  accept the [Viewer Terms](https://my.ownyourtv.com/terms). Choose **Off** at any time to stop ads and keep
  your earnings. Changing themes leaves this choice alone.
- **Earnings** appears here and at the top of Home after you set up the TV for earnings. You can check your
  balances, see the withdrawal minimum and change the ad level, even with ads off. Anyone using the TV can
  see your balances. To withdraw, you need an account. Choose **Connect an account** and use the QR code
  or short code on your phone. Your email may briefly appear on the TV. **Disconnect this TV** leaves
  your other TVs connected.
- **Recovery code** lets you recover guest earnings. Keep it private and save it somewhere safe. Without
  it, you can lose access to guest earnings if you clear app data, uninstall OwnYourTV or reset your TV.
  Once you connect an account, your earnings stay with that account and you no longer need a recovery code.
- **Set up as Home**: makes OwnYourTV the TV's home screen from the TV itself, with no computer
  ([on-tv-setup.md](install/on-tv-setup.md)); it also takes an unfinished setup up where it stopped. After a
  finished setup the row reads **Put the TV's home screen back** (USB debugging has to be on, and the TV asks
  "Allow USB debugging?" once more). Use it before you clear OwnYourTV's data or uninstall it: the record it works
  from is kept with the app. Hidden when OwnYourTV is Home and was not made so by this setup.
- **Software update** (only in a build with a platform address): shows the installed version. A press
  checks at once and, when a newer version is offered, downloads and installs it on the spot (Android may ask to
  confirm it); OwnYourTV then starts again as the new version. Otherwise the row says that it is up to date, or that
  it could not check. The app's updates in the background go on as before
  ([updates.md](updates.md)).
- **Reorder apps**, only with `launcher_settings_button`, the same as the menu's.
- **Apps per row** 4, 5, 6 or 7; **Rows below dock** 0 to 3, how many rows of tiles stay visible under the
  dock band; **Dock band opacity** 100%, 70%, 50% or 30%. The last two only do anything while the dock is
  its own row (`dock_row`, on by default).
- **Clock**: **System** follows the TV's 12- or 24-hour setting; **12-hour** or **24-hour** sets the launcher's
  clocks (Home and the clock screensaver) to that, whatever the TV uses (`clock_format` in a theme).
- **Wallpaper**: one picture from the theme's collection (or its `wallpaper.jpg`), **None**, or **Theme
  default**. A pick holds that picture and stops the rotation until you choose Theme default, press
  Follow theme, or push the theme again.
- **Animations** on or off, and **Advanced effects** (tile lift, icon zoom and smooth ambient-colour
  transitions; they may use more memory) once animations are on.
- **Open on start**, only with `open_on_start_choice`: Off, or an app that opens instead of Home the first
  time Home comes up after the TV starts. Once per boot, so Home and Back still reach the launcher.
- **Follow theme (reset on-TV choices)**, which clears every choice above. Pushing or resetting a theme
  clears them too. (Home layout and Advertising stay as they are. Rich's own Apps per row and Rows
  below dock go back to six and none on Follow theme, but a theme push leaves them, as a theme has no key for
  them.)
- **Choose default home** opens Android's home picker, and **TV system settings** the TV's own settings
  page.

**Change the default home:** Launcher settings and the optional Default-home tile
(`show_home_settings_shortcut`) open Android's home picker. Choose the original launcher to stop using
OwnYourTV as Home, or OwnYourTV to return. The original launcher must be enabled. If **Set up as Home**
switched it off, use **Put the TV's home screen back** first; if it was switched off from a computer, follow
[Restoring your TV](restore.md) first. Some TVs provide no home picker.

## Languages

English, German, Danish, Spanish, Latin American Spanish, Catalan, French, Russian, Serbian (Latin), Polish, Czech, Italian, Portuguese,
Turkish, Arabic, Hebrew, Simplified Chinese, Traditional Chinese (Taiwan), Thai, Finnish, Vietnamese,
Bangla, Indonesian, Norwegian Bokmål, Swedish, Dutch, Uzbek (Latin), Ukrainian, Korean and Asturian. The launcher follows the TV's language. Android 13+ can set it for the launcher
alone: `tools/tv.py 'cmd locale set-app-locales com.ownyourtv.launcher.community --locales ca'`.

Hebrew mirrors the layout:

- menu buttons on the left, date and clock on the right with the greeting above;
- dock and app rows starting on the right, with matching remote navigation;
- the input selector's icons and labels on the right;
- dates with the month prefix ב (for example, 19 באוקטובר).

| ![Hebrew Home: the buttons on the left, the greeting, clock and date on the right](hebrew-home.png) | ![Dock and grid: both rows start on the right](hebrew-apps.png) |
|---|---|
| ![The Inputs menu: source names and icons on the right, what is not connected on the left](hebrew-inputs.png) | ![The Clock screensaver, the date under the time, right of centre](hebrew-screensaver.png) |

The Clock screensaver right-aligns its date and time. Russian covers every screen, including race
weekends, festival greetings and the Shamsi date. Other languages keep their original layouts.

## Module cards

Any TV app can declare its own tile (label, caption, glow). The launcher asks you once per app, keeps it
hidden by default, and remembers the answer for that app's signing key and card name. Hold OK on Settings
and choose Module cards to change your mind. How to make one: [`docs/modules.md`](modules.md); the
contract: [`docs/specs/card.md`](specs/card.md).

## Your own photos as the background

A theme can rotate a folder of pictures behind Home, with no rebuild. You bring the pictures, and you decide whether
you have the right to show them.

1. **Start a theme folder.** Copy a theme you like from [`themes/`](../themes/README.md), for example `themes/aurora`,
   into a new folder such as `mytheme/`, or start with an empty `config.json`. Keep the folder outside this checkout,
   so that your photos are never committed.
2. **Prepare the photos.** A bright 12 MP photo is heavy for a 1 to 2 GB TV and drowns the clock and tiles.
   `tools/wallpaper_prep.py` centre-crops to 16:9, saves 1280×720 JPEGs under 300 KB, and darkens the picture
   itself, so `wallpaper_dim` can stay at 0. HEIC phone photos work. Your originals are never touched.

   ```bash
   python3 -m pip install -r tools/requirements-photos.txt
   python3 tools/wallpaper_prep.py ~/Pictures/trip mytheme/wallpapers
   ```

   Options: `--brightness 0.25` (0.1 to 1.0), `--gradient 0.6` (extra black toward the dock), `--size 1280x720`,
   `--max-kb 300`.
3. **Set the rotation** in `mytheme/config.json`:

   ```json
   { "wallpaper": true, "wallpaper_rotation_minutes": 1, "wallpaper_order": "shuffle", "wallpaper_dim": 0 }
   ```

   | Key | Notes |
   |---|---|
   | `wallpaper_rotation_minutes` | Whole minutes, 0 to 1440. **1 is the fastest.** `0` means no rotation, and a fraction such as `0.25` is read as `0`, which stops it. |
   | `wallpaper_order` | `shuffle` never shows the same picture twice in a row; `sequential` follows the file names. |
   | `wallpaper_dim` | Black overlay in percent. Leave at 0 when the pictures are already darkened. |
   | `dock_glass`, `dock_opacity` | A frosted-glass dock band (30 to 100%) so the picture shows behind the tiles. |

4. **Push it to the TV** (this restarts Home once, and keeps the Home-key helper working). The script finds the
   OwnYourTV on the TV by itself, the official app or your own build:

   ```bash
   TV_HOST=192.168.1.50 tools/theme.sh mytheme     # Windows: tools\theme.ps1 -TvHost 192.168.1.50 mytheme
   ```

   On the TV, **Launcher settings → Wallpaper** holds one picture, **None**, or **Theme default**, which
   rotates again.
5. **Take it off** with `tools/theme.sh --reset`.

There is no rotation faster than a minute. The Clock screensaver shows the pictures only when the theme sets
`clock_wallpaper`. Without a `wallpapers/` folder the theme still works, and Home shows its `wallpaper.jpg` or its
plain colour. A picture is decoded into memory while Home shows it: about 4 MB at 1080p in the default 16-bit colour,
8 MB with `wallpaper_true_color`, so keep the pictures small on a 1 GB TV. The rest is in
[`themes/README.md`](../themes/README.md#wallpapers).

## Clock screensaver

A thin clock and the date. They move to a new spot every minute, so that nothing burns in.

Pick "Clock" in the TV's screensaver settings, or over ADB:

```bash
tools/tv.py 'settings put secure screensaver_components com.ownyourtv.launcher.community/com.gathin.tvhome.ClockDream; settings put secure screensaver_enabled 1'
```

## Sponsored screensaver

In a build with ads and `-PoytvAdScreensaver=true`, the advertising levels Balanced and Increased include a
sponsored screensaver: full-screen still pictures, each marked "Sponsored", over the Clock screensaver, which
shows whenever there is no ad. The viewer chooses nothing else; the level turns it on and off.

- The launcher makes it the TV's chosen screensaver and sets the TV's start delay to 5 minutes (Balanced) or 3
  (Increased). At Light or Off, and on a TV without an owner, it puts the TV's former screensaver and delay
  back. The TV's sleep timer is not touched.
- It needs the `WRITE_SECURE_SETTINGS` permission, which every install attempts to grant. Without it, on a TV where
  OwnYourTV is not the Home, or on a TV whose own screensaver is switched off, there is no sponsored
  screensaver and nothing else changes.
- Android starts it, as any screensaver: not over a screen an app keeps on (a playing video). While sound
  plays it shows the clock. Any key ends it.

## Remote keys

- An optional accessibility service keeps the remote's **Input** button working on Google TV
  (`INPUT_KEY_SERVICE=1` at install).
- It can bring back other buttons only the stock launcher answered, such as the **YouTube** button
  (`app_keys` and `input_key_keycodes`, in config.xml or a theme; `HOME_KEY_SERVICE=1` reads `app_keys` too).
- A `hold:` prefix on an `app_keys` entry gives that button a second app: a normal press opens the
  unprefixed app, holding for half a second opens the hold one (by keycode or `hold:scan:...`). An entry can
  name an activity (`package/.Activity`) instead of the app's launcher entry.
  A `front:` prefix sets what a tap opens while that button's own app is already in front (`HomeKeyService`
  only).
- In place of an app, an `app_keys` entry can name an action: `back`, `home`, `recents`, `mute`, `sleep`
  (standby, Android 9 and later), `screensaver`, `settings`, `wifi`, `library` (Home with the App library
  open, for a remote's Apps button; needs `app_library`) or `ignore` (the button does nothing), so a spare
  colour button can mute the TV or, held, put it in standby.
- `HOME_KEY_SERVICE=1` also fixes sticks whose Home key sends ALL_APPS, and opens Settings from the remote's
  **gear** button, even one Android does not map (scancodes or keycodes in config.xml).
- With `settings_key_panel` the gear opens a [small quick settings panel](quick-settings-panel.jpg)
  over Home or any app: TV settings, Display, Network, Apps and Launcher settings.

The full `app_keys` format is in the [`themes/README.md` keys table](../themes/README.md#keys).

## Navigation and artwork

Up and Down move one row. The top buttons never fall through to tiles, and Down from them returns to the
dock tile you came from. The last focused app is remembered, and installing or removing an app refreshes
the tiles while Home is open. App banners load at xhdpi or better, so low-density TV UIs do not downsample
them before the focus zoom.
