# Security

If you find a security problem in OwnYourTV, write to **support@ownyourtv.com** with "Security" in the subject. Please
do not open a public issue or pull request for it.

This covers the launcher in this repo, the advertising SDK it uses, the tools and prompts here, and our servers and
websites under `ownyourtv.com`.

## What to include

- what is affected: the app and its version ("Software update" in Launcher settings shows it in the official app), a
  tool, a prompt, or the address of a server;
- the steps that show the problem;
- what somebody could do with it;
- the TV's model and Android version, when it happens on a TV.

Leave out other people's data, and your own TV's recovery code, keys and passwords. If you came across somebody's data,
say so and stop there.

## What happens next

We answer every report. Please give us a fair chance to fix the problem before you publish the details. If you would
like credit in the fix's commit message, tell us the name to use.

## Debugging on a TV

ADB is powerful by design: with debugging on, a computer on your network can ask the TV for access. Switch it off when
you are done ([how, and how to check it](docs/by-hand.md#isnt-adb-access-a-security-hole)).
