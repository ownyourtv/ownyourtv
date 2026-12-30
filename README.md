<p align="center">
  <img src="docs/pictures/banner.png" alt="OwnYourTV. Take back your home screen." width="100%">
</p>

# OwnYourTV

OwnYourTV is a home screen for Android TV and Google TV. It gives your TV a calm home screen in place of the
crowded one it came with: your apps, arranged your way. Advertising is optional, and eligible viewers who opt in
can earn a share of the revenue.

The launcher is open source under the MIT licence. Advertising and earnings come from a
[proprietary SDK](#open-source-and-the-advertising-sdk). You can [build the official app yourself](#reproducible-releases),
with the same eligibility for ads and earnings as the official download.

**[Install](https://ownyourtv.com/install/)** · **[Questions](https://ownyourtv.com/faq/)** · support@ownyourtv.com

- **Clean it.** A plain home screen with your apps on it. Setup can also switch off the clutter the TV came with.
  Nothing is uninstalled, and each app can be switched on again.
- **Own it.** You choose the layout (Clean or Rich) and how many apps a row holds. Themes with their wallpapers
  are added from a computer.
- **Earn from it.** Advertising stays off until you choose a level. Then a sponsored spot can appear on Home, and
  eligible viewers earn a share of the revenue from qualifying ads.

<p align="center">
  <img src="docs/pictures/home-clean.jpg" alt="The Clean layout: the clock, a sponsored tile and the dock" width="49%">
  <img src="docs/pictures/home-rich.jpg" alt="The Rich layout: a sponsored banner above your applications" width="49%">
</p>
<p align="center">
  <img src="docs/pictures/ad-level.jpg" alt="Choosing the advertising level: Off, Light, Balanced, Increased" width="49%">
  <img src="docs/pictures/earnings.jpg" alt="The Earnings page" width="49%">
</p>

Screenshots show sample advertisements and illustrative earnings.

## Install

The install page is [ownyourtv.com/install](https://ownyourtv.com/install/). There are three ways:

| Way | What you need | Where |
|---|---|---|
| On the TV, with the remote | The TV and its remote | [ownyourtv.com/install](https://ownyourtv.com/install/), "On the TV". Some TVs need a computer to finish; OwnYourTV says so on the TV |
| From a computer, with an AI agent | A computer on the same home network, and an AI agent that can run commands | [`PROMPT.md`](PROMPT.md) |
| From a computer, by typing | The same computer, no agent | [`docs/install/typed-commands.md`](docs/install/typed-commands.md) |

[`docs/install/on-tv-setup.md`](docs/install/on-tv-setup.md) explains how the setup on the TV works and what it
leaves behind.

## Which TVs

An Android TV or Google TV with Android 8.0 or newer. Samsung, LG and Roku TVs, and other TVs that do not run
Android TV or Google TV, cannot run OwnYourTV.

Not every model has been tested.

Switching off the apps a TV came with depends on the model:

- **On the TV itself,** setup offers it for a model whose list we have tested.
- **From a computer,** the lists under [`examples/`](examples/README.md) cover several hundred models. They come
  from CleanYourTV's community and were written for its launcher. **Read a list before you apply it:** it switches
  off apps on your TV, and what it lists may not fit your TV or what you use.

## Advertising and earning

No ad is requested or shown until you choose an advertising level, confirm that you are 18 or older and accept the
[Viewer Terms](https://my.ownyourtv.com/terms). Off is one of the levels, and you can return to it at any time; what
you have earned stays yours.

- **What you see:** one ad on Home, marked "Sponsored": a tile in the Clean layout, a wide banner in the Rich one.
  Resting on it may play a short silent preview; Select opens its details, usually with a QR code for your phone.
- **How often:** the ad changes at most every 2 minutes at Light, every minute at Balanced and every 30 seconds at
  Increased. At Balanced and Increased, on TVs that support it, a sponsored screensaver starts after 5 or 3 minutes
  without input. Any button ends it.
- **Who can earn:** adults, 18 or older. New enrolment is currently available only in the United States, and we
  check whether a TV qualifies for ads. Elsewhere, and on a TV that does not qualify, OwnYourTV works as a home
  screen without ads or earnings.
- **What you earn:** a share of the revenue from qualifying impressions on your TVs. An impression counts when your
  TV displays an ad and our ad server accepts the report. Ad availability and earnings are not guaranteed at any
  level.
- **Which app qualifies?** Use the [official download](https://ownyourtv.com/install/) or a
  [verified rebuild](#reproducible-releases) of the same release. Modified builds are ineligible for revenue sharing.

The [Viewer Terms](https://my.ownyourtv.com/terms) set out the rules, and the
[Privacy Policy](https://my.ownyourtv.com/privacy) explains what we collect and why.
See [Advertising on your TV](docs/advertising.md) for what the app sends and what changes when you turn ads off.
The [FAQ](https://ownyourtv.com/faq/) covers accounts, withdrawals and recovery.

## Updates

The official app checks for updates when the TV starts and about once a day. Some TVs install updates
automatically. Others ask you first. To check now, choose **Software update** in Launcher settings.

Even with ads off, the app reports whether it is running and whether someone used Home that day.
See [Updates and usage reports](docs/updates.md) for what the app sends and how to control installation.

## Restoring your TV

How to put the TV's own home screen back depends on how OwnYourTV was installed:

| Installed | How to restore |
|---|---|
| On the TV, with the remote | "Put the TV's home screen back" in Launcher settings. The TV asks for USB debugging once more |
| From a computer, with the prompt or the typed commands | Keep each TV's state and undo files in its own folder. Use "Put everything back" in [`PROMPT.md`](PROMPT.md) or [`docs/install/typed-commands.md`](docs/install/typed-commands.md) |
| With the install script alone, for example a verified rebuild | That install saves no list and no record: [`docs/restore.md`](docs/restore.md#after-the-install-script-alone-with-no-clean-up-list) |
| With a clean-up list and `tools/disable.sh` | `tools/restore.sh` with the same list: [`docs/restore.md`](docs/restore.md). If the install script had made OwnYourTV Home before the list was applied, the TV's own launcher stays off until you [finish by hand](docs/restore.md#when-ownyourtv-was-home-before-the-list) |

**Before you clear the app's data or uninstall OwnYourTV, put the TV's own home screen back and check that it
works.** Both remove this TV's local sign-in information and, on a TV set up with the remote, the record needed to
restore it. Connect an account or save your recovery code privately first: without either, you may lose access to
your guest earnings.

## Building from source

- **Build the official app, including ads and earnings.** [`tools/release/rebuild.py`](tools/release/rebuild.py)
  rebuilds a published release from source and verifies that the result is identical to our download.
  A verified rebuild has the same eligibility for revenue sharing and receives the same updates.
  See [Reproducible releases](#reproducible-releases).
- **Develop the launcher.** Running `./gradlew assembleRelease` in `launcher/` builds a separate
  [community app](docs/building.md#building-a-community-apk) (`com.ownyourtv.launcher.community`) that installs
  alongside the official app. By default it shows no ads and sends no update or usage requests.
  Community builds are ineligible for revenue sharing.

### Reproducible releases

You can rebuild releases from 160 onwards in this repository. You'll need Git, Python 3 and Docker.
Here's how to rebuild release 160 from a clean clone of this repository.

**Before you rebuild**, check that you agree to the Android SDK licences. When Docker builds the image,
the [Dockerfile](tools/docker/Dockerfile) accepts them automatically without prompting you.

```bash
git checkout release-160
python3 tools/release/rebuild.py 160
```

If the files match, the tool uses the published signature to produce `work/rebuilt/ownyourtv-160-rebuilt.apk`.
This file is byte-for-byte identical to the official download. You don't need a private signing key.

Run `git checkout main` before installing so you use the current installer. The
[build guide](docs/building.md#reproducing-and-verifying-a-published-release) covers prerequisites, Windows
commands, installation and how to restore your TV.

## Open source and the advertising SDK

The MIT licence covers the home screen, setup assistant and updater. Every build requires the
[proprietary SDK](LICENSE-SDK.txt) for advertising, accounts and earnings. A verified rebuild confirms
which [published SDK binary](docs/building.md#sdk-provenance-and-dependency-verification) the release
contains. The SDK's source code is private.

## Building and contributing

- [`docs/by-hand.md`](docs/by-hand.md): build the launcher, install it on a TV from a computer, clean the TV with
  the tools in [`tools/`](tools/), and undo all of it.
- [`docs/building.md`](docs/building.md): build types and signing, reproducing a release, and where the
  advertising SDK comes from.
- [`CONTRIBUTING.md`](CONTRIBUTING.md): bug reports and pull requests for the launcher are welcome. To report a
  security problem, see [`SECURITY.md`](SECURITY.md). For everything else: support@ownyourtv.com.

[`AGENTS.md`](AGENTS.md#repo-map) has a map of the repo's folders.

## Based on CleanYourTV

OwnYourTV's launcher is based on [CleanYourTV](https://github.com/Gathin23/cleanyourtv) by Gathin and
contributors, used under the MIT licence and imported at commit `294d3d59`. OwnYourTV is an independent project
and is not affiliated with or endorsed by CleanYourTV.

- [`FORK.md`](FORK.md) records what we took, what we excluded and what we changed.
- The per-TV lists and notes are the work of CleanYourTV's community. We updated commands, application ids and
  links to work with this repo, and excluded assets for which redistribution rights could not be confirmed. The
  findings about each TV are theirs.

## Legal

- OwnYourTV is not affiliated with, endorsed by or sponsored by any TV maker or platform. Brand and model names
  identify the TVs that lists and notes refer to, and remain the trademarks of their owners.
- It works only through settings the TV itself offers to its owner: Developer options, ADB debugging and
  Android's own switch for disabling an app. It does not root the TV, flash firmware or get around any lock, DRM
  or copy protection. This repo holds no manufacturer software, firmware or APKs.
- You run it on a TV you own, at your own risk. Changing a TV's software may affect its warranty or support.
- Everything here is provided as is, without warranty of any kind, under the licences below.

## Licence

MIT for the launcher, see [`LICENSE`](LICENSE). The advertising SDK is not covered by it, see
[`LICENSE-SDK.txt`](LICENSE-SDK.txt). Third-party parts are listed in
[`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).
