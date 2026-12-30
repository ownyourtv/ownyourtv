#!/usr/bin/env python3
"""Which OwnYourTV is on this TV: the application ID the theme tools address.

OwnYourTV is built under two application IDs: the official app (OFFICIAL) and every other build
(COMMUNITY), and the two can be installed side by side. The tools that talk to the launcher on a TV ask
this file which one they mean, by one rule:

  1. LAUNCHER_PKG in the environment names it outright: any package name, also a build made under upstream's
     -PlauncherApplicationId for a TV that takes only certain names as Home.
  2. Otherwise the one of the two that is installed, when only one is.
  3. Both installed: the one that is Home. Neither is Home: this stops and says so, and LAUNCHER_PKG decides.
  4. Neither installed: none. Each caller says what that means for it (the theme tools address the official
     app, as they did before this file).

tools/recovery.py and tools/oytv_cleanup_asset.py hold the two IDs too, and tests/test_launcher_package.py
holds every copy equal.

Usage: TV_HOST=192.168.1.50 tools/venv/bin/python -I tools/launcher_package.py
       prints the ID (the official one when neither is installed); with LAUNCHER_PKG set it prints that and
       asks the TV nothing. tools/theme.sh and theme.ps1 run it once and hand the answer to theme_restart.py.

Every question goes through checked_shell(): the command prints its exit status after a marker, and an answer
that does not end in that marker with status 0, or that is a refusal the TV printed as text ("Error: ...",
"Permission Denial: ..."), or a package list with a line that is not a package, is no answer at all. Only a
question that completed and really listed neither app lets a caller fall back to the official one; on Android
8 to 14 `pm list packages <text>` with no match prints nothing and ends with status 0 (AOSP's
PackageManagerShellCommand.runListPackages returns 0 after its loop; Android 8's pm returns 0 once the
command reached the package service), so a TV with no OwnYourTV still answers "neither".

Exit status: 0 the ID is printed; 2 nothing is printed and nothing was changed on the TV: LAUNCHER_PKG is not a
package name, both OwnYourTV apps are installed and neither is Home, tools/venv or TV_HOST is missing, the
TV did not answer (tools/tv.py's own words say why), or its answer failed, was refused or was cut off.
"""
import os
import re
import sys

OFFICIAL = "com.ownyourtv.launcher"
COMMUNITY = "com.ownyourtv.launcher.community"
IDS = (OFFICIAL, COMMUNITY)

# `pm list packages <text>` lists the packages whose name contains the text, so this one query finds both.
LIST_QUERY = "pm list packages " + OFFICIAL
HOME_QUERY = "cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME"
PACKAGE_RE = re.compile(r"[A-Za-z_][A-Za-z0-9_]*(\.[A-Za-z_][A-Za-z0-9_]*)+")
# The marker checked_shell() asks the TV to print its exit status after (theme_restart.py's, from #994).
RC_MARKER = "__CYT_THEME_RC__"


class Unknown(Exception):
    """It cannot be said which OwnYourTV is meant; the message says why and what to do."""


class NoAnswer(RuntimeError):
    """The TV's answer failed, was refused or was cut off, so nothing may be concluded from it."""


def checked_command(command):
    """`command` with its exit status printed after RC_MARKER: adb_shell's shell transport, and tools/tv.py
    with one command, do not return the remote exit status, so a failed command could look like an empty answer."""
    return command + "; rc=$?; printf '\\n" + RC_MARKER + "%s\\n' \"$rc\""


def checked_answer(output):
    """The text of an answer to checked_command(); NoAnswer when the marker is missing (an incomplete answer),
    says another status than 0, or the text is a refusal the TV printed."""
    result = re.search(r"\n" + RC_MARKER + r"(\d+)\s*$", output)
    if not result or result[1] != "0":
        raise NoAnswer("TV command failed or returned an incomplete response")
    text = output[:result.start()].strip()
    if re.search(r"(?mi)^\s*(Error:|Permission Denial:|Security exception:)", text):
        raise NoAnswer("TV refused the command")
    return text


def checked_shell(dev, command):
    """Run `command` on the TV through `dev` (tools/tv.py's connection) and return its checked answer. The one
    checked way of asking: theme_restart.py sends every command through it."""
    return checked_answer(dev.shell(checked_command(command), read_timeout_s=15))


def named(environ=None):
    """The ID LAUNCHER_PKG names, None when it is unset or empty, Unknown when it is not a package name."""
    value = (os.environ if environ is None else environ).get("LAUNCHER_PKG", "").strip()
    if not value:
        return None
    if not PACKAGE_RE.fullmatch(value):
        raise Unknown(f"LAUNCHER_PKG is {value!r}, which is not a package name.")
    return value


def packages(listing):
    """The package names in a complete answer to `pm list packages`: its `package:<name>` lines. An answer with
    text in it and no such line at all (an error or a stack trace the TV printed instead of the list) is NoAnswer:
    an answer that lists nothing must really be empty. Beside a real list, a stray line (a warning some firmware
    prints) is left out, as before."""
    lines = [line.strip() for line in listing.splitlines() if line.strip()]
    names = {line[len("package:"):].strip() for line in lines if line.startswith("package:")} - {""}
    if lines and not names:
        raise NoAnswer("the TV's answer to `pm list packages` is not a list of packages")
    return names


def home_package(answer):
    """The package of the HOME activity in the output of HOME_QUERY ('' when there is none)."""
    lines = [line.strip() for line in answer.splitlines() if line.strip()]
    return lines[-1].split("/", 1)[0] if lines and "/" in lines[-1] else ""


def choose(installed, home=lambda: "", environ=None):
    """The ID by the rule above, given what is installed; `home()` answers HOME_QUERY and is called only when
    both IDs are installed. None when neither is installed and LAUNCHER_PKG is not set."""
    given = named(environ)
    if given:
        return given
    ours = [name for name in IDS if name in installed]
    if len(ours) < 2:
        return ours[0] if ours else None
    on_home = home_package(home())
    if on_home in ours:
        return on_home
    raise Unknown(f"Both OwnYourTV apps are on this TV ({OFFICIAL} and {COMMUNITY}) and neither is Home, so "
                  f"it is not clear which one is meant. Set LAUNCHER_PKG to the one you mean and run this again.")


def on_tv(ask, environ=None):
    """The ID by the rule above, asking the TV through `ask(command) -> output` only what the rule needs. `ask`
    is checked_shell() or the like: it raises when the answer is not complete, and so does a listing that is
    not one."""
    given = named(environ)
    if given:
        return given
    return choose(packages(ask(LIST_QUERY)), lambda: ask(HOME_QUERY), environ={})


def main(argv=None):
    words = list(sys.argv[1:] if argv is None else argv)
    if words[:1] in (["-h"], ["--help"]):
        print(__doc__.strip())
        return 0
    if words:
        print(f"launcher_package.py takes no arguments: {', '.join(words)} would not have been used. "
              "Nothing was asked of the TV.", file=sys.stderr)
        return 2
    try:
        given = named()
    except Unknown as error:
        print(f"{error} Nothing was asked of the TV.", file=sys.stderr)
        return 2
    if given:
        print(given)
        return 0
    # Run with -I, which leaves this file's folder off the import path, as theme_restart.py is.
    sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
    try:
        import tv as tv_client
    except ImportError as error:
        print(f"cannot load tools/tv.py ({error}): run this with tools/venv/bin/python. "
              "Nothing was asked of the TV.", file=sys.stderr)
        return 2
    except SystemExit as exit_request:
        # tv.py exits at import time without TV_HOST, with its own words.
        if not exit_request.code:
            raise
        if isinstance(exit_request.code, str):
            print(exit_request.code, file=sys.stderr)
        print("Nothing was asked of the TV.", file=sys.stderr)
        return 2
    try:
        dev = tv_client.connect()
    except Exception as error:
        why = tv_client.connect_error(error) or f"could not reach the TV ({error})"
        print(f"{why}\nNothing was asked of the TV.", file=sys.stderr)
        return 2
    try:
        print(on_tv(lambda command: checked_shell(dev, command)) or OFFICIAL)
    except Unknown as error:
        print(f"{error} Nothing was changed on the TV.", file=sys.stderr)
        return 2
    except Exception as error:
        print(f"could not ask the TV which OwnYourTV it has ({error}). Nothing was changed on the TV.",
              file=sys.stderr)
        return 2
    finally:
        dev.close()
    return 0


if __name__ == "__main__":
    sys.exit(main())
