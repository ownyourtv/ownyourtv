# Contributing

Bug reports and pull requests for the launcher are welcome.

## Where it belongs

| You have | Where it goes |
|---|---|
| A bug in OwnYourTV on your TV, official app or a build of your own | An issue here, with the bug form |
| A fix or an improvement to the launcher, the tools or the docs | A pull request here. For something large, open an issue first |
| A list for your TV model, or a fix that has nothing to do with our own parts | Better sent to [CleanYourTV](https://github.com/Gathin23/cleanyourtv), which this launcher is based on: there it helps both projects |
| A security problem | Not a public issue: [SECURITY.md](SECURITY.md) |
| Your account, your earnings, anything private | support@ownyourtv.com, never an issue |

The advertising SDK is proprietary ([LICENSE-SDK.txt](LICENSE-SDK.txt)). Its source is not in this repo, so it cannot
be changed through a pull request, but a bug you see in it is still worth an issue here.

## How a change gets in

**Accepted changes are applied by us.** When we accept a change, we apply it in a commit of our own and credit you by
name in its message. The pull request is then closed.

## Before you send it

- **Keep to one topic.** Small is fine.
- **Run the tests,** from the repo's folder:

  ```bash
  python3 -m venv tools/venv && tools/venv/bin/pip install -r tools/requirements.txt
  tools/venv/bin/python -m unittest discover -s tests -v
  ```

  For a change under `launcher/`, also run this in `launcher/`:

  ```bash
  ./gradlew --no-daemon testReleaseUnitTest lintRelease assembleRelease
  ```

  What that build needs is in [docs/building.md](docs/building.md).
- **Try it on a real TV or an emulator** when it changes what a viewer sees or presses, and say which TV and Android
  version. [docs/by-hand.md](docs/by-hand.md) puts your own build on a TV, beside the official app. Your build is a
  community build: advertising is disabled unless you configure a test server, and it is not eligible for revenue
  sharing.
- **Leave out secrets and device identifiers,** in the text and in screenshots: IP addresses, Wi-Fi names, account
  emails, serial numbers, Android IDs, MAC addresses, ADB keys.
- **Say where other people's work comes from,** and under which licence.

Working with a coding agent? Point it at [AGENTS.md](AGENTS.md), which has our rules in full.

## Licence and conduct

Your original contributions are released under this repo's [MIT licence](LICENSE). Third-party work keeps
its original licence. Include it only if the licence allows redistribution, and keep the required credits
and notices. For theme artwork, list each picture's source and licence in the theme's
[`CREDITS.md`](themes/sweden/CREDITS.md).

Be civil to everyone here. We remove abuse.
