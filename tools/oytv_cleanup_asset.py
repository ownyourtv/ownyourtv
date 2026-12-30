#!/usr/bin/env python3
"""Write the TV's clean-up asset from the tagged models (OwnYourTV, D.b step 3).

Usage: python tools/oytv_cleanup_asset.py           write launcher/setup/src/main/assets/oytv-cleanup.json
       python tools/oytv_cleanup_asset.py --check   exit 1 if the checked-in asset is not what this writes

Input: launcher/setup/cleanup-models.json, one entry per tagged model (folder, device, model, family groups).
For each entry it reads examples/<folder>/debloat.txt (the active lines, parsed as tools/disable.sh does) and
the folder's top-level config.json "app_keys" (not theme/config.json). The asset lists, per model, the packages
the TV switches off without asking (the active lines, minus the leave-outs, minus every family package), the
family groups the viewer ticks, and the remote's app buttons.

It refuses, writing nothing, a model whose list it cannot trust on a TV with nobody at a computer: a missing
folder, a family package that is not an active line, a core package (disable.sh's CORE_RE minus CORE_OK), a
name that is not a package name, an app_keys target the list or a family group switches off, a CVTE board
(a com.cvte. package named in the list or README), and two entries for the same device and model.
"""
import argparse
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
MODELS = ROOT / "launcher" / "setup" / "cleanup-models.json"
EXAMPLES = ROOT / "examples"
ASSET = ROOT / "launcher" / "setup" / "src" / "main" / "assets" / "oytv-cleanup.json"

VERSION = 1

# Exactly tools/disable.sh's CORE_RE and CORE_OK (tests/test_cleanup_asset.py holds them equal).
CORE_RE = r'^(android|android\.ext\.(services|shared)|com\.android\.sdksandbox|com\.android\.location\.fused|com\.android\.systemui|com\.android\.shell|com\.android\.phone|com\.android\.settings|com\.android\.tv\.settings|com\.(google\.)?android\.(permissioncontroller|packageinstaller|ext\.services|ext\.shared|modulemetadata)|com\.google\.android\.overlay\.modules.*|com\.android\.providers\..*|com\.cltv\.mal|com\.mediatek\.(tis|tv\.service|tv\.agent))$'
CORE_OK = r'^com\.android\.providers\.(calendar|contacts|userdictionary|blockednumber)$'
PKG_RE = r'^[A-Za-z_][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$'

# Never in the asset: our own packages (the official app and a community build, as tools/launcher_package.py
# names them; tests/test_launcher_package.py holds the copies equal), the stock launchers (StockLaunchers.KNOWN,
# in its order) and the setup helper (StockLaunchers.SETUP_HELPER). Set up as Home switches those, not the
# clean-up.
OUR_PACKAGES = ("com.ownyourtv.launcher", "com.ownyourtv.launcher.community")
STOCK_LAUNCHERS = (
    "com.google.android.tvlauncher",
    "com.google.android.apps.tv.launcherx",
    "com.google.android.leanbacklauncher",
    "com.mitv.tvhome",
)
SETUP_HELPER = "com.google.android.tungsten.setupwraith"
LEAVE_OUT = OUR_PACKAGES + STOCK_LAUNCHERS + (SETUP_HELPER,)

CVTE = "com.cvte."


class Refused(Exception):
    """A model the asset may not carry; the message says which and why."""


def active_lines(text):
    """The package names tools/disable.sh sends: BOM and CR stripped, blank and # lines dropped, a trailing
    whitespace-plus-# comment cut, then the first word of the line."""
    if text.startswith("﻿"):
        text = text[1:]
    names = []
    for line in text.split("\n"):
        line = line[:-1] if line.endswith("\r") else line
        if re.match(r"^\s*(#|$)", line):
            continue
        line = re.sub(r"\s+#.*$", "", line)
        words = line.split()
        if words:
            names.append(words[0])
    return names


def is_core(name):
    return re.search(CORE_RE, name) is not None and re.search(CORE_OK, name) is None


def is_package_name(name):
    return isinstance(name, str) and re.search(PKG_RE, name) is not None


def app_key_target(entry):
    """The package an app_keys entry opens, or None for an action word or an input: "KEY:target" and
    "scan:N:target", each optionally after "hold:" or "front:"; "package/.Activity" opens that package."""
    rest = entry.strip()
    for prefix in ("hold:", "front:"):
        if rest.startswith(prefix):
            rest = rest[len(prefix):]
    parts = rest.split(":", 2) if rest.startswith("scan:") else rest.split(":", 1)
    if len(parts) < 2:
        return None
    target = parts[-1].strip().split("/", 1)[0]
    return target if is_package_name(target) else None


def _text(value, what, where):
    if not isinstance(value, str) or not value.strip():
        raise Refused(f"{where}: {what} must be a non-empty string")
    return value


def model_entry(raw, examples):
    """One model of the asset, or Refused."""
    if not isinstance(raw, dict):
        raise Refused("cleanup-models.json: each model must be an object")
    folder = _text(raw.get("folder"), "folder", "cleanup-models.json")
    where = f"model {folder}"
    device = _text(raw.get("device"), "device", where)
    model = _text(raw.get("model"), "model", where)

    folder_dir = examples / folder
    if "/" in folder or "\\" in folder or folder.startswith(".") or not folder_dir.is_dir():
        raise Refused(f"{where}: no folder examples/{folder}")
    list_path = folder_dir / "debloat.txt"
    if not list_path.is_file():
        raise Refused(f"{where}: no examples/{folder}/debloat.txt")
    list_text = list_path.read_text(encoding="utf-8")
    readme = folder_dir / "README.md"
    readme_text = readme.read_text(encoding="utf-8") if readme.is_file() else ""
    if CVTE in list_text or CVTE in readme_text:
        raise Refused(f"{where}: a CVTE board ({CVTE} package in its list or README); its clean-up needs "
                      "its own restart step and is not offered from the TV")

    lines = active_lines(list_text)
    bad = [n for n in lines if not is_package_name(n)]
    if bad:
        raise Refused(f"{where}: not a package name in its list: {', '.join(bad)}")
    core = [n for n in lines if is_core(n)]
    if core:
        raise Refused(f"{where}: its list switches off core Android or TV middleware packages: {', '.join(core)}")

    active = []
    for name in lines:
        if name not in active:
            active.append(name)
    kept_out = set(LEAVE_OUT)

    groups_raw = raw.get("family", [])
    if not isinstance(groups_raw, list):
        raise Refused(f"{where}: family must be a list of groups")
    family = []
    family_packages = []
    group_ids = set()
    for group in groups_raw:
        if not isinstance(group, dict):
            raise Refused(f"{where}: each family group must be an object")
        gid = _text(group.get("group"), "group", where)
        if gid in group_ids:
            raise Refused(f"{where}: family group {gid} given twice")
        group_ids.add(gid)
        label = _text(group.get("label"), "label", f"{where}, group {gid}")
        packages = group.get("packages")
        if not isinstance(packages, list) or not packages:
            raise Refused(f"{where}, group {gid}: packages must be a non-empty list")
        for name in packages:
            if not is_package_name(name):
                raise Refused(f"{where}, group {gid}: not a package name: {name!r}")
            if is_core(name):
                raise Refused(f"{where}, group {gid}: a core Android or TV middleware package: {name}")
            if name not in active:
                raise Refused(f"{where}, group {gid}: {name} is not an active line of examples/{folder}/debloat.txt")
            if name in kept_out:
                raise Refused(f"{where}, group {gid}: {name} is left out of the clean-up (Set up as Home's)")
            if name in family_packages:
                raise Refused(f"{where}, group {gid}: {name} is in two family groups")
            family_packages.append(name)
        family.append({"group": gid, "label": label, "packages": list(packages)})

    base = [n for n in active if n not in kept_out and n not in family_packages]

    config_path = folder_dir / "config.json"
    app_keys = []
    if config_path.is_file():
        config = json.loads(config_path.read_text(encoding="utf-8"))
        app_keys = config.get("app_keys", []) if isinstance(config, dict) else []
        if not isinstance(app_keys, list) or not all(isinstance(k, str) for k in app_keys):
            raise Refused(f"{where}: examples/{folder}/config.json app_keys must be a list of strings")
    switched_off = set(base) | set(family_packages)
    for entry in app_keys:
        target = app_key_target(entry)
        if target in switched_off:
            raise Refused(f"{where}: app_keys entry {entry!r} opens {target}, which the clean-up switches off")

    return {
        "folder": folder,
        "device": device,
        "model": model,
        "packages": base,
        "family": family,
        "app_keys": list(app_keys),
    }


def generate(models_path=MODELS, examples=EXAMPLES):
    """The asset as a dict, or Refused."""
    raw = json.loads(Path(models_path).read_text(encoding="utf-8"))
    entries = raw.get("models") if isinstance(raw, dict) else None
    if not isinstance(entries, list):
        raise Refused("cleanup-models.json: \"models\" must be a list")
    examples = Path(examples)
    models = []
    seen = set()
    for entry in entries:
        model = model_entry(entry, examples)
        key = (model["device"], model["model"])
        if key in seen:
            raise Refused(f"device {model['device']} model {model['model']} is tagged twice")
        seen.add(key)
        models.append(model)
    return {"version": VERSION, "models": models}


def render(asset):
    return json.dumps(asset, indent=2, ensure_ascii=False) + "\n"


def main(argv=None, models_path=MODELS, examples=EXAMPLES, asset_path=ASSET):
    parser = argparse.ArgumentParser(description="Write the TV's clean-up asset from the tagged models.")
    parser.add_argument("--check", action="store_true", help="exit 1 if the checked-in asset differs")
    args = parser.parse_args(argv)
    try:
        text = render(generate(models_path, examples))
    except Refused as refusal:
        print(f"refusing: {refusal}. Nothing was written.", file=sys.stderr)
        return 1
    asset_path = Path(asset_path)
    if args.check:
        current = asset_path.read_bytes() if asset_path.is_file() else None
        if current != text.encode("utf-8"):
            print(f"{asset_path} is not what tools/oytv_cleanup_asset.py writes; run it and commit the result.",
                  file=sys.stderr)
            return 1
        return 0
    asset_path.parent.mkdir(parents=True, exist_ok=True)
    asset_path.write_bytes(text.encode("utf-8"))
    return 0


if __name__ == "__main__":
    sys.exit(main())
