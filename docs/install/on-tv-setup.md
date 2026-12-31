# Making OwnYourTV the Home screen from the TV itself

How the setup assistant inside OwnYourTV makes it the TV's Home screen without a computer, and what it leaves
behind. It does what the "Install OwnYourTV" prompt in [PROMPT.md](../../PROMPT.md) steps 5 and 7 does from a
computer, with the same commands in the same order, but no restart at the end. The code is the `setup` module
(`launcher/setup`, package `com.ownyourtv.setup`); this page is its rules in plain words. The dialog that leads the
viewer through it is part of the launcher.

On a TV whose exact model has a tested list (only those tagged in `launcher/setup/cleanup-models.json`), it then
offers to switch off other apps and sets up the remote's app buttons ("Switching off other apps" below). On any other
TV it does neither: the computer route's clean-up (PROMPT.md step 6) is the way there.

## How it reaches the TV

The app talks to the TV's own debugging connection (ADB) on `127.0.0.1`, port 5555, the same one a computer uses,
with the library dadb ([THIRD_PARTY_NOTICES.md](../../THIRD_PARTY_NOTICES.md)). The viewer switches on USB
debugging in Developer options. The app keeps its own key in its private files; the first time, the TV asks "Allow
USB debugging?" and names "the computer": that computer is this app. The viewer ticks "Always allow" and chooses
Allow. The app then closes the connection and opens it again: if the TV lets it in without asking, the key is
remembered. If the TV asks again, the box was not ticked, and the viewer is asked to tick it.

The TV tells the app nothing when the viewer chooses Cancel. The app notices it itself (its window lost the focus,
got it back, and no answer came) and gives the attempt up by closing its own connection. Every attempt has a
number: an answer from an attempt that was given up is thrown away.

Every connection but one is made while the viewer has the assistant open, and with the whole key: if the TV has
forgotten the key, it asks again and the viewer is there to answer. The one exception is the start after the restart
(step 7), when nobody may be at the screen. It offers only the key's signature, which is enough for a TV that remembers
the key, and closes the connection if the TV wants more, so the TV never asks a question then. (Sending an empty public
key instead was tried on a box: the TV showed no question, but its debugging service crashed.)

## The sequence

1. **Read the TV**, changing nothing: its Android level and model, who answers Home, every app that can be Home,
   the enabled and disabled apps, who owns the saved Wi-Fi networks, and whether Wireless debugging is on.
2. **Decide**, as PROMPT.md step 5a and 5d word it:
   - Home must be one of the four stock launchers the computer route knows (`com.google.android.tvlauncher`,
     `com.google.android.apps.tv.launcherx`, `com.google.android.leanbacklauncher`, `com.mitv.tvhome`), or
     Android's chooser with exactly one of them among the Home apps. Anything else, the setup helper
     (`com.google.android.tungsten.setupwraith`) included: the assistant says it cannot, and sends the viewer to
     the computer route. Nothing is changed. If OwnYourTV is Home already, there is nothing to do.
   - A TV that was reported to lose Home at a start with these apps off is refused the same way: the MOKA platforms
     `R4_GTV` (Acer R4G, Panasonic 4KTV-3MUP; [the note](../devices/acer-r4g.md)), `R3_GTV` (Kalley 43G200, Acer
     AR32HDIGU2841AT), `R3GS` (Artel A55LU8500) and `R10G` (Kalley R10G).
   - OwnYourTV must be among the TV's Home apps, and the stock launcher's Home must be a plain component.
   - When the setup helper is among the Home apps and not switched off, the Wi-Fi is checked first: if no owner of
     the saved networks can be read, or one belongs to the setup helper, nothing is changed and the viewer is told
     to forget the network and join it again (a TV on a cable goes to the computer route for now).
3. **The viewer confirms**: what will be switched off, and that some of the remote's app buttons may stop working,
   and casting too when the setup helper is switched off.
4. **The TV's state is saved** (who was Home, each app's state) before anything changes. The first saved state is
   kept; a later run only adds to it.
5. **OwnYourTV is started as Home**, and must answer `Status: ok`, no `Error` line and its own activity. If not,
   the run stops, nothing changed.
6. **The three permissions**, one command each: location (OwnYourTV reads the Wi-Fi network's name with it), "install
   unknown apps" (for its own updates), and `WRITE_SECURE_SETTINGS` (it opens every secure and global setting;
   OwnYourTV uses it for the TV's screensaver choice and its start delay, and to switch its remote-button helpers
   back on).
   - Each command prints a word of its own at the end, also when Android refuses the permission. That word only shows
     that the command ran: without it for one of the first two, the run stops, nothing changed.
   - So the app then asks the TV which of the three OwnYourTV really has. It counts only what the TV's first user has:
     some TVs have a second Android user, listed in the same answer. A missing permission is given once more and read
     again. One that is still missing is noted in the log by its name and never stops the run.
   - The last page, "All set", names each permission OwnYourTV still does not have and what does not work without it.
     The app asks Android itself when it draws the page and stores nothing about it. When nothing is missing, the
     page shows nothing extra.

   Then the ahead-of-time compile, whose failure is only noted (it is an optimisation).
7. **The setup helper first, alone, then a restart.** Only on a TV where the setup helper has to be proved to stay
   off: step 2 said to switch it off, or it is installed and switched off already (nothing shows that it stays off).
   A TV without the setup helper, or with one that is on and cannot be Home, goes straight to step 8.
   - The setup helper is switched off (when step 2 said so), and the app reads back that it is off. If the TV
     lists it as still on, the run stops and nothing is changed. If the TV does not say either way (a list it did
     not answer), the record is kept as it is and settled when the assistant is opened again.
   - The app waits 15 seconds, also when the setup helper was switched off already: Android writes such a change, and
     the permissions of step 6, to storage a few seconds later, and a restart before that could lose them. Then it
     notes the setup helper as off, with the TV's boot count. The stock launcher is still on.
   - The viewer presses "Restart now" (refused while the setup helper's screen is in front). The TV comes up on
     its own Home, whatever its firmware does with the setup helper. Only a start with a higher boot count counts as a
     restart, so an app that crashed and came back still shows "Restart".
   - **OwnYourTV then opens by itself.** Android lets no app open a screen from the background, but a start through the
     TV's debugging connection is allowed. When the TV has started and the note says that a setup waits for this
     restart, the app connects with the remembered key and sends one command: start OwnYourTV as Home. It reads and
     changes nothing else; the setup goes on in its dialog, with the viewer watching. The debugging connection comes up
     late, so the app tries up to six times in about a minute. It gives up when debugging is off, when the TV does not
     remember the key, or when nothing answers, and sends nothing when OwnYourTV was opened by hand meanwhile. If it
     does not open within a minute, the viewer opens it. On a TV where no setup waits, the app only looks for the note.
   - After the restart, the app connects again (the key is remembered) and reads the TV. **The setup helper still
     off**: on to step 8. **The setup helper on again**: this TV switches it back on at every start, so the
     assistant says it cannot, remembers that for this TV, and nothing else was ever changed. If the TV cannot tell
     its boot count, the run does not start at all.
8. **One guarded command line.** After the restart, step 5's start check runs once more first, and the permissions are
   read back as in step 6: one that is missing is given again, and none stops the run. The line itself: the TV is asked
   again which apps can be Home, and the stock launcher is switched off only if the setup helper is not among them
   and OwnYourTV is; then OwnYourTV is set as Home. Wherever this line stops, the TV still has a working Home:
   nothing changed (the stock launcher is still Home), or the stock launcher off with the setup helper unable to
   take Home (OwnYourTV is the only launcher left).
9. **The checks**: Home resolves to OwnYourTV, Home starts as OwnYourTV, and OwnYourTV has the focus. Any failure
   from step 8 on puts the TV's own Home back (below). There is no restart at the end.
10. **Debugging off**: after 15 seconds, Wireless debugging is switched off if it was on, then USB debugging. The
    app proves it: the setting reads off and a plain connection to port 5555 is refused (only a refusal counts).
    If the port still answers, the viewer is asked to switch debugging off in Developer options. The app's key is
    deleted only after that (or when the viewer chooses to keep debugging on).

## Switching off other apps (tested models only)

After the takeover is verified and before the debugging question, on a TV whose `ro.product.device` and
`ro.product.model` both match a tagged model and that this assistant took over (never on a TV set up from a
computer):

1. **The offer**: how many apps the model's tested list switches off and what kind; one checklist of the family
   groups the list holds (casting, streaming apps, photos and videos from USB, …), none ticked: a ticked group is
   switched off too, an unticked one stays on. "Keep everything" changes nothing and is not offered again. The offer
   is saved: the Home key, standby or a stopped app brings it back until it is answered.
2. **The guards**, before any change (from `tools/disable.sh`): a core package refuses the whole run; Home must be
   ours; every app that can be Home, that answers the TV-input or Settings intents, or that holds `TV_INPUT_HARDWARE`
   is kept; so is anything the viewer uses now (an accessibility service such as TalkBack, the keyboard, the
   screensaver). A guard that cannot read the TV stops the run with nothing changed.
3. **The switch-off**: one `pm disable-user --user 0` per app, each noted first in `oytv-setup/cleanup.json`; only
   the TV's own lists afterwards count. Then Home is checked again, and the remote's buttons: the model's button map
   is used (unless a theme sets one) and `InputKeyService` is switched on as `build-and-install.sh` does.
4. The put-back below undoes it, **first**, while OwnYourTV is still Home: our key helper is taken out of the TV's
   current accessibility list (nothing else in it changes) and every app it switched off is switched on again. If
   its notes cannot be read, every app of the model's tested list that is off is switched on, as `tools/restore.sh`
   does without a record.

## Putting the TV's own Home back

First, when OwnYourTV had taken over the TV's screensaver, the launcher gives the TV its screensaver choice and
its start delay back. Then the stock launcher is switched on and set as Home, and Home is checked to be the stock launcher's **before** the
setup helper is switched on again; if it is not, the put-back stops there with the setup helper still off, which
is a working TV, and the viewer is told. Then the setup helper is switched on (only if it was on before) and the
app reads back that it is on: if it is not, the put-back is not finished, the viewer is told, and it is tried again
the next time the assistant opens. Home is set again, and both checks run once more. Every command is safe to repeat. An app that was off before the first
run stays off. The permissions given in step 6 stay, as on the computer route.

From Launcher settings this works only on a TV the assistant took over (it needs the saved state). The saved state is
kept with the app, so put the TV's Home back, and check that it opens, before clearing OwnYourTV's data or
uninstalling it: either deletes the saved state while the stock launcher is still switched off, and Launcher settings
then has no row that puts it back. A TV set up from a computer is put back
from the computer ([restore.md](../restore.md) lists the ways).

## Interrupted runs

The app looks at what the TV says first; its record says only what was intended.

| The record and the TV | What happens |
|---|---|
| A run unfinished, the stock launcher off and the setup helper on and able to take Home | The stock launcher is switched on at once, then the rest of the put-back |
| "Prepared", nothing switched off | The record goes back to "no run"; the assistant starts over |
| "Prepared", something switched off (stopped between the setup helper's switch-off and its note) | Put back, and checked |
| "Setup helper off", same boot, the setup helper still off | Nothing; the restart is still to come |
| "Setup helper off", same boot, the setup helper on again | The record goes back to "no run"; the assistant starts over |
| "Setup helper off", after a restart, the setup helper still off | Step 8 |
| "Setup helper off", after a restart, the setup helper on again | The assistant says it cannot, remembered for this TV; the record goes back to "no run" |
| "Setup helper off", after a restart, the stock launcher off, the setup helper unable to take Home, and OwnYourTV the TV's Home (an install from a computer did the rest) | Finished: Home set, the permissions read back as in step 6, the checks, "done" |
| "Setup helper off", the stock launcher off, anything else | Put back, and checked |
| "Switching off", the stock launcher off and the setup helper unable to take Home | Finished: Home set, the permissions read back as in step 6, the checks, "done" |
| "Switching off", anything else | Put back, and checked |
| "Putting back" | Put back again, and checked |
| The TV's lists do not say whether the stock launcher or the setup helper is on or off (a list it did not answer) | Nothing is decided and the record stays as it is; the app tries again when the assistant is opened |
| "Done", but Home is a stock launcher again (a TV update) | The assistant is offered again; the saved state is kept |
| The record cannot be read | Nothing is changed and nothing is guessed. Only when the app is connected and the TV's Home is one of the four stock launchers, enabled, and the setup helper is not switched off (nothing of ours to undo), the record is deleted and the run starts over. Otherwise the assistant names the two ways back: the TV's own Settings (Apps, show system apps, the TV's launcher, Enable) and the computer route |

Nothing is repaired with nobody at the screen, and nothing has to be: no step leaves the TV without a working Home.
(After the restart of step 7 the app opens OwnYourTV by itself; the rest waits for its dialog.)
While a run is unfinished, opening OwnYourTV opens the assistant on "Working"; the app connects with the remembered
key and does what the table says. If debugging was switched off, or the TV asks "Allow USB debugging?" again, those
steps come first. After "Done" the key is gone and debugging is off, so a TV whose firmware later switches the setup
helper back on cannot be repaired from the app: the TV's own Settings or a computer can. The restart before the
stock launcher is switched off catches a TV that does so at every start.

## What stays on the TV afterwards

- OwnYourTV as Home, the stock launcher and (on Google TV) the setup helper switched off, never uninstalled.
- On a tagged model after the clean-up: the apps of its tested list switched off (never uninstalled), and
  OwnYourTV's `InputKeyService` in the TV's accessibility list. A force stop of OwnYourTV in the TV's Settings
  drops that helper and the remote's app buttons stop; Setup again or a computer brings them back.
- **This app's public key in the TV's list of allowed debugging keys.** It is useless once the app has deleted its
  own private half (step 10), and Android forgets a key that has not been used for seven days (its default).
- With the setup helper off, re-pairing the remote, casting, and a factory reset may need it switched on again
  first: Settings > Apps > show system apps, or the put-back above.
