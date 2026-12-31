# OwnYourTV: prompts for an AI agent

Three prompts for an AI agent that can run commands on your computer (Windows, macOS or Linux). Copy one
whole prompt, paste it into the agent, and follow along with the TV remote in your hand.

- **Install OwnYourTV** downloads OwnYourTV, checks it, installs it and makes it the TV's Home screen.
- **Put everything back** undoes what the install changed.
- **An update brought the clutter back** is for after a system update on the TV switched apps on again.

The agent needs nothing from this repository: only Android's own `adb` tool, the computer's own download and
checksum tools, and `apksigner` for one check. Without an agent, the same steps can be typed by hand:
[docs/install/typed-commands.md](docs/install/typed-commands.md).

For the website: each prompt is the text between its two HTML comment markers, `prompt:install:start` and
`prompt:install:end` (then the same for `put-back` and `update`), lifted exactly. The install prompt names the
download address on one line that begins `Download information: `. A local test replaces only the address on
that line, with `http://<PC address>:8790/download.json`.

## Install OwnYourTV

<!-- prompt:install:start -->
Please help me install OwnYourTV on my TV. OwnYourTV is a Home screen app for Android TV and Google TV. You work from this computer, over my home network, with Android's `adb` tool. This prompt is complete on its own: there is no source code to fetch and no other file to read. Go one step at a time. Before each step, tell me in plain words what it does; after it, tell me what you found.

Download information: https://ownyourtv.com/download.json

Rules for the whole session
- Ask me before every step that changes anything on the TV, and wait for my yes.
- If something is not as this prompt describes, or a command answers in a way you did not expect, stop, tell me plainly what you saw, and wait. Do not look for a way around it, and do not repeat a failing command in a loop.
- One exception, to reconnect: whenever the TV restarts or the connection drops, tell me, run `adb disconnect TV_IP:PORT`, then try `adb connect TV_IP:PORT` every 10 seconds for at most two minutes, until `adb devices` shows the TV as `device`. `unauthorized` means that the TV asks "Allow USB debugging?" again: ask me to choose Allow. If it does not come back, ask me whether the TV is on, and to look in Developer options whether USB debugging is still on. With Wireless debugging, ask me to switch it on again and to read you the new port. If the TV still cannot be reached, stop and tell me. This exception ends when you switch debugging off in step 7: from then on the connection is meant to be gone. Do not reconnect, and never ask me to switch debugging on again.
- If you have to stop for good, first offer to switch debugging off, as step 7 describes.
- Never uninstall anything from the TV. Never use root. Never try to get around a warning or a protection the TV shows.
- Never take a screenshot or a recording of the TV's screen. Ask me what I see instead.
- Never print, save or repeat a code, key or password: not the TV's recovery code, not a code for connecting an account, not the keys `adb` keeps on this computer. A pairing code is used once, in the one command that needs it, and nowhere else. Never read OwnYourTV's own files on the TV.
- Never start an app on the TV just to find out what it is: some service and factory apps change hidden settings when they start. `dumpsys package NAME` tells you about a package without starting it.
- Do not search my network for devices. Ask me for the TV's address.
- Download OwnYourTV only from the address on the "Download information" line and the file address it gives you.
- Work in a separate folder for each TV under OwnYourTV in my home folder. Ask me for a short label such as living-room. Keep all files for that TV together and tell me the path. Do not save addresses, serial numbers, account details or network names.
- If `adb devices` lists more than one device, name the TV on every command (`adb -s TV_IP:PORT ...`).
- Make sure each command reaches the TV's shell exactly as written here, with its quotes, `$`, `;` and `|`. If your shell would change them, send the command another way (for example through standard input, with plain line ends and no carriage return).
- Commands below that start with `adb` run on this computer; the others run on the TV with `adb shell`.

1. Check the TV and connect to it
- Ask me which TV or box this is. If it is a Samsung, LG or Roku TV, or any TV whose system is not Android TV or Google TV, stop and tell me that OwnYourTV cannot be installed on it.
- Check that `adb` works here (`adb version`). If it is missing, ask me, then get Android's official SDK Platform-Tools for this computer: on Windows the platform-tools zip from the Android developers' site (unpack it and use the `adb.exe` inside); on macOS the Homebrew package `android-platform-tools`; on Linux the distribution's `adb` or `android-tools` package.
- Tell me what to do on the TV with the remote:
  a. Open Settings, then About (Android TV: Settings > Device Preferences > About; Google TV: Settings > System > About). Select Build seven times (on Google TV it is called Android TV OS build), until the TV says I am a developer.
  b. Go back and open Developer options (under Device Preferences, or under System on Google TV). Switch on USB debugging. If there is also a Network debugging or ADB debugging switch, switch that on too.
  c. Read you the TV's IP address (Settings > Network & Internet, then the network it is on).
- Connect: `adb connect TV_IP:5555`. The TV asks "Allow USB debugging?": tell me to tick "Always allow from this computer" and choose Allow, because the TV restarts during the install. `adb devices` must then show the TV as `device`; `unauthorized` means the question is still waiting on the TV.
- If port 5555 refuses and the TV runs Android 11 or newer, use Wireless debugging instead. Tell me to open Developer options > Wireless debugging, switch it on and choose "Pair device with pairing code". The TV shows an address with a port, and a six-digit code. Run `adb pair TV_IP:PAIRING_PORT` and let me type the code at its prompt; if I read the code out to you instead, use it only in that command. Then `adb connect TV_IP:PORT`, with the port shown on the main Wireless debugging screen (a different port from the pairing one). Remember the last such port you connected to: it is checked again at the end. If the connection drops later, Wireless debugging may have switched itself off: ask me to switch it on again.
- On macOS, if `adb` answers "No route to host" while the TV is on, macOS is blocking the local network for this terminal app: ask me to allow it under System Settings > Privacy & Security > Local Network, and to quit and reopen it.
- If none of this connects, stop and tell me: some TVs do not allow debugging over the network.
- Read the TV's Android level: `getprop ro.build.version.sdk`. OwnYourTV needs 26 (Android 8.0) or higher. Below 26, stop: it cannot be installed on this TV.
- Read `getprop ro.product.device` and `getprop ro.product.model`. Stop if either is missing. If the device is `R4_GTV`, `R3_GTV`, `R3GS` or `R10G` (ignore case and surrounding spaces), stop before installing anything. On these TVs (some Acer, Panasonic, Kalley, Artel and PRISM+ sets) the screen can stay black, or the TV can restart over and over, once the stock launcher is off. Leave the stock launcher and setup wizard enabled and help me switch debugging off.
- Confirm the folder label and the TV with me, even for two identical TVs. Use a new folder for a new TV. For a repeat install use this TV's original folder. Compare the saved model and device in each state file with the TV before continuing. Older files may have only the model. If records disagree, are mixed or cannot be attributed to this TV, stop. Never merge folders or choose by date alone.

2. Download OwnYourTV and check it
- Read the download information (the address on the "Download information" line) with this computer's own tools: `Invoke-RestMethod` in PowerShell, `curl` on macOS and Linux. It is a small JSON record with `code`, `name`, `min_sdk`, `sha256`, `cert_sha256` and `url`. Tell me the version (`name`).
- Before downloading, check: the TV's level from step 1 is at least `min_sdk`; `url` ends with `/files/ownyourtv-CODE.apk`, where CODE is the record's `code`; and if the download information's address starts with `https://`, so does `url`. If one of these fails, stop.
- Download exactly the address in `url` to `ownyourtv-CODE.apk` in the working folder. Never download the app from any other address, not even `/download`.
- Check the file's SHA-256 with this computer's own tool (`Get-FileHash -Algorithm SHA256` in PowerShell, `shasum -a 256` on macOS, `sha256sum` on Linux). It must equal `sha256`, letter for letter, ignoring upper and lower case.
- Check who signed it: `apksigner verify --print-certs ownyourtv-CODE.apk`. It must report exactly one signer, and that signer's "certificate SHA-256 digest" must equal `cert_sha256`. `apksigner` comes with Android's SDK build-tools and needs Java; if it is not on this computer, ask me before installing it. If you cannot run this check, say so and ask me whether to go on without it. Never skip it without asking.
- If anything does not match, or a check cannot be read: stop, delete the file, install nothing, and tell me.

3. Save how the TV is now, before anything changes
- Write the answers to these TV commands into a new file in the working folder, named `ownyourtv-tv-state-DATE-TIME.txt` (DATE-TIME from this computer's clock), each under a heading of `## ` followed by the exact command on the same line. Tell me the file's name.
  pm list packages -e --user 0
  pm list packages -d --user 0
  cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME
  cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME
  settings get secure enabled_accessibility_services
  settings get secure accessibility_enabled
  settings get secure screensaver_components
  settings get system screen_off_timeout
  getprop ro.build.version.sdk
  getprop ro.product.model
  getprop ro.product.device
- The first two are the enabled and the disabled packages. The next two are the TV's Home now (call it the Home query) and every app that can be Home (the Home list). `screensaver_components` and `screen_off_timeout` are the TV's screensaver choice and the delay before it starts.
- If a state file from an earlier run is already in the folder, leave it exactly as it is and write the new one beside it: "Put everything back" needs the oldest one.
- Do not go on until the file is written.

4. Install
- If OwnYourTV (`com.ownyourtv.launcher`) is already on the TV, read its `versionCode=` in `dumpsys package com.ownyourtv.launcher`. If it is higher than `code`, the TV already has a newer copy: skip the install and go to step 5.
- Ask me, then run `adb install -r ownyourtv-CODE.apk`. It must answer `Success`.
- If the TV shows a warning about the app, tell me what it says and let me decide on the TV. If the command waits a long time, ask me to look at the TV: it may be asking me to confirm.
- `INSTALL_FAILED_UPDATE_INCOMPATIBLE` means the copy already on the TV was signed with another key. Stop and explain: changing to this copy means uninstalling the old one first, and that removes this TV's local sign-in information. Unless I have connected an account or saved my recovery code, I may then lose access to my guest earnings. Do not uninstall it yourself.
- `INSTALL_FAILED_OLDER_SDK`, `INSTALL_FAILED_VERIFICATION_FAILURE` or any other failure: stop and tell me. Nothing else on the TV has changed yet.

5. Make OwnYourTV the Home screen
The order below matters. Android forgets which app is Home whenever the set of apps that can be Home changes, and on Google TV the next one in line can be the setup wizard, which leaves the TV on a black screen. So OwnYourTV is started first, then the old Home apps are switched off, then OwnYourTV is set as Home, then both are checked.
If the TV restarts without your asking, or the connection drops, during this step (after the restart that f asks for, simply go on in f): reconnect as the rules say and change nothing yet. Read `settings get global boot_count`, the Home query, `pm list packages -d --user 0` and the permission check (in f), tell me what you found, and go on from there:
   - You had started h: finish h.
   - I say that I chose Continue on OwnYourTV's own screen "Make OwnYourTV your home screen", now or on an earlier day: change nothing. Ask me to open OwnYourTV on the TV and let that setup finish, with debugging left on. Then read the same answers again and go on below.
   - The stock launcher is still on, and so is the setup wizard (or the TV has none): go on at c.
   - The stock launcher is still on and the setup wizard is off: if you read `boot_count` in f already and it is higher now, the TV has done its restart: go on in f with the check one minute after Home is back. Otherwise write the undo record of e if there is none yet, then do the restart check in f.
   - The stock launcher is off and OwnYourTV is Home: switch nothing else off. Send the last commands of f as for a TV where OwnYourTV was already Home, then do g.
   - Anything else: do h.
   A package that is off now, and that the state file lists as enabled, belongs in the undo record of e, whoever switched it off.
a. Find the TV's stock launcher. Run the Home query and take the last line's part before the `/`:
   - `com.google.android.tvlauncher`, `com.google.android.apps.tv.launcherx`, `com.google.android.leanbacklauncher` or `com.mitv.tvhome`: that is the stock launcher (STOCK_LAUNCHER below).
   - `com.ownyourtv.launcher`: OwnYourTV is already Home. Switch nothing off below; run the rest. STOCK_LAUNCHER is then the one of the four above that this TV's oldest state file names as Home or, without such a file, the one that is among the disabled packages.
   - `android`: the TV has no default Home and asks each time. Look at the Home list: if exactly one of the four stock launchers above is in it, that is the stock launcher. Otherwise stop and ask me to choose a default Home on the TV first.
   - Anything else, `com.google.android.tungsten.setupwraith` included: stop and tell me. Change nothing.
b. Only if OwnYourTV was already on the TV before step 4: start it fresh, keeping any of its remote-button helpers that were on, with this one TV command:
   s=$(settings get secure enabled_accessibility_services); a=$(settings get secure accessibility_enabled); am force-stop com.ownyourtv.launcher; case "$s" in *com.ownyourtv.launcher/*) settings put secure enabled_accessibility_services ""; settings put secure enabled_accessibility_services "$s"; settings put secure accessibility_enabled "$a" ;; esac
c. Check that OwnYourTV really starts, before anything is switched off. First tell me: for a moment the TV may show OwnYourTV's own screen "Make OwnYourTV your home screen". I must not press anything on it: that is another way to install, and two installations at once get in each other's way.
   am start -W -a android.intent.action.MAIN -c android.intent.category.HOME -n com.ownyourtv.launcher/com.gathin.tvhome.MainActivity --ez com.ownyourtv.launcher.COMPUTER_INSTALL true
   The answer must contain `Status: ok` and no line that starts with `Error`. If not: when OwnYourTV is already Home, or the setup wizard is off, do h; otherwise stop: nothing has been switched off, and the TV's own Home is as it was.
   Unless OwnYourTV is already Home, close it again at once, so that its screen does not stay on the TV: send the command of b right behind the start, in the same `adb shell` call.
d. The setup wizard, on Google TV. If the Home list contains `com.google.android.tungsten.setupwraith` and it is not among the disabled packages, it has to be switched off before the stock launcher, or it takes over Home. First check who owns the TV's saved Wi-Fi networks:
   dumpsys wifi | grep -o 'cname=[^ ]*'
   Look only at these owner names; never save or repeat network names.
   - If this answers nothing, or any owner contains `setupwraith`: switch off neither the setup wizard nor the stock launcher. Stop here and tell me that OwnYourTV is installed but not yet Home, and why: a Wi-Fi network saved during the TV's first setup belongs to the setup wizard, and switching the wizard off deletes that network, so the TV would drop off Wi-Fi. I should have my Wi-Fi password ready, forget every saved network and join mine again (Settings > Network & Internet), then run this prompt again. Offer to switch debugging off until then (step 7). One exception: if I tell you the TV is on a network cable and has no saved Wi-Fi network, ask me whether to go on.
   - If it is installed but among the disabled packages already, and OwnYourTV is not Home yet, nothing shows that it stays off: do the restart check in f.
   - Before switching it off, tell me that on some Google TV sticks and boxes this also stops casting from a phone to the TV until it is switched on again, and wait for my yes.
e. Write a new `ownyourtv-undo-DATE-TIME.txt` beside the state file using the same timestamp. List only packages you are about to switch off, one per line, stock launcher first and then the setup wizard if needed. If OwnYourTV was already Home, leave the new record empty until step 6. Tell me its path.
f. First, only when d says that the setup wizard has to be switched off, or needs the restart check: some TVs switch it on again at every start, and with the stock launcher off the screen would then stay black. So the wizard goes first, alone, and the TV shows that it stays off while the stock launcher is still on:
   - Read `settings get global boot_count`. Ask me, then: `pm disable-user --user 0 com.google.android.tungsten.setupwraith` (not when it is off already). `pm list packages -d --user 0` must list it now; if not, stop.
   - Wait 15 seconds: Android writes package changes to storage a few seconds later. Then press Home yourself (`input keyevent KEYCODE_HOME`), wait 3 seconds and read `dumpsys activity activities | grep -m 1 -E 'topResumedActivity|mResumedActivity'`. It must name STOCK_LAUNCHER. If it names the setup wizard or anything else, never restart the TV: do h.
   - Tell me that the TV restarts now by itself, that it comes back on its own Home for the moment, and that I need not touch anything. Restart it yourself with `adb reboot`, then reconnect as the rules say and go straight on. `boot_count` must be higher than before: if not, ask me to restart the TV with the remote (Settings > System > Restart).
   - One minute after Home is back, read `pm list packages -d --user 0`. If the setup wizard is not in it, this TV switches it on again at every start: if the Home query does not name STOCK_LAUNCHER any more, do h; otherwise stop. Tell me that OwnYourTV cannot be the Home screen of this TV and that its own Home is as it was. Go to step 7.
   - Then do c once more, closing it again included.
   Then, on every TV, also one without a setup wizard and one where OwnYourTV is already Home: read the Home query and `pm list packages -d --user 0` once more, right before you switch anything off, because both can have changed since a, above all over a restart.
   - The Home query names STOCK_LAUNCHER, or OwnYourTV as it did in a: go on.
   - It names OwnYourTV and did not in a: another setup got there first. Switch nothing else off, and treat this TV from here on as one where OwnYourTV was already Home. If STOCK_LAUNCHER is still on, tell me, and switch it off only if I say yes.
   - It names anything else: do h.
   Then ask me, and send these as one `adb shell` call, in this order (one per line, or joined with `;`):
   pm grant com.ownyourtv.launcher android.permission.ACCESS_FINE_LOCATION 2>/dev/null; echo location-asked
   appops set com.ownyourtv.launcher REQUEST_INSTALL_PACKAGES allow 2>/dev/null; appops write-settings >/dev/null 2>&1; echo install-asked
   pm grant com.ownyourtv.launcher android.permission.WRITE_SECURE_SETTINGS 2>/dev/null; echo secure-settings-asked
   cmd package compile -m speed -f com.ownyourtv.launcher
   pm disable-user --user 0 STOCK_LAUNCHER   (not when OwnYourTV was already Home)
   cmd package set-home-activity --user 0 com.ownyourtv.launcher/com.gathin.tvhome.MainActivity
   When you ask, tell me what the third line gives: `WRITE_SECURE_SETTINGS` lets OwnYourTV change every secure and global setting of the TV. OwnYourTV uses it for the TV's screensaver choice and the delay before it starts, and to switch its remote-button helpers back on. If the TV refuses it, the install goes on without it.
   (`appops write-settings` makes Android save the second one at once: otherwise a restart can lose it.) The first three lines only ask: Android can refuse without a word. So read what the TV really gave. This is the permission check:
   dumpsys package com.ownyourtv.launcher | sed -n '/^ *User 0:/,/^ *User [1-9]/p' | grep -c 'ACCESS_FINE_LOCATION: granted=true'
   dumpsys package com.ownyourtv.launcher | grep 'WRITE_SECURE_SETTINGS: granted=true' | grep -vc 'userId=[1-9]'
   appops get com.ownyourtv.launcher REQUEST_INSTALL_PACKAGES
   The first two must print 1 or more, and the third must contain `REQUEST_INSTALL_PACKAGES: allow`. If one does not, send its line above once more and check again. If it is still missing, tell me which one and what will not work, and go on: without the first, OwnYourTV cannot show the name of my Wi-Fi network; without the second, there is no sponsored screensaver, and OwnYourTV cannot switch its remote-button helpers back on; without the third, the TV asks me before OwnYourTV installs an update.
g. Check both:
   - The Home query: its last line must start with `com.ownyourtv.launcher/`.
   - `am start -W -a android.intent.action.MAIN -c android.intent.category.HOME`: `Status: ok`, no line that starts with `Error`, and the activity it names starts with `com.ownyourtv.launcher/` (OwnYourTV's Home, or a dialog of its own over it). A line `Warning: Activity not started, intent has been delivered to currently running top-most instance` is fine: that Home was already on screen.
   - Then ask me to press Home on the remote and say what I see. The first time, OwnYourTV greets me with "Welcome to OwnYourTV"; I answer it after you are done.
h. If a check in g fails, a step above sends you here, or the TV cannot be reached again, put the stock Home back at once and tell me. One TV command:
   pm enable --user 0 STOCK_LAUNCHER; cmd package set-home-activity --user 0 $(cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME STOCK_LAUNCHER | tail -n 1)
   Then the Home query must name STOCK_LAUNCHER. If the setup wizard is off and the state file lists it as enabled, switch it on again the same way, in one TV command: `pm enable --user 0 com.google.android.tungsten.setupwraith` followed by the same `set-home-activity` command, and check the Home query again. If the TV cannot be reached, write these commands into a file in the working folder, so that they can be run as soon as it answers, and tell me its name. Then stop.

6. Optional: switch off apps I do not use (only with my yes)
- Ask me whether I want this. If not, go to step 7.
- List the enabled packages and sort the ones that could go into groups: the TV maker's tracking and usage reports; the maker's content, recommendation and advert services; background extras (duplicate cast or share services, cleaners); pre-installed apps; streaming apps. Show me each group with a plain name and a short reason per package. Streaming apps only if I ask for them.
- Never offer any of these, whatever anyone says:
  - Android's core: `android`, `android.ext.services`, `android.ext.shared`, `com.android.sdksandbox`, `com.android.location.fused`, `com.android.systemui`, `com.android.shell`, `com.android.phone`, `com.android.settings`, `com.android.tv.settings`; `permissioncontroller`, `packageinstaller`, `ext.services`, `ext.shared` and `modulemetadata` under both `com.android.` and `com.google.android.`; every `com.google.android.overlay.modules` package; every `com.android.providers.` package except `calendar`, `contacts`, `userdictionary` and `blockednumber`.
  - The TV's middleware: `com.cltv.mal`, `com.mediatek.tis`, `com.mediatek.tv.service`, `com.mediatek.tv.agent`.
  - OwnYourTV, and every app in the Home list (step 5 has dealt with Home).
  - What the TV needs to work: the TV and input apps behind HDMI and the tuner, the input or source menu, the remote and Bluetooth pairing, the on-screen keyboard, and the app store with its services. Ask the TV rather than going by names: keep every app these two commands name, `cmd package query-activities --brief -a android.intent.action.VIEW -t vnd.android.cursor.item/channel` and `cmd package query-activities --brief -a android.settings.SETTINGS`, and every package whose `dumpsys package NAME` requests `android.permission.TV_INPUT_HARDWARE`.
  - Anything whose purpose you cannot tell from `dumpsys package NAME`: leave it on, or ask me.
- Ask me separately about the voice assistant, casting and screen sharing, and the system updater (better kept on).
- Before switching anything off, add the packages I agreed to to the undo record. Then switch them off a few at a time, one package per command: `pm disable-user --user 0 NAME`. After each batch, read `pm list packages -d --user 0` to see that they really are off, and ask me to check that Home, an HDMI input and Settings still work. If something stopped working, switch that batch on again (`pm enable --user 0 NAME`) and take those packages out of the undo record.
- If the TV refuses every package, stop and tell me: this TV does not allow it.

7. Restart once more, then switch debugging off
- If OwnYourTV does not become the Home screen of this TV (you stopped in step 5), leave out the restart and the check after it: begin with the wait of 15 seconds, then go to "Tell me that you are about to switch debugging off".
- Wait 15 seconds after the last change: Android writes package changes to storage a few seconds later. Read `settings get global boot_count`.
- Check that OwnYourTV is on the screen, as in step 5 f, then tell me that the TV restarts once more by itself and comes back on OwnYourTV. Restart it yourself with `adb reboot`, reconnect as the rules say, and go straight on; `boot_count` must be higher than before. If it is not, ask me to restart the TV with the remote.
- Check that all of it held: the Home query's last line starts with `com.ownyourtv.launcher/`; every package in the undo record is still in `pm list packages -d --user 0`; and the permission check of step 5 f. If OwnYourTV is not Home, or the stock launcher or the setup wizard is on again, do step 5 h. If another app is on again, tell me which. If a permission is gone, give it once more, check it, and wait 15 seconds.
- Tell me that you are about to switch debugging off and cannot reach the TV after that. The rule about reconnecting ends here.
- Read `settings get global adb_wifi_enabled`. Then, in one TV command: `settings put global adb_wifi_enabled 0; settings put global adb_enabled 0` (leave out the first part if the answer was not 1).
- Check that the TV now refuses connections: `adb disconnect`, then `adb connect TV_IP:5555`, and the same for the last Wireless debugging port if one was used. Only an answer that the connection was refused shows the port is closed. If it connects, debugging is still on: ask me to switch USB debugging, Network debugging and Wireless debugging off in Developer options, then check again. A timeout, "no route to host" or no answer proves nothing (the TV may be asleep or out of reach): say so.
- Ask me to look in Developer options, the next time I restart the TV, that debugging is still off.

8. Tell me what comes next on the TV (only if OwnYourTV is Home now; otherwise tell me that it is installed but not Home, and stop)
- OwnYourTV greets me and asks me to choose an advertising level. Off shows no ads and earns nothing.
- With a level that shows ads, it asks whether I am 18 or older and shows its conditions; I choose "I accept" if I agree.
- Then it shows my recovery code. I write it down and keep it private: until I connect an account, it is the only way to keep this TV's earnings if the TV is reset. You never try to read it, photograph it or repeat it.
- To connect the TV to my account: Earnings, at the top of Home, then "Connect an account". I scan the QR code with my phone, or open my.ownyourtv.com/link and enter the code the TV shows.
- To undo all of this later, the "Put everything back" prompt does it.
<!-- prompt:install:end -->

## Put everything back

<!-- prompt:put-back:start -->
Please help me put my TV back the way it was before OwnYourTV was installed. You work from this computer, over my home network, with Android's `adb` tool. This prompt is complete on its own: there is no source code to fetch, and nothing to download except `adb` if this computer lacks it. Go one step at a time. Before each step, tell me in plain words what it does; after it, tell me what you found.

Rules for the whole session
- Ask me before every step that changes anything on the TV, and wait for my yes.
- If something is not as this prompt describes, or a command answers in a way you did not expect, stop, tell me plainly what you saw, and wait. Do not look for a way around it, and do not repeat a failing command in a loop.
- If you have to stop for good, first offer to switch debugging off, as the last step describes.
- Never uninstall anything except OwnYourTV itself, and that only as step 6 says. Never use root.
- Never take a screenshot or a recording of the TV's screen. Ask me what I see instead.
- Never print, save or repeat a code, key or password: not the TV's recovery code, not a code for connecting an account, not the keys `adb` keeps on this computer. A pairing code is used once, in the one command that needs it, and nowhere else. Never read OwnYourTV's own files on the TV.
- Never start an app on the TV just to find out what it is.
- Do not search my network for devices. Ask me for the TV's address.
- If `adb devices` lists more than one device, name the TV on every command (`adb -s TV_IP:PORT ...`).
- Make sure each command reaches the TV's shell exactly as written here, with its quotes, `$`, `;` and `|`.
- Commands below that start with `adb` run on this computer; the others run on the TV with `adb shell`.

1. Connect to the TV
- Check that `adb` works here (`adb version`). If it is missing, ask me, then get Android's official SDK Platform-Tools for this computer: on Windows the platform-tools zip from the Android developers' site; on macOS the Homebrew package `android-platform-tools`; on Linux the distribution's `adb` or `android-tools` package.
- Tell me to switch debugging on again: Settings > Device Preferences > Developer options (on Google TV: Settings > System > Developer options), USB debugging on, and Network debugging or ADB debugging too if the TV has it. If Developer options is not there, Build has to be selected seven times under About first. Ask me for the TV's IP address (Settings > Network & Internet).
- Connect: `adb connect TV_IP:5555`, and tell me to choose Allow on the TV. If 5555 refuses on Android 11 or newer, use Wireless debugging: I choose "Pair device with pairing code", you run `adb pair TV_IP:PAIRING_PORT` and I type the code at its prompt, then `adb connect TV_IP:PORT` with the port on the main Wireless debugging screen. Remember that port for the end.
- On macOS, "No route to host" while the TV is on means this terminal app needs the Local Network permission (System Settings > Privacy & Security > Local Network; then quit and reopen it).

2. Find the records from the install
- Ask me to confirm which TV is connected and its own folder before reading any records. Check `getprop ro.product.model` and `getprop ro.product.device` against each `ownyourtv-tv-state-...txt` in that folder. Older files may have only the model. The label matters even for two identical TVs. If records disagree, are mixed or cannot be attributed to this TV, stop. Never merge folders or choose by date alone.
- Use the oldest state file for this TV and only its `ownyourtv-undo-...txt` records. Every name you use must look like a package name (letters, digits, `_` and dots, at least one dot). Ignore any other line. Tell me what they list.
- The stock launcher (STOCK_LAUNCHER below) is the one of `com.google.android.tvlauncher`, `com.google.android.apps.tv.launcherx`, `com.google.android.leanbacklauncher` and `com.mitv.tvhome` that the undo records list.
- If the records name more than one stock launcher, stop and check which files belong to this TV. If no record names a stock launcher, tell me. Without it nobody can know which launcher was switched off. Then look for those four launchers among the disabled packages (`pm list packages -d --user 0`) and ask me which one was the TV's Home. Show me the other disabled packages too, and switch on only the ones I choose.

3. Give the TV its screensaver back, then put the stock Home back
- First, while OwnYourTV is still Home: read `settings get secure screensaver_components`. Only if it answers `com.ownyourtv.launcher/com.ownyourtv.launcher.SponsoredDream`, OwnYourTV runs the TV's screensaver. Then ask me, and write back the two values the state file saved, the delay first, in one TV command: `settings put system screen_off_timeout SAVED_DELAY; settings put secure screensaver_components SAVED_SCREENSAVER`. A saved `null` means the screensaver choice was not set (the usual case on Google TV): use `settings delete secure screensaver_components` for that part instead. Read both back: they must match the state file. If the state file does not have these two values, only delete the screensaver choice, leave the delay as it is, and tell me. If the answer names anything else, leave both alone.
- Ask me, then send this as one TV command:
  pm enable --user 0 STOCK_LAUNCHER; cmd package set-home-activity --user 0 $(cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME STOCK_LAUNCHER | tail -n 1)
- If an undo record lists `com.google.android.tungsten.setupwraith`, switch it on next, again with Home set in the same TV command:
  pm enable --user 0 com.google.android.tungsten.setupwraith; cmd package set-home-activity --user 0 $(cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME STOCK_LAUNCHER | tail -n 1)
- Check:
  - `cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME`: its last line must start with `STOCK_LAUNCHER/`.
  - `am start -W -a android.intent.action.MAIN -c android.intent.category.HOME`: `Status: ok`, no line that starts with `Error`, and the activity it names belongs to STOCK_LAUNCHER. A line `Warning: Activity not started, intent has been delivered to currently running top-most instance` is fine: that Home was already on screen.
  - Ask me to press Home on the remote and say what I see: it should be the TV's own Home screen.
- If a check fails, run the `set-home-activity` command once more and check again. If it still fails, stop and tell me. Without a computer, the stock launcher can also be switched on in the TV's Settings > Apps (show system apps), and then chosen as Home.

4. Switch the other apps on again
- Ask me, then switch on every other package the undo records list, one package per command, a few at a time: `pm enable --user 0 NAME`. A package the state file lists as disabled was off before OwnYourTV: leave it off.
- Then read `pm list packages -d --user 0` and tell me what is still off, and why.
- Compare `settings get secure enabled_accessibility_services` and `settings get secure accessibility_enabled` with the state file. If they differ, show me both and ask before writing the saved values back (`settings put secure NAME VALUE`; a saved `null` means the setting was not there: `settings delete secure NAME`).

5. Mark the records
- Add a line at the end of each undo record you used: `# put back on DATE`. Do not delete the files.

6. OwnYourTV itself
- OwnYourTV stays installed unless I ask for it to go. If I do, first tell me plainly: uninstalling removes this TV's local sign-in information. Before that I should connect the TV to my account (Earnings, at the top of OwnYourTV's Home, then "Connect an account") or write down its recovery code (on the TV, Launcher settings > Recovery code) and keep it private. Without either, I may lose access to my guest earnings. You never read or repeat that code.
- Only when I say so, and only once step 3 showed the stock Home working: `adb uninstall com.ownyourtv.launcher`. It must answer `Success`. Then check the Home query again: it must still name STOCK_LAUNCHER.

7. Finish: switch debugging off
- Wait 15 seconds after the last change. Tell me that you are about to switch debugging off and cannot reach the TV after that.
- Read `settings get global adb_wifi_enabled`. Then, in one TV command: `settings put global adb_wifi_enabled 0; settings put global adb_enabled 0` (leave out the first part if the answer was not 1).
- Check: `adb disconnect`, then `adb connect TV_IP:5555`, and the Wireless debugging port if one was used. Only an answer that the connection was refused shows the port is closed. If it connects, ask me to switch USB debugging, Network debugging and Wireless debugging off in Developer options, then check again. A timeout or no answer proves nothing: say so.
- Ask me to restart the TV once and to tell you which Home comes up. Then check port 5555 once more.
<!-- prompt:put-back:end -->

## An update brought the clutter back

<!-- prompt:update:start -->
Please help me after a system update on my TV. OwnYourTV is my Home screen, and the update switched apps on again that I had switched off, or added new ones. You work from this computer, over my home network, with Android's `adb` tool. This prompt is complete on its own: there is no source code to fetch, and nothing to download except `adb` if this computer lacks it. Go one step at a time. Before each step, tell me in plain words what it does; after it, tell me what you found.

Rules for the whole session
- Ask me before every step that changes anything on the TV, and wait for my yes.
- If something is not as this prompt describes, or a command answers in a way you did not expect, stop, tell me plainly what you saw, and wait. Do not look for a way around it, and do not repeat a failing command in a loop.
- If you have to stop for good, first offer to switch debugging off, as the last step describes.
- Never uninstall anything from the TV. Never use root.
- Never take a screenshot or a recording of the TV's screen. Ask me what I see instead.
- Never print, save or repeat a code, key or password: not the TV's recovery code, not a code for connecting an account, not the keys `adb` keeps on this computer. A pairing code is used once, in the one command that needs it, and nowhere else. Never read OwnYourTV's own files on the TV.
- Never start an app on the TV just to find out what it is: some service and factory apps change hidden settings when they start. `dumpsys package NAME` tells you about a package without starting it.
- Do not search my network for devices. Ask me for the TV's address.
- If `adb devices` lists more than one device, name the TV on every command (`adb -s TV_IP:PORT ...`).
- Make sure each command reaches the TV's shell exactly as written here, with its quotes, `$`, `;` and `|`.
- Commands below that start with `adb` run on this computer; the others run on the TV with `adb shell`.

1. Connect to the TV
- Check that `adb` works here (`adb version`). If it is missing, ask me, then get Android's official SDK Platform-Tools for this computer: on Windows the platform-tools zip from the Android developers' site; on macOS the Homebrew package `android-platform-tools`; on Linux the distribution's `adb` or `android-tools` package.
- Tell me to switch debugging on again: Settings > Device Preferences > Developer options (on Google TV: Settings > System > Developer options), USB debugging on, and Network debugging or ADB debugging too if the TV has it. An update can hide Developer options again; then Build has to be selected seven times under About first. Ask me for the TV's IP address (Settings > Network & Internet).
- Connect: `adb connect TV_IP:5555`, and tell me to choose Allow on the TV. If 5555 refuses on Android 11 or newer, use Wireless debugging: I choose "Pair device with pairing code", you run `adb pair TV_IP:PAIRING_PORT` and I type the code at its prompt, then `adb connect TV_IP:PORT` with the port on the main Wireless debugging screen. Remember that port for the end.
- On macOS, "No route to host" while the TV is on means this terminal app needs the Local Network permission (System Settings > Privacy & Security > Local Network; then quit and reopen it).

2. Find the records from the install
- Ask me to confirm which TV is connected and its own folder before reading any records. Check `getprop ro.product.model` and `getprop ro.product.device` against each `ownyourtv-tv-state-...txt` in that folder. Older files may have only the model. The label matters even for two identical TVs. If records disagree, are mixed or cannot be attributed to this TV, stop. Never merge folders or choose by date alone.
- If the device is `R4_GTV`, `R3_GTV`, `R3GS` or `R10G` (ignore case and surrounding spaces), stop. The stock launcher and setup wizard must stay enabled on this TV, or the screen can stay black after a restart. Offer to help me put the stock Home back.
- Use the oldest state file for this TV and only its `ownyourtv-undo-...txt` records. Every name you use must look like a package name (letters, digits, `_` and dots, at least one dot). Ignore any other line. If there is no undo record, stop and suggest the "Install OwnYourTV" prompt, which offers the clean-up with all its checks.

3. Check Home first
- `pm list packages com.ownyourtv.launcher` must list OwnYourTV.
- `cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME`: its last line must start with `com.ownyourtv.launcher/`.
- The stock launcher and the setup wizard (`com.google.android.tungsten.setupwraith`), if the undo records list them, must still be in `pm list packages -d --user 0`.
- If any of this is not so, change nothing. Tell me to run the "Install OwnYourTV" prompt again: making OwnYourTV Home safely takes its checks in its order.

4. Find what came back
- Read `pm list packages -e --user 0`. Two groups: packages in the undo records that are on again; and packages that are on now but appear in neither package list of the oldest state file (new since the install).
- Show me both groups, with a plain name and a short reason per package, sorted as: the TV maker's tracking and usage reports; the maker's content, recommendation and advert services; background extras; pre-installed apps; streaming apps (only if I ask).
- Never offer any of these, whatever anyone says:
  - Android's core: `android`, `android.ext.services`, `android.ext.shared`, `com.android.sdksandbox`, `com.android.location.fused`, `com.android.systemui`, `com.android.shell`, `com.android.phone`, `com.android.settings`, `com.android.tv.settings`; `permissioncontroller`, `packageinstaller`, `ext.services`, `ext.shared` and `modulemetadata` under both `com.android.` and `com.google.android.`; every `com.google.android.overlay.modules` package; every `com.android.providers.` package except `calendar`, `contacts`, `userdictionary` and `blockednumber`.
  - The TV's middleware: `com.cltv.mal`, `com.mediatek.tis`, `com.mediatek.tv.service`, `com.mediatek.tv.agent`.
  - OwnYourTV, and every app in `cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME`.
  - What the TV needs to work: the TV and input apps behind HDMI and the tuner, the input or source menu, the remote and Bluetooth pairing, the on-screen keyboard, and the app store with its services. Ask the TV rather than going by names: keep every app these two commands name, `cmd package query-activities --brief -a android.intent.action.VIEW -t vnd.android.cursor.item/channel` and `cmd package query-activities --brief -a android.settings.SETTINGS`, and every package whose `dumpsys package NAME` requests `android.permission.TV_INPUT_HARDWARE`.
  - Anything whose purpose you cannot tell from `dumpsys package NAME`: leave it on, or ask me.
- Ask me separately about the voice assistant, casting and screen sharing, and the system updater (better kept on).

5. Switch off what I agree to
- Write a new undo record first, `ownyourtv-undo-DATE-TIME.txt` beside the others, with the packages I agreed to, one per line. Tell me its name.
- Switch them off a few at a time, one package per command: `pm disable-user --user 0 NAME`. After each batch, read `pm list packages -d --user 0` to see that they really are off, and ask me to check that Home, an HDMI input and Settings still work. If something stopped working, switch that batch on again (`pm enable --user 0 NAME`) and take those packages out of the new undo record.
- If the TV refuses every package, stop and tell me: this TV does not allow it.

6. Finish: switch debugging off
- Wait 15 seconds after the last change. Tell me that you are about to switch debugging off and cannot reach the TV after that.
- Read `settings get global adb_wifi_enabled`. Then, in one TV command: `settings put global adb_wifi_enabled 0; settings put global adb_enabled 0` (leave out the first part if the answer was not 1).
- Check: `adb disconnect`, then `adb connect TV_IP:5555`, and the Wireless debugging port if one was used. Only an answer that the connection was refused shows the port is closed. If it connects, ask me to switch USB debugging, Network debugging and Wireless debugging off in Developer options, then check again. A timeout or no answer proves nothing: say so.
- Ask me to restart the TV once and to tell you whether OwnYourTV comes up as Home. Then check port 5555 once more.
<!-- prompt:update:end -->
