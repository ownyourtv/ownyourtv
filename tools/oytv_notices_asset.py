#!/usr/bin/env python3
"""Write the launcher's third-party notices asset from the list of what is inside the APK (OwnYourTV, C11).

Usage: python tools/oytv_notices_asset.py           write launcher/app/src/main/assets/oytv-notices.txt
       python tools/oytv_notices_asset.py --check   exit 1 if the checked-in asset is not what this writes

Input: launcher/oytv-notices.json, one entry per third-party component in the release APK but those inside the ad
SDK, which carries their notices itself (its asset assets/oytv-sdk-notices.txt in the APK): its name, its Maven
coordinates (group:artifact:version) or its paths in the repository, its licence, the notice whose text applies,
its home address and, only where a file in the repository states one, its copyright line. The release build fails
when the Maven entries differ from what it links (launcher/app/oytv-notices.gradle); tools/release/release.py
refuses an APK whose asset differs from the committed one.

The asset is plain text with LF endings, the same bytes on every platform: a short header, then the components
grouped by licence, then the text of each notice once, verbatim from the repository's own files. Every section
starts with one marker line, so a page can split the file on them:

    ==== Components: <licence name> ====
    ==== Licence text: <notice title> ====

A notice is a whole file, or with "java_header" the licence comment at the top of a Java source file without its
comment marks. It refuses, writing nothing: an unknown licence or notice, a notice or licence no component uses,
a Maven entry that is not group:artifact:version or names a module twice, a path that does not exist, a home
address that is not http(s), a copyright line its notice's text does not contain, and a marker line inside a text.
"""
import argparse
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
LIST = ROOT / "launcher" / "oytv-notices.json"
ASSET = ROOT / "launcher" / "app" / "src" / "main" / "assets" / "oytv-notices.txt"

MAVEN_RE = r"^[A-Za-z0-9_.-]+:[A-Za-z0-9_.-]+:[A-Za-z0-9_.+-]+$"
MARKER_RE = r"^==== .* ====$"

HEADER = (
    "OwnYourTV launcher: third-party notices\n"
    "\n"
    "This app contains software, a font and pictures written by others. They are\n"
    "listed below, grouped by licence; the full text of each licence and notice\n"
    "follows the list. The ad SDK inside the app carries its own notices, in\n"
    "oytv-sdk-notices.txt beside this file.\n"
)


class Refused(Exception):
    """A list the asset may not be written from; the message says which entry and why."""


def _text(value, what, where):
    if not isinstance(value, str) or not value.strip():
        raise Refused(f"{where}: {what} must be a non-empty string")
    return value


def _read(root, relative, where):
    path = root / relative
    if not path.is_file():
        raise Refused(f"{where}: no file {relative}")
    return path.read_bytes().decode("utf-8").replace("\r\n", "\n")


def java_header(text, where):
    """The licence comment that opens a Java source file, without "/*", " * " and " */"."""
    lines = text.split("\n")
    if not lines or lines[0].strip() != "/*":
        raise Refused(f"{where}: the file does not open with a /* comment")
    body = []
    for line in lines[1:]:
        if line.strip() == "*/":
            return "\n".join(body).strip("\n") + "\n"
        if not re.match(r"^ \*( |$)", line):
            raise Refused(f"{where}: a line of its header comment does not start with ' * '")
        body.append(re.sub(r"^ \*( |$)", "", line).rstrip())
    raise Refused(f"{where}: its header comment never ends")


def notice_text(root, key, raw):
    where = f"notice {key}"
    if not isinstance(raw, dict):
        raise Refused(f"{where}: must be an object")
    title = _text(raw.get("title"), "title", where)
    relative = _text(raw.get("file"), "file", where)
    text = _read(root, relative, where)
    if raw.get("java_header"):
        text = java_header(text, where)
    elif not text.endswith("\n"):
        text += "\n"
    if re.search(MARKER_RE, text, re.M):
        raise Refused(f"{where}: its text holds a line a page would take for a section marker")
    return title, text


def load(list_path=LIST, root=ROOT):
    """The list, checked: (licences, notices {key: (title, text)}, components). Or Refused."""
    root = Path(root)
    raw = json.loads(Path(list_path).read_text(encoding="utf-8"))
    if not isinstance(raw, dict):
        raise Refused("oytv-notices.json must be an object")
    licences = raw.get("licences")
    if not isinstance(licences, dict) or not licences:
        raise Refused("oytv-notices.json: \"licences\" must be an object of id: name")
    for lid, name in licences.items():
        _text(name, "the name", f"licence {lid}")
    notices_raw = raw.get("notices")
    if not isinstance(notices_raw, dict) or not notices_raw:
        raise Refused("oytv-notices.json: \"notices\" must be an object of key: notice")
    notices = {key: notice_text(root, key, value) for key, value in notices_raw.items()}
    components = raw.get("components")
    if not isinstance(components, list) or not components:
        raise Refused("oytv-notices.json: \"components\" must be a non-empty list")

    modules = set()
    for component in components:
        if not isinstance(component, dict):
            raise Refused("oytv-notices.json: each component must be an object")
        where = f"component {component.get('name')!r}"
        _text(component.get("name"), "name", where)
        licence = component.get("licence")
        if licence not in licences:
            raise Refused(f"{where}: unknown licence {licence!r}")
        notice = component.get("notice")
        if notice not in notices:
            raise Refused(f"{where}: unknown notice {notice!r}")
        home = _text(component.get("home"), "home", where)
        if not re.match(r"^https?://\S+$", home):
            raise Refused(f"{where}: home must be an http(s) address")
        maven, paths = component.get("maven"), component.get("paths")
        if (maven is None) == (paths is None):
            raise Refused(f"{where}: give either maven or paths")
        if maven is not None:
            if not isinstance(maven, str) or not re.match(MAVEN_RE, maven):
                raise Refused(f"{where}: maven must be group:artifact:version")
            module = maven.rsplit(":", 1)[0]
            if module in modules:
                raise Refused(f"{where}: {module} is listed twice")
            modules.add(module)
        else:
            if not isinstance(paths, list) or not paths:
                raise Refused(f"{where}: paths must be a non-empty list")
            for relative in paths:
                if not isinstance(relative, str) or not (root / relative).exists():
                    raise Refused(f"{where}: no such path {relative!r}")
        copyright_line = component.get("copyright")
        if copyright_line is not None:
            _text(copyright_line, "copyright", where)
            if copyright_line not in notices[notice][1]:
                raise Refused(f"{where}: its copyright line is not in the text of notice {notice}")

    used_licences = {c["licence"] for c in components}
    used_notices = {c["notice"] for c in components}
    for lid in licences:
        if lid not in used_licences:
            raise Refused(f"licence {lid}: no component has it")
    for key in notices:
        if key not in used_notices:
            raise Refused(f"notice {key}: no component uses it")
    return licences, notices, components


def render(loaded):
    licences, notices, components = loaded
    parts = [HEADER]
    for lid, name in licences.items():
        parts.append(f"\n==== Components: {name} ====\n")
        for component in (c for c in components if c["licence"] == lid):
            lines = [component["name"]]
            if "maven" in component:
                lines.append("  " + component["maven"])
            if "copyright" in component:
                lines.append("  " + component["copyright"])
            lines.append("  " + component["home"])
            lines.append("  Licence text: " + notices[component["notice"]][0])
            parts.append("\n" + "\n".join(lines) + "\n")
    for title, text in notices.values():
        parts.append(f"\n==== Licence text: {title} ====\n\n{text}")
    return "".join(parts)


def main(argv=None, list_path=LIST, root=ROOT, asset_path=ASSET):
    parser = argparse.ArgumentParser(description="Write the launcher's third-party notices asset.")
    parser.add_argument("--check", action="store_true", help="exit 1 if the checked-in asset differs")
    args = parser.parse_args(argv)
    try:
        text = render(load(list_path, root))
    except Refused as refusal:
        print(f"refusing: {refusal}. Nothing was written.", file=sys.stderr)
        return 1
    asset_path = Path(asset_path)
    if args.check:
        current = asset_path.read_bytes() if asset_path.is_file() else None
        if current != text.encode("utf-8"):
            print(f"{asset_path} is not what tools/oytv_notices_asset.py writes; run it and commit the result.",
                  file=sys.stderr)
            return 1
        return 0
    asset_path.parent.mkdir(parents=True, exist_ok=True)
    asset_path.write_bytes(text.encode("utf-8"))
    return 0


if __name__ == "__main__":
    sys.exit(main())
