"""launcher/gradle/verification-metadata.xml holds the fingerprints of the one SDK version the launcher takes, and
nothing else is checked.

The launcher's build takes the ad SDK as a published file, com.ownyourtv:sdk, in the version launcher/sdk-version.txt
names. Gradle's dependency verification stops the build when that file or
its description is not the one published. The fingerprint file is kept to our library: one component, the version
the launcher takes, its three files (.aar, .module, .pom) each with a SHA-256, and one trust rule that trusts every
group but com.ownyourtv, so that every other dependency (the Android plugin, lint, AAPT2, AndroidX, dadb) is taken as
before. Where the SDK's publications folder is named (the environment variable OYTV_SDK_PUBLICATIONS, as the release
tool reads it), its record records/sdk-<version>.json holds the same three fingerprints; elsewhere that part is
skipped.

Run from the repository root: python3 -m unittest discover -s tests -v
"""
import json
import os
import re
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
LAUNCHER = ROOT / "launcher"
METADATA = LAUNCHER / "gradle" / "verification-metadata.xml"
VERSION_FILE = LAUNCHER / "sdk-version.txt"
# The SDK's publications folder, as tools/release/release.py reads it: named by this variable, or not at all.
PUBLICATIONS_VARIABLE = "OYTV_SDK_PUBLICATIONS"
NS = {"v": "https://schema.gradle.org/dependency-verification"}
# A real version, as the SDK's publication names one.
VERSION_FORM = re.compile(r"(0|[1-9][0-9]{0,8})\.(0|[1-9][0-9]{0,8})\.(0|[1-9][0-9]{0,8})")
TRUST_ALL_BUT_OURS = "^(?!com[.]ownyourtv$).*$"


def the_version():
    return VERSION_FILE.read_text(encoding="utf-8").strip()


def the_metadata():
    return ET.parse(METADATA).getroot()


def fingerprints(root):
    """{file name: sha256} of the one component."""
    out = {}
    for artifact in root.findall("v:components/v:component/v:artifact", NS):
        out[artifact.get("name")] = [sha.get("value") for sha in artifact.findall("v:sha256", NS)]
    return out


class VersionFileTest(unittest.TestCase):
    def test_it_is_one_real_version_on_one_line(self):
        raw = VERSION_FILE.read_bytes()
        self.assertTrue(raw.endswith(b"\n") and raw.count(b"\n") == 1 and b"\r" not in raw, raw)
        self.assertIsNotNone(VERSION_FORM.fullmatch(the_version()), the_version())
        self.assertEqual(the_version() + "\n", raw.decode("utf-8"))


class VerificationFileTest(unittest.TestCase):
    def setUp(self):
        self.root = the_metadata()

    def test_one_component_our_library_in_the_version_the_launcher_takes(self):
        components = self.root.findall("v:components/v:component", NS)
        self.assertEqual([("com.ownyourtv", "sdk", the_version())],
                         [(c.get("group"), c.get("name"), c.get("version")) for c in components])

    def test_its_three_files_each_with_one_sha256(self):
        version = the_version()
        found = fingerprints(self.root)
        self.assertEqual(sorted("sdk-%s.%s" % (version, kind) for kind in ("aar", "module", "pom")), sorted(found))
        for name, values in found.items():
            with self.subTest(file=name):
                self.assertEqual(1, len(values))
                self.assertRegex(values[0], r"^[0-9a-f]{64}$")
        # Nothing but SHA-256 is given for them: a weaker checksum beside it would be enough for Gradle.
        artifacts = self.root.findall("v:components/v:component/v:artifact", NS)
        self.assertEqual([["sha256"]] * 3, [[child.tag.split("}")[1] for child in a] for a in artifacts])

    def test_everything_but_our_group_is_trusted_as_before(self):
        configuration = self.root.find("v:configuration", NS)
        self.assertEqual("true", configuration.findtext("v:verify-metadata", namespaces=NS))
        self.assertEqual("false", configuration.findtext("v:verify-signatures", namespaces=NS))
        trusts = configuration.findall("v:trusted-artifacts/v:trust", NS)
        self.assertEqual([{"group": TRUST_ALL_BUT_OURS, "regex": "true"}], [dict(t.attrib) for t in trusts])
        rule = re.compile(TRUST_ALL_BUT_OURS)
        for group in ("com.android.tools.build", "com.android.tools.lint", "androidx.recyclerview", "dev.mobile",
                      "org.jetbrains.kotlin", "com.ownyourtv.other", "com", "ownyourtv"):
            with self.subTest(trusted=group):
                self.assertTrue(rule.fullmatch(group))
        self.assertIsNone(rule.fullmatch("com.ownyourtv"))
        # No other part of the file trusts or ignores anything.
        self.assertEqual([], self.root.findall("v:configuration/v:ignored-keys", NS))
        self.assertEqual([], self.root.findall("v:configuration/v:trusted-keys", NS))
        self.assertEqual(["configuration", "components"], [child.tag.split("}")[1] for child in self.root])

    def test_the_fingerprints_are_the_published_record_s_where_it_is_kept(self):
        folder = os.environ.get(PUBLICATIONS_VARIABLE)
        if not folder:
            self.skipTest("%s is not set: no folder of the SDK's publications is named" % PUBLICATIONS_VARIABLE)
        record = Path(folder) / "records" / ("sdk-%s.json" % the_version())
        if not record.is_file():
            self.skipTest("%s is not in the publications folder (only the PC that published the version has it)"
                          % record)
        kept = json.loads(record.read_text(encoding="utf-8"))
        self.assertEqual(("com.ownyourtv", "sdk", the_version()), (kept["group"], kept["name"], kept["version"]))
        self.assertEqual(kept["files"], {name: values[0] for name, values in fingerprints(self.root).items()})


if __name__ == "__main__":
    unittest.main()
