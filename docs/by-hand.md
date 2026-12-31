# Building and installing it yourself

[Back to the README](../README.md)

This page is for developers. It covers building the launcher from this repo, installing it on a TV from a
computer, cleaning the TV with the scripts in [`tools/`](../tools/), and undoing all of it.

**If you only want to use OwnYourTV, install the official app from [ownyourtv.com/install](https://ownyourtv.com/install/).**

- **An ordinary build is a community build**, application id `com.ownyourtv.launcher.community`, even when the source
  is unchanged. By default it has neither an ad server nor a platform configured: advertising is disabled, and it
  makes no ad, update or usage requests. It is not eligible for revenue sharing, and a newer version comes only from
  building again.
- **The official app is `com.ownyourtv.launcher`.** You can also make it yourself: a
  [verified rebuild](building.md#reproducing-and-verifying-a-published-release) of a published release is the same
  file as the download, with the same eligibility for advertising, earnings and automatic updates.
- **To Android the two are different apps**, so both can be on one TV, each with its own settings. A command that
  names one leaves the other as it is: read the id in a command before you run it.
- **Home's full name** is the id, a slash and `com.gathin.tvhome.MainActivity`. For a community build that is
  `com.ownyourtv.launcher.community/com.gathin.tvhome.MainActivity`. The short form `<id>/.MainActivity` does not
  resolve, because the code's Java package is not the application id ([FORK.md](../FORK.md) says why).

[building.md](building.md) describes the build itself and the
[build types and their signing](building.md#build-types-and-signing).

## How it works

Android TVs have the same debug bridge as Android phones. Switch on USB debugging in the TV's
developer options ([the steps](install/typed-commands.md#before-you-start-on-the-tv)), allow your computer once,
and the rest is standard Android tooling:

| Step | What happens |
|---|---|
| **Record** | Before it changes anything, `tools/disable.sh` writes down the state of every package in the list, which app owned Home and the animation scales. |
| **Disable** | The manufacturer's telemetry, ad services, content rows and preloaded junk, with `pm disable-user`. Nothing is uninstalled, so a restore script can undo every step. |
| **Install** | The launcher you built, made the default home screen. |

**No root, no cable, and nothing is uninstalled.** You can switch the disabled apps on again and put the TV's own home
screen back. The steps depend on how OwnYourTV was installed, and on whether a clean-up list was applied before or
after it became Home: [Restoring your TV](restore.md) has them for each route.

What came preinstalled differs by brand. [`examples/`](../examples/README.md) holds lists per TV model, from the
community of the project this one is based on. Read a list before you apply it. For a TV with no list, `tools/match.py` and
`tools/privacy.py` below help you write one.

## Doing it by hand

You need these first:

| You need | For |
|---|---|
| **A TV with Android 8.0 (API 26) or newer** | The launcher. That is the `minSdk` in [`launcher/app/build.gradle`](../launcher/app/build.gradle); what is left on an older set is in [`docs/TROUBLESHOOTING.md`](TROUBLESHOOTING.md). |
| **A current Python 3 release**, one that [still receives updates](https://devguide.python.org/versions/) | The tools. The venv command below installs what they import. |
| **JDK 17 through 22** (a full JDK, including `jlink`) and **Android SDK platform 34** with **build-tools 34.0.0 or any newer 34.x** | Building the launcher. JDK 23 and newer stops Gradle 8.9. Platform 34 is the one the build reads; a newer platform does not replace it. On macOS, when none of these is installed: `brew install openjdk@17 android-commandlinetools`, then `sdkmanager "platforms;android-34" "build-tools;34.0.0"`. On Linux the install script looks in `~/Android/Sdk` and for `java` on your PATH. |

Two kinds of TV need a word first:

- **Fire TV:** only the clean-up half works, since Fire OS does not hand Home to another launcher. On the 2015
  Fire TV Box (Fire OS 5) even that half fails: every `pm` route is refused
  ([Troubleshooting](TROUBLESHOOTING.md#working-on-the-tv)).
- **Samsung (Tizen), LG (webOS), Roku and other systems that are not Android:** nothing here works on them. They
  have no ADB these tools can reach. [What one Samsung set answered](devices/samsung-tizen.md) shows why.

`tools/tv.py` talks to network ADB on port 5555. If that port stays closed and the TV offers
Wireless debugging with a pairing code (the Chromecast with Google TV and the Google TV Streamer
do), pair it once with the stock `adb`. Then either run `adb tcpip 5555` to open the port, which
usually lasts only until the TV reboots, or keep it closed: point `TV_ADB_BINARY` at that same
`adb` and `TV_HOST` at the port the Wireless debugging screen shows, and the tools reach the TV
through the paired connection with nothing listening on 5555
([tools/native-adb.md](../tools/native-adb.md)). [Troubleshooting](TROUBLESHOOTING.md#connecting)
has both, with the pairing steps.

Run these from the repo's folder:

```bash
python3 -m venv tools/venv && tools/venv/bin/pip install -r tools/requirements.txt
export TV_HOST=192.168.1.50                                   # your TV's IP address

tools/venv/bin/python -I tools/tv.py --probe                 # model, Android version, firmware
tools/venv/bin/python -I tools/tv.py 'pm list packages'      # one shell command on the TV
tools/disable.sh examples/xiaomi-mi-tv-4a/debloat.txt        # apply a debloat list
tools/restore.sh examples/xiaomi-mi-tv-4a/debloat.txt        # undo it, from the record taken before the change
tools/venv/bin/python -I tools/check.py examples/xiaomi-mi-tv-4a/debloat.txt   # what a firmware update undid
launcher/build-and-install.sh                                # build the launcher (a community build) and make it Home (needs the TV_HOST export above)
tools/theme.sh themes/aurora                                 # push a theme; --reset removes it
python3 tools/wallpaper_prep.py ~/Pictures/trip mytheme/wallpapers   # your photos, sized and darkened for the TV
```

With both apps on the TV, the theme scripts address the one that is Home, and stop when neither is.
`LAUNCHER_PKG=com.ownyourtv.launcher.community` in front of the command names the one you mean.

| Tool | What it does |
|---|---|
| [`tools/tv.py`](../tools/tv.py) | Pure-Python ADB client: shell, batch, push, pull, reboot, and screenshots, optionally pressing remote keys first. Works where the stock `adb` binary is blocked. Optional [paired Google ADB backend](../tools/native-adb.md) for encrypted Wireless debugging. |
| [`tools/docker-build.sh`](../tools/docker-build.sh) | Builds the launcher as a community build in Docker (JDK 21, Android SDK 34), with no JDK and no Android SDK on this computer. Installing the result with `SKIP_BUILD=1` still needs the Python environment above. Gradle settings after the tasks are passed on, `-PoytvSdkRepo` among them. [Guide](../tools/docker-build.md). |
| [`tools/b64push.py`](../tools/b64push.py) | Uploads large files such as APKs in base64 chunks and verifies the checksum. |
| [`tools/apk_package.py`](../tools/apk_package.py) | Prints the application ID written in an APK's own manifest. The install scripts read it from the APK they install. |
| [`tools/relay.py`](../tools/relay.py) | Forwards a local port to the TV's ADB port, for assistants whose sandbox can't reach your network. Listens on this computer only. [Guide](../tools/relay.md). |
| [`tools/disable.sh`](../tools/disable.sh), [`restore.sh`](../tools/restore.sh) | Apply or undo a debloat list, the undo from the state recorded before the change. |
| [`tools/recovery.py`](../tools/recovery.py) | Writes the record `disable.sh` needs to undo itself, and prints the restore batch. |
| [`tools/check.py`](../tools/check.py) | Compares the TV with the list that was applied, for what a firmware update undid; `--fix` puts it back. |
| [`tools/match.py`](../tools/match.py) | Reads a saved `pm list packages` and prints, for each package, how many lists in `examples/` disable it, how many keep it commented out, and their most common note; Android's core packages show as `never`. Offline, changes nothing (`tools/venv/bin/python -I tools/match.py packages.txt`). |
| [`tools/adb-closed.py`](../tools/adb-closed.py) | Checks that the TV's network ADB port is closed once debugging is off: exits 0 when the TV refuses the connection, 1 while it is still open, 2 when nothing answered or the check itself could not run. No `nc` needed. |
| [`tools/philips-api.py`](../tools/philips-api.py) | Philips only: checks that the JointSpace control API Home Assistant uses still answers, before and after a debloat (`tools/venv/bin/python -I tools/philips-api.py <tv ip>`). Port 1926 over HTTPS first, then 1925; reads only what answers without pairing. |
| [`tools/privacy.py`](../tools/privacy.py) | Audits the TV for voice, ACR and telemetry candidates and prints the evidence for each; `--write` turns the findings into a list `disable.sh` and `restore.sh` already understand. [What it can and cannot say](#the-microphone-and-what-can-be-said-about-it). |
| [`tools/theme.sh`](../tools/theme.sh), [`theme_restart.py`](../tools/theme_restart.py), [`launcher_package.py`](../tools/launcher_package.py) | Push a folder from [`themes/`](../themes/README.md) to the launcher and restart Home. `launcher_package.py` says which OwnYourTV on the TV that is. |
| [`tools/wallpaper_prep.py`](../tools/wallpaper_prep.py) | Turns a folder of your own photos (JPEG, PNG, WebP, HEIC) into darkened 1280×720 JPEGs under 300 KB for a theme's `wallpapers/` folder. Needs Pillow, plus pillow-heif for HEIC (`tools/requirements-photos.txt`). Never touches the originals. |
| [`tools/bench.py`](../tools/bench.py) | Measures the launcher that answers HOME: key latency, how far the focus moved, janky frames, cold start, return to Home, and the idle CPU and PSS it costs. Changes nothing on the TV and writes the raw per-key numbers to JSON; no extra install. |
| [`tools/trace.py`](../tools/trace.py), [`trace_report.py`](../tools/trace_report.py) | Records Perfetto traces of the launcher (return to Home, cold start, D-pad) and reports where its time goes, per run and before against after. Optional: needs [`requirements-perf.txt`](../tools/requirements-perf.txt). [Guide](../tools/trace.md). |
| [`tools/flamechart.py`](../tools/flamechart.py) | Draws a before/after flame chart from those traces, for a pull request: one lane per thread on a shared time scale, the work a change targets in magenta with its total. Optional, like the trace tools. [Guide](../tools/flamechart.md). |
| [`tools/screendiff.py`](../tools/screendiff.py) | Compares a before and an after screenshot pixel by pixel, leaving out the clock or anything you mask, and writes the pair with your Wi-Fi name blurred. Optional, like the trace tools. [Guide](../tools/screendiff.md). |
| [`tools/race_calendar.py`](../tools/race_calendar.py) | Writes this season's F1 calendar into a theme for race-weekend mode, from the free Jolpica API. |
| [`launcher/build-and-install.sh`](../launcher/build-and-install.sh) | Builds a release APK, installs it, switches Home, and rolls back if Home does not land on it. It tells OwnYourTV that a computer is installing it: from release 161 on, OwnYourTV then does not offer its own setup on the TV meanwhile. At the end it reads back from the TV whether the launcher holds its three permissions (`ACCESS_FINE_LOCATION`, `REQUEST_INSTALL_PACKAGES`, `WRITE_SECURE_SETTINGS`), gives a missing one once more, and names what is still missing and what will not work without it. The result is a community build: application id `com.ownyourtv.launcher.community`, the debug key's signature ([build types and signing](building.md#build-types-and-signing)), installed beside the official app. The build fetches the advertising SDK, a published library checked by its fingerprints, from `https://sdk.ownyourtv.com/` once, then builds from Gradle's cache; `ORG_GRADLE_PROJECT_oytvSdkRepo=<folder>` takes the same files from a folder (keep it set: a folder does not fill that cache). `APK=<file>` (in PowerShell `-Apk <file>`) installs that file instead of building one, for example a verified rebuild. |
| [`tools/release/rebuild.py`](../tools/release/rebuild.py) | Rebuilds a published release from its tagged source, in Docker, and compares the result with the published APK byte for byte. On a match it writes a verified rebuild, a byte-identical copy of the signed release, and prints the command that installs it. Needs Python, git and Docker. [Guide](building.md#reproducing-and-verifying-a-published-release). |

The scripts never leave the TV without a Home app: they only disable a stock launcher they recognise,
and skip the Home app in a list until another launcher answers HOME. Your own lists can live outside
the repository: list paths are relative to the directory you run from, and absolute paths work too.

The commands assume that the computer and the TV are on the same network. For a TV in another home, over a private
link and never through a port opened on its router: [REMOTE.md](REMOTE.md).

<details>
<summary><b>Windows (PowerShell)</b></summary>

`build-and-install.sh`, `disable.sh`, `restore.sh`, `theme.sh` and `docker-build.sh` each have a PowerShell twin next
to them. Install a current Python 3 release and a JDK from 17 through 22, and in the SDK Manager add platform 34 and
build-tools 34 (34.0.0 or any newer 34.x). The install script uses `JAVA_HOME` when it points at a JDK, and otherwise
the JDK bundled with Android Studio; whichever it is has to be in that range:

```powershell
python -m venv tools\venv; tools\venv\Scripts\python.exe -m pip install -r tools\requirements.txt
powershell -ExecutionPolicy Bypass -File launcher\build-and-install.ps1 -TvHost 192.168.1.50
powershell -ExecutionPolicy Bypass -File tools\disable.ps1 -TvHost 192.168.1.50 examples\xiaomi-mi-tv-4a\debloat.txt
powershell -ExecutionPolicy Bypass -File tools\restore.ps1 -TvHost 192.168.1.50 examples\xiaomi-mi-tv-4a\debloat.txt
powershell -ExecutionPolicy Bypass -File tools\theme.ps1 -TvHost 192.168.1.50 themes\aurora
```

The last two are the undo and a theme push, the `tools/restore.sh` and `tools/theme.sh` lines the
section above gives in bash. On Google TV the undo takes the stock launcher as well:
`-Stock com.google.android.apps.tv.launcherx`.

</details>

<details>
<summary><b>How the scripts protect Home</b></summary>

The install scripts ask the TV which launcher owns Home and only disable one they recognise, the four
in `KNOWN_STOCK_LAUNCHERS`: `com.google.android.tvlauncher`, `com.google.android.apps.tv.launcherx`,
`com.google.android.leanbacklauncher` and Xiaomi's `com.mitv.tvhome` (PatchWall). Pass
`STOCK_LAUNCHER=<package>` (`-StockLauncher`) to override, or `none` to leave it alone.

When the official app is already Home, a community build's install stops before anything on the TV changes: to
the script that is another launcher. `STOCK_LAUNCHER=none` installs the community build beside it, switches nothing off,
and makes the community build Home.

`tools/disable.sh` (`disable.ps1`) applies the same rule before it disables anything:

- If the list contains the app that owns Home and no other app on the TV answers HOME, it skips that
  entry, says why, and disables the rest of the list. So a list applied before the launcher handover
  cannot leave the TV with nothing to start.
- The setup wizard, the settings apps, a vendor `FallbackHome` and factory-test apps (Xiaomi's
  `com.duokan.factorytest`) answer HOME too and don't count.
- On Google TV it also keeps the owner while setupwraith answers HOME and stays enabled (not listed, or
  kept for the Wi-Fi network): setupwraith answers ahead of an installed launcher that is not Home yet,
  so it would take Home.

Run the same list again once `launcher/build-and-install.sh` has made the new launcher Home and the
entry is applied; `FORCE_HOME=1` (`$env:FORCE_HOME`) disables it anyway.

</details>

## The microphone, and what can be said about it

"Which of these packages is listening?" has no honest one-line answer: a permission scan shows fifty
system packages with `RECORD_AUDIO` that record nothing, and ACR clients see the screen with no audio
permission at all. [`tools/privacy.py`](../tools/privacy.py) reports what the TV actually says, with the
evidence for each voice, ACR and telemetry candidate:
`TV_HOST=192.168.1.50 tools/venv/bin/python -I tools/privacy.py`, and `--write` turns them into a normal
debloat list. What the audit cannot do is prove intent: [privacy.md](privacy.md) explains why.

## Restoring your TV

**If you applied a clean-up list,** keep it: the restore script needs it.

```bash
TV_HOST=192.168.1.50 tools/restore.sh examples/<your tv>/debloat.txt                                    # Android TV
TV_HOST=192.168.1.50 tools/restore.sh examples/<your tv>/debloat.txt com.google.android.apps.tv.launcherx  # Google TV
```

It replays the record `tools/disable.sh` wrote in `~/.ownyourtv-recovery/`: a package you had disabled yourself
stays disabled, and Home goes back to the app that owned it. The launcher stays installed.
[What restore leaves alone](restore.md#what-restore-leaves-alone) covers the sponsored screensaver, which comes
first, and removing the app.

If the install script had made OwnYourTV Home before you first applied the list, that app is OwnYourTV, and the TV's
own launcher stays switched off after the restore.
[When OwnYourTV was Home before the list](restore.md#when-ownyourtv-was-home-before-the-list) has the steps that
finish the job. Check that the TV's own home screen opens before you clear OwnYourTV's data or uninstall it.

**If you ran only the install script,** for example with a verified rebuild, there is no list and no record to replay:
follow [After the install script alone](restore.md#after-the-install-script-alone-with-no-clean-up-list).

How to put a TV back that was set up another way (with the remote, a prompt or the typed commands) is in the
[README](../README.md#restoring-your-tv).

If the TV cannot be reached, its own Settings → Apps page can switch apps on again. If it no longer starts far enough
for that, a factory reset from its recovery menu is usually the way back
([one such case](https://github.com/Gathin23/cleanyourtv/issues/1578)):

- Everything these tools change lives in the user data the reset wipes, so every disabled app comes back and the new
  launcher is gone, along with the TV's own apps and accounts.
- A TV that still restarts in a loop after the reset points to the hardware rather than the clean-up
  ([a report](https://github.com/Gathin23/cleanyourtv/issues/1592)).

[Troubleshooting](TROUBLESHOOTING.md#working-on-the-tv) has the cases seen so far.

[restore.md](restore.md) has what the record holds, when the stock launcher argument counts, and what happens
without a record.

## After a firmware update

An update installs over the cleaned-up system: the listed packages come back, Home goes to the
stock launcher, and new preloads appear that no list mentions. Open ADB again, then compare the TV with the list
you applied; `--fix` puts it back:

```bash
TV_HOST=192.168.1.50 tools/venv/bin/python -I tools/check.py examples/<your tv>/debloat.txt
```

[firmware-updates.md](firmware-updates.md) has the exit codes, a weekly check, what `--fix` changes, TVs that keep
the stock launcher as Home, and lists that disable the updater.

## When something goes wrong

The full list is in [Troubleshooting](TROUBLESHOOTING.md). The three that matter most:

- **macOS reports "No route to host" although the port is open**: Local Network privacy keeps the terminal app off the local subnet, and the permission belongs to that app rather than to the client, so the stock `adb` and `tools/tv.py` fail the same way (seen on macOS 26). Allow Terminal, iTerm2 or VS Code under System Settings → Privacy & Security → Local Network, then quit and reopen it ([Troubleshooting](TROUBLESHOOTING.md#connecting)).
- **Disable the stock launcher only after the new one is installed and running**, or Home lands on a factory test app. The install script orders this for you.
- **On Google TV the setup wizard** (`com.google.android.tungsten.setupwraith`) can take Home and crash-loop the system after the stock launcher is disabled. Disable it too, and list it in your `debloat.txt` so restore brings it back.
  - But check `dumpsys wifi | grep -o 'cname=[^ ]*'` first: if the Wi-Fi network was saved during setup it belongs to setupwraith, and disabling it deletes the network (re-join it in Settings first; `tools/disable.sh` skips setupwraith until you do).
  - On Google's own Chromecast and on the Google TV Streamer it also costs phone casting, see [`docs/TROUBLESHOOTING.md`](TROUBLESHOOTING.md).
  - Stuck already? `tools/tv.py 'pm enable --user 0 com.google.android.apps.tv.launcherx'`. On some sets (seen on a TCL Smart TV Pro, Android 14) this is one-way: getting back to this launcher then needs ADB, or keep launcherx and use `stock_home_redirect`, see [Troubleshooting](TROUBLESHOOTING.md#working-on-the-tv).

## Isn't ADB access a security hole?

It is one explicit "allow this computer" tap on the TV, the
same as developing an Android app. Network ADB is plaintext on port 5555, and on firmware with
`ro.adb.secure=0` (or with it unset, on a debug build or Android 4.4) any device on the LAN gets a
shell, so close it when you are done:

1. On the TV: Developer options → turn **USB debugging**, **Network/ADB debugging** and
   **Wireless debugging** off, whichever the TV has, and revoke the USB debugging authorisations.
   - Wireless debugging listens on a port of its own and stays open when USB debugging goes off (seen
     on a Chromecast with Google TV 4K).
   - Note that port before you switch it off (`adb mdns services` lists it as `_adb-tls-connect._tcp`)
     and check it straight after, before the reboot: `python3 tools/adb-closed.py <tv ip> <port>` must
     say that port is closed.
   - After the reboot the old number reads closed either way: Wireless debugging takes a new port each
     time it starts.
2. Reboot the TV, then confirm the port is gone from your computer:
   `python3 tools/adb-closed.py <tv ip>` must say the port is closed.
   - Wireless debugging must still be off in Developer options, and `adb mdns services` must list no
     `_adb-tls-connect._tcp` entry for the TV; if it came back, switch it off and check its new port as
     in step 1.
   - With `nc -vz <tv ip> 5555`, only "Connection refused" counts: on macOS, Local Network privacy can
     block `nc` and make it fail with "No route to host" even while the port is open.

The launcher keeps working without debugging.
