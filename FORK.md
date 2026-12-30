# OwnYourTV and CleanYourTV

OwnYourTV's launcher is based on [CleanYourTV](https://github.com/Gathin23/cleanyourtv) by Gathin and contributors,
under the MIT licence, imported at commit
[`294d3d59`](https://github.com/Gathin23/cleanyourtv/commit/294d3d59dc2514e69fed557f46c1ecdfb87a95ec) (8 November
2026). OwnYourTV is an independent project, not affiliated with or endorsed by CleanYourTV.

This page records what we took, what we excluded, what we changed and how we take later changes. "Upstream", here and in
the code's comments, means CleanYourTV.

## What we took

The launcher, the tools that talk to a TV from a computer, the themes, the lists and notes about TV models in
`examples/` and `docs/devices/`, and the tests. Upstream's MIT notice is in [LICENSE](LICENSE), beside our own line.

The first commit of this repo is upstream's tree at that commit, less the files below. The difference between it and
any later commit is what we changed.

## What we left out of the import

| Left out | Why |
|---|---|
| `addons/`, 35 small apps | We do not ship add-ons; they remain in upstream's repo. One of them depends on the lunar date code below |
| The lunar date: `Lunar.java` in the launcher, and its test | Its licence permits personal, non-commercial use only. The setting was removed from the app as well |
| The Persian date: upstream's `Shamsi.java`, and its test | Its provenance could not be confirmed. Our file of the same name takes the date from Android's own Persian calendar |
| The app's icon and banner | Redistribution rights could not be confirmed. Ours are at the same paths |
| Seven pictures in `docs/switches/` (`clock_wallpaper`, `gamepad_passthrough`, `glow_snap`, `header_white`, `power_on_home_always`, `show_greeting`, `single_row`) and `docs/devices/haier-hra962x2-home.jpg` | They include third-party images or artwork for which redistribution rights could not be confirmed |
| `docs/press/`, `docs/card.jpg`, `docs/card-halloween.jpg`, `docs/featured.png` | Third-party logos, for which redistribution rights could not be confirmed |

That is `addons/` and 45 other files.

Later commits removed material specific to the upstream project: its README and translations, its press page and
showcase, its contributor rules and its GitHub workflows.

## What we changed

- **Optional advertising and earnings.** Our proprietary SDK lets eligible viewers earn a share of ad revenue.
  [Advertising on your TV](docs/advertising.md) explains the choices, permissions and background activity.
- **Updates and usage reports.** The official app [checks for updates and reports usage](docs/updates.md)
  even when ads are off.
- **Reproducible releases.** You can [download the signed app](https://ownyourtv.com/install/) or
  [rebuild and verify a published release](docs/building.md#reproducing-and-verifying-a-published-release).
  A verified rebuild has the same eligibility for ads and earnings. For development, the
  [community build](docs/building.md#building-a-community-apk) installs alongside the official app.
- **Setup on the TV.** The [setup assistant](docs/install/on-tv-setup.md) lets you make OwnYourTV your home
  screen and restore the original one. On tested models it also offers to disable unwanted apps and set up the
  remote's app buttons. We added the dadb library for this feature.
- **Installation from a computer.** Our [AI prompts](PROMPT.md) and [typed commands](docs/install/typed-commands.md)
  cover installation, restoration and repeating the clean-up after a TV system update. References to `PROMPT.md`
  in inherited notes refer to
  [the original prompt](https://github.com/Gathin23/cleanyourtv/blob/294d3d59dc2514e69fed557f46c1ecdfb87a95ec/PROMPT.md).

## Upstream's rules: which still hold

- **Still hold,** and are in our own [AGENTS.md](AGENTS.md): every safety rule for a real TV (disable, never uninstall;
  back up first; the Home guard; the setup wizard's Wi-Fi check; close ADB afterwards), no secrets or device
  identifiers in a commit, TVs with 1 GB of RAM as the target, `minSdk` 26, and no new launcher dependency without
  agreeing it first.
- **Do not hold:** no network and no video in the launcher (ads need both), no telemetry (the app sends the usage
  report above), no background services or polling, no updating itself, no release signing, no APK to download, the
  limit on the APK's size, and upstream's rules on where a change goes, on pull requests and on its showcase.

## Names we kept

These are inside the code and the commands that talk to it; nobody sees them on the TV. They stay so that upstream's
fixes can still be taken:

- **The Java package `com.gathin.tvhome`.** The application id is ours, so Home's full name is
  `com.ownyourtv.launcher/com.gathin.tvhome.MainActivity`. Our own code is under `com.ownyourtv.*`, and our own
  resources start with `oytv_`.
- **Names that other apps and commands address the launcher by:** `com.gathin.tvhome.category.DOCK_CARD`,
  `com.gathin.tvhome.card`, `com.gathin.tvhome.games`, `com.gathin.tvhome.GUARD`
  ([docs/modules.md](docs/modules.md) has the first three).
- **In the tools and the tests:** the `CLEANYOURTV_*` variables, and temporary and trace files whose names start with
  `cyt` or `cleanyourtv`.

## How we take upstream's changes

By hand, one at a time, when a change serves our product. We do not track upstream. What we kept of its tree keeps its
layout, so that a fix can be applied as a patch.

## Where the rest is

- The [build guide](docs/building.md) covers signing, reproducible builds and the SDK's checksums.
  See [OwnYourTV releases](docs/releasing.md) for how to verify a download.
- Third-party parts of this repo and of the app are listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) or
  beside the files themselves.
