# AGENTS.md

Instructions for coding agents (Claude Code, Codex, Gemini CLI, Cursor, Copilot and others) working in this repo.
People should start with [README.md](README.md) and [CONTRIBUTING.md](CONTRIBUTING.md).

OwnYourTV is a home screen for Android TV and Google TV. The launcher in this repo is open source; advertising and
earnings come from a proprietary SDK that the build downloads. [FORK.md](FORK.md) says which project the launcher
is based on and which of its names we kept.

## First: which job are you doing?

| You were asked to | Do this |
|---|---|
| Install OwnYourTV on a TV, undo it, or redo the clean-up after a TV update | Follow the matching prompt in [PROMPT.md](PROMPT.md) exactly, on the real TV. It needs only stock `adb` and the published release, not this repo. By hand: [docs/install/typed-commands.md](docs/install/typed-commands.md). Do not edit the repo's docs, tests or code, and do not open issues or pull requests unless the person asks you to. |
| Build the official app from source, including ads and earnings | Follow the [verified rebuild instructions](docs/building.md#reproducing-and-verifying-a-published-release). Use `tools/release/rebuild.py` at the requested release tag. |
| Develop the launcher or test changes | Run `./gradlew assembleRelease` in `launcher/` for a [community build](docs/building.md#building-a-community-apk). |
| Install a community build or use the TV clean-up scripts | Follow [docs/by-hand.md](docs/by-hand.md) and the TV rules below. |
| Change this repo | Skip the next section and read on from [Repo map](#repo-map). |

**Check the app ID before running TV commands.** A verified rebuild is identical to the official download
(`com.ownyourtv.launcher`), with the same eligibility for advertising, earnings and updates. The community app
(`com.ownyourtv.launcher.community` by default) installs alongside it and is ineligible for revenue sharing.
Home's full name is the app ID followed by `/com.gathin.tvhome.MainActivity`. The short form
`<id>/.MainActivity` does not resolve.

### Cleaning a TV: the rules that are not negotiable

They hold for any real TV, whichever route you follow:

- **Disable, never uninstall.** `pm disable-user --user 0`, one package per shell call. No
  `pm uninstall`, no root, nothing flashed. Every step must be undone by `tools/restore.sh`.
- **Back up first.** Package list, disabled list, `getprop` and settings into `backup/` before the first
  change. `tools/disable.sh` also writes its own record in `~/.ownyourtv-recovery/`; keep the list you applied.
- **Leave alone what the TV needs to work:** the TV app and input services behind HDMI and the tuner,
  the input/source menu, remote and Bluetooth pairing, the on-screen keyboard, Play Store and Play
  Services. When a package name says nothing, read `dumpsys package <name>`, then ask.
- **Never disable Android's core packages:** the permission controller, package installer, ext
  services/shared and module metadata (`com.android.*` and `com.google.android.*`; ext services/shared
  also as the bare `android.ext.services` and `android.ext.shared`),
  `com.google.android.overlay.modules*`, `com.android.providers.*` (calendar, contacts, user dictionary
  and blocked numbers aside), `com.android.systemui`, `com.android.shell`, `com.android.phone`,
  `com.android.settings`, `com.android.tv.settings`, `android`. Without them Android may not boot
  ([seen on a TV stick](https://github.com/Gathin23/cleanyourtv/issues/884)); `tools/disable.sh`, `disable.ps1`
  and `check.py --fix` refuse such a list, with no override.
- **Never start a factory or test package** (`com.cvte.tv.hkcfac`, `mediatek.factorymenu.ui` and the like),
  not even to look. On some boards that flips a factory-mode flag the shell cannot undo.
- **Keep the Home guard.** The stock launcher is disabled only after the new launcher is installed and has been
  seen to start. Then check that Home is ours (`dumpsys activity activities | grep mFocusedApp`), and put the stock
  one back if it is not. On Google TV, check
  `dumpsys wifi | grep -o 'cname=[^ ]*'` before disabling setupwraith: if it owns the saved Wi-Fi
  network, disabling it takes the TV off Wi-Fi and ADB. `tools/disable.sh` and
  `launcher/build-and-install.sh` already enforce this. Use `FORCE_HOME=1` or `FORCE_SETUPWRAITH=1` only in
  the situation the script's own message describes, and only with the person's agreement.
  - On a CVTE board (any `com.cvte.*` package), leave its stock launcher (`com.cvte.tv.launcher.*`) enabled
    unless the `examples/` folder for that exact board disables it. Make the new launcher Home with
    `cmd package set-home-activity --user 0 <id>/com.gathin.tvhome.MainActivity`, reboot once, and confirm Home and
    ADB come back before anything else. Don't enable a remote-key helper in the same pass: a JVC set hung on its boot
    animation with ADB gone after both were done before one reboot
    ([the report](https://github.com/Gathin23/cleanyourtv/issues/741)).
- **Ask before anything the family uses.** Streaming apps, the voice assistant, Chromecast, Miracast and
  the firmware updater go into one checklist question; disable only what the person does not tick.
- **Disable in small batches** and check Home, an HDMI input and Settings between them. PROMPT.md forbids screenshots
  of the TV: on that route ask the person what they see. On your own test TV, `tools/tv.py --screenshot shots/01.png`
  takes one; Live TV, HDMI and some streaming apps give empty pictures, which is the TV and not damage.
- **An injected key is not proof** for a remote button that goes through an accessibility helper: ask the
  person to press the real button. A force stop of the launcher (`am force-stop com.ownyourtv.launcher`, or
  `com.ownyourtv.launcher.community` for a community build) switches its helpers off.
- **Close ADB afterwards.** Wireless debugging and Network/ADB debugging off, and USB debugging unless
  the person asks to keep it; authorisations revoked. Wireless debugging has its own port
  (`adb mdns services` lists it as `_adb-tls-connect._tcp`): check it with
  `tools/adb-closed.py <tv ip> <port>` straight after switching it off, before the reboot, as it takes
  a new port each start. Then reboot (the install prompt does that before this step):
  `tools/adb-closed.py <tv ip>` must report 5555 closed, with Wireless debugging still off. If 5555 still
  answers with USB debugging kept on, switch that off too. Only the tool's "closed" counts. Port 5555 is
  plaintext.
- **Stop and say so** when the TV refuses: `pm disable-user` refused for every package, a sideload that
  fails verification, or an SDK below the launcher's `minSdk` 26. Do not retry in a loop, do not lower
  `minSdk`, and do not install an APK from anywhere but `ownyourtv.com` or this repo's own build.
- **Not an Android TV or Google TV?** No ADB port at all, or the set identifies as Tizen, webOS, Roku OS, VIDAA or
  SmartCast: stop, nothing here applies and OwnYourTV cannot run on it (<https://ownyourtv.com/faq/>).

The person's backups (`backup/`), screenshots (`shots/`), notes (`work/`) and the ADB key
(`tools/adbkey/`) are listed in `.gitignore` and must never be committed.

## Repo map

| Path | What it is |
|---|---|
| `launcher/` | The app. `launcher/app` is the home screen: the inherited code in the Java package `com.gathin.tvhome`, ours in `com.ownyourtv.launcher`. `launcher/setup` is the assistant that makes it Home from the TV itself, `launcher/update` its own updates and the usage report. Plain Java, AndroidX RecyclerView and DynamicAnimation, `minSdk` 26. |
| `tools/` | The ADB client (`tv.py`) and [TV scripts](docs/by-hand.md#doing-it-by-hand). Read the usage notes and any guide beside a script before running it. `tools/release/rebuild.py` verifies published releases. |
| `themes/` | One folder per theme: `config.json`, a `screenshot.jpg`, optional wallpapers with their credits. The keys are in `themes/README.md`. |
| `examples/` | One folder per TV model with its list, `debloat.txt`, indexed in `examples/README.md`. Inherited notes from another project's community. Our own clean-up on the TV is built from the folders named in `launcher/setup/cleanup-models.json`. |
| `docs/devices/` | Inherited notes on models with no tested list. |
| `docs/` | How the launcher works (`docs/launcher.md`), advertising, updates, [building](docs/building.md), [release verification](docs/releasing.md), restoring, `docs/TROUBLESHOOTING.md`, the module cards other apps can offer (`docs/modules.md`), the install routes (`docs/install/`) and the [recipes](#recipes). |
| `PROMPT.md` | Our three prompts for a viewer's agent. The website shows a copy and tests it against this file, so a change starts here. |
| `tests/` | Python `unittest` suite: the tools against fake TVs, the Home guard, the lists, the themes, the docs' links and commands, the release tool. The Java tests are beside the code in `launcher/`. |
| `LICENSE`, `LICENSE-SDK.txt`, `THIRD_PARTY_NOTICES.md` | The launcher's MIT licence, the advertising SDK's terms, and third-party notices. |

## Recipes

Step-by-step methods in `docs/workflows/`. Read the one that fits before you start; each opens with when to use it.

- [`launcher-switch.md`](docs/workflows/launcher-switch.md): add an off-by-default launcher switch.
- [`theme.md`](docs/workflows/theme.md): add a theme from existing keys.
- [`translation.md`](docs/workflows/translation.md): add a launcher language, or fill strings missing from one.
- [`input-sources.md`](docs/workflows/input-sources.md): diagnose or change HDMI/AV input switching.
- [`perf-ab.md`](docs/workflows/perf-ab.md): measure a launcher change before and after.

## Tests and build

| Check | How |
|---|---|
| Python suite | `python3 -m venv tools/venv` and `tools/venv/bin/pip install -r tools/requirements.txt` once, then `tools/venv/bin/python -m unittest discover -s tests -v` from the repo's folder, without `-I`. On Windows the Python is `tools\venv\Scripts\python.exe`, and the suites that drive the shell scripts report as skipped: they need a POSIX shell. |
| Launcher | In `launcher/`: `./gradlew --no-daemon testReleaseUnitTest lintRelease assembleRelease`. Lint must stay at zero errors. What the build needs, build types and signing, and where the advertising SDK comes from: [docs/building.md](docs/building.md). |
| On a TV | A change to what the viewer sees or presses is tried on a real TV or an emulator, with the D-pad from every edge (Up, Down, Left, Right). A button handled by an accessibility helper needs a press on the real remote. |
| Performance | A claim that something is faster shows `tools/bench.py` before and after. |

## Hard rules

- **No secrets or identifiers** in commits, docs, lists or screenshots: no keys or passwords, IP addresses, Wi-Fi
  names, account emails, serial numbers, Android IDs, MAC addresses or ADB keys. Use `<tv ip>` or `192.168.1.50` in
  docs. Our support address is the only e-mail address this repo may name; our check before a push refuses any
  other. Blur Wi-Fi names, people's names and cities in a screenshot.
- **Nothing of the advertising SDK's internals.** The launcher knows it only by its public package
  `com.ownyourtv.sdk`. No name of its other packages and classes, and nothing out of its documents, goes into code,
  comments, tests, docs or commit messages. `tests/test_sdk_names_no_launcher.py` holds the code to that.
- **TVs with 1 GB of RAM are the target.** Count memory and CPU in every launcher change.
- **`minSdk` stays 26.**
- **No uninstalling.** No `pm uninstall` in a list or a script. `pm hide` or `pm block` only with the matching undo
  written in the list header.
- **The safety checks stay:** the Home guard and the refusals in `tools/disable.sh`, `tools/check.py` and
  `launcher/build-and-install.sh`, and the list of packages a TV needs.
- **No new launcher dependency** without agreeing it with us first. dadb is the one exception so far
  ([FORK.md](FORK.md#what-we-changed)).
- **The inherited names stay:** the package `com.gathin.tvhome` and the names other apps address the launcher by
  ([FORK.md](FORK.md#names-we-kept)). New code of ours goes under `com.ownyourtv.*`, new resources start with `oytv_`.
- **Nothing built goes into the tree.** An APK or another build product is refused by
  `tests/test_no_prebuilt_binaries.py`; releases are at [ownyourtv.com/install](https://ownyourtv.com/install/).
- **Other people's work brings its licence.** Code, fonts and pictures by others are listed in
  `THIRD_PARTY_NOTICES.md` or beside the files. With no licence that allows it, they stay out.
- **Every page under `docs/` is linked from another page.**
- **Security problems are reported privately**, as [SECURITY.md](SECURITY.md) describes, never in a public issue.
- **Do not commit, push or open anything** unless the person you work for asks. How a change gets in:
  [CONTRIBUTING.md](CONTRIBUTING.md).
