# Install OwnYourTV by typing the commands

For people who would rather type the commands than use an AI agent. The steps are the same, in the same
order, as the "Install OwnYourTV" prompt in [PROMPT.md](../../PROMPT.md). One difference: this route checks
the downloaded file's SHA-256 against the download information, but not who signed the file, because that
needs an extra tool. The agent prompt does both.

<!-- typed:before:start -->
Every block is copied and pasted as it is. Change only what the text before it tells you to change: the folder label (`living-room` here), the TV's address (`192.168.1.50` here) and later the names the TV gives you.
Use a separate folder for each TV, even for two identical TVs. Replace `living-room` with a different label for each set. Reuse that TV's label for a repeat install.
Run the blocks one after the other in the same window, from the same folder: later blocks use names that earlier ones set, and the files they write (the TV's state and the undo record) stay in that folder. Keep them: putting everything back needs them.
<!-- typed:before:end -->

For the website: each block is the text between its two HTML comment markers, `typed:before:start` and
`typed:before:end` (then the same for `tv`, `windows`, `macos`, `linux`, `after`, `put-back-windows`,
`put-back-macos` and `put-back-linux`), lifted exactly. The download address is on the line that sets `$downloadInfo` (Windows) or
`DOWNLOAD_INFO` (macOS and Linux); a local test replaces only that address, with
`http://<PC address>:8790/download.json`.

## Before you start, on the TV

<!-- typed:tv:start -->
OwnYourTV works on Android TV and Google TV, with Android 8.0 or newer. It does not work on Samsung, LG or Roku TVs, or on any TV whose system is not Android TV or Google TV: if yours is one of those, stop here.

1. Open Settings, then About. On Android TV: Settings > Device Preferences > About. On Google TV: Settings > System > About.
2. Select Build seven times (on Google TV it is called Android TV OS build), until the TV says you are a developer.
3. Go back and open Developer options (under Device Preferences, or under System on Google TV). Switch on USB debugging. If there is also a Network debugging or ADB debugging switch, switch that on too.
4. Note the TV's IP address: Settings > Network & Internet, then the network the TV is on.
5. Keep the remote at hand. The first time the computer connects, the TV asks "Allow USB debugging?": tick "Always allow from this computer" and choose Allow, because the TV restarts during the install.

Some TVs on Android 11 and newer open no network port with these switches. They have Wireless debugging instead, under Developer options; the steps below say when to use it.
<!-- typed:tv:end -->

## Windows (PowerShell)

<!-- typed:windows:start -->
### 0. Get adb and a folder to work in

Replace `living-room` with a label for this TV only. Use letters, digits and hyphens.

Download the platform-tools zip for Windows from the Android developers' site and unpack it to `C:\platform-tools`. Then open PowerShell and run:

```powershell
$env:Path += ';C:\platform-tools'
$folder = "$HOME\OwnYourTV\living-room"
New-Item -ItemType Directory -Force $folder -ErrorAction Stop | Out-Null
Set-Location -LiteralPath $folder -ErrorAction Stop
adb version
```

What you should see: `Android Debug Bridge version` and a number.
If not: check that `adb.exe` is in `C:\platform-tools`. Nothing on the TV has changed.

### 1. Connect to the TV

Put your TV's address in the first line, then run:

```powershell
$tv = '192.168.1.50'
adb connect "${tv}:5555"
adb devices
adb shell getprop ro.build.version.sdk
```

What you should see: `connected to` and the address, once you choose Allow on the TV; in the list, the TV's address followed by `device`; and a number of 26 or more.
If not: `unauthorized` means the TV is still asking: choose Allow and run `adb devices` again. If the connection is refused and the TV has Wireless debugging, switch that on, choose "Pair device with pairing code", and run the two lines below with the two ports the TV shows (the first is next to the six-digit code; type the code when asked; the second is on the main Wireless debugging screen). A number below 26: stop, OwnYourTV cannot be installed on this TV. Nothing on the TV has changed.

```powershell
adb pair "${tv}:PAIRING_PORT"
adb connect "${tv}:PORT"
```

After either connection method, check the TV before downloading anything.

```powershell
adb devices
adb shell getprop ro.product.model
adb shell getprop ro.product.device
Get-Location
Get-ChildItem -Name ownyourtv-*.txt
```

Only continue if the list shows this TV alone as `device` and both the model and device name appear. If the device name is `R4_GTV`, `R3_GTV`, `R3GS` or `R10G` (ignore case and surrounding spaces), stop and turn debugging off. On these TVs (some Acer, Panasonic, Kalley, Artel and PRISM+ sets) the screen can stay black, or the TV can restart over and over, once the stock launcher is off. Leave the stock launcher and setup wizard enabled.

Confirm the folder belongs to this TV. For a repeat install, check the model and device in each saved state file against the two answers above. Older files may have only the model. If records are mixed, disagree or could belong to another TV, stop. Keep all previous records.

### 2. Download OwnYourTV and check it

```powershell
$downloadInfo = 'https://ownyourtv.com/download.json'
$ProgressPreference = 'SilentlyContinue'
$info = Invoke-RestMethod -Uri $downloadInfo
$info | Format-List name, code, min_sdk, sha256, url
$apk = "ownyourtv-$($info.code).apk"
$info.url.EndsWith("/files/$apk")
Invoke-WebRequest -Uri $info.url -OutFile $apk -UseBasicParsing
(Get-FileHash -Algorithm SHA256 $apk).Hash.ToLower() -eq $info.sha256.ToLower()
```

What you should see: the version, with a `min_sdk` no higher than the number from step 1; then `True`; then `True`.
If not: stop and delete the file (`Remove-Item $apk`). Nothing on the TV has changed.

### 3. Save how the TV is now

```powershell
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$state = "ownyourtv-tv-state-$stamp.txt"
$undo = "ownyourtv-undo-$stamp.txt"
$homeQuery = 'cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME'
$homeList = 'cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME'
& {
  '## pm list packages -e --user 0'; adb shell pm list packages -e --user 0
  '## pm list packages -d --user 0'; adb shell pm list packages -d --user 0
  "## $homeQuery"; adb shell $homeQuery
  "## $homeList"; adb shell $homeList
  '## settings get secure enabled_accessibility_services'; adb shell settings get secure enabled_accessibility_services
  '## settings get secure accessibility_enabled'; adb shell settings get secure accessibility_enabled
  '## settings get secure screensaver_components'; adb shell settings get secure screensaver_components
  '## settings get system screen_off_timeout'; adb shell settings get system screen_off_timeout
  '## getprop ro.build.version.sdk'; adb shell getprop ro.build.version.sdk
  '## getprop ro.product.model'; adb shell getprop ro.product.model
  '## getprop ro.product.device'; adb shell getprop ro.product.device
} | Out-File -Encoding utf8 $state
"Saved $state"
```

What you should see: `Saved ownyourtv-tv-state-` and the date. The file is in the folder, full of `package:` lines.
If not: stop. Nothing on the TV has changed.

### 4. Install

```powershell
adb shell pm list packages com.ownyourtv.launcher
adb install -r $apk
```

What you should see: the first line prints nothing when OwnYourTV is new to this TV. The install ends with `Success`.
If not: if the TV shows a warning about the app, read it and decide on the TV. `INSTALL_FAILED_UPDATE_INCOMPATIBLE` means the OwnYourTV already on the TV was signed with another key: stop, and do not uninstall it, because that removes this TV's local sign-in information. Unless you have connected an account or saved your recovery code, you may then lose access to your guest earnings. Any other failure: stop. Nothing else on the TV has changed.

Only if the first line printed `package:com.ownyourtv.launcher` (OwnYourTV was already there), also run:

```powershell
adb shell am force-stop com.ownyourtv.launcher
adb shell settings get secure enabled_accessibility_services
```

What you should see: the same line as under `enabled_accessibility_services` in your state file.
If not: put the saved values back, with the line from the state file in place of `SAVED_LINE` and the number in place of `SAVED_NUMBER`: `adb shell settings put secure enabled_accessibility_services SAVED_LINE`, then `adb shell settings put secure accessibility_enabled SAVED_NUMBER`.

### 5. Make OwnYourTV the Home screen

The order matters: Android forgets which app is Home when the set of possible Home apps changes.

**Reconnecting.** The TV may have to restart in this step, and it restarts in step 7. This block gives you the command `reconnect`: it tries every ten seconds, for up to two minutes, to reach the TV again. Paste it now; it does nothing until you type `reconnect`:

```powershell
function reconnect($port = 5555) {
  adb disconnect
  $until = (Get-Date).AddMinutes(2)
  while ((Get-Date) -lt $until) {
    adb connect "${tv}:$port"
    if ((adb -s "${tv}:$port" get-state 2>$null) -eq 'device') { adb devices; return }
    Start-Sleep -Seconds 10
  }
  'NOT CONNECTED'
}
```

What you should see each time you run `reconnect`: a list with the TV's address followed by `device`.
If not (`NOT CONNECTED`): look at the TV. Is it on? Does it ask "Allow USB debugging?" again (`unauthorized`)? Then choose Allow. In Developer options, is USB debugging still on? With Wireless debugging, switch it on again and run `reconnect PORT` with the port the TV shows now: it has a new port after every restart. If the TV still cannot be reached, stop. If your stock launcher is off by then, run the put-back commands below as soon as the TV answers. Once you have switched debugging off in step 7, do not run `reconnect` again: the connection is meant to be gone.

**If the TV restarts without your asking, or the connection drops,** during this step, change nothing yet (after the restart that this page asks for, simply go on). Reconnect and look at how the TV is:

```powershell
reconnect
adb shell settings get global boot_count
adb shell $homeQuery
adb shell pm list packages -d --user 0
```

What you should see: the number of times the TV has started, who is Home, and the apps that are switched off. If you had started the put-back commands, finish them. If you chose Continue on OwnYourTV's own screen "Make OwnYourTV your home screen", now or on an earlier day, open OwnYourTV on the TV, let that setup finish with debugging left on, and run the block again. Then go on by what is in the last list:

- Neither your stock launcher nor the setup wizard (`com.google.android.tungsten.setupwraith`): go on at "The start check".
- The setup wizard, but not your stock launcher: if you switched the wizard off yourself in "The restart check", and the TV's number of starts is higher than the one you noted there, the restart is done: go on at "One minute after Home is back". Otherwise do "The restart check".
- Your stock launcher, and the last line about Home starts with `com.ownyourtv.launcher/`: switch nothing else off. Run the "OwnYourTV already Home" block, then the permission check and the Home check.
- Anything else: run the put-back commands below.

An app that is in this list, and under `pm list packages -e` in your state file, belongs in the undo record, whoever switched it off. If it is not there yet, add it: `Add-Content $undo 'NAME'`.

Now find the TV's stock launcher:

```powershell
adb shell $homeQuery
```

What you should see: a last line that starts with one of `com.google.android.tvlauncher/`, `com.google.android.apps.tv.launcherx/`, `com.google.android.leanbacklauncher/` or `com.mitv.tvhome/`. The part before the `/` is your stock launcher.
If not: a line starting with `com.ownyourtv.launcher/` means OwnYourTV is Home already: nothing will be switched off. Still run the start check below (leave its first line as it is and its last line out), skip the setup wizard and the Wi-Fi check, run the "OwnYourTV already Home" block, then the permission check and the Home check. A line starting with `android/` means the TV has no default Home: run `adb shell $homeList`; if exactly one of the four names above is in it, that is your stock launcher; if not, choose a default Home on the TV first. Anything else: stop. Nothing has been switched off.

**The start check.** Before anything is switched off, check that OwnYourTV really starts. For a moment the TV may show "Make OwnYourTV your home screen": press nothing on it, because it is another way to install, and two installations at once get in each other's way. The last line closes OwnYourTV again (leave it out if OwnYourTV is Home already). Put your stock launcher in the first line, then run:

```powershell
$stock = 'com.google.android.apps.tv.launcherx'
adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.HOME -n com.ownyourtv.launcher/com.gathin.tvhome.MainActivity --ez com.ownyourtv.launcher.COMPUTER_INSTALL true
adb shell am force-stop com.ownyourtv.launcher
```

What you should see: `Status: ok`, no line that starts with `Error`, and OwnYourTV on the TV for a moment.
If not: when OwnYourTV is Home already, or the setup wizard is off, run the put-back commands below. Otherwise stop: nothing has been switched off and the TV's own Home is as it was.

Only if OwnYourTV was on this TV before step 4: closing it can switch its remote-button helpers off. Run `adb shell settings get secure enabled_accessibility_services` once more, and if the answer is not the line in your state file, put the saved values back as in step 4.

Then see whether the setup wizard can take Home (Google TV):

```powershell
adb shell $homeList | Select-String setupwraith
adb shell pm list packages -d --user 0 com.google.android.tungsten.setupwraith
```

What you should see: if both print nothing, go on at "Switch the stock launcher off". If only the second prints a line, the setup wizard is off already: skip the Wi-Fi check, but do the restart check. If the first prints a line, the setup wizard has to be switched off before the stock launcher. Check first who owns the saved Wi-Fi networks:

```powershell
adb shell "dumpsys wifi | grep -o 'cname=[^ ]*'"
```

What you should see: one or more `cname=` lines, none of them containing `setupwraith`.
If not (nothing at all, or a line with `setupwraith`): stop here. OwnYourTV is installed but not Home, and nothing has been switched off. A Wi-Fi network saved during the TV's first setup belongs to the setup wizard, and switching the wizard off deletes that network, so the TV would drop off Wi-Fi. On the TV, with your Wi-Fi password ready, forget every saved network and join yours again (Settings > Network & Internet), then run step 5 again. On some Google TV sticks and boxes, switching the wizard off also stops casting from a phone to the TV until it is switched on again.

**The restart check.** Some TVs switch the setup wizard on again at every start, and with the stock launcher off the screen would then stay black. So switch the wizard off alone first (leave the first two lines out if it is off already), while the stock launcher is still on:

```powershell
Add-Content $undo 'com.google.android.tungsten.setupwraith'
adb shell pm disable-user --user 0 com.google.android.tungsten.setupwraith
adb shell settings get global boot_count
Start-Sleep -Seconds 15
```

What you should see: `new state: disabled-user`, then a number: note it. Now press Home on the remote. If the screen is black or shows the setup wizard, do not restart the TV: run the put-back commands below, from "Then put the stock Home back", and stop.

Restart the TV from the computer:

```powershell
adb reboot
```

The TV comes back on its own Home for the moment. If it does not restart, use the remote: Settings > System > Restart.

One minute after Home is back, connect again and look (with Wireless debugging: switch it on again if it is off, and put its new port behind `reconnect`):

```powershell
reconnect
adb shell settings get global boot_count
adb shell pm list packages -d --user 0 com.google.android.tungsten.setupwraith
```

What you should see: the TV as `device`, a higher number than before, then `package:com.google.android.tungsten.setupwraith`.
If the number is the same, the TV did not really restart: restart it again. If the last line prints nothing, this TV switches the wizard on again at every start: stop. OwnYourTV cannot be the Home screen of this TV, and its own Home is as it was. Go to step 7.

Then do the start check once more, closing OwnYourTV again. As before, press nothing on the TV:

```powershell
adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.HOME -n com.ownyourtv.launcher/com.gathin.tvhome.MainActivity --ez com.ownyourtv.launcher.COMPUTER_INSTALL true
adb shell am force-stop com.ownyourtv.launcher
```

What you should see: the same as in the start check. If OwnYourTV was on this TV before step 4, look at its remote-button helpers again too.
If not: run the put-back commands below, from "Then put the stock Home back", and stop.

Now, on every TV, with or without a setup wizard, look once more who is Home, right before anything is switched off. It can have changed, above all over a restart:

```powershell
adb shell $homeQuery
```

What you should see: a last line that starts with your stock launcher: run the first of the two blocks below. If it starts with `com.ownyourtv.launcher/`, OwnYourTV is Home already: run only the second block, "OwnYourTV already Home".
If not: with anything else, run the put-back commands below, and stop.

Run one of the two blocks. Each also asks the TV to give OwnYourTV the permission `WRITE_SECURE_SETTINGS`. It lets OwnYourTV change every secure and global setting of the TV; OwnYourTV uses it for the TV's screensaver choice and the delay before it starts, and to switch its remote-button helpers back on. If the TV refuses it, the install goes on without it.

Switch the stock launcher off:

```powershell
Add-Content $undo $stock
adb shell "pm grant com.ownyourtv.launcher android.permission.ACCESS_FINE_LOCATION 2>/dev/null; echo location-asked; appops set com.ownyourtv.launcher REQUEST_INSTALL_PACKAGES allow 2>/dev/null; appops write-settings >/dev/null 2>&1; echo install-asked; pm grant com.ownyourtv.launcher android.permission.WRITE_SECURE_SETTINGS 2>/dev/null; echo secure-settings-asked; cmd package compile -m speed -f com.ownyourtv.launcher; pm disable-user --user 0 $stock; cmd package set-home-activity --user 0 com.ownyourtv.launcher/com.gathin.tvhome.MainActivity"
```

OwnYourTV already Home (nothing is switched off):

```powershell
adb shell "pm grant com.ownyourtv.launcher android.permission.ACCESS_FINE_LOCATION 2>/dev/null; echo location-asked; appops set com.ownyourtv.launcher REQUEST_INSTALL_PACKAGES allow 2>/dev/null; appops write-settings >/dev/null 2>&1; echo install-asked; pm grant com.ownyourtv.launcher android.permission.WRITE_SECURE_SETTINGS 2>/dev/null; echo secure-settings-asked; cmd package compile -m speed -f com.ownyourtv.launcher; cmd package set-home-activity --user 0 com.ownyourtv.launcher/com.gathin.tvhome.MainActivity"
```

What you should see: `location-asked`, `install-asked`, `secure-settings-asked`, `Success`, a `new state: disabled-user` line for each package switched off (none when OwnYourTV was already Home), and no line with `Error` or `Exception`.
If not: stop and run the put-back commands below.

**The permission check.** The three `-asked` lines only show that the TV was asked: Android can refuse without a word. Read what it really gave:

```powershell
adb shell "dumpsys package com.ownyourtv.launcher | sed -n '/^ *User 0:/,/^ *User [1-9]/p' | grep -c 'ACCESS_FINE_LOCATION: granted=true'"
adb shell "dumpsys package com.ownyourtv.launcher | grep 'WRITE_SECURE_SETTINGS: granted=true' | grep -vc 'userId=[1-9]'"
adb shell appops get com.ownyourtv.launcher REQUEST_INSTALL_PACKAGES
```

What you should see: a number of 1 or more, again a number of 1 or more, then a line with `REQUEST_INSTALL_PACKAGES: allow`.
If not: ask once more (asking again for one that OwnYourTV already has changes nothing), then run the permission check again:

```powershell
adb shell pm grant com.ownyourtv.launcher android.permission.ACCESS_FINE_LOCATION
adb shell pm grant com.ownyourtv.launcher android.permission.WRITE_SECURE_SETTINGS
adb shell appops set com.ownyourtv.launcher REQUEST_INSTALL_PACKAGES allow
adb shell appops write-settings
```

If one is still missing, note which, and go on. Without the first, OwnYourTV cannot show the name of your Wi-Fi network. Without the second, there is no sponsored screensaver, and OwnYourTV cannot switch its remote-button helpers back on. Without the third, the TV asks you before OwnYourTV installs an update.

**The Home check.** Check that Home is OwnYourTV and really starts:

```powershell
adb shell $homeQuery
adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.HOME
```

What you should see: the first answer's last line starts with `com.ownyourtv.launcher/`; the second shows `Status: ok` and an `Activity:` that starts with `com.ownyourtv.launcher/` (OwnYourTV's Home, or a dialog of its own over it). Press Home on the remote: OwnYourTV appears, with "Welcome to OwnYourTV" the first time (answer it after step 7). A line `Warning: Activity not started, intent has been delivered to currently running top-most instance` is fine: that Home was already on screen.
If not: stop and run the put-back commands below at once.

### 6. Optional: switch off apps you never use

Skip this step if you are not sure. List what is on:

```powershell
adb shell pm list packages -e --user 0
```

Never switch off any of these: `android`, `android.ext.services`, `android.ext.shared`, `com.android.sdksandbox`, `com.android.location.fused`, `com.android.systemui`, `com.android.shell`, `com.android.phone`, `com.android.settings`, `com.android.tv.settings`; anything ending in `permissioncontroller`, `packageinstaller`, `ext.services`, `ext.shared` or `modulemetadata`; anything starting with `com.google.android.overlay.modules` or `com.android.providers.`; `com.cltv.mal`, `com.mediatek.tis`, `com.mediatek.tv.service`, `com.mediatek.tv.agent`; OwnYourTV and anything in the Home list of step 5; the TV and input apps (HDMI, tuner, the input menu), the remote, Bluetooth, the on-screen keyboard, the app store and its services. Keep the system updater too. If you do not know what a package does, leave it on.

For each app you are sure about, one at a time, put its name in the first line:

```powershell
$p = 'PACKAGE_NAME'
Add-Content $undo $p
adb shell pm disable-user --user 0 $p
```

What you should see: `Package` and the name, then `new state: disabled-user`. After every few, check that Home, an HDMI input and Settings still work.
If not: switch the last ones on again (`adb shell pm enable --user 0 $p`).

### 7. Restart once more, then switch debugging off

If you stopped in step 5 and OwnYourTV is not the Home screen of this TV, leave out the restart: go on at "Switch debugging off".

Android writes changes to storage a few seconds later, so wait before the restart:

```powershell
Start-Sleep -Seconds 15
adb shell settings get global boot_count
```

What you should see: a number: note it.

Restart the TV once more, from the computer:

```powershell
adb reboot
```

OwnYourTV should come up as Home. One minute later, connect again and check that all of it held (with Wireless debugging as in step 5):

```powershell
reconnect
adb shell settings get global boot_count
adb shell $homeQuery
Get-Content $undo
adb shell pm list packages -d --user 0
```

What you should see: a higher number than before; a last line about Home that starts with `com.ownyourtv.launcher/`; your undo record (there is none if nothing was switched off); and every name in it once more in the list of switched-off apps.
If not: the same number means that the TV did not really restart: restart it again. If OwnYourTV is not Home, or your stock launcher or the setup wizard is on again, run the put-back commands below at once. If another app is on again, the TV switched it on; OwnYourTV works all the same.

Then the permission check of step 5 once more:

```powershell
adb shell "dumpsys package com.ownyourtv.launcher | sed -n '/^ *User 0:/,/^ *User [1-9]/p' | grep -c 'ACCESS_FINE_LOCATION: granted=true'"
adb shell "dumpsys package com.ownyourtv.launcher | grep 'WRITE_SECURE_SETTINGS: granted=true' | grep -vc 'userId=[1-9]'"
adb shell appops get com.ownyourtv.launcher REQUEST_INSTALL_PACKAGES
```

What you should see: the same as in step 5.
If not: ask again as in step 5, and run the permission check once more.

**Switch debugging off.** After this the computer cannot reach the TV, and it is not meant to: do not run `reconnect` again, and leave debugging off. If you used Wireless debugging, run this:

```powershell
Start-Sleep -Seconds 15
adb shell "settings put global adb_wifi_enabled 0; settings put global adb_enabled 0"
```

Otherwise this:

```powershell
Start-Sleep -Seconds 15
adb shell settings put global adb_enabled 0
```

Then check that the TV refuses connections now (and, if you used Wireless debugging, run the last line again with its last port in place of `5555`):

```powershell
adb disconnect
adb connect "${tv}:5555"
```

What you should see: the connection is refused (`actively refused it`).
If not: `connected` means debugging is still on: switch off USB debugging, Network debugging and Wireless debugging in Developer options, then run the two lines again. If it waits and then says it timed out, that proves nothing: check that the TV is on and try again.

The next time you restart the TV, look in Developer options that debugging is still off.
<!-- typed:windows:end -->

## macOS (Terminal)

<!-- typed:macos:start -->
### 0. Get adb and a folder to work in

Replace `living-room` with a label for this TV only. Use letters, digits and hyphens.

With Homebrew, run `brew install --cask android-platform-tools`. Without it, download the platform-tools zip for Mac from the Android developers' site, unpack it, and use the `adb` inside. Then:

```bash
FOLDER="$HOME/OwnYourTV/living-room"
mkdir -p "$FOLDER" && cd "$FOLDER"
adb version
```

What you should see: `Android Debug Bridge version` and a number.
If creating or opening the folder failed, stop. If adb is missing, install it as above. Nothing on the TV has changed.

### 1. Connect to the TV

Put your TV's address in the first line, then run:

```bash
TV=192.168.1.50
adb connect "$TV:5555"
adb devices
adb shell getprop ro.build.version.sdk
```

What you should see: `connected to` and the address, once you choose Allow on the TV; in the list, the TV's address followed by `device`; and a number of 26 or more.
If not: `unauthorized` means the TV is still asking: choose Allow and run `adb devices` again. `No route to host` while the TV is on means macOS keeps Terminal off the local network: allow Terminal under System Settings > Privacy & Security > Local Network, then quit and reopen it. If the connection is refused and the TV has Wireless debugging, switch that on, choose "Pair device with pairing code", and run the two lines below with the two ports the TV shows (the first is next to the six-digit code; type the code when asked; the second is on the main Wireless debugging screen). A number below 26: stop, OwnYourTV cannot be installed on this TV. Nothing on the TV has changed.

```bash
adb pair "$TV:PAIRING_PORT"
adb connect "$TV:PORT"
```

After either connection method, check the TV before downloading anything.

```bash
adb devices
adb shell getprop ro.product.model
adb shell getprop ro.product.device
pwd
ls
```

Only continue if the list shows this TV alone as `device` and both the model and device name appear. If the device name is `R4_GTV`, `R3_GTV`, `R3GS` or `R10G` (ignore case and surrounding spaces), stop and turn debugging off. On these TVs (some Acer, Panasonic, Kalley, Artel and PRISM+ sets) the screen can stay black, or the TV can restart over and over, once the stock launcher is off. Leave the stock launcher and setup wizard enabled.

Confirm the folder belongs to this TV. For a repeat install, check the model and device in each saved state file against the two answers above. Older files may have only the model. If records are mixed, disagree or could belong to another TV, stop. Keep all previous records.

### 2. Download OwnYourTV and check it

```bash
DOWNLOAD_INFO=https://ownyourtv.com/download.json
INFO=$(curl -fsSL "$DOWNLOAD_INFO") && echo "$INFO"
field() { printf '%s' "$INFO" | sed -nE "s/.*\"$1\" *: *\"?([^\",}]*).*/\1/p"; }
CODE=$(field code); MIN_SDK=$(field min_sdk); SHA=$(field sha256); URL=$(field url)
APK="ownyourtv-$CODE.apk"
case "$URL" in */files/"$APK") echo "address OK" ;; *) echo "WRONG ADDRESS: stop" ;; esac
curl -fL -o "$APK" "$URL"
[ "$(shasum -a 256 "$APK" | cut -d' ' -f1)" = "$SHA" ] && echo "MATCH" || echo "NO MATCH: stop"
```

What you should see: the download information, with a `min_sdk` no higher than the number from step 1; then `address OK`; then `MATCH`.
If not: stop and delete the file (`rm "$APK"`). Nothing on the TV has changed.

### 3. Save how the TV is now

```bash
STAMP=$(date +%Y%m%d-%H%M%S)
STATE="ownyourtv-tv-state-$STAMP.txt"
UNDO="ownyourtv-undo-$STAMP.txt"
HOME_QUERY='cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME'
HOME_LIST='cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME'
{
  echo '## pm list packages -e --user 0'; adb shell pm list packages -e --user 0
  echo '## pm list packages -d --user 0'; adb shell pm list packages -d --user 0
  echo "## $HOME_QUERY"; adb shell "$HOME_QUERY"
  echo "## $HOME_LIST"; adb shell "$HOME_LIST"
  echo '## settings get secure enabled_accessibility_services'; adb shell settings get secure enabled_accessibility_services
  echo '## settings get secure accessibility_enabled'; adb shell settings get secure accessibility_enabled
  echo '## settings get secure screensaver_components'; adb shell settings get secure screensaver_components
  echo '## settings get system screen_off_timeout'; adb shell settings get system screen_off_timeout
  echo '## getprop ro.build.version.sdk'; adb shell getprop ro.build.version.sdk
  echo '## getprop ro.product.model'; adb shell getprop ro.product.model
  echo '## getprop ro.product.device'; adb shell getprop ro.product.device
} > "$STATE"
echo "Saved $STATE"
```

What you should see: `Saved ownyourtv-tv-state-` and the date. The file is in the folder, full of `package:` lines.
If not: stop. Nothing on the TV has changed.

### 4. Install

```bash
adb shell pm list packages com.ownyourtv.launcher
adb install -r "$APK"
```

What you should see: the first line prints nothing when OwnYourTV is new to this TV. The install ends with `Success`.
If not: if the TV shows a warning about the app, read it and decide on the TV. `INSTALL_FAILED_UPDATE_INCOMPATIBLE` means the OwnYourTV already on the TV was signed with another key: stop, and do not uninstall it, because that removes this TV's local sign-in information. Unless you have connected an account or saved your recovery code, you may then lose access to your guest earnings. Any other failure: stop. Nothing else on the TV has changed.

Only if the first line printed `package:com.ownyourtv.launcher` (OwnYourTV was already there), also run:

```bash
adb shell am force-stop com.ownyourtv.launcher
adb shell settings get secure enabled_accessibility_services
```

What you should see: the same line as under `enabled_accessibility_services` in your state file.
If not: put the saved values back, with the line from the state file in place of `SAVED_LINE` and the number in place of `SAVED_NUMBER`: `adb shell settings put secure enabled_accessibility_services SAVED_LINE`, then `adb shell settings put secure accessibility_enabled SAVED_NUMBER`.

### 5. Make OwnYourTV the Home screen

The order matters: Android forgets which app is Home when the set of possible Home apps changes.

**Reconnecting.** The TV may have to restart in this step, and it restarts in step 7. This block gives you the command `reconnect`: it tries every ten seconds, for up to two minutes, to reach the TV again. Paste it now; it does nothing until you type `reconnect`:

```bash
reconnect() {
  adb disconnect
  SECONDS=0
  while [ "$SECONDS" -lt 120 ]; do
    adb connect "$TV:${1:-5555}"
    if [ "$(adb -s "$TV:${1:-5555}" get-state 2>/dev/null)" = device ]; then adb devices; return; fi
    sleep 10
  done
  echo "NOT CONNECTED"
}
```

What you should see each time you run `reconnect`: a list with the TV's address followed by `device`.
If not (`NOT CONNECTED`): look at the TV. Is it on? Does it ask "Allow USB debugging?" again (`unauthorized`)? Then choose Allow. In Developer options, is USB debugging still on? With Wireless debugging, switch it on again and run `reconnect PORT` with the port the TV shows now: it has a new port after every restart. If the TV still cannot be reached, stop. If your stock launcher is off by then, run the put-back commands below as soon as the TV answers. Once you have switched debugging off in step 7, do not run `reconnect` again: the connection is meant to be gone.

**If the TV restarts without your asking, or the connection drops,** during this step, change nothing yet (after the restart that this page asks for, simply go on). Reconnect and look at how the TV is:

```bash
reconnect
adb shell settings get global boot_count
adb shell "$HOME_QUERY"
adb shell pm list packages -d --user 0
```

What you should see: the number of times the TV has started, who is Home, and the apps that are switched off. If you had started the put-back commands, finish them. If you chose Continue on OwnYourTV's own screen "Make OwnYourTV your home screen", now or on an earlier day, open OwnYourTV on the TV, let that setup finish with debugging left on, and run the block again. Then go on by what is in the last list:

- Neither your stock launcher nor the setup wizard (`com.google.android.tungsten.setupwraith`): go on at "The start check".
- The setup wizard, but not your stock launcher: if you switched the wizard off yourself in "The restart check", and the TV's number of starts is higher than the one you noted there, the restart is done: go on at "One minute after Home is back". Otherwise do "The restart check".
- Your stock launcher, and the last line about Home starts with `com.ownyourtv.launcher/`: switch nothing else off. Run the "OwnYourTV already Home" block, then the permission check and the Home check.
- Anything else: run the put-back commands below.

An app that is in this list, and under `pm list packages -e` in your state file, belongs in the undo record, whoever switched it off. If it is not there yet, add it: `echo NAME >> "$UNDO"`.

Now find the TV's stock launcher:

```bash
adb shell "$HOME_QUERY"
```

What you should see: a last line that starts with one of `com.google.android.tvlauncher/`, `com.google.android.apps.tv.launcherx/`, `com.google.android.leanbacklauncher/` or `com.mitv.tvhome/`. The part before the `/` is your stock launcher.
If not: a line starting with `com.ownyourtv.launcher/` means OwnYourTV is Home already: nothing will be switched off. Still run the start check below (leave its first line as it is and its last line out), skip the setup wizard and the Wi-Fi check, run the "OwnYourTV already Home" block, then the permission check and the Home check. A line starting with `android/` means the TV has no default Home: run `adb shell "$HOME_LIST"`; if exactly one of the four names above is in it, that is your stock launcher; if not, choose a default Home on the TV first. Anything else: stop. Nothing has been switched off.

**The start check.** Before anything is switched off, check that OwnYourTV really starts. For a moment the TV may show "Make OwnYourTV your home screen": press nothing on it, because it is another way to install, and two installations at once get in each other's way. The last line closes OwnYourTV again (leave it out if OwnYourTV is Home already). Put your stock launcher in the first line, then run:

```bash
STOCK=com.google.android.apps.tv.launcherx
adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.HOME -n com.ownyourtv.launcher/com.gathin.tvhome.MainActivity --ez com.ownyourtv.launcher.COMPUTER_INSTALL true
adb shell am force-stop com.ownyourtv.launcher
```

What you should see: `Status: ok`, no line that starts with `Error`, and OwnYourTV on the TV for a moment.
If not: when OwnYourTV is Home already, or the setup wizard is off, run the put-back commands below. Otherwise stop: nothing has been switched off and the TV's own Home is as it was.

Only if OwnYourTV was on this TV before step 4: closing it can switch its remote-button helpers off. Run `adb shell settings get secure enabled_accessibility_services` once more, and if the answer is not the line in your state file, put the saved values back as in step 4.

Then see whether the setup wizard can take Home (Google TV):

```bash
adb shell "$HOME_LIST" | grep setupwraith
adb shell pm list packages -d --user 0 com.google.android.tungsten.setupwraith
```

What you should see: if both print nothing, go on at "Switch the stock launcher off". If only the second prints a line, the setup wizard is off already: skip the Wi-Fi check, but do the restart check. If the first prints a line, the setup wizard has to be switched off before the stock launcher. Check first who owns the saved Wi-Fi networks:

```bash
adb shell "dumpsys wifi | grep -o 'cname=[^ ]*'"
```

What you should see: one or more `cname=` lines, none of them containing `setupwraith`.
If not (nothing at all, or a line with `setupwraith`): stop here. OwnYourTV is installed but not Home, and nothing has been switched off. A Wi-Fi network saved during the TV's first setup belongs to the setup wizard, and switching the wizard off deletes that network, so the TV would drop off Wi-Fi. On the TV, with your Wi-Fi password ready, forget every saved network and join yours again (Settings > Network & Internet), then run step 5 again. On some Google TV sticks and boxes, switching the wizard off also stops casting from a phone to the TV until it is switched on again.

**The restart check.** Some TVs switch the setup wizard on again at every start, and with the stock launcher off the screen would then stay black. So switch the wizard off alone first (leave the first two lines out if it is off already), while the stock launcher is still on:

```bash
echo com.google.android.tungsten.setupwraith >> "$UNDO"
adb shell pm disable-user --user 0 com.google.android.tungsten.setupwraith
adb shell settings get global boot_count
sleep 15
```

What you should see: `new state: disabled-user`, then a number: note it. Now press Home on the remote. If the screen is black or shows the setup wizard, do not restart the TV: run the put-back commands below, from "Then put the stock Home back", and stop.

Restart the TV from the computer:

```bash
adb reboot
```

The TV comes back on its own Home for the moment. If it does not restart, use the remote: Settings > System > Restart.

One minute after Home is back, connect again and look (with Wireless debugging: switch it on again if it is off, and put its new port behind `reconnect`):

```bash
reconnect
adb shell settings get global boot_count
adb shell pm list packages -d --user 0 com.google.android.tungsten.setupwraith
```

What you should see: the TV as `device`, a higher number than before, then `package:com.google.android.tungsten.setupwraith`.
If the number is the same, the TV did not really restart: restart it again. If the last line prints nothing, this TV switches the wizard on again at every start: stop. OwnYourTV cannot be the Home screen of this TV, and its own Home is as it was. Go to step 7.

Then do the start check once more, closing OwnYourTV again. As before, press nothing on the TV:

```bash
adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.HOME -n com.ownyourtv.launcher/com.gathin.tvhome.MainActivity --ez com.ownyourtv.launcher.COMPUTER_INSTALL true
adb shell am force-stop com.ownyourtv.launcher
```

What you should see: the same as in the start check. If OwnYourTV was on this TV before step 4, look at its remote-button helpers again too.
If not: run the put-back commands below, from "Then put the stock Home back", and stop.

Now, on every TV, with or without a setup wizard, look once more who is Home, right before anything is switched off. It can have changed, above all over a restart:

```bash
adb shell "$HOME_QUERY"
```

What you should see: a last line that starts with your stock launcher: run the first of the two blocks below. If it starts with `com.ownyourtv.launcher/`, OwnYourTV is Home already: run only the second block, "OwnYourTV already Home".
If not: with anything else, run the put-back commands below, and stop.

Run one of the two blocks. Each also asks the TV to give OwnYourTV the permission `WRITE_SECURE_SETTINGS`. It lets OwnYourTV change every secure and global setting of the TV; OwnYourTV uses it for the TV's screensaver choice and the delay before it starts, and to switch its remote-button helpers back on. If the TV refuses it, the install goes on without it.

Switch the stock launcher off:

```bash
echo "$STOCK" >> "$UNDO"
adb shell "pm grant com.ownyourtv.launcher android.permission.ACCESS_FINE_LOCATION 2>/dev/null; echo location-asked; appops set com.ownyourtv.launcher REQUEST_INSTALL_PACKAGES allow 2>/dev/null; appops write-settings >/dev/null 2>&1; echo install-asked; pm grant com.ownyourtv.launcher android.permission.WRITE_SECURE_SETTINGS 2>/dev/null; echo secure-settings-asked; cmd package compile -m speed -f com.ownyourtv.launcher; pm disable-user --user 0 $STOCK; cmd package set-home-activity --user 0 com.ownyourtv.launcher/com.gathin.tvhome.MainActivity"
```

OwnYourTV already Home (nothing is switched off):

```bash
adb shell "pm grant com.ownyourtv.launcher android.permission.ACCESS_FINE_LOCATION 2>/dev/null; echo location-asked; appops set com.ownyourtv.launcher REQUEST_INSTALL_PACKAGES allow 2>/dev/null; appops write-settings >/dev/null 2>&1; echo install-asked; pm grant com.ownyourtv.launcher android.permission.WRITE_SECURE_SETTINGS 2>/dev/null; echo secure-settings-asked; cmd package compile -m speed -f com.ownyourtv.launcher; cmd package set-home-activity --user 0 com.ownyourtv.launcher/com.gathin.tvhome.MainActivity"
```

What you should see: `location-asked`, `install-asked`, `secure-settings-asked`, `Success`, a `new state: disabled-user` line for each package switched off (none when OwnYourTV was already Home), and no line with `Error` or `Exception`.
If not: stop and run the put-back commands below.

**The permission check.** The three `-asked` lines only show that the TV was asked: Android can refuse without a word. Read what it really gave:

```bash
adb shell "dumpsys package com.ownyourtv.launcher | sed -n '/^ *User 0:/,/^ *User [1-9]/p' | grep -c 'ACCESS_FINE_LOCATION: granted=true'"
adb shell "dumpsys package com.ownyourtv.launcher | grep 'WRITE_SECURE_SETTINGS: granted=true' | grep -vc 'userId=[1-9]'"
adb shell appops get com.ownyourtv.launcher REQUEST_INSTALL_PACKAGES
```

What you should see: a number of 1 or more, again a number of 1 or more, then a line with `REQUEST_INSTALL_PACKAGES: allow`.
If not: ask once more (asking again for one that OwnYourTV already has changes nothing), then run the permission check again:

```bash
adb shell pm grant com.ownyourtv.launcher android.permission.ACCESS_FINE_LOCATION
adb shell pm grant com.ownyourtv.launcher android.permission.WRITE_SECURE_SETTINGS
adb shell appops set com.ownyourtv.launcher REQUEST_INSTALL_PACKAGES allow
adb shell appops write-settings
```

If one is still missing, note which, and go on. Without the first, OwnYourTV cannot show the name of your Wi-Fi network. Without the second, there is no sponsored screensaver, and OwnYourTV cannot switch its remote-button helpers back on. Without the third, the TV asks you before OwnYourTV installs an update.

**The Home check.** Check that Home is OwnYourTV and really starts:

```bash
adb shell "$HOME_QUERY"
adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.HOME
```

What you should see: the first answer's last line starts with `com.ownyourtv.launcher/`; the second shows `Status: ok` and an `Activity:` that starts with `com.ownyourtv.launcher/` (OwnYourTV's Home, or a dialog of its own over it). Press Home on the remote: OwnYourTV appears, with "Welcome to OwnYourTV" the first time (answer it after step 7). A line `Warning: Activity not started, intent has been delivered to currently running top-most instance` is fine: that Home was already on screen.
If not: stop and run the put-back commands below at once.

### 6. Optional: switch off apps you never use

Skip this step if you are not sure. List what is on:

```bash
adb shell pm list packages -e --user 0
```

Never switch off any of these: `android`, `android.ext.services`, `android.ext.shared`, `com.android.sdksandbox`, `com.android.location.fused`, `com.android.systemui`, `com.android.shell`, `com.android.phone`, `com.android.settings`, `com.android.tv.settings`; anything ending in `permissioncontroller`, `packageinstaller`, `ext.services`, `ext.shared` or `modulemetadata`; anything starting with `com.google.android.overlay.modules` or `com.android.providers.`; `com.cltv.mal`, `com.mediatek.tis`, `com.mediatek.tv.service`, `com.mediatek.tv.agent`; OwnYourTV and anything in the Home list of step 5; the TV and input apps (HDMI, tuner, the input menu), the remote, Bluetooth, the on-screen keyboard, the app store and its services. Keep the system updater too. If you do not know what a package does, leave it on.

For each app you are sure about, one at a time, put its name in the first line:

```bash
P=PACKAGE_NAME
echo "$P" >> "$UNDO"
adb shell pm disable-user --user 0 "$P"
```

What you should see: `Package` and the name, then `new state: disabled-user`. After every few, check that Home, an HDMI input and Settings still work.
If not: switch the last ones on again (`adb shell pm enable --user 0 "$P"`).

### 7. Restart once more, then switch debugging off

If you stopped in step 5 and OwnYourTV is not the Home screen of this TV, leave out the restart: go on at "Switch debugging off".

Android writes changes to storage a few seconds later, so wait before the restart:

```bash
sleep 15
adb shell settings get global boot_count
```

What you should see: a number: note it.

Restart the TV once more, from the computer:

```bash
adb reboot
```

OwnYourTV should come up as Home. One minute later, connect again and check that all of it held (with Wireless debugging as in step 5):

```bash
reconnect
adb shell settings get global boot_count
adb shell "$HOME_QUERY"
cat "$UNDO"
adb shell pm list packages -d --user 0
```

What you should see: a higher number than before; a last line about Home that starts with `com.ownyourtv.launcher/`; your undo record (there is none if nothing was switched off); and every name in it once more in the list of switched-off apps.
If not: the same number means that the TV did not really restart: restart it again. If OwnYourTV is not Home, or your stock launcher or the setup wizard is on again, run the put-back commands below at once. If another app is on again, the TV switched it on; OwnYourTV works all the same.

Then the permission check of step 5 once more:

```bash
adb shell "dumpsys package com.ownyourtv.launcher | sed -n '/^ *User 0:/,/^ *User [1-9]/p' | grep -c 'ACCESS_FINE_LOCATION: granted=true'"
adb shell "dumpsys package com.ownyourtv.launcher | grep 'WRITE_SECURE_SETTINGS: granted=true' | grep -vc 'userId=[1-9]'"
adb shell appops get com.ownyourtv.launcher REQUEST_INSTALL_PACKAGES
```

What you should see: the same as in step 5.
If not: ask again as in step 5, and run the permission check once more.

**Switch debugging off.** After this the computer cannot reach the TV, and it is not meant to: do not run `reconnect` again, and leave debugging off. If you used Wireless debugging, run this:

```bash
sleep 15
adb shell "settings put global adb_wifi_enabled 0; settings put global adb_enabled 0"
```

Otherwise this:

```bash
sleep 15
adb shell settings put global adb_enabled 0
```

Then check that the TV refuses connections now (and, if you used Wireless debugging, run the last line again with its last port in place of `5555`):

```bash
adb disconnect
adb connect "$TV:5555"
```

What you should see: `Connection refused`.
If not: `connected` means debugging is still on: switch off USB debugging, Network debugging and Wireless debugging in Developer options, then run the two lines again. A timeout, or `No route to host`, proves nothing: check that the TV is on and that Terminal has the Local Network permission, and try again.

The next time you restart the TV, look in Developer options that debugging is still off.
<!-- typed:macos:end -->

## Linux

<!-- typed:linux:start -->
### 0. Get adb and a folder to work in

Replace `living-room` with a label for this TV only. Use letters, digits and hyphens.

Install adb with your system's package manager, for example `sudo apt install adb` or `sudo dnf install android-tools`. Then:

```bash
FOLDER="$HOME/OwnYourTV/living-room"
mkdir -p "$FOLDER" && cd "$FOLDER"
adb version
```

What you should see: `Android Debug Bridge version` and a number.
If creating or opening the folder failed, stop. If adb is missing, install it as above. Nothing on the TV has changed.

### 1. Connect to the TV

Put your TV's address in the first line, then run:

```bash
TV=192.168.1.50
adb connect "$TV:5555"
adb devices
adb shell getprop ro.build.version.sdk
```

What you should see: `connected to` and the address, once you choose Allow on the TV; in the list, the TV's address followed by `device`; and a number of 26 or more.
If not: `unauthorized` means the TV is still asking: choose Allow and run `adb devices` again. If the connection is refused and the TV has Wireless debugging, switch that on, choose "Pair device with pairing code", and run the two lines below with the two ports the TV shows (the first is next to the six-digit code; type the code when asked; the second is on the main Wireless debugging screen). A number below 26: stop, OwnYourTV cannot be installed on this TV. Nothing on the TV has changed.

```bash
adb pair "$TV:PAIRING_PORT"
adb connect "$TV:PORT"
```

After either connection method, check the TV before downloading anything.

```bash
adb devices
adb shell getprop ro.product.model
adb shell getprop ro.product.device
pwd
ls
```

Only continue if the list shows this TV alone as `device` and both the model and device name appear. If the device name is `R4_GTV`, `R3_GTV`, `R3GS` or `R10G` (ignore case and surrounding spaces), stop and turn debugging off. On these TVs (some Acer, Panasonic, Kalley, Artel and PRISM+ sets) the screen can stay black, or the TV can restart over and over, once the stock launcher is off. Leave the stock launcher and setup wizard enabled.

Confirm the folder belongs to this TV. For a repeat install, check the model and device in each saved state file against the two answers above. Older files may have only the model. If records are mixed, disagree or could belong to another TV, stop. Keep all previous records.

### 2. Download OwnYourTV and check it

```bash
DOWNLOAD_INFO=https://ownyourtv.com/download.json
INFO=$(curl -fsSL "$DOWNLOAD_INFO") && echo "$INFO"
field() { printf '%s' "$INFO" | sed -nE "s/.*\"$1\" *: *\"?([^\",}]*).*/\1/p"; }
CODE=$(field code); MIN_SDK=$(field min_sdk); SHA=$(field sha256); URL=$(field url)
APK="ownyourtv-$CODE.apk"
case "$URL" in */files/"$APK") echo "address OK" ;; *) echo "WRONG ADDRESS: stop" ;; esac
curl -fL -o "$APK" "$URL"
[ "$(sha256sum "$APK" | cut -d' ' -f1)" = "$SHA" ] && echo "MATCH" || echo "NO MATCH: stop"
```

What you should see: the download information, with a `min_sdk` no higher than the number from step 1; then `address OK`; then `MATCH`.
If not: stop and delete the file (`rm "$APK"`). Nothing on the TV has changed.

### 3. Save how the TV is now

```bash
STAMP=$(date +%Y%m%d-%H%M%S)
STATE="ownyourtv-tv-state-$STAMP.txt"
UNDO="ownyourtv-undo-$STAMP.txt"
HOME_QUERY='cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME'
HOME_LIST='cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME'
{
  echo '## pm list packages -e --user 0'; adb shell pm list packages -e --user 0
  echo '## pm list packages -d --user 0'; adb shell pm list packages -d --user 0
  echo "## $HOME_QUERY"; adb shell "$HOME_QUERY"
  echo "## $HOME_LIST"; adb shell "$HOME_LIST"
  echo '## settings get secure enabled_accessibility_services'; adb shell settings get secure enabled_accessibility_services
  echo '## settings get secure accessibility_enabled'; adb shell settings get secure accessibility_enabled
  echo '## settings get secure screensaver_components'; adb shell settings get secure screensaver_components
  echo '## settings get system screen_off_timeout'; adb shell settings get system screen_off_timeout
  echo '## getprop ro.build.version.sdk'; adb shell getprop ro.build.version.sdk
  echo '## getprop ro.product.model'; adb shell getprop ro.product.model
  echo '## getprop ro.product.device'; adb shell getprop ro.product.device
} > "$STATE"
echo "Saved $STATE"
```

What you should see: `Saved ownyourtv-tv-state-` and the date. The file is in the folder, full of `package:` lines.
If not: stop. Nothing on the TV has changed.

### 4. Install

```bash
adb shell pm list packages com.ownyourtv.launcher
adb install -r "$APK"
```

What you should see: the first line prints nothing when OwnYourTV is new to this TV. The install ends with `Success`.
If not: if the TV shows a warning about the app, read it and decide on the TV. `INSTALL_FAILED_UPDATE_INCOMPATIBLE` means the OwnYourTV already on the TV was signed with another key: stop, and do not uninstall it, because that removes this TV's local sign-in information. Unless you have connected an account or saved your recovery code, you may then lose access to your guest earnings. Any other failure: stop. Nothing else on the TV has changed.

Only if the first line printed `package:com.ownyourtv.launcher` (OwnYourTV was already there), also run:

```bash
adb shell am force-stop com.ownyourtv.launcher
adb shell settings get secure enabled_accessibility_services
```

What you should see: the same line as under `enabled_accessibility_services` in your state file.
If not: put the saved values back, with the line from the state file in place of `SAVED_LINE` and the number in place of `SAVED_NUMBER`: `adb shell settings put secure enabled_accessibility_services SAVED_LINE`, then `adb shell settings put secure accessibility_enabled SAVED_NUMBER`.

### 5. Make OwnYourTV the Home screen

The order matters: Android forgets which app is Home when the set of possible Home apps changes.

**Reconnecting.** The TV may have to restart in this step, and it restarts in step 7. This block gives you the command `reconnect`: it tries every ten seconds, for up to two minutes, to reach the TV again. Paste it now; it does nothing until you type `reconnect`:

```bash
reconnect() {
  adb disconnect
  SECONDS=0
  while [ "$SECONDS" -lt 120 ]; do
    adb connect "$TV:${1:-5555}"
    if [ "$(adb -s "$TV:${1:-5555}" get-state 2>/dev/null)" = device ]; then adb devices; return; fi
    sleep 10
  done
  echo "NOT CONNECTED"
}
```

What you should see each time you run `reconnect`: a list with the TV's address followed by `device`.
If not (`NOT CONNECTED`): look at the TV. Is it on? Does it ask "Allow USB debugging?" again (`unauthorized`)? Then choose Allow. In Developer options, is USB debugging still on? With Wireless debugging, switch it on again and run `reconnect PORT` with the port the TV shows now: it has a new port after every restart. If the TV still cannot be reached, stop. If your stock launcher is off by then, run the put-back commands below as soon as the TV answers. Once you have switched debugging off in step 7, do not run `reconnect` again: the connection is meant to be gone.

**If the TV restarts without your asking, or the connection drops,** during this step, change nothing yet (after the restart that this page asks for, simply go on). Reconnect and look at how the TV is:

```bash
reconnect
adb shell settings get global boot_count
adb shell "$HOME_QUERY"
adb shell pm list packages -d --user 0
```

What you should see: the number of times the TV has started, who is Home, and the apps that are switched off. If you had started the put-back commands, finish them. If you chose Continue on OwnYourTV's own screen "Make OwnYourTV your home screen", now or on an earlier day, open OwnYourTV on the TV, let that setup finish with debugging left on, and run the block again. Then go on by what is in the last list:

- Neither your stock launcher nor the setup wizard (`com.google.android.tungsten.setupwraith`): go on at "The start check".
- The setup wizard, but not your stock launcher: if you switched the wizard off yourself in "The restart check", and the TV's number of starts is higher than the one you noted there, the restart is done: go on at "One minute after Home is back". Otherwise do "The restart check".
- Your stock launcher, and the last line about Home starts with `com.ownyourtv.launcher/`: switch nothing else off. Run the "OwnYourTV already Home" block, then the permission check and the Home check.
- Anything else: run the put-back commands below.

An app that is in this list, and under `pm list packages -e` in your state file, belongs in the undo record, whoever switched it off. If it is not there yet, add it: `echo NAME >> "$UNDO"`.

Now find the TV's stock launcher:

```bash
adb shell "$HOME_QUERY"
```

What you should see: a last line that starts with one of `com.google.android.tvlauncher/`, `com.google.android.apps.tv.launcherx/`, `com.google.android.leanbacklauncher/` or `com.mitv.tvhome/`. The part before the `/` is your stock launcher.
If not: a line starting with `com.ownyourtv.launcher/` means OwnYourTV is Home already: nothing will be switched off. Still run the start check below (leave its first line as it is and its last line out), skip the setup wizard and the Wi-Fi check, run the "OwnYourTV already Home" block, then the permission check and the Home check. A line starting with `android/` means the TV has no default Home: run `adb shell "$HOME_LIST"`; if exactly one of the four names above is in it, that is your stock launcher; if not, choose a default Home on the TV first. Anything else: stop. Nothing has been switched off.

**The start check.** Before anything is switched off, check that OwnYourTV really starts. For a moment the TV may show "Make OwnYourTV your home screen": press nothing on it, because it is another way to install, and two installations at once get in each other's way. The last line closes OwnYourTV again (leave it out if OwnYourTV is Home already). Put your stock launcher in the first line, then run:

```bash
STOCK=com.google.android.apps.tv.launcherx
adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.HOME -n com.ownyourtv.launcher/com.gathin.tvhome.MainActivity --ez com.ownyourtv.launcher.COMPUTER_INSTALL true
adb shell am force-stop com.ownyourtv.launcher
```

What you should see: `Status: ok`, no line that starts with `Error`, and OwnYourTV on the TV for a moment.
If not: when OwnYourTV is Home already, or the setup wizard is off, run the put-back commands below. Otherwise stop: nothing has been switched off and the TV's own Home is as it was.

Only if OwnYourTV was on this TV before step 4: closing it can switch its remote-button helpers off. Run `adb shell settings get secure enabled_accessibility_services` once more, and if the answer is not the line in your state file, put the saved values back as in step 4.

Then see whether the setup wizard can take Home (Google TV):

```bash
adb shell "$HOME_LIST" | grep setupwraith
adb shell pm list packages -d --user 0 com.google.android.tungsten.setupwraith
```

What you should see: if both print nothing, go on at "Switch the stock launcher off". If only the second prints a line, the setup wizard is off already: skip the Wi-Fi check, but do the restart check. If the first prints a line, the setup wizard has to be switched off before the stock launcher. Check first who owns the saved Wi-Fi networks:

```bash
adb shell "dumpsys wifi | grep -o 'cname=[^ ]*'"
```

What you should see: one or more `cname=` lines, none of them containing `setupwraith`.
If not (nothing at all, or a line with `setupwraith`): stop here. OwnYourTV is installed but not Home, and nothing has been switched off. A Wi-Fi network saved during the TV's first setup belongs to the setup wizard, and switching the wizard off deletes that network, so the TV would drop off Wi-Fi. On the TV, with your Wi-Fi password ready, forget every saved network and join yours again (Settings > Network & Internet), then run step 5 again. On some Google TV sticks and boxes, switching the wizard off also stops casting from a phone to the TV until it is switched on again.

**The restart check.** Some TVs switch the setup wizard on again at every start, and with the stock launcher off the screen would then stay black. So switch the wizard off alone first (leave the first two lines out if it is off already), while the stock launcher is still on:

```bash
echo com.google.android.tungsten.setupwraith >> "$UNDO"
adb shell pm disable-user --user 0 com.google.android.tungsten.setupwraith
adb shell settings get global boot_count
sleep 15
```

What you should see: `new state: disabled-user`, then a number: note it. Now press Home on the remote. If the screen is black or shows the setup wizard, do not restart the TV: run the put-back commands below, from "Then put the stock Home back", and stop.

Restart the TV from the computer:

```bash
adb reboot
```

The TV comes back on its own Home for the moment. If it does not restart, use the remote: Settings > System > Restart.

One minute after Home is back, connect again and look (with Wireless debugging: switch it on again if it is off, and put its new port behind `reconnect`):

```bash
reconnect
adb shell settings get global boot_count
adb shell pm list packages -d --user 0 com.google.android.tungsten.setupwraith
```

What you should see: the TV as `device`, a higher number than before, then `package:com.google.android.tungsten.setupwraith`.
If the number is the same, the TV did not really restart: restart it again. If the last line prints nothing, this TV switches the wizard on again at every start: stop. OwnYourTV cannot be the Home screen of this TV, and its own Home is as it was. Go to step 7.

Then do the start check once more, closing OwnYourTV again. As before, press nothing on the TV:

```bash
adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.HOME -n com.ownyourtv.launcher/com.gathin.tvhome.MainActivity --ez com.ownyourtv.launcher.COMPUTER_INSTALL true
adb shell am force-stop com.ownyourtv.launcher
```

What you should see: the same as in the start check. If OwnYourTV was on this TV before step 4, look at its remote-button helpers again too.
If not: run the put-back commands below, from "Then put the stock Home back", and stop.

Now, on every TV, with or without a setup wizard, look once more who is Home, right before anything is switched off. It can have changed, above all over a restart:

```bash
adb shell "$HOME_QUERY"
```

What you should see: a last line that starts with your stock launcher: run the first of the two blocks below. If it starts with `com.ownyourtv.launcher/`, OwnYourTV is Home already: run only the second block, "OwnYourTV already Home".
If not: with anything else, run the put-back commands below, and stop.

Run one of the two blocks. Each also asks the TV to give OwnYourTV the permission `WRITE_SECURE_SETTINGS`. It lets OwnYourTV change every secure and global setting of the TV; OwnYourTV uses it for the TV's screensaver choice and the delay before it starts, and to switch its remote-button helpers back on. If the TV refuses it, the install goes on without it.

Switch the stock launcher off:

```bash
echo "$STOCK" >> "$UNDO"
adb shell "pm grant com.ownyourtv.launcher android.permission.ACCESS_FINE_LOCATION 2>/dev/null; echo location-asked; appops set com.ownyourtv.launcher REQUEST_INSTALL_PACKAGES allow 2>/dev/null; appops write-settings >/dev/null 2>&1; echo install-asked; pm grant com.ownyourtv.launcher android.permission.WRITE_SECURE_SETTINGS 2>/dev/null; echo secure-settings-asked; cmd package compile -m speed -f com.ownyourtv.launcher; pm disable-user --user 0 $STOCK; cmd package set-home-activity --user 0 com.ownyourtv.launcher/com.gathin.tvhome.MainActivity"
```

OwnYourTV already Home (nothing is switched off):

```bash
adb shell "pm grant com.ownyourtv.launcher android.permission.ACCESS_FINE_LOCATION 2>/dev/null; echo location-asked; appops set com.ownyourtv.launcher REQUEST_INSTALL_PACKAGES allow 2>/dev/null; appops write-settings >/dev/null 2>&1; echo install-asked; pm grant com.ownyourtv.launcher android.permission.WRITE_SECURE_SETTINGS 2>/dev/null; echo secure-settings-asked; cmd package compile -m speed -f com.ownyourtv.launcher; cmd package set-home-activity --user 0 com.ownyourtv.launcher/com.gathin.tvhome.MainActivity"
```

What you should see: `location-asked`, `install-asked`, `secure-settings-asked`, `Success`, a `new state: disabled-user` line for each package switched off (none when OwnYourTV was already Home), and no line with `Error` or `Exception`.
If not: stop and run the put-back commands below.

**The permission check.** The three `-asked` lines only show that the TV was asked: Android can refuse without a word. Read what it really gave:

```bash
adb shell "dumpsys package com.ownyourtv.launcher | sed -n '/^ *User 0:/,/^ *User [1-9]/p' | grep -c 'ACCESS_FINE_LOCATION: granted=true'"
adb shell "dumpsys package com.ownyourtv.launcher | grep 'WRITE_SECURE_SETTINGS: granted=true' | grep -vc 'userId=[1-9]'"
adb shell appops get com.ownyourtv.launcher REQUEST_INSTALL_PACKAGES
```

What you should see: a number of 1 or more, again a number of 1 or more, then a line with `REQUEST_INSTALL_PACKAGES: allow`.
If not: ask once more (asking again for one that OwnYourTV already has changes nothing), then run the permission check again:

```bash
adb shell pm grant com.ownyourtv.launcher android.permission.ACCESS_FINE_LOCATION
adb shell pm grant com.ownyourtv.launcher android.permission.WRITE_SECURE_SETTINGS
adb shell appops set com.ownyourtv.launcher REQUEST_INSTALL_PACKAGES allow
adb shell appops write-settings
```

If one is still missing, note which, and go on. Without the first, OwnYourTV cannot show the name of your Wi-Fi network. Without the second, there is no sponsored screensaver, and OwnYourTV cannot switch its remote-button helpers back on. Without the third, the TV asks you before OwnYourTV installs an update.

**The Home check.** Check that Home is OwnYourTV and really starts:

```bash
adb shell "$HOME_QUERY"
adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.HOME
```

What you should see: the first answer's last line starts with `com.ownyourtv.launcher/`; the second shows `Status: ok` and an `Activity:` that starts with `com.ownyourtv.launcher/` (OwnYourTV's Home, or a dialog of its own over it). Press Home on the remote: OwnYourTV appears, with "Welcome to OwnYourTV" the first time (answer it after step 7). A line `Warning: Activity not started, intent has been delivered to currently running top-most instance` is fine: that Home was already on screen.
If not: stop and run the put-back commands below at once.

### 6. Optional: switch off apps you never use

Skip this step if you are not sure. List what is on:

```bash
adb shell pm list packages -e --user 0
```

Never switch off any of these: `android`, `android.ext.services`, `android.ext.shared`, `com.android.sdksandbox`, `com.android.location.fused`, `com.android.systemui`, `com.android.shell`, `com.android.phone`, `com.android.settings`, `com.android.tv.settings`; anything ending in `permissioncontroller`, `packageinstaller`, `ext.services`, `ext.shared` or `modulemetadata`; anything starting with `com.google.android.overlay.modules` or `com.android.providers.`; `com.cltv.mal`, `com.mediatek.tis`, `com.mediatek.tv.service`, `com.mediatek.tv.agent`; OwnYourTV and anything in the Home list of step 5; the TV and input apps (HDMI, tuner, the input menu), the remote, Bluetooth, the on-screen keyboard, the app store and its services. Keep the system updater too. If you do not know what a package does, leave it on.

For each app you are sure about, one at a time, put its name in the first line:

```bash
P=PACKAGE_NAME
echo "$P" >> "$UNDO"
adb shell pm disable-user --user 0 "$P"
```

What you should see: `Package` and the name, then `new state: disabled-user`. After every few, check that Home, an HDMI input and Settings still work.
If not: switch the last ones on again (`adb shell pm enable --user 0 "$P"`).

### 7. Restart once more, then switch debugging off

If you stopped in step 5 and OwnYourTV is not the Home screen of this TV, leave out the restart: go on at "Switch debugging off".

Android writes changes to storage a few seconds later, so wait before the restart:

```bash
sleep 15
adb shell settings get global boot_count
```

What you should see: a number: note it.

Restart the TV once more, from the computer:

```bash
adb reboot
```

OwnYourTV should come up as Home. One minute later, connect again and check that all of it held (with Wireless debugging as in step 5):

```bash
reconnect
adb shell settings get global boot_count
adb shell "$HOME_QUERY"
cat "$UNDO"
adb shell pm list packages -d --user 0
```

What you should see: a higher number than before; a last line about Home that starts with `com.ownyourtv.launcher/`; your undo record (there is none if nothing was switched off); and every name in it once more in the list of switched-off apps.
If not: the same number means that the TV did not really restart: restart it again. If OwnYourTV is not Home, or your stock launcher or the setup wizard is on again, run the put-back commands below at once. If another app is on again, the TV switched it on; OwnYourTV works all the same.

Then the permission check of step 5 once more:

```bash
adb shell "dumpsys package com.ownyourtv.launcher | sed -n '/^ *User 0:/,/^ *User [1-9]/p' | grep -c 'ACCESS_FINE_LOCATION: granted=true'"
adb shell "dumpsys package com.ownyourtv.launcher | grep 'WRITE_SECURE_SETTINGS: granted=true' | grep -vc 'userId=[1-9]'"
adb shell appops get com.ownyourtv.launcher REQUEST_INSTALL_PACKAGES
```

What you should see: the same as in step 5.
If not: ask again as in step 5, and run the permission check once more.

**Switch debugging off.** After this the computer cannot reach the TV, and it is not meant to: do not run `reconnect` again, and leave debugging off. If you used Wireless debugging, run this:

```bash
sleep 15
adb shell "settings put global adb_wifi_enabled 0; settings put global adb_enabled 0"
```

Otherwise this:

```bash
sleep 15
adb shell settings put global adb_enabled 0
```

Then check that the TV refuses connections now (and, if you used Wireless debugging, run the last line again with its last port in place of `5555`):

```bash
adb disconnect
adb connect "$TV:5555"
```

What you should see: `Connection refused`.
If not: `connected` means debugging is still on: switch off USB debugging, Network debugging and Wireless debugging in Developer options, then run the two lines again. A timeout proves nothing: check that the TV is on and try again.

The next time you restart the TV, look in Developer options that debugging is still off.
<!-- typed:linux:end -->

## Next, on the TV

<!-- typed:after:start -->
1. OwnYourTV greets you and asks you to choose an advertising level. Off shows no ads and earns nothing.
2. With a level that shows ads, it asks whether you are 18 or older and shows its conditions. Choose "I accept" if you agree.
3. It shows your recovery code. Write it down and keep it private: until you connect an account, it is the only way to keep this TV's earnings if the TV is reset. Do not show it to anyone, and never give it to an AI agent.
4. To connect the TV to your account: Earnings, at the top of Home, then "Connect an account". Scan the QR code with your phone, or open my.ownyourtv.com/link and enter the code the TV shows.
<!-- typed:after:end -->

## Put everything back

Switch debugging on again first, as in "Before you start, on the TV". You need the
undo record (`ownyourtv-undo-...txt`) and the state file from the install. If the install wrote more than one
undo record, run step 2 once for each from this TV's folder. If older files share a folder, separate them
only if you can tell which TV each belongs to. Stop if unsure. These steps also work on the TVs that the install refuses.

Without a computer, the TV's own Settings can switch the stock launcher on again: Settings > Apps, show the
system apps, choose the stock launcher, then Enable. Choose it as Home if the TV asks.

### Windows (PowerShell)

<!-- typed:put-back-windows:start -->
#### 1. The TV's screensaver and the stock Home

Confirm which TV you are restoring before reading any records. Replace `living-room` with the folder label you used for this TV. Check it even for two identical TVs. Use only this TV's files. Enter the TV's address, the undo record that lists the stock launcher, that launcher's name and the oldest state file for this TV in the first four lines. If you use Wireless debugging, replace `5555` with its connection port.

```powershell
$tv = '192.168.1.50'
$undo = 'ownyourtv-undo-YYYYMMDD-HHMMSS.txt'
$stock = 'com.google.android.apps.tv.launcherx'
$state = 'ownyourtv-tv-state-YYYYMMDD-HHMMSS.txt'
& {
  Set-Location -LiteralPath "$HOME\OwnYourTV\living-room" -ErrorAction Stop
  adb connect "${tv}:5555"
  adb devices
  foreach ($key in 'model','device') {
    $live = adb shell getprop "ro.product.$key"
    if ($LASTEXITCODE -ne 0 -or -not "$live".Trim()) { throw "Stop. Cannot read $key." }
    $saved = Select-String -LiteralPath $state -SimpleMatch "## getprop ro.product.$key" -Context 0,1 -ErrorAction Stop
    if (-not $saved -and $key -eq 'device') { 'Older record. Confirm this TV by its folder and model.'; continue }
    if (-not $saved -or $saved.Context.PostContext[0] -ne $live) { throw "Stop. Wrong or missing $key." }
    "$key matches $live"
  }
  Get-Content -LiteralPath $undo -ErrorAction Stop
  adb shell settings get secure screensaver_components
}
```

Stop if any command failed, if more than one TV is connected or if any record could belong to a different TV. Check that the model and device match the state file (older files may have only the model), and that the stock launcher matches the undo record. If unsure, change nothing.

Only if the last line printed `com.ownyourtv.launcher/com.ownyourtv.launcher.SponsoredDream`, OwnYourTV runs the TV's screensaver: give the TV its own back first. Put the values your state file saved under `settings get system screen_off_timeout` and `settings get secure screensaver_components` in the first two lines, then run:

```powershell
$delay = 'SAVED_DELAY'
$saver = 'SAVED_SCREENSAVER'
adb shell settings put system screen_off_timeout $delay
if ($saver -eq 'null') { adb shell settings delete secure screensaver_components } else { adb shell settings put secure screensaver_components $saver }
adb shell settings get system screen_off_timeout
adb shell settings get secure screensaver_components
```

What you should see: the two values from your state file again (`null` for the screensaver when that is what it saved: on Google TV it usually is).
If not: run the block again. If your state file does not have these two lines, run only `adb shell settings delete secure screensaver_components`; the delay stays as it is.

Then put the stock Home back:

```powershell
adb shell "pm enable --user 0 $stock; cmd package set-home-activity --user 0 `$(cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME $stock | tail -n 1)"
```

Only if the undo record lists `com.google.android.tungsten.setupwraith`, also run:

```powershell
adb shell "pm enable --user 0 com.google.android.tungsten.setupwraith; cmd package set-home-activity --user 0 `$(cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME $stock | tail -n 1)"
```

Check:

```powershell
adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME
adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.HOME
```

What you should see: the first answer's last line starts with your stock launcher and a `/`; the second shows `Status: ok` and an `Activity:` of your stock launcher. Press Home on the remote: the TV's own Home screen appears. A line `Warning: Activity not started, intent has been delivered to currently running top-most instance` is fine: that Home was already on screen.
If not: run the command that puts the stock Home back once more and check again. If it still fails, use the TV's own Settings as described above.

#### 2. The other apps

```powershell
$offBefore = @(); $inOff = $false; foreach ($l in Get-Content $state) { if ($l -match '## ') { $inOff = $l -match '## pm list packages -d' } elseif ($inOff -and $l -match '^package:(\S+)') { $offBefore += $Matches[1] } }
Get-Content $undo | Where-Object { $_ -match '^[A-Za-z_][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$' -and $_ -notin @($stock, 'com.google.android.tungsten.setupwraith') -and $_ -notin $offBefore } | ForEach-Object { adb shell pm enable --user 0 $_ }
adb shell pm list packages -d --user 0
```

What you should see: `new state: enabled` for each app in the undo record that was on before OwnYourTV, and a list of switched-off packages that matches the `pm list packages -d` part of your state file.
If not: switch on only an app that is in the undo record and is not under `pm list packages -d` in your state file: `adb shell pm enable --user 0 NAME`. An app your state file lists as switched off was off before OwnYourTV: leave it off.

#### 3. Optional: remove OwnYourTV

OwnYourTV can stay installed. Uninstalling it removes this TV's local sign-in information. Before uninstalling, connect the TV to your account (Earnings, then "Connect an account") or write down its recovery code (Launcher settings > Recovery code) and keep it private. Without either, you may lose access to your guest earnings. Only after step 1 showed the TV's own Home working:

```powershell
adb uninstall com.ownyourtv.launcher
adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME
```

What you should see: `Success`, then a last line that still starts with your stock launcher.
If not: run step 1 again.

#### 4. Switch debugging off

```powershell
Start-Sleep -Seconds 15
adb shell settings put global adb_enabled 0
adb disconnect
adb connect "${tv}:5555"
```

If you used Wireless debugging, put `"settings put global adb_wifi_enabled 0; settings put global adb_enabled 0"` (with the quotes) after `adb shell` instead.

What you should see: the connection is refused (`actively refused it`). If you used Wireless debugging, run the last line again with its port in place of `5555`: it must be refused too.
If not: `connected` means debugging is still on: switch off USB debugging, Network debugging and Wireless debugging in Developer options, then run the last two lines again. If it waits and then says it timed out, that proves nothing: check that the TV is on and try again.

Last, restart the TV from its power menu. The TV's own Home should come up. Then run `adb connect "${tv}:5555"` once more, and the Wireless debugging port if you used one: each must be refused again.
<!-- typed:put-back-windows:end -->

### macOS (Terminal)

<!-- typed:put-back-macos:start -->
#### 1. The TV's screensaver and the stock Home

Confirm which TV you are restoring before reading any records. Replace `living-room` with the folder label you used for this TV. Check it even for two identical TVs. Use only this TV's files. Enter the TV's address, the undo record that lists the stock launcher, that launcher's name and the oldest state file for this TV in the first four lines. If you use Wireless debugging, replace `5555` with its connection port.

```bash
TV=192.168.1.50
UNDO=ownyourtv-undo-YYYYMMDD-HHMMSS.txt
STOCK=com.google.android.apps.tv.launcherx
STATE=ownyourtv-tv-state-YYYYMMDD-HHMMSS.txt
cd "$HOME/OwnYourTV/living-room" && {
  adb connect "$TV:5555"
  adb devices
  matches_tv() {
    for key in model device; do
      live=$(adb shell getprop "ro.product.$key") || return 1
      [ -n "$live" ] || return 1
      if [ "$key" = device ] && ! grep -Fxq "## getprop ro.product.device" "$STATE"; then
        echo "Older record. Confirm this TV by its folder and model."
        continue
      fi
      saved=$(awk -v heading="## getprop ro.product.$key" '$0 == heading {getline; print}' "$STATE")
      [ "$live" = "$saved" ] || return 1
      echo "$key matches $live"
    done
  }
  matches_tv && cat "$UNDO" && adb shell settings get secure screensaver_components || echo "STOP. Check the TV and files."
}
```

Stop if any command failed, if more than one TV is connected or if any record could belong to a different TV. Check that the model and device match the state file (older files may have only the model), and that the stock launcher matches the undo record. If unsure, change nothing.

Only if the last line printed `com.ownyourtv.launcher/com.ownyourtv.launcher.SponsoredDream`, OwnYourTV runs the TV's screensaver: give the TV its own back first. Put the values your state file saved under `settings get system screen_off_timeout` and `settings get secure screensaver_components` in the first two lines, then run:

```bash
DELAY=SAVED_DELAY
SAVER=SAVED_SCREENSAVER
adb shell settings put system screen_off_timeout "$DELAY"
if [ "$SAVER" = null ]; then adb shell settings delete secure screensaver_components; else adb shell settings put secure screensaver_components "$SAVER"; fi
adb shell settings get system screen_off_timeout
adb shell settings get secure screensaver_components
```

What you should see: the two values from your state file again (`null` for the screensaver when that is what it saved: on Google TV it usually is).
If not: run the block again. If your state file does not have these two lines, run only `adb shell settings delete secure screensaver_components`; the delay stays as it is.

Then put the stock Home back:

```bash
adb shell "pm enable --user 0 $STOCK; cmd package set-home-activity --user 0 \$(cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME $STOCK | tail -n 1)"
```

Only if the undo record lists `com.google.android.tungsten.setupwraith`, also run:

```bash
adb shell "pm enable --user 0 com.google.android.tungsten.setupwraith; cmd package set-home-activity --user 0 \$(cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME $STOCK | tail -n 1)"
```

Check:

```bash
adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME
adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.HOME
```

What you should see: the first answer's last line starts with your stock launcher and a `/`; the second shows `Status: ok` and an `Activity:` of your stock launcher. Press Home on the remote: the TV's own Home screen appears. A line `Warning: Activity not started, intent has been delivered to currently running top-most instance` is fine: that Home was already on screen.
If not: run the command that puts the stock Home back once more and check again. If it still fails, use the TV's own Settings as described above.

#### 2. The other apps

```bash
tr -d '\r' < "$STATE" | awk '/^## /{d=($0 ~ /^## pm list packages -d/); next} d && /^package:/{sub(/^package:/,""); print}' > ownyourtv-off-before.txt
tr -d '\r' < "$UNDO" | grep -E '^[A-Za-z_][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$' | grep -vxF -e "$STOCK" -e com.google.android.tungsten.setupwraith | grep -vxF -f ownyourtv-off-before.txt | while read -r p; do adb shell pm enable --user 0 "$p" < /dev/null; done
adb shell pm list packages -d --user 0
```

What you should see: `new state: enabled` for each app in the undo record that was on before OwnYourTV, and a list of switched-off packages that matches the `pm list packages -d` part of your state file.
If not: switch on only an app that is in the undo record and is not under `pm list packages -d` in your state file: `adb shell pm enable --user 0 NAME`. An app your state file lists as switched off was off before OwnYourTV: leave it off.

#### 3. Optional: remove OwnYourTV

OwnYourTV can stay installed. Uninstalling it removes this TV's local sign-in information. Before uninstalling, connect the TV to your account (Earnings, then "Connect an account") or write down its recovery code (Launcher settings > Recovery code) and keep it private. Without either, you may lose access to your guest earnings. Only after step 1 showed the TV's own Home working:

```bash
adb uninstall com.ownyourtv.launcher
adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME
```

What you should see: `Success`, then a last line that still starts with your stock launcher.
If not: run step 1 again.

#### 4. Switch debugging off

```bash
sleep 15
adb shell settings put global adb_enabled 0
adb disconnect
adb connect "$TV:5555"
```

If you used Wireless debugging, put `"settings put global adb_wifi_enabled 0; settings put global adb_enabled 0"` (with the quotes) after `adb shell` instead.

What you should see: `Connection refused`. If you used Wireless debugging, run the last line again with its port in place of `5555`: it must be refused too.
If not: `connected` means debugging is still on: switch off USB debugging, Network debugging and Wireless debugging in Developer options, then run the last two lines again. A timeout, or `No route to host`, proves nothing: check that the TV is on and that Terminal has the Local Network permission, and try again.

Last, restart the TV from its power menu. The TV's own Home should come up. Then run `adb connect "$TV:5555"` once more, and the Wireless debugging port if you used one: each must be refused again.
<!-- typed:put-back-macos:end -->

### Linux

<!-- typed:put-back-linux:start -->
#### 1. The TV's screensaver and the stock Home

Confirm which TV you are restoring before reading any records. Replace `living-room` with the folder label you used for this TV. Check it even for two identical TVs. Use only this TV's files. Enter the TV's address, the undo record that lists the stock launcher, that launcher's name and the oldest state file for this TV in the first four lines. If you use Wireless debugging, replace `5555` with its connection port.

```bash
TV=192.168.1.50
UNDO=ownyourtv-undo-YYYYMMDD-HHMMSS.txt
STOCK=com.google.android.apps.tv.launcherx
STATE=ownyourtv-tv-state-YYYYMMDD-HHMMSS.txt
cd "$HOME/OwnYourTV/living-room" && {
  adb connect "$TV:5555"
  adb devices
  matches_tv() {
    for key in model device; do
      live=$(adb shell getprop "ro.product.$key") || return 1
      [ -n "$live" ] || return 1
      if [ "$key" = device ] && ! grep -Fxq "## getprop ro.product.device" "$STATE"; then
        echo "Older record. Confirm this TV by its folder and model."
        continue
      fi
      saved=$(awk -v heading="## getprop ro.product.$key" '$0 == heading {getline; print}' "$STATE")
      [ "$live" = "$saved" ] || return 1
      echo "$key matches $live"
    done
  }
  matches_tv && cat "$UNDO" && adb shell settings get secure screensaver_components || echo "STOP. Check the TV and files."
}
```

Stop if any command failed, if more than one TV is connected or if any record could belong to a different TV. Check that the model and device match the state file (older files may have only the model), and that the stock launcher matches the undo record. If unsure, change nothing.

Only if the last line printed `com.ownyourtv.launcher/com.ownyourtv.launcher.SponsoredDream`, OwnYourTV runs the TV's screensaver: give the TV its own back first. Put the values your state file saved under `settings get system screen_off_timeout` and `settings get secure screensaver_components` in the first two lines, then run:

```bash
DELAY=SAVED_DELAY
SAVER=SAVED_SCREENSAVER
adb shell settings put system screen_off_timeout "$DELAY"
if [ "$SAVER" = null ]; then adb shell settings delete secure screensaver_components; else adb shell settings put secure screensaver_components "$SAVER"; fi
adb shell settings get system screen_off_timeout
adb shell settings get secure screensaver_components
```

What you should see: the two values from your state file again (`null` for the screensaver when that is what it saved: on Google TV it usually is).
If not: run the block again. If your state file does not have these two lines, run only `adb shell settings delete secure screensaver_components`; the delay stays as it is.

Then put the stock Home back:

```bash
adb shell "pm enable --user 0 $STOCK; cmd package set-home-activity --user 0 \$(cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME $STOCK | tail -n 1)"
```

Only if the undo record lists `com.google.android.tungsten.setupwraith`, also run:

```bash
adb shell "pm enable --user 0 com.google.android.tungsten.setupwraith; cmd package set-home-activity --user 0 \$(cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME $STOCK | tail -n 1)"
```

Check:

```bash
adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME
adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.HOME
```

What you should see: the first answer's last line starts with your stock launcher and a `/`; the second shows `Status: ok` and an `Activity:` of your stock launcher. Press Home on the remote: the TV's own Home screen appears. A line `Warning: Activity not started, intent has been delivered to currently running top-most instance` is fine: that Home was already on screen.
If not: run the command that puts the stock Home back once more and check again. If it still fails, use the TV's own Settings as described above.

#### 2. The other apps

```bash
tr -d '\r' < "$STATE" | awk '/^## /{d=($0 ~ /^## pm list packages -d/); next} d && /^package:/{sub(/^package:/,""); print}' > ownyourtv-off-before.txt
tr -d '\r' < "$UNDO" | grep -E '^[A-Za-z_][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$' | grep -vxF -e "$STOCK" -e com.google.android.tungsten.setupwraith | grep -vxF -f ownyourtv-off-before.txt | while read -r p; do adb shell pm enable --user 0 "$p" < /dev/null; done
adb shell pm list packages -d --user 0
```

What you should see: `new state: enabled` for each app in the undo record that was on before OwnYourTV, and a list of switched-off packages that matches the `pm list packages -d` part of your state file.
If not: switch on only an app that is in the undo record and is not under `pm list packages -d` in your state file: `adb shell pm enable --user 0 NAME`. An app your state file lists as switched off was off before OwnYourTV: leave it off.

#### 3. Optional: remove OwnYourTV

OwnYourTV can stay installed. Uninstalling it removes this TV's local sign-in information. Before uninstalling, connect the TV to your account (Earnings, then "Connect an account") or write down its recovery code (Launcher settings > Recovery code) and keep it private. Without either, you may lose access to your guest earnings. Only after step 1 showed the TV's own Home working:

```bash
adb uninstall com.ownyourtv.launcher
adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME
```

What you should see: `Success`, then a last line that still starts with your stock launcher.
If not: run step 1 again.

#### 4. Switch debugging off

```bash
sleep 15
adb shell settings put global adb_enabled 0
adb disconnect
adb connect "$TV:5555"
```

If you used Wireless debugging, put `"settings put global adb_wifi_enabled 0; settings put global adb_enabled 0"` (with the quotes) after `adb shell` instead.

What you should see: `Connection refused`. If you used Wireless debugging, run the last line again with its port in place of `5555`: it must be refused too.
If not: `connected` means debugging is still on: switch off USB debugging, Network debugging and Wireless debugging in Developer options, then run the last two lines again. A timeout proves nothing: check that the TV is on and try again.

Last, restart the TV from its power menu. The TV's own Home should come up. Then run `adb connect "$TV:5555"` once more, and the Wireless debugging port if you used one: each must be refused again.
<!-- typed:put-back-linux:end -->
