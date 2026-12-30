"""docs/building.md says how to build the launcher on a laptop, not only how to install it on a TV.

A reader who wants the APK, because the TV is not on the network yet or because the APK is for somebody else to
install, needs the command and the two things that stop a hand build. Gradle cannot find the SDK unless
`ANDROID_HOME` or `launcher/local.properties` says where it is (the install script writes that file, which
`.gitignore` keeps out of the tree), and it stops with `SDK location not found`; and the JDK has to be a full 17,
because a JRE answers `java -version` as a 17 but has no `jlink`, which the Android Gradle plugin needs.

Nothing is copied into the test: the APK's path comes from the install script, which installs the file from there,
and the platform from `launcher/app/build.gradle`'s `compileSdk`, so a page left behind by a change of either
fails here instead of misleading the next reader.

Run from the repository root: python3 -m unittest discover -s tests -v
"""
from pathlib import Path
import re
import unittest


ROOT = Path(__file__).resolve().parents[1]
PAGE = ROOT / "docs/building.md"
INSTALL = ROOT / "launcher/build-and-install.sh"
BUILD_GRADLE = ROOT / "launcher/app/build.gradle"

HEADING = "## Building a community APK"
# Where the install script takes the APK from, below launcher/.
APK = re.compile(r"\bapp/build/outputs/apk/release/[\w.-]+\.apk")
COMPILE_SDK = re.compile(r"^\s*compileSdk\s+(\d+)\s*$", re.M)

# What the route needs to say, each with the reason it is on the list.
NEEDED = {
    "./gradlew": "the build command itself",
    "assembleRelease": "the task that produces the release APK",
    "local.properties": "the file Gradle reads sdk.dir from",
    "ANDROID_HOME": "the environment variable that does the same",
    "jlink": "what a JRE lacks, so a Java 17 that answers is not enough",
}


def section(text, heading=HEADING):
    """The lines under one `## ` heading, wrapped lines joined; a `### ` subheading stays inside it."""
    out, inside = [], False
    for line in text.splitlines():
        if line.startswith("## "):
            if inside:
                break
            inside = line.strip() == heading
            continue
        if inside:
            out.append(line)
    if not inside and not out:
        raise AssertionError(f"{heading!r} is not a heading in the page")
    return join_wrapped(out)


def join_wrapped(lines):
    """The lines as prose: a paragraph is read as one string, so a phrase split over two lines is found."""
    paragraphs, current = [], []
    for line in lines:
        if line.strip():
            current.append(line.strip())
        elif current:
            paragraphs.append(" ".join(current))
            current = []
    if current:
        paragraphs.append(" ".join(current))
    return "\n".join(paragraphs)


def missing(text):
    """The NEEDED tokens the page's section does not carry."""
    body = section(text)
    return [token for token in NEEDED if token not in body]


def apk_path():
    """The release APK as the install script finds it, from the repository root."""
    found = set(APK.findall(INSTALL.read_text(encoding="utf-8")))
    if len(found) != 1:
        raise AssertionError(f"launcher/build-and-install.sh names {sorted(found)} as the release APK, not one file")
    return "launcher/" + found.pop()


def compile_sdk():
    m = COMPILE_SDK.search(BUILD_GRADLE.read_text(encoding="utf-8"))
    if not m:
        raise AssertionError("launcher/app/build.gradle no longer states compileSdk, so the platform is unknown")
    return m.group(1)


class BuildTheApkTest(unittest.TestCase):
    def setUp(self):
        self.page = PAGE.read_text(encoding="utf-8")

    def test_the_section_is_read(self):
        # A section that came back empty, or a heading that moved, would make every check below vacuous.
        body = section(self.page)
        self.assertGreaterEqual(len(body), 1200, "the build section was not read")
        self.assertGreaterEqual(len(body.splitlines()), 5, "the build section was read as too few paragraphs")

    def test_the_page_names_where_the_apk_lands(self):
        self.assertIn(apk_path(), section(self.page), "the page does not say where a by-hand build leaves the APK")

    def test_the_page_names_where_gradle_finds_the_sdk_and_a_jdk_with_jlink(self):
        self.assertEqual([], missing(self.page),
                         "a reader following the page is left without the two things that stop a hand build")

    def test_the_page_names_the_platform_the_launcher_compiles_against(self):
        body = section(self.page)
        package = f"platforms;android-{compile_sdk()}"
        self.assertTrue(package in body,
                        "the sdkmanager package the page asks for is not the platform build.gradle compiles against")

    # The reader, against pages written here: wording is free, a phrase that wraps changes nothing, and a
    # page that only installs on a TV is reported.

    def test_a_wrapped_phrase_is_read(self):
        page = ("## Building a community APK\n\nFrom launcher/, ./gradlew --no-daemon\n"
                "assembleRelease leaves the APK in launcher/app/build/outputs/apk/release.\n"
                "Set ANDROID_HOME or write local.properties, and use a JDK with jlink.\n\n## Next\n")
        self.assertEqual([], missing(page))

    def test_another_section_is_not_read(self):
        page = ("## Something else\n\n./gradlew assembleRelease with ANDROID_HOME, local.properties "
                "and jlink.\n\n## Building a community APK\n\nBuild with build-and-install.sh.\n\n## Next\n")
        self.assertEqual(sorted(NEEDED), sorted(missing(page)),
                         "the launcher section was read from another heading's text")

    def test_a_page_that_only_installs_on_a_tv_is_reported(self):
        page = ("## Building a community APK\n\nBuild with `TV_HOST=<ip> launcher/build-and-install.sh`.\n\n"
                "## Next\n")
        self.assertEqual(sorted(NEEDED), sorted(missing(page)))

    def test_a_missing_heading_is_reported(self):
        with self.assertRaises(AssertionError):
            section("## Something else\n\nnothing here\n")



class RebuildAddressTest(unittest.TestCase):
    """The rebuild section was published as docs/building.md#rebuilding-a-release-and-checking-it-against-the-source
    with release 157. Its heading has changed since; the address people were given has to keep leading there."""

    OLD = '<a id="rebuilding-a-release-and-checking-it-against-the-source"></a>'
    NOW = "## Reproducing and verifying a published release"

    def test_the_old_address_stands_directly_before_the_section(self):
        lines = [line for line in PAGE.read_text(encoding="utf-8").splitlines() if line.strip()]
        self.assertIn(self.NOW, lines)
        self.assertEqual(lines[lines.index(self.NOW) - 1], self.OLD)


if __name__ == "__main__":
    unittest.main()
