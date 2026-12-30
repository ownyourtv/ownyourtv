"""launcher/app/oytv-whose-build.gradle decides whose build it is, and stops every build that is not one.

-PoytvOfficial=true asks for the official build: com.ownyourtv.launcher, signed with the release key (the one
launcher/release-cert.sha256 names), with the platform and the screensaver switch from launcher/release-*.txt and
no ad server or channel of its own (the ad SDK carries them) when no address is given.
With -PoytvUnsigned=true it is the same build without a signature, for comparing with a release: it reads no key and
takes none.
Anything else is a community build: com.ownyourtv.launcher.community (or upstream's
-PlauncherApplicationId, never the official id), the debug key or a key of its own, never ours. The rules are at
the top of the script.

The decision is one Groovy function (oytvWhoseBuild). It is called here, for every case, in one start of the
repo's Gradle on a plain project in a temporary folder (a root and its subproject app, which applies the
script): no Android SDK. A throwaway key made with the JDK's keytool stands for "our key": its fingerprint is
what the cases hand the function as launcher/release-cert.sha256's line. The script's fingerprint reader is
checked against keytool's own export of the same certificate. In the same start the build's own entry,
oytvWhoseBuildHere, is called once for real: with -P settings on the command line and the root folder holding
its own release-cert.sha256 and live files, as launcher/ holds them. Skipped where there is no JDK or the repo's
Gradle distribution is not on this machine (the start is offline).

What the function cannot show, that launcher/app/build.gradle applies the script before android {} and takes
the id, the key (or no signature) and the settings from its result, declaring no ad server and no channel in a live
build and both in every other, and that the script's live-file rules are release.py's, is
held by reading the files.

Run from the repository root: python3 -m unittest discover -s tests -v
"""
import hashlib
import importlib.util
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
LAUNCHER = ROOT / "launcher"
SCRIPT = LAUNCHER / "app" / "oytv-whose-build.gradle"
BUILD = LAUNCHER / "app" / "build.gradle"
# The values of a build given no ad settings: no platform, no ad server, no channel, no sponsored screensaver. Such a
# build declares them all, the empty ones too: the SDK carries an ad server and a channel of its own.
NO_AD_SETTINGS = {"platform": "", "adServer": "", "adChannel": "", "adScreensaver": "false"}
WRAPPER = LAUNCHER / "gradle" / "wrapper" / "gradle-wrapper.properties"
TOOL = ROOT / "tools" / "release" / "release.py"

OFFICIAL = "com.ownyourtv.launcher"
COMMUNITY = "com.ownyourtv.launcher.community"
LIVE = {"release-platform.txt": "https://tv.example.com", "release-ad-screensaver.txt": "false"}
STUB = "http://192.168.1.50:8787"
# The live files of the root folder the build's own entry reads (other values than LIVE, to tell them apart).
HERE_LIVE = {"release-platform.txt": "https://platform.example.org", "release-ad-screensaver.txt": "true"}
PASSWORD = "throwaway-pw"

_spec = importlib.util.spec_from_file_location("oytv_release_for_whose_build", TOOL)
release = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(release)


def java_home():
    """A JDK's home: JAVA_HOME, else Android Studio's own JDK where it usually is, else None."""
    candidates = [os.environ.get("JAVA_HOME")]
    if os.name == "nt":
        candidates.append(r"C:\Program Files\Android\Android Studio\jbr")
    else:
        candidates += ["/opt/android-studio/jbr", "/Applications/Android Studio.app/Contents/jbr/Contents/Home"]
    for home in filter(None, candidates):
        if (Path(home) / "bin" / ("keytool.exe" if os.name == "nt" else "keytool")).is_file():
            return Path(home)
    return None


def gradle_distribution_present():
    """Whether the wrapper's Gradle is already unpacked on this machine, so that an offline start can work."""
    url = re.search(r"distributionUrl=(\S+)", WRAPPER.read_text(encoding="utf-8")).group(1)
    name = url.replace("\\:", ":").rsplit("/", 1)[1][: -len(".zip")]
    user_home = Path(os.environ.get("GRADLE_USER_HOME") or Path.home() / ".gradle")
    folder = user_home / "wrapper" / "dists" / name
    return folder.is_dir() and any(folder.glob("*/gradle-*/bin"))


HARNESS = r"""
apply from: file(property('whoseBuildScript'))

def cases = new groovy.json.JsonSlurper().parse(file(property('cases')))
def results = [:]
cases.each { String name, Map c ->
    def reads = []
    def input = [
        settings: c.settings,
        releaseCertificate: c.releaseCertificate,
        defaultKeystoreProperties: new File(c.defaultKeystoreProperties),
        liveLine: { String file -> reads << ('live:' + file); c.live == null ? null : c.live[file] },
        keystore: { File where -> reads << ('keystore:' + where.name); oytvReadKeystore(where) },
        certificateOf: { File store, String password, String alias ->
            reads << ('certificate:' + store.name); oytvCertificateOf(store, password, alias) },
    ]
    try {
        def r = oytvWhoseBuild(input)
        results[name] = [stopped: null, official: r.official, unsigned: r.unsigned, applicationId: r.applicationId,
                         key: r.key == null ? null : r.key.storeFile.name,
                         certificate: r.key == null ? null : r.key.certificate,
                         live: r.live, values: r.values, description: r.description, reads: reads]
    } catch (GradleException e) {
        results[name] = [stopped: e.message, reads: reads]
    }
}
def fingerprint = new groovy.json.JsonSlurper().parse(file(property('fingerprint')))
results['#fingerprint'] = oytvCertificateOf(new File(fingerprint.store), fingerprint.password, fingerprint.alias)
try {
    oytvCertificateOf(new File(fingerprint.store), fingerprint.password, 'no-such-alias')
    results['#wrong alias'] = 'read'
} catch (GradleException e) {
    results['#wrong alias'] = e.message
}
try {
    oytvCertificateOf(new File(fingerprint.store), 'wrong-password', fingerprint.alias)
    results['#wrong password'] = 'read'
} catch (GradleException e) {
    results['#wrong password'] = e.message
}
// The build's own entry, for real: the -P settings of this start, the root folder's files.
try {
    def r = oytvWhoseBuildHere()
    results['#here'] = [stopped: null, official: r.official, unsigned: r.unsigned, applicationId: r.applicationId,
                        key: r.key == null ? null : r.key.storeFile.name,
                        certificate: r.key == null ? null : r.key.certificate,
                        live: r.live, values: r.values, description: r.description]
} catch (GradleException e) {
    results['#here'] = [stopped: e.message]
}
file(property('results')).text = groovy.json.JsonOutput.toJson(results)
"""


# The live lines the script and release.py must judge alike (accepted, refused).
ADDRESS_LINES = ["https://tv.example.com", "https://ads.example.com", "https://a.example.com:8443",
                 "  https://tv.example.com\n", "", "http://tv.example.com", "https://tv.example.com/",
                 "https://tv.example.com/path", "https://", "https://-bad.example.com", "tv.example.com",
                 "\ufeffhttps://tv.example.com", "https://tv.example.com https://x.example.com",
                 # Characters Python's strip() removes and Java's strip() does not, and a few both remove.
                 "https://ad.example.com\u00a0", "\u0085https://ad.example.com", "https://ad.example.com\u2007",
                 "https://ad.example.com\u202f", "\u3000https://ad.example.com", "\x1chttps://ad.example.com\x0b",
                 "https://ad.example.com\u200b"]
# The form of an address (labels of 1 to 63 letters, digits and hyphens between single dots, no hyphen at either end
# of one; a port from 1 to 65535 with no leading zero): taken, and refused. Both go into ADDRESS_LINES too, so the
# build and release.py are compared on each.
GOOD_ADDRESSES = ["https://tv.ownyourtv.com", "https://ownyourtv", "https://tv.ownyourtv.com:443",
                  "https://tv.ownyourtv.com:65535", "https://tv.ownyourtv.com:1", "https://192.168.1.50",
                  "https://192.168.1.50:8443", "https://x-1.example.com", "https://" + "a" * 63 + ".example.com"]
MALFORMED_ADDRESSES = ["https://tv..ownyourtv.com", "https://.tv.ownyourtv.com", "https://tv.ownyourtv.com.",
                       "https://-tv.ownyourtv.com", "https://tv-.ownyourtv.com", "https://tv.-ownyourtv.com",
                       "https://tv.ownyourtv-.com", "https://tv.ownyourtv.com:0", "https://tv.ownyourtv.com:65536",
                       "https://tv.ownyourtv.com:00080", "https://tv.ownyourtv.com:", "https://tv.ownyourtv.com:99999",
                       "https://" + "a" * 64 + ".example.com", "https://tv_1.example.com"]
ADDRESS_LINES += GOOD_ADDRESSES + MALFORMED_ADDRESSES
# The values of -PoytvAdTest and -PoytvAllowCleartext an official build that takes the live values refuses as
# neither true nor false (Boolean.parseBoolean would read each as false: a real production build).
NOT_TRUE_OR_FALSE = ["1", "yes", "", "TRUE", "False", " false"]
SCREENSAVER_LINES = ["true", "false", "true\n", "", "True", "FALSE", "yes", "1", "falsey"]


class Fixture:
    """The keys, files and cases of one Gradle run, and its results."""

    def __init__(self, folder, java):
        self.folder = folder
        self.keytool = java / "bin" / ("keytool.exe" if os.name == "nt" else "keytool")
        self.ours = self.key("ours")
        self.other = self.key("other")
        self.default_properties = self.properties("default.properties", "ours")
        self.ours_properties = self.properties("ours.properties", "ours")
        self.other_properties = self.properties("other.properties", "other")

    def key(self, name):
        """A throwaway PKCS12 key store {name}.p12, alias {name}; its certificate's SHA-256 from keytool's export."""
        store = self.folder / (name + ".p12")
        subprocess.run([str(self.keytool), "-genkeypair", "-keystore", str(store), "-storetype", "PKCS12",
                        "-storepass", PASSWORD, "-keypass", PASSWORD, "-alias", name, "-keyalg", "EC",
                        "-groupname", "secp256r1", "-dname", "CN=" + name, "-validity", "2"],
                       check=True, capture_output=True)
        der = self.folder / (name + ".der")
        subprocess.run([str(self.keytool), "-exportcert", "-keystore", str(store), "-storepass", PASSWORD,
                        "-alias", name, "-file", str(der)], check=True, capture_output=True)
        return hashlib.sha256(der.read_bytes()).hexdigest()

    def properties(self, file_name, key):
        """A key's properties file, storeFile relative to it, as ~/.ownyourtv/keystore.properties is."""
        path = self.folder / file_name
        path.write_text("storeFile=%s.p12\nstorePassword=%s\nkeyAlias=%s\nkeyPassword=%s\n"
                        % (key, PASSWORD, key, PASSWORD), encoding="utf-8")
        return path

    def case(self, settings=None, live=LIVE, release_certificate="ours"):
        return {"settings": settings or {},
                "releaseCertificate": {"ours": self.ours, None: None}.get(release_certificate, release_certificate),
                "defaultKeystoreProperties": str(self.default_properties),
                "live": live}

    def injected(self, key):
        return {"android.injected.signing.store.file": str(self.folder / (key + ".p12")),
                "android.injected.signing.store.password": PASSWORD,
                "android.injected.signing.key.alias": key,
                "android.injected.signing.key.password": PASSWORD}


def live_with(file_name, line):
    live = dict(LIVE)
    live[file_name] = line
    return live


def live_without(file_name):
    return {name: line for name, line in LIVE.items() if name != file_name}


class WhoseBuildTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        java = java_home()
        if java is None:
            raise unittest.SkipTest("no JDK (JAVA_HOME, or Android Studio's jbr) to run keytool and Gradle with")
        if not gradle_distribution_present():
            raise unittest.SkipTest("the wrapper's Gradle distribution is not on this machine; the start is offline")
        cls.tmp = tempfile.mkdtemp(prefix="whose-build-")
        cls.addClassCleanup(shutil.rmtree, cls.tmp, True)   # also when the Gradle run below fails
        folder = Path(cls.tmp)
        cls.fx = fx = Fixture(folder, java)
        official = {"oytvOfficial": "true"}
        unsigned = {**official, "oytvUnsigned": "true"}
        stub = {"oytvAdServer": STUB, "oytvPlatform": STUB, "oytvAdChannel": "0a1b2c3d",
                "oytvAdTest": "true", "oytvAllowCleartext": "true", "oytvAdScreensaver": "true"}
        cases = {
            "default": fx.case(),
            "community, false said": fx.case({"oytvOfficial": "false"}),
            "official, our key, nothing else": fx.case(official),
            "official, our key named": fx.case({**official, "oytvKeystoreProperties": str(fx.ours_properties)}),
            "official with another id": fx.case({**official, "launcherApplicationId": "com.ts.launcher"}),
            "official with the official id named": fx.case({**official, "launcherApplicationId": OFFICIAL}),
            "community given our key": fx.case({"oytvKeystoreProperties": str(fx.ours_properties)}),
            "community given another key": fx.case({"oytvKeystoreProperties": str(fx.other_properties)}),
            "community given a missing key file": fx.case({"oytvKeystoreProperties": str(folder / "none")}),
            "community asked for the official id": fx.case({"launcherApplicationId": OFFICIAL}),
            "community asked for another id": fx.case({"launcherApplicationId": "com.ts.launcher"}),
            "community asked for an empty id": fx.case({"launcherApplicationId": ""}),
            "official with no key": dict(fx.case(official), defaultKeystoreProperties=str(folder / "none")),
            "official with a missing named key": fx.case({**official, "oytvKeystoreProperties": str(folder / "none")}),
            "official with a key that is not ours": fx.case({**official,
                                                              "oytvKeystoreProperties": str(fx.other_properties)}),
            "official with no release certificate": fx.case(official, release_certificate=None),
            "official, injected key not ours": fx.case({**official, **fx.injected("other")}),
            "official, injected key ours": fx.case({**official, **fx.injected("ours")}),
            "community, injected key ours": fx.case(fx.injected("ours")),
            "community, injected key not ours": fx.case(fx.injected("other")),
            "community, own key and injected ours": fx.case({"oytvKeystoreProperties": str(fx.other_properties),
                                                             **fx.injected("ours")}),
            "community, injected without alias": fx.case({
                k: v for k, v in fx.injected("other").items() if k != "android.injected.signing.key.alias"}),
            "community, injected without store password": fx.case({
                k: v for k, v in fx.injected("other").items() if k != "android.injected.signing.store.password"}),
            "community, injected without key password": fx.case({
                k: v for k, v in fx.injected("other").items() if k != "android.injected.signing.key.password"}),
            "oytvOfficial=yes": fx.case({"oytvOfficial": "yes"}),
            "oytvOfficial=TRUE": fx.case({"oytvOfficial": "TRUE"}),
            "oytvOfficial empty": fx.case({"oytvOfficial": ""}),
            "official with the stub's settings": fx.case({**official, **stub}),
            "official with only the stub's ad server": fx.case({**official, "oytvAdServer": STUB}),
            "official with only a platform": fx.case({**official, "oytvPlatform": STUB}),
            "official with only a channel": fx.case({**official, "oytvAdChannel": "0a1b2c3d"}),
            "official with an empty ad server": fx.case({**official, "oytvAdServer": ""}),
            "official with the stub and an empty platform": fx.case({**official, "oytvAdServer": STUB,
                                                                     "oytvPlatform": ""}),
            "official with the test flag and no address": fx.case({**official, "oytvAdTest": "true"}),
            "official with the test flag in capitals": fx.case({**official, "oytvAdTest": "TRUE"}),
            "official with cleartext and no address": fx.case({**official, "oytvAllowCleartext": "true"}),
            "official with the test flag off and no address": fx.case({**official, "oytvAdTest": "false"}),
            "official with cleartext off and no address": fx.case({**official, "oytvAllowCleartext": "false"}),
            "official with both off and no address": fx.case({**official, "oytvAdTest": "false",
                                                              "oytvAllowCleartext": "false"}),
            "official with the stub, the test flag 1": fx.case({**official, **stub, "oytvAdTest": "1"}),
            "official live with a screensaver setting": fx.case({**official, "oytvAdScreensaver": "false"}),
            "official live, screensaver file true": fx.case(official, live=live_with("release-ad-screensaver.txt",
                                                                                      "true")),
            "community with live files broken": fx.case({}, live=None),
            "community with the stub's settings": fx.case(stub),
            "official, release certificate in capitals": fx.case(official, release_certificate=fx.ours.upper()),
            "community, no key, release certificate broken": fx.case({}, release_certificate="\ufeff" + fx.ours),
            "unsigned, nothing else": fx.case(unsigned),
            "unsigned with no key": dict(fx.case(unsigned), defaultKeystoreProperties=str(folder / "none")),
            "unsigned with no release certificate": fx.case(unsigned, release_certificate=None),
            "unsigned and not official": fx.case({"oytvUnsigned": "true"}),
            "unsigned and official false": fx.case({"oytvOfficial": "false", "oytvUnsigned": "true"}),
            "unsigned with another id": fx.case({**unsigned, "launcherApplicationId": "com.ts.launcher"}),
            "unsigned with the official id named": fx.case({**unsigned, "launcherApplicationId": OFFICIAL}),
            "unsigned with our key named": fx.case({**unsigned, "oytvKeystoreProperties": str(fx.ours_properties)}),
            "unsigned with another key named": fx.case({**unsigned,
                                                        "oytvKeystoreProperties": str(fx.other_properties)}),
            "unsigned with a missing key file": fx.case({**unsigned, "oytvKeystoreProperties": str(folder / "none")}),
            "unsigned with an empty key setting": fx.case({**unsigned, "oytvKeystoreProperties": ""}),
            "unsigned, injected key ours": fx.case({**unsigned, **fx.injected("ours")}),
            "unsigned, injected key not ours": fx.case({**unsigned, **fx.injected("other")}),
            "oytvUnsigned=yes": fx.case({**official, "oytvUnsigned": "yes"}),
            "oytvUnsigned=TRUE": fx.case({**official, "oytvUnsigned": "TRUE"}),
            "oytvUnsigned empty": fx.case({**official, "oytvUnsigned": ""}),
            "community, oytvUnsigned=yes": fx.case({"oytvUnsigned": "yes"}),
            "official, unsigned false said": fx.case({**official, "oytvUnsigned": "false"}),
            "community, unsigned false said": fx.case({"oytvUnsigned": "false"}),
            "unsigned with the stub's settings": fx.case({**unsigned, **stub}),
            "unsigned with an empty ad server": fx.case({**unsigned, "oytvAdServer": ""}),
            "unsigned with the test flag and no address": fx.case({**unsigned, "oytvAdTest": "true"}),
            "unsigned with cleartext and no address": fx.case({**unsigned, "oytvAllowCleartext": "true"}),
            "unsigned with the test flag 1": fx.case({**unsigned, "oytvAdTest": "1"}),
            "unsigned with a screensaver setting": fx.case({**unsigned, "oytvAdScreensaver": "false"}),
        }
        broken = {"with a byte-order mark": "\ufeff" + fx.ours,
                  "with colons": ":".join(fx.ours[i:i + 2] for i in range(0, 64, 2)),
                  "empty": ""}
        for how, line in broken.items():
            cases["official, release certificate %s" % how] = fx.case(official, release_certificate=line)
            cases["unsigned, release certificate %s" % how] = fx.case(unsigned, release_certificate=line)
            cases["community given our key, release certificate %s" % how] = fx.case(
                {"oytvKeystoreProperties": str(fx.ours_properties)}, release_certificate=line)
            cases["community, injected ours, release certificate %s" % how] = fx.case(
                fx.injected("ours"), release_certificate=line)
        for file_name in LIVE:
            cases["official, %s missing" % file_name] = fx.case(official, live=live_without(file_name))
            cases["official, %s empty" % file_name] = fx.case(official, live=live_with(file_name, ""))
            cases["unsigned, %s missing" % file_name] = fx.case(unsigned, live=live_without(file_name))
        cases["official, platform not https"] = fx.case(official, live=live_with("release-platform.txt",
                                                                                 "http://tv.example.com"))
        cases["official, platform with a path"] = fx.case(official, live=live_with("release-platform.txt",
                                                                                   "https://tv.example.com/x"))
        cases["official, screensaver yes"] = fx.case(official, live=live_with("release-ad-screensaver.txt", "yes"))
        # The same lines release.py judges, through the script: see test_the_live_lines_are_judged_as_release_py_does.
        for kind, file_name, lines in (("address", "release-platform.txt", ADDRESS_LINES),
                                       ("screensaver", "release-ad-screensaver.txt", SCREENSAVER_LINES)):
            for index, line in enumerate(lines):
                cases["#%s %d" % (kind, index)] = fx.case(official, live=live_with(file_name, line))
        for setting in ("oytvAdTest", "oytvAllowCleartext"):
            for index, value in enumerate(NOT_TRUE_OR_FALSE):
                cases["#%s %d" % (setting, index)] = fx.case({**official, setting: value})
        for kind, lines in (("good", GOOD_ADDRESSES), ("malformed", MALFORMED_ADDRESSES)):
            for index, line in enumerate(lines):
                cases["#%s address %d" % (kind, index)] = fx.case(
                    official, live=live_with("release-platform.txt", line))
        cls.cases = cases
        (folder / "cases.json").write_text(json.dumps(cases), encoding="utf-8")
        (folder / "fingerprint.json").write_text(json.dumps(
            {"store": str(folder / "ours.p12"), "password": PASSWORD, "alias": "ours"}), encoding="utf-8")
        # The root folder holds what launcher/ holds (the certificate in capitals, with a line end); the decision
        # runs in its subproject, as in launcher/app.
        project = folder / "project"
        (project / "app").mkdir(parents=True)
        (project / "settings.gradle").write_text("rootProject.name = 'whose-build-test'\ninclude 'app'\n",
                                                 encoding="utf-8")
        (project / "build.gradle").write_text("", encoding="utf-8")
        (project / "app" / "build.gradle").write_text(HARNESS, encoding="utf-8")
        (project / "release-cert.sha256").write_text(fx.ours.upper() + "\n", encoding="utf-8")
        for name, line in HERE_LIVE.items():
            (project / name).write_text(line + "\n", encoding="utf-8")
        gradlew = LAUNCHER / ("gradlew.bat" if os.name == "nt" else "gradlew")
        command = [str(gradlew)] if os.name == "nt" else ["sh", str(gradlew)]
        env = dict(os.environ, JAVA_HOME=str(java))
        run = subprocess.run(command + [
            "--no-daemon", "--offline", "--console=plain", "-q", "-p", str(project),
            "-PwhoseBuildScript=" + str(SCRIPT), "-Pcases=" + str(folder / "cases.json"),
            "-Pfingerprint=" + str(folder / "fingerprint.json"), "-Presults=" + str(folder / "results.json"),
            "-PoytvOfficial=true", "-PoytvKeystoreProperties=" + str(fx.ours_properties),
            "help"], cwd=str(project), env=env, capture_output=True, text=True, timeout=600)
        results = folder / "results.json"
        if run.returncode != 0 or not results.is_file():
            raise AssertionError("the Gradle run of the cases failed:\n" + run.stdout + run.stderr)
        cls.results = json.loads(results.read_text(encoding="utf-8"))

    def built(self, name):
        result = self.results[name]
        self.assertIsNone(result["stopped"], name)
        return result

    def stopped(self, name, *words):
        result = self.results[name]
        self.assertIsNotNone(result["stopped"], "%s should stop the build, and gave %s" % (name, result))
        for word in words:
            self.assertIn(word, result["stopped"], name)
        return result

    def no_live_file_read(self, result):
        self.assertEqual([], [read for read in result["reads"] if read.startswith("live:")])

    # The default and the community build.

    def test_the_default_is_a_community_build_under_the_debug_key_with_no_ad_server(self):
        result = self.built("default")
        self.assertFalse(result["official"])
        self.assertEqual(COMMUNITY, result["applicationId"])
        self.assertIsNone(result["key"])
        self.assertFalse(result["live"])
        self.assertEqual(NO_AD_SETTINGS, result["values"])
        self.assertEqual("", result["values"]["adServer"])
        self.assertIn("community build %s" % COMMUNITY, result["description"])
        self.assertIn("the debug key", result["description"])

    def test_the_default_reads_neither_a_key_nor_a_live_file(self):
        self.assertEqual([], self.results["default"]["reads"])
        self.assertEqual([], self.results["community, false said"]["reads"])

    def test_false_said_is_the_default(self):
        self.assertEqual(COMMUNITY, self.built("community, false said")["applicationId"])

    def test_a_community_build_never_reads_the_live_files(self):
        # The live files are absent in this case: a read would have stopped nothing, so the reads are counted.
        result = self.built("community with live files broken")
        self.no_live_file_read(result)
        result = self.built("community with the stub's settings")
        self.no_live_file_read(result)
        self.assertEqual({"platform": STUB, "adServer": STUB, "adChannel": "0a1b2c3d", "adScreensaver": "true"},
                         result["values"])

    def test_a_community_build_given_our_key_stops(self):
        result = self.stopped("community given our key", "release key")
        self.assertNotIn("keystore:default.properties", result["reads"])

    def test_a_community_build_signs_with_a_key_of_its_own(self):
        result = self.built("community given another key")
        self.assertEqual("other.p12", result["key"])
        self.assertEqual(self.fx.other, result["certificate"])
        self.assertIn(self.fx.other, result["description"])

    def test_a_community_build_never_reads_the_default_key(self):
        community = [name for name, case in self.cases.items() if case["settings"].get("oytvOfficial") != "true"]
        self.assertGreater(len(community), 10)
        for name in community:
            with self.subTest(case=name):
                self.assertNotIn("keystore:default.properties", self.results[name]["reads"])

    def test_a_missing_key_file_named_stops(self):
        self.stopped("community given a missing key file", "does not exist")
        self.stopped("official with a missing named key", "does not exist")

    def test_a_community_build_asked_for_the_official_id_stops(self):
        self.stopped("community asked for the official id", OFFICIAL)

    def test_a_community_build_takes_upstream_s_id_setting(self):
        result = self.built("community asked for another id")
        self.assertEqual("com.ts.launcher", result["applicationId"])
        self.assertIsNone(result["key"])

    def test_an_empty_id_stops(self):
        self.stopped("community asked for an empty id", "empty")

    # The official build.

    def test_the_official_build_with_our_key_and_nothing_else_takes_the_live_values(self):
        result = self.built("official, our key, nothing else")
        self.assertTrue(result["official"])
        self.assertEqual(OFFICIAL, result["applicationId"])
        self.assertEqual("ours.p12", result["key"])
        self.assertEqual(self.fx.ours, result["certificate"])
        self.assertTrue(result["live"])
        # No ad server and no channel among them: those are the SDK's own.
        self.assertEqual({"platform": LIVE["release-platform.txt"],
                          "adScreensaver": LIVE["release-ad-screensaver.txt"]}, result["values"])
        self.assertIn("keystore:default.properties", result["reads"])
        self.assertIn("official build %s, the live values" % OFFICIAL, result["description"])
        self.assertIn("the release key", result["description"])
        self.assertEqual("true", self.built("official live, screensaver file true")["values"]["adScreensaver"])

    def test_the_official_build_takes_the_key_file_it_is_given(self):
        result = self.built("official, our key named")
        self.assertEqual(self.fx.ours, result["certificate"])
        self.assertNotIn("keystore:default.properties", result["reads"])

    def test_the_official_build_with_another_id_stops(self):
        # The setting may come from -P, a gradle.properties file or the environment: the message says so.
        self.stopped("official with another id", "launcherApplicationId", "gradle.properties",
                     "ORG_GRADLE_PROJECT_oytvOfficial")
        self.stopped("official with the official id named", "launcherApplicationId")

    def test_the_official_build_with_no_key_stops(self):
        self.stopped("official with no key", "does not exist", "community build")

    def test_the_stop_for_no_key_names_the_unsigned_build(self):
        self.stopped("official with no key", "To build the official app without a signature, for comparing with a "
                                             "release, add -PoytvUnsigned=true.")

    def test_the_official_build_with_a_key_that_is_not_ours_stops(self):
        self.stopped("official with a key that is not ours", self.fx.other, self.fx.ours)

    def test_the_official_build_without_the_release_certificate_stops(self):
        self.stopped("official with no release certificate", "release-cert.sha256")

    def test_oytv_official_is_true_or_false_only(self):
        self.stopped("oytvOfficial=yes", "true or false", "'yes'", "gradle.properties")
        self.stopped("oytvOfficial=TRUE", "true or false")
        self.stopped("oytvOfficial empty", "true or false")

    # The official build without a signature.

    def test_the_unsigned_official_build_takes_the_id_and_the_live_values_of_the_signed_one(self):
        result = self.built("unsigned, nothing else")
        signed = self.built("official, our key, nothing else")
        self.assertIs(True, result["official"])
        self.assertIs(True, result["unsigned"])
        self.assertEqual(OFFICIAL, result["applicationId"])
        self.assertTrue(result["live"])
        self.assertEqual({"platform": LIVE["release-platform.txt"],
                          "adScreensaver": LIVE["release-ad-screensaver.txt"]}, result["values"])
        self.assertEqual(signed["values"], result["values"])

    def test_the_unsigned_official_build_reads_no_key(self):
        # The default key file is there in the first case and absent in the second: neither is looked at.
        for name in ("unsigned, nothing else", "unsigned with no key"):
            with self.subTest(case=name):
                result = self.built(name)
                self.assertIsNone(result["key"])
                self.assertEqual(["live:" + file_name for file_name in LIVE], result["reads"])

    def test_the_unsigned_official_build_does_not_need_the_release_certificate(self):
        for name in ("unsigned with no release certificate", "unsigned, release certificate with a byte-order mark",
                     "unsigned, release certificate with colons", "unsigned, release certificate empty"):
            with self.subTest(case=name):
                self.assertIs(True, self.built(name)["unsigned"])

    def test_the_unsigned_official_build_says_that_no_key_signs(self):
        self.assertEqual("official build %s, the live values; release APK unsigned, for checking a release against "
                         "the source" % OFFICIAL, self.built("unsigned, nothing else")["description"])
        self.assertEqual("official build %s, the values given on the command line; release APK unsigned, for checking "
                         "a release against the source" % OFFICIAL,
                         self.built("unsigned with the stub's settings")["description"])

    def test_unsigned_without_official_stops(self):
        # The setting may come from -P, a gradle.properties file or the environment: the message says so.
        for name in ("unsigned and not official", "unsigned and official false"):
            with self.subTest(case=name):
                self.stopped(name, "for the official build only", "add -PoytvOfficial=true", "gradle.properties",
                             "ORG_GRADLE_PROJECT_oytvUnsigned")

    def test_an_unsigned_build_given_a_key_file_stops(self):
        for name in ("unsigned with our key named", "unsigned with another key named",
                     "unsigned with a missing key file", "unsigned with an empty key setting"):
            with self.subTest(case=name):
                result = self.stopped(name, "takes no key", "-PoytvKeystoreProperties")
                self.assertEqual([], result["reads"])

    def test_an_unsigned_build_handed_a_key_stops_and_is_not_told_that_the_release_key_signs_it(self):
        for name in ("unsigned, injected key ours", "unsigned, injected key not ours"):
            with self.subTest(case=name):
                result = self.stopped(name, "takes no key", "android.injected.signing.store.file")
                self.assertNotIn("release key", result["stopped"])
                self.assertEqual([], result["reads"])

    def test_the_unsigned_official_build_with_another_id_stops(self):
        self.stopped("unsigned with another id", "launcherApplicationId")
        self.stopped("unsigned with the official id named", "launcherApplicationId")

    def test_oytv_unsigned_is_true_or_false_only(self):
        self.stopped("oytvUnsigned=yes", "oytvUnsigned", "true or false", "'yes'", "gradle.properties")
        self.stopped("oytvUnsigned=TRUE", "oytvUnsigned", "true or false")
        self.stopped("oytvUnsigned empty", "oytvUnsigned", "true or false")
        self.stopped("community, oytvUnsigned=yes", "oytvUnsigned", "true or false")

    def test_unsigned_false_said_is_the_default(self):
        self.assertEqual(self.built("official, our key, nothing else"), self.built("official, unsigned false said"))
        self.assertEqual(self.built("default"), self.built("community, unsigned false said"))

    def test_only_the_unsigned_official_build_is_unsigned(self):
        built = {name: result for name, result in self.results.items()
                 if isinstance(result, dict) and result["stopped"] is None}
        for name in ("default", "community given another key", "community, injected key not ours",
                     "official, our key, nothing else", "official with the stub's settings", "#here"):
            self.assertIn(name, built)
        for name, result in built.items():
            with self.subTest(case=name):
                unsigned = name != "#here" and self.cases[name]["settings"].get("oytvUnsigned") == "true"
                self.assertIs(unsigned, result["unsigned"])
                self.assertEqual(unsigned, "release APK unsigned" in result["description"])
                self.assertEqual(not unsigned, "release APK signed with" in result["description"])

    def test_the_rules_of_the_values_hold_for_the_unsigned_official_build(self):
        result = self.built("unsigned with the stub's settings")
        self.assertFalse(result["live"])
        self.no_live_file_read(result)
        self.assertEqual(self.built("official with the stub's settings")["values"], result["values"])
        result = self.built("unsigned with an empty ad server")
        self.assertFalse(result["live"])
        self.assertEqual(self.built("official with an empty ad server")["values"], result["values"])
        self.stopped("unsigned with the test flag and no address", "test build names its server")
        self.stopped("unsigned with cleartext and no address", "test build names its server")
        self.stopped("unsigned with the test flag 1", "oytvAdTest", "must be true or false", "'1'")
        self.stopped("unsigned with a screensaver setting", "release-ad-screensaver.txt")
        for file_name in LIVE:
            with self.subTest(file=file_name):
                self.stopped("unsigned, %s missing" % file_name, file_name, "does not exist")

    # A key handed in through android.injected.signing.*.

    def test_a_key_handed_in_stops_the_official_build_whatever_it_is(self):
        self.stopped("official, injected key not ours", "android.injected.signing.store.file", "gradle.properties")
        self.stopped("official, injected key ours", "android.injected.signing.store.file")

    def test_a_key_handed_in_to_a_community_build_is_compared_with_ours(self):
        self.stopped("community, injected key ours", "release key")
        self.stopped("community, own key and injected ours", "release key")
        self.stopped("community, injected without alias", "android.injected.signing.key.alias")
        self.stopped("community, injected without store password", "android.injected.signing.store.password")
        self.stopped("community, injected without key password", "android.injected.signing.key.password")

    def test_a_key_handed_in_to_a_community_build_is_named_as_the_signer(self):
        result = self.built("community, injected key not ours")
        self.assertIsNone(result["key"])
        self.assertIn("android.injected.signing.store.file", result["description"])
        self.assertIn(self.fx.other, result["description"])
        self.assertNotIn("debug key", result["description"])

    # All the live values or none.

    def test_the_official_build_with_the_stub_s_settings_takes_no_live_value(self):
        result = self.built("official with the stub's settings")
        self.assertEqual(OFFICIAL, result["applicationId"])
        self.assertFalse(result["live"])
        self.no_live_file_read(result)
        self.assertEqual({"platform": STUB, "adServer": STUB, "adChannel": "0a1b2c3d", "adScreensaver": "true"},
                         result["values"])
        self.assertIn("the values given on the command line", result["description"])

    def test_only_the_stub_s_ad_server_gives_the_stub_for_the_platform_too(self):
        result = self.built("official with only the stub's ad server")
        self.assertFalse(result["live"])
        self.no_live_file_read(result)
        self.assertEqual({"platform": STUB, "adServer": STUB, "adChannel": "", "adScreensaver": "false"},
                         result["values"])

    def test_any_one_address_setting_takes_no_live_value(self):
        for name, expected in (("official with only a platform",
                                {"platform": STUB, "adServer": "", "adChannel": "", "adScreensaver": "false"}),
                               ("official with only a channel",
                                {"platform": "", "adServer": "", "adChannel": "0a1b2c3d", "adScreensaver": "false"})):
            with self.subTest(case=name):
                result = self.built(name)
                self.assertFalse(result["live"])
                self.no_live_file_read(result)
                self.assertEqual(expected, result["values"])

    def test_an_empty_ad_server_gives_no_address_at_all(self):
        result = self.built("official with an empty ad server")
        self.assertFalse(result["live"])
        self.no_live_file_read(result)
        self.assertEqual({"platform": "", "adServer": "", "adChannel": "", "adScreensaver": "false"},
                         result["values"])
        self.assertEqual("", self.built("official with the stub and an empty platform")["values"]["platform"])

    def test_a_test_build_names_its_server(self):
        self.stopped("official with the test flag and no address", "test build names its server")
        self.stopped("official with cleartext and no address", "test build names its server")
        for name in ("official with the test flag off and no address", "official with cleartext off and no address",
                     "official with both off and no address", "official, our key, nothing else"):
            with self.subTest(case=name):
                result = self.built(name)
                self.assertTrue(result["live"])
                self.assertEqual(LIVE["release-platform.txt"], result["values"]["platform"])
                self.assertNotIn("adServer", result["values"])
                self.assertNotIn("adChannel", result["values"])

    def test_the_test_flag_and_cleartext_are_true_or_false_only_when_live(self):
        # Boolean.parseBoolean reads 1, yes, an empty value and False as false, and build.gradle reads them so:
        # each would make a real production build. TRUE it reads as true, but it is not the word either.
        self.stopped("official with the test flag in capitals", "oytvAdTest", "must be true or false", "'TRUE'")
        for setting in ("oytvAdTest", "oytvAllowCleartext"):
            for index, value in enumerate(NOT_TRUE_OR_FALSE):
                with self.subTest(setting=setting, value=value):
                    result = self.stopped("#%s %d" % (setting, index), "the setting %s (given with -P, in a "
                                          "gradle.properties file or in the environment) must be true or false, and "
                                          "is '%s'." % (setting, value))
                    self.assertNotIn("test build names its server", result["stopped"])

    def test_a_build_that_names_its_server_reads_the_test_flag_as_before(self):
        # Not live: the settings are build.gradle's own, read with Boolean.parseBoolean as before.
        result = self.built("official with the stub, the test flag 1")
        self.assertFalse(result["live"])

    def test_a_live_build_takes_the_screensaver_switch_from_its_file_only(self):
        self.stopped("official live with a screensaver setting", "release-ad-screensaver.txt")

    # The live files, checked themselves.

    def test_each_live_file_missing_or_empty_stops(self):
        for file_name in LIVE:
            with self.subTest(file=file_name):
                self.stopped("official, %s missing" % file_name, file_name, "does not exist")
                self.stopped("official, %s empty" % file_name, file_name)

    def test_a_malformed_live_file_stops(self):
        self.stopped("official, platform not https", "release-platform.txt", "https")
        self.stopped("official, platform with a path", "release-platform.txt", "no path")
        self.stopped("official, screensaver yes", "release-ad-screensaver.txt", "true or false")

    def test_an_address_of_a_bad_form_stops_and_one_of_the_good_form_builds(self):
        for kind, lines in (("good", GOOD_ADDRESSES), ("malformed", MALFORMED_ADDRESSES)):
            for index, line in enumerate(lines):
                with self.subTest(line=line):
                    name = "#%s address %d" % (kind, index)
                    if kind == "good":
                        self.assertEqual(line, self.built(name)["values"]["platform"])
                    else:
                        self.stopped(name, "release-platform.txt", "one https address")

    def test_the_live_lines_are_judged_as_release_py_does(self):
        for kind, file_name, lines in (("address", "release-platform.txt", ADDRESS_LINES),
                                       ("screensaver", "release-ad-screensaver.txt", SCREENSAVER_LINES)):
            for index, line in enumerate(lines):
                with self.subTest(kind=kind, line=line):
                    with tempfile.TemporaryDirectory() as folder:
                        files = {}
                        for name, value in live_with(file_name, line).items():
                            (Path(folder) / name).write_text(value, encoding="utf-8")
                            files[name] = Path(folder) / name
                        live_files = release.LiveFiles(files["release-platform.txt"],
                                                       files["release-ad-screensaver.txt"])
                        try:
                            tool = release.live_values(live_files)
                        except release.Refused:
                            tool = None
                    result = self.results["#%s %d" % (kind, index)]
                    if tool is None:
                        self.assertIsNotNone(result["stopped"], "release.py refuses it, the build took it")
                    else:
                        self.assertIsNone(result["stopped"], "release.py takes it, the build stopped")
                        self.assertEqual({"platform": tool["platform"],
                                          "adScreensaver": "true" if tool["ad_screensaver"] else "false"},
                                         result["values"])

    def test_the_live_lines_cover_both_answers(self):
        # Without lines on both sides the comparison above would prove little.
        taken = [name for name in self.results if name.startswith("#") and isinstance(self.results[name], dict)
                 and self.results[name]["stopped"] is None]
        refused = [name for name in self.results if name.startswith("#") and isinstance(self.results[name], dict)
                   and self.results[name]["stopped"] is not None]
        self.assertGreater(len(taken), 6)
        self.assertGreater(len(refused), 15)

    # launcher/release-cert.sha256, checked itself whenever a key is compared with it.

    def test_a_release_certificate_of_another_form_stops_every_comparison(self):
        for how in ("with a byte-order mark", "with colons", "empty"):
            for build in ("official, release certificate %s", "community given our key, release certificate %s",
                          "community, injected ours, release certificate %s"):
                with self.subTest(case=build % how):
                    self.stopped(build % how, "release-cert.sha256")

    def test_the_release_certificate_is_read_in_any_case(self):
        self.assertEqual(self.fx.ours, self.built("official, release certificate in capitals")["certificate"])

    def test_a_build_that_compares_no_key_does_not_need_the_release_certificate(self):
        self.assertIn("the debug key", self.built("community, no key, release certificate broken")["description"])

    # The build's own entry, oytvWhoseBuildHere, called for real.

    def test_the_build_s_entry_reads_the_command_line_and_the_root_folder_s_files(self):
        result = self.results["#here"]
        self.assertIsNone(result["stopped"], result)
        self.assertTrue(result["official"])
        self.assertEqual(OFFICIAL, result["applicationId"])
        self.assertEqual("ours.p12", result["key"])
        self.assertEqual(self.fx.ours, result["certificate"])
        self.assertTrue(result["live"])
        self.assertEqual({"platform": HERE_LIVE["release-platform.txt"],
                          "adScreensaver": HERE_LIVE["release-ad-screensaver.txt"]}, result["values"])

    # The fingerprint reader.

    def test_the_fingerprint_is_the_sha256_of_the_alias_s_certificate(self):
        self.assertEqual(self.fx.ours, self.results["#fingerprint"])
        self.assertRegex(self.results["#fingerprint"], r"^[0-9a-f]{64}$")

    def test_the_fingerprint_reader_says_what_is_wrong(self):
        self.assertIn("no-such-alias", self.results["#wrong alias"])
        self.assertIn("password", self.results["#wrong password"])
        self.assertNotIn(PASSWORD, self.results["#wrong password"])


def statements(text):
    """The text with Groovy comments removed, for reading what the build does, not what it says."""
    return re.sub(r"//[^\n]*", "", text)


class WhoseBuildWiringTest(unittest.TestCase):
    """What the function test cannot show, read from the files."""

    @classmethod
    def setUpClass(cls):
        cls.build = statements(BUILD.read_text(encoding="utf-8"))
        cls.script = SCRIPT.read_text(encoding="utf-8")

    def test_build_gradle_applies_the_script_before_android(self):
        apply = self.build.index("apply from: 'oytv-whose-build.gradle'")
        decision = self.build.index("def oytvBuild = oytvWhoseBuildHere()")
        self.assertLess(self.build.index("plugins {"), apply)
        self.assertLess(apply, decision)
        self.assertLess(decision, self.build.index("\nandroid {"))

    def test_build_gradle_takes_the_id_and_the_key_from_the_result(self):
        self.assertEqual(["applicationId oytvBuild.applicationId"],
                         re.findall(r"applicationId\s+\S+", self.build))
        for field in ("storeFile", "storePassword", "keyAlias", "keyPassword"):
            with self.subTest(field=field):
                self.assertRegex(self.build, r"\b%s oytvBuild\.key\.%s\b" % (field, field))
        # The one signing line, over its line break: no signature when unsigned, else the key chosen or the debug key.
        self.assertEqual(1, len(re.findall(r"\bsigningConfig\s", self.build)))
        self.assertIn("signingConfig oytvBuild.unsigned ? null "
                      ": (oytvBuild.key != null ? signingConfigs.release : signingConfigs.debug) }",
                      " ".join(self.build.split()))
        # No other way to the release key: the build file reads no key file of its own.
        self.assertNotIn(".ownyourtv", self.build)
        self.assertNotIn("Properties()", self.build)

    def test_build_gradle_declares_the_ad_server_and_the_channel_in_every_build_but_a_live_one(self):
        # A live build declares neither, so the SDK's own hold; every other declares both, the empty ones too, so that
        # a community build has no ad server. Each is declared once, inside that one condition.
        block = re.search(r"\n        if \(!oytvBuild\.live\) \{\n(.*?)\n        \}\n", self.build, re.S)
        self.assertIsNotNone(block)
        self.assertEqual(["resValue 'string', 'oytv_ad_server', providers.gradleProperty('oytvAdServer').getOrElse('')",
                          "resValue 'string', 'oytv_ad_channel', "
                          "providers.gradleProperty('oytvAdChannel').getOrElse('')"],
                         [line.strip() for line in block.group(1).splitlines()])
        for name in ("oytv_ad_server", "oytv_ad_channel"):
            with self.subTest(setting=name):
                self.assertEqual(1, self.build.count("'%s'" % name))

    def test_no_file_of_the_tree_names_the_live_ad_server_or_channel(self):
        for name in ("release-ad-server.txt", "release-ad-channel.txt"):
            with self.subTest(file=name):
                self.assertFalse((LAUNCHER / name).exists())
                self.assertNotIn(name, self.script)

    def test_build_gradle_takes_two_settings_from_the_result_when_live(self):
        for name, field in (("oytv_platform", "platform"), ("oytv_ad_screensaver", "adScreensaver")):
            with self.subTest(setting=name):
                self.assertRegex(self.build, r"resValue '\w+', '%s', oytvBuild\.live \? oytvBuild\.values\.%s\s*:"
                                 % (name, field))
        for name in ("oytv_ad_test", "oytv_ad_ask_seconds"):
            with self.subTest(setting=name):
                self.assertNotRegex(self.build, r"resValue '\w+', '%s', oytvBuild" % name)

    # build.gradle's own expressions when the live values are not taken: the build uses these, not the
    # script's copy of the same rules, so they are pinned here word for word.
    ELSE_BRANCHES = {
        "oytv_platform": "providers.gradleProperty('oytvPlatform').orElse(providers.gradleProperty('oytvAdServer'))"
                         ".getOrElse('')",
        "oytv_ad_screensaver": "String.valueOf(Boolean.parseBoolean("
                               "providers.gradleProperty('oytvAdScreensaver').getOrElse('false')))",
    }

    def test_build_gradle_s_own_values_are_today_s_rules(self):
        for name, expression in self.ELSE_BRANCHES.items():
            with self.subTest(setting=name):
                match = re.search(r"resValue '\w+', '%s', oytvBuild\.live \? oytvBuild\.values\.\w+\s*:\s*(.*)\n"
                                  % name, self.build)
                self.assertIsNotNone(match, name)
                self.assertEqual(expression, match.group(1).strip())

    def test_the_official_build_has_no_debug_variant(self):
        self.assertRegex(self.build, r"if \(oytvBuild\.official\) \{\s*androidComponents\.beforeVariants\("
                                     r"androidComponents\.selector\(\)\.withBuildType\('debug'\)\)\s*"
                                     r"\{ it\.enable = false \}")

    def test_the_packed_line_says_whose_build_and_which_key_or_that_it_is_unsigned(self):
        # The line is the decision's description, whose ending the function test holds for each kind of build.
        self.assertRegex(self.build, r"tasks\.matching \{ it\.name == 'packageRelease' \}[^\n]*\n"
                                     r"\s*def description = oytvBuild\.description\n"
                                     r"\s*doFirst \{\n\s*logger\.quiet\('OwnYourTV: ' \+ description \+ '\.'\)")

    def groovy_string(self, name):
        match = re.search(r"^def %s = '([^']*)'" % name, self.script, re.M)
        self.assertIsNotNone(match, name)
        return match.group(1).replace("\\\\", "\\")

    def test_the_live_forms_are_release_py_s(self):
        self.assertEqual(release.LIVE_ADDRESS.pattern, self.groovy_string("LIVE_ADDRESS"))
        self.assertIn("'true|false'", self.script)

    def test_the_live_files_are_release_py_s(self):
        match = re.search(r"^def LIVE_FILES = \[([^\]]*)\]", self.script, re.M)
        self.assertIsNotNone(match)
        names = re.findall(r"'([^']+)'", match.group(1))
        self.assertEqual(sorted(path.name for path in release.LIVE_FILES), sorted(names))
        self.assertEqual(1, self.script.count("rootProject.file('%s')" % release.CERT_FILE.name))
        self.assertEqual(LAUNCHER, release.CERT_FILE.parent)
        for path in release.LIVE_FILES:
            with self.subTest(file=path.name):
                self.assertEqual(LAUNCHER, path.parent)

    def test_every_setting_the_decision_reads_is_collected(self):
        # oytvWhoseBuildHere hands the decision only the properties named in SETTINGS: a name read but not listed
        # would switch its rule off without a word.
        constants = dict(re.findall(r"^def ([A-Z_]+) = '([^']*)'", self.script, re.M))
        match = re.search(r"^def SETTINGS = \[([^\]]*)\]", self.script, re.M)
        self.assertIsNotNone(match)
        listed = {constants.get(item.strip(), item.strip().strip("'")) for item in match.group(1).split(",")}
        decision = self.script[self.script.index("ext.oytvWhoseBuild = "):self.script.index("ext.oytvWhoseBuildHere")]
        read = set(re.findall(r"\bsettings\.(\w+)", decision)) - {"containsKey"}
        read |= set(re.findall(r"'(oytv[A-Za-z]+|launcherApplicationId)'", decision))
        read |= {value for name, value in constants.items() if value.startswith("android.injected.signing.")}
        address = re.search(r"^def ADDRESS_SETTINGS = \[([^\]]*)\]", self.script, re.M)
        read |= set(re.findall(r"'([^']+)'", address.group(1)))
        self.assertGreaterEqual(len(read), 14, sorted(read))
        self.assertEqual([], sorted(read - listed), "read by the decision and not in SETTINGS")
        for name in ("android.injected.signing.store.file", "android.injected.signing.store.password",
                     "android.injected.signing.key.alias", "android.injected.signing.key.password", "oytvUnsigned",
                     "oytvAdTest", "oytvAllowCleartext", "oytvAdScreensaver"):
            with self.subTest(setting=name):
                self.assertIn(name, listed)

    def test_the_official_id_is_release_py_s(self):
        self.assertEqual(release.OFFICIAL_APP, self.groovy_string("OFFICIAL_ID"))
        self.assertEqual(release.OFFICIAL_APP + ".community", self.groovy_string("COMMUNITY_ID"))
        self.assertEqual(OFFICIAL, release.OFFICIAL_APP)


if __name__ == "__main__":
    unittest.main()
