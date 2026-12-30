# Restoring your TV

[Back to building and installing it yourself](by-hand.md#restoring-your-tv)

This page undoes the clean-up done from a computer with `tools/disable.sh` (`disable.ps1` on Windows).
The other ways to install OwnYourTV have their own undo:

- **Installed with `launcher/build-and-install.sh` alone, with no clean-up list** (for example, a
  [verified rebuild](building.md#reproducing-and-verifying-a-published-release)):
  [After the install script alone](#after-the-install-script-alone-with-no-clean-up-list).
- **Set up on the TV itself, without a computer:** Launcher settings, **Put the TV's home screen back**, before you
  clear OwnYourTV's data or uninstall it: the record it works from is kept with the app, and both delete it. The row
  is there only on a TV that was set up that way, and USB debugging has to be on
  ([what it does](install/on-tv-setup.md#putting-the-tvs-own-home-back)).
- **Installed with a prompt or the typed commands:** "Put everything back" in [`PROMPT.md`](../PROMPT.md),
  or the same steps in [`typed-commands.md`](install/typed-commands.md). Use only the folder for this TV.
  Check the saved model and device against the TV and confirm the room, especially for two identical sets.
  If older files share a folder, separate them only when you know which TV each belongs to. Stop if unsure.

## Before you start

Do these two things on the TV first, while OwnYourTV is still its Home, whichever way you then restore it:

- **The screensaver.** If the ad level is Balanced or Increased, choose Off or Light under Advertising in Launcher
  settings. The app then gives the TV its own screensaver and start delay back; no restore script does that.
- **Guest earnings.** If you mean to clear OwnYourTV's data or uninstall it afterwards, connect an account
  (**Earnings**, then **Connect an account**) or save your recovery code privately (**Launcher settings → Recovery
  code**). Both remove this TV's local sign-in information, and without an account or the code you may lose access
  to your guest earnings.

## Undoing a clean-up list

Keep the list you applied: the restore script needs it. It returns the listed packages, Home and the animation scales
to the state recorded when the list was first applied:

```bash
TV_HOST=192.168.1.50 tools/restore.sh examples/<your tv>/debloat.txt                                    # Android TV
TV_HOST=192.168.1.50 tools/restore.sh examples/<your tv>/debloat.txt com.google.android.apps.tv.launcherx  # Google TV
```

On Windows the same undo is:

```powershell
powershell -ExecutionPolicy Bypass -File tools\restore.ps1 -TvHost 192.168.1.50 examples\<your tv>\debloat.txt
```

and on Google TV the call takes the stock launcher as well, `-Stock
com.google.android.apps.tv.launcherx`, after the list. `TV_HOST=... tools/restore.sh` does not run in
PowerShell: it sets a variable and then calls a program Windows does not have.

That state is the TV's own home screen only if the stock launcher still owned Home when the list was first applied.
If `launcher/build-and-install.sh` had already made OwnYourTV Home, the restore leaves OwnYourTV as Home and the
stock launcher switched off: [When OwnYourTV was Home before the list](#when-ownyourtv-was-home-before-the-list) has
the steps that finish the job.

Whichever way the TV was installed, check that the TV's own home screen opens before you clear OwnYourTV's data or
uninstall it, and [switch debugging off](by-hand.md#isnt-adb-access-a-security-hole) when you are done.

## What the record holds

Before `tools/disable.sh` changes anything it writes down what the TV looked like:

- for every package in the list, whether it was enabled, already disabled or not installed;
- which component owned Home;
- the three animation scales.

That record lives in `~/.ownyourtv-recovery/`, one file per TV and list.

- The file is named after the address the TV was reached at, so `TV_HOST` is what picks the record:
  a run without it stops with tv.py's line and sends nothing to the TV, rather than falling back to
  the whole list for a record it cannot name.
- A second run of the same list keeps the first record instead of saving the cleaned-up state over it.
- If you added packages to the list since, that run adds them to the record before disabling them, and
  a listed package that was not installed then but is installed and enabled now is recorded as enabled.
- `check.py --fix` does the same before it disables anything.

Keep the list you applied. The restore script replays the record, so a package you had disabled
yourself stays disabled and Home goes back to the component that owned it.

## The stock launcher argument

The `stock launcher` argument is only a fallback: with a record, the launcher that actually owned Home
is the one that gets it back, and the argument is used only when nothing answered HOME at the time
or this project's launcher owned it.

The record also notes whether the known stock launchers were on, listed or not, and the stock launcher
is enabled again only if it was:

- One that was already off (from the factory, or because the install script had disabled it before you
  applied this list) stays off, and if this project's launcher owned Home then, Home goes back to it.
- A record from before this note was added does not say, so the script leaves that launcher as it is
  and prints the `tools/tv.py 'pm enable <package>'` that turns it on.

## When OwnYourTV was Home before the list

`launcher/build-and-install.sh` switches the stock launcher off and makes OwnYourTV Home. If you ran it before you
first applied the list, the record holds that state, and `tools/restore.sh` puts the TV back to it: the listed apps
are switched on again, Home stays with OwnYourTV, and the stock launcher stays off. The script says so
(`Home goes back to ..., which owned it when the record was taken`).

To put such a TV all the way back, in this order:

1. **The screensaver.** While OwnYourTV is still Home, do step 1 of
   [After the install script alone](#after-the-install-script-alone-with-no-clean-up-list).
2. **The clean-up list.** Run `tools/restore.sh` with the list, as at the top of this page.
3. **The stock launcher.** If OwnYourTV still owns Home, do steps 2 and 3 of
   [After the install script alone](#after-the-install-script-alone-with-no-clean-up-list): they switch the stock
   launcher on, make it Home and check the result.
4. **Check before you remove anything.** Press Home on the remote: the TV's own home screen must open. Only then
   clear OwnYourTV's data or uninstall it, if you want to, and only with an account connected or the recovery code
   saved ([Before you start](#before-you-start)).

## Without a record

Without a record (an older run, a record you deleted, or the TV reached at a new address - a record
is filed under the address it was taken at) the script says so and falls back to enabling the whole
list and resetting the scales to `1.0`, which is what it used to do.

A record for the same list under another address is named with its file before that batch runs, as
that is the case where the fallback turns on packages you had disabled before cleanup: run the undo
at that address instead, or move the record to the name the run prints. If the other address is a
second TV you cleaned with the same list, both records are right and nothing is wrong.

## After the install script alone, with no clean-up list

Run by itself, `launcher/build-and-install.sh` (`build-and-install.ps1` on Windows) applies no clean-up list and
writes no record. Do not use `tools/restore.sh` here: it has nothing to replay, and would switch on every package in
the list you give it ([Without a record](#without-a-record)). The install script changes this:

- It installs the app and attempts to grant it location access, permission to install apps (for its own updates)
  and `WRITE_SECURE_SETTINGS`. The installer warns if it cannot confirm that `WRITE_SECURE_SETTINGS` was granted.
- It switches off the stock launcher that owned Home, and prints its name (`Stock launcher: ...`). If it printed
  `none`, it switched nothing off; if the app was already Home, the install that made it Home is the one to undo.
- It makes the app Home.
- With `INPUT_KEY_SERVICE=1` or `HOME_KEY_SERVICE=1` (`-InputKeyService` or `-HomeKeyService` on Windows), it
  switches on that remote-button helper in the TV's accessibility settings.

To put the TV's own home screen back, switch USB debugging on and set `TV_HOST` as in
[Doing it by hand](by-hand.md#doing-it-by-hand). Then:

1. **The screensaver first, while OwnYourTV is still Home.** If the ad level is Balanced or Increased, choose Off or
   Light under Advertising in Launcher settings: the app then restores the TV's own screensaver and its start delay.
   Check it:

   ```bash
   tools/venv/bin/python -I tools/tv.py 'settings get secure screensaver_components'
   ```

   The answer must not be `com.ownyourtv.launcher/com.ownyourtv.launcher.SponsoredDream`.
2. **The stock launcher.** If you no longer have its name, look for `com.google.android.tvlauncher`,
   `com.google.android.apps.tv.launcherx`, `com.google.android.leanbacklauncher` or `com.mitv.tvhome` in the list of
   switched-off packages:

   ```bash
   tools/venv/bin/python -I tools/tv.py 'pm list packages -d --user 0'
   ```

   Switch it on and make it Home in one TV command, replacing `STOCK_LAUNCHER` with its name in both places:

   ```bash
   tools/venv/bin/python -I tools/tv.py 'pm enable --user 0 STOCK_LAUNCHER; cmd package set-home-activity --user 0 $(cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME STOCK_LAUNCHER | tail -n 1)'
   ```

3. **Check.** The last line of this answer must start with the stock launcher's name, and the Home button on the
   remote must bring up the TV's own home screen:

   ```bash
   tools/venv/bin/python -I tools/tv.py 'cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME'
   ```

On Windows, set the address in PowerShell with `$env:TV_HOST = '192.168.1.50'` and start each command with
`tools\venv\Scripts\python.exe -I tools\tv.py`, with the same text in single quotes.

If you had a remote-button helper switched on, switch it off in the TV's accessibility settings.

The app stays installed, and you can remove it in the TV's Settings → Apps once step 3 has shown the TV's own home
screen working. Uninstalling removes this TV's local sign-in information. Before uninstalling, connect an account
(**Earnings**, then **Connect an account**) or save your recovery code privately (**Launcher settings → Recovery
code**). Without either, you may lose access to your guest earnings.

When you are done, [switch debugging off](by-hand.md#isnt-adb-access-a-security-hole).

## What restore leaves alone

- **The new launcher** stays installed. You can remove it in the TV's Settings → Apps, once the TV's own home screen
  opens again. If the TV has guest earnings, connect an account or save your recovery code privately first, or you may
  lose access to them.
- **A stock launcher that was already off when the record was taken.** It stays off, and Home stays with OwnYourTV:
  [When OwnYourTV was Home before the list](#when-ownyourtv-was-home-before-the-list).
- **The TV's screensaver settings.** If the official app's ad level is Balanced or Increased, choose Off or Light
  before you run the restore script, so that the app restores the TV's own screensaver.
- **Packages you disabled outside the list.** The script does not know about them.

To switch back later, run the install script again; it works out which launcher to disable even when Home
has fallen back to Android's chooser. If the TV is unreachable, its own Settings → Apps page can re-enable
packages too.
