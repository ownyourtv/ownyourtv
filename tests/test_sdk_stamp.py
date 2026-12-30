"""Where the build's ad SDK came from and which commit built it: launcher/app/oytv-stamp.gradle, and the settings
that choose the SDK (launcher/settings.gradle).

Every APK carries two manifest lines that tools/release/release.py reads: com.ownyourtv.launcher.BUILD_SDK,
"published:<version>" when the published file was taken and its fingerprints really checked, "unverified:<version>"
when it was taken and not checked; and com.ownyourtv.launcher.BUILD_COMMIT, "commit:<40 hex>", with "+changes" when
git sees anything else in the tree, ignores a file under a module's source folder or a task was left out, or
"commit:none" with no git, no repository, or a repository that is not this tree's own. Once a file is packaged the
build reads both stamps back out of it and asks git again, and it checks the SDK's bytes itself. The SDK is always
the published file: a build given -PoytvSdkDir stops.

The decisions are one Groovy class in the script (OytvStamp), reached through the script's ext closures. They are
called here for every case in one start of the repo's Gradle on a plain project in a temporary folder, with no
Android SDK, as tests/test_whose_build.py calls its decision: git's answers are handed to them, or git is run for
real in small repositories made here; packaged files are made here in Android's binary XML and in a bundle's
protocol buffers; the SDK's resolution is real, from a small folder repository. The build's own entry, oytvSdkHere,
is called for real in that start and in a few more started in parallel with Gradle's switches. One project is
started three times in a row with Gradle's configuration cache, to see a stored configuration reused while git's
answer is the same and not when it changes. The settings' decision (launcher/oytv-sdk-settings.gradle) is called in
that start for every case; launcher/settings.gradle itself is started in a temporary project for the cases that show
it working end to end, with an init script printing the repositories and projects it made. Nothing in this PC's
Gradle home or environment changes a case (gradle_home: the usual home when it sets nothing, else one of this
file's own). All of this file's Gradle starts run at once, from setUpModule. What a start cannot show, that
app/build.gradle and the manifest use the results, is read from the files. Skipped where there is no JDK or the
repo's Gradle distribution is not on this machine (the starts are offline); the real-git cases also where git is
not on the PATH.

Run from the repository root: python3 -m unittest discover -s tests -v
"""
import concurrent.futures
import hashlib
import json
import os
import re
import shutil
import struct
import subprocess
import sys
import tempfile
import threading
import types
import unittest
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from test_whose_build import gradle_distribution_present, java_home  # noqa: E402

ROOT = Path(__file__).resolve().parents[1]
LAUNCHER = ROOT / "launcher"
SCRIPT = LAUNCHER / "app" / "oytv-stamp.gradle"
SETTINGS = LAUNCHER / "settings.gradle"
PLACE = LAUNCHER / "oytv-sdk-settings.gradle"
BUILD = LAUNCHER / "app" / "build.gradle"
MANIFEST = LAUNCHER / "app" / "src" / "main" / "AndroidManifest.xml"
NOTICES_GUARD = LAUNCHER / "app" / "oytv-notices.gradle"
GITIGNORE = ROOT / ".gitignore"
OUR_VERSION = (LAUNCHER / "sdk-version.txt").read_text(encoding="utf-8").strip()
BUILT_APK = LAUNCHER / "app" / "build" / "outputs" / "apk" / "release" / "app-release.apk"

SHA = "0123456789abcdef0123456789abcdef01234567"
GOOD = {"mode": "STRICT", "file": True, "write": [], "exportKeys": False}
FOLDERS = ["app/src", "update/src", "setup/src"]
ADDRESS = "https://sdk.ownyourtv.com/"
# What a build given -PoytvSdkDir is told (launcher/oytv-sdk-settings.gradle).
NO_SDK_DIR = "-PoytvSdkDir no longer exists: publish a scratch version and name its folder with -PoytvSdkRepo"
ANDROID = "http://schemas.android.com/apk/res/android"
BUILD_SDK = "com.ownyourtv.launcher.BUILD_SDK"
BUILD_COMMIT = "com.ownyourtv.launcher.BUILD_COMMIT"

HARNESS = r"""
apply from: file(property('stampScript'))
apply from: file(property('placeScript'))

def results = [:]
def json = { String name -> new groovy.json.JsonSlurper().parse(file(property(name))) }
if (!hasProperty('hereOnly')) {
    def cases = json('cases')
    cases.each { String name, Map c ->
        def calls = []
        def real = c.realGit == null ? null : (c.command == null ? oytvGitIn(new File(c.realGit))
                : oytvGitIn(new File(c.realGit), c.command, c.seconds as long))
        def kind = { List<String> args ->
            if (args[0] == 'rev-parse') return args.contains('--show-prefix') ? 'prefix' : 'head'
            if (args[0] == 'status') return 'status'
            args.contains('--ignored') ? 'ignored' : 'flags'
        }
        def git = { List<String> args ->
            calls << args.join(' ')
            if (real != null) return real.call(args)
            if (c.git == null) return null
            def answer = c.git[kind(args)]
            answer == null ? [exit: 128, out: ''] : [exit: answer[0], out: answer[1]]
        }
        try {
            long began = System.nanoTime()
            def r = oytvSdkStamp([version: c.version, verification: c.verification, git: git,
                                  sourceFolders: c.sourceFolders, excluded: c.excluded])
            results[name] = [stopped: null, sdk: r.sdk, commit: r.commit, changes: r.changes, calls: calls,
                             millis: (System.nanoTime() - began).intdiv(1000000)]
        } catch (Exception e) {
            results[name] = [stopped: e.class.name + ': ' + e.message, calls: calls]
        }
    }
    def versions = [:]
    json('versions').each { String text ->
        try {
            versions[text] = [version: oytvSdkVersion(text)]
        } catch (GradleException e) {
            versions[text] = [stopped: e.message]
        }
    }
    try {
        oytvSdkVersion(null)
        versions['#null'] = [stopped: null]
    } catch (GradleException e) {
        versions['#null'] = [stopped: e.message]
    }
    results['#versions'] = versions

    // The second reading of the stamp, and the stamps read back out of packaged files.
    results['#still'] = json('still').collectEntries { String name, Map c ->
        [(name): oytvStampStillTrue(c.stamped, c.now)]
    }
    results['#packaged'] = json('packaged').collectEntries { String name, Map c ->
        [(name): oytvPackagedStamps(c.sdk, c.commit, c.found)]
    }
    results['#files'] = json('files').collectEntries { String name, String path ->
        [(name): oytvFileStamps(new File(path))]
    }

    // The check of what a build from the file resolved: the decision, fed with what a resolution yields.
    results['#taken'] = json('taken').collectEntries { String name, Map c -> [(name): oytvSdkTakenProblems(c)] }
    results['#pinned'] = [ours: oytvSdkPinned(file(property('ourMetadata')), property('ourVersion')),
                          other: oytvSdkPinned(file(property('ourMetadata')), '9.9.9'),
                          none: oytvSdkPinned(file('no-such-file.xml'), property('ourVersion'))]

    // And one real resolution of each kind, from a small folder repository (Gradle's own check switched off, as an
    // init script can: the decision does not lean on it), on two classpaths that ask what Java's do.
    def resolved = [:]
    repositories { maven { url = uri(property('standinRepo')) } }
    def kinds = [good: '7.7.7', withDependency: '7.7.8', jarToCompile: '7.7.9', jarToRun: '7.7.10', missing: '7.7.6']
    kinds.each { String kind, String version ->
        [Compile: 'java-api', Runtime: 'java-runtime'].each { String side, String usage ->
            def configuration = configurations.create(kind + side)
            configuration.canBeConsumed = false
            configuration.attributes { it.attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage, usage)) }
            configuration.resolutionStrategy.disableDependencyVerification()
            dependencies.add(configuration.name, 'com.ownyourtv:sdk:' + version)
        }
    }
    def pins = json('pins')
    def address = property('standinRepo')
    [['good', 'good', '7.7.7', pins.good], ['wrong pin', 'good', '7.7.7', pins.wrong],
     ['another version wanted', 'good', '7.7.9', pins.good], ['no fingerprint file', 'good', '7.7.7', 'none'],
     ['a dependency of its own', 'withDependency', '7.7.8', pins.withDependency],
     ['a jar to compile against', 'jarToCompile', '7.7.9', pins.jarToCompile],
     ['a jar to run', 'jarToRun', '7.7.10', pins.jarToRun],
     ['not in the repository', 'missing', '7.7.6', pins.good]].each { List c ->
        resolved[c[0]] = oytvSdkTakenHere(c[2], file(c[3]), address, [c[1] + 'Compile', c[1] + 'Runtime'])
    }
    results['#resolved'] = resolved

    // Where the SDK comes from, as launcher/settings.gradle decides it (oytv-sdk-settings.gradle).
    def base = file(property('placeBase'))
    results['#places'] = json('places').collectEntries { String name, Map c ->
        try {
            def place = oytvSdkPlace([dir: c.dir, repo: c.repo, uri: { String s -> new URI(s) },
                                      file: { String p ->
                                          def f = new File(p)
                                          (f.absolute ? f : new File(base, p)).canonicalFile
                                      }])
            [(name): [stopped: null, address: place.address.toString()]]
        } catch (GradleException e) {
            [(name): [stopped: e.message]]
        }
    }
}
try {
    def here = oytvSdkHere()
    results['#here'] = here
    def again = oytvSdkStamp([version: here.version, git: oytvGitIn(new File(here.root)), sourceFolders: here.folders,
                              excluded: here.excluded])
    results['#again'] = again.commit
    results['#changes'] = again.changes
} catch (Exception e) {
    results['#here'] = [stopped: e.class.name + ': ' + e.message]
}
file(property('results')).text = groovy.json.JsonOutput.toJson(results)
"""

# A project whose one task prints the stamp its configuration made, for the configuration cache.
CACHED = r"""
apply from: file(property('stampScript'))
def here = oytvSdkHere()
tasks.register('stamp') {
    def commit = here.commit
    doLast { println 'OYTV-STAMP ' + commit }
}
"""

# A copy of launcher/settings.gradle is started with this init script, which prints what the settings made.
SETTINGS_PROBE = r"""
settingsEvaluated { s ->
    s.dependencyResolutionManagement.repositories.each { r ->
        println "OYTV-REPO ${r.name} ${r.hasProperty('url') ? r.url : ''}"
    }
}
projectsLoaded { g ->
    g.rootProject.allprojects.each { p -> println "OYTV-PROJECT ${p.path} ${p.projectDir.canonicalPath}" }
}
"""

_HOME = {}
_HOME_LOCK = threading.Lock()


def gradle_home():
    """The Gradle user home the starts use, so that nothing in this PC's Gradle home changes a case. When the usual
    home holds nothing that sets anything (no gradle.properties, init.gradle or init.d/), it is used as it is: the
    fastest way. Otherwise a home of this file's own, made once and removed when the module's tests are done, whose
    caches/ is a link to the usual home's (caches hold what Gradle made or downloaded, never a setting; an empty one
    would cost every start its first-start work). Removing it removes the link, never what it points to. The
    wrapper finds its distribution in the usual home either way. None means the usual home."""
    with _HOME_LOCK:
        if "path" in _HOME:
            return _HOME["path"]
        usual = Path(os.environ.get("GRADLE_USER_HOME") or Path.home() / ".gradle")
        if not any((usual / name).exists() for name in ("gradle.properties", "init.gradle", "init.gradle.kts",
                                                       "init.d")):
            _HOME["path"] = None
            return None
        home = Path(tempfile.mkdtemp(prefix="sdk-stamp-home-"))
        link = home / "caches"
        try:
            if (usual / "caches").is_dir():
                if os.name == "nt":
                    import _winapi
                    _winapi.CreateJunction(str(usual / "caches"), str(link))
                else:
                    os.symlink(usual / "caches", link, target_is_directory=True)
        except OSError:
            pass                           # an empty home: correct, only slower

        def remove():
            if os.name == "nt" and os.path.isjunction(link):
                os.rmdir(link)
            elif link.is_symlink():
                os.unlink(link)
            shutil.rmtree(home, True)
        unittest.addModuleCleanup(remove)
        _HOME["path"] = str(home)
        return _HOME["path"]


def gradle_command():
    gradlew = LAUNCHER / ("gradlew.bat" if os.name == "nt" else "gradlew")
    return [str(gradlew)] if os.name == "nt" else ["sh", str(gradlew)]


# How many starts run at once. Each start is two JVMs (Gradle forks a daemon for one build); with all of them at
# once every start took about ten times as long and the file about 70 s, with a fifth of the processors about 40 s.
# The configuration cache's three starts, which must follow each other, are not held back.
_STARTS = threading.Semaphore(max(2, (os.cpu_count() or 4) // 5))


def start(project, args, java, offline=True, held=True):
    """One start of the repo's Gradle on {project}: (exit status, all output)."""
    if held:
        with _STARTS:
            return start(project, args, java, offline, held=False)
    env = dict(os.environ, JAVA_HOME=str(java))
    for name in [k for k in env if k.startswith("ORG_GRADLE_PROJECT_") or k in ("GRADLE_OPTS", "JAVA_OPTS")]:
        del env[name]                      # a setting from this PC's environment would change the cases
    home = gradle_home()
    run = subprocess.run(gradle_command() + ["--no-daemon", "--console=plain", "-p", str(project)]
                         + (["-g", home] if home else []) + (["--offline"] if offline else []) + args,
                         cwd=str(project), env=env, capture_output=True, text=True, timeout=600)
    return run.returncode, run.stdout + run.stderr


def git(folder, *args):
    subprocess.run(["git", "-c", "user.name=t", "-c", "user.email=t@example.com", "-c", "commit.gpgsign=false",
                    "-c", "core.autocrlf=false", *args], cwd=str(folder), check=True, capture_output=True)


def git_out(folder, *args):
    return subprocess.run(["git", *args], cwd=str(folder), check=True, capture_output=True, text=True).stdout.strip()


def head_of(folder):
    return git_out(folder, "rev-parse", "HEAD")


def write(path, text):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(text.encode("utf-8"))


def a_repository(folder, ignore="work/\n.gradle/\nbuild/\n"):
    """A small repository shaped like ours: launcher/ with three modules' source folders, committed."""
    folder.mkdir(parents=True)
    git(folder, "init", "-q")
    write(folder / ".gitignore", ignore)
    for module in ("app", "update", "setup"):
        write(folder / "launcher" / module / "src" / "main" / "Main.java", "class Main {}\n")
    write(folder / "launcher" / "settings.gradle", "// a launcher\n")
    git(folder, "add", "-A")
    git(folder, "commit", "-q", "-m", "one")
    return folder


def stamp_case(version="0.1.0", verification=None, git_answers=None, real_git=None, folders=FOLDERS, excluded=None):
    return {"version": version, "verification": verification or GOOD,
            "git": git_answers, "realGit": None if real_git is None else str(real_git), "sourceFolders": folders,
            "excluded": excluded or []}


def answers(**changed):
    """git's answers for a clean tree of this repository, launcher/ asked, with {changed} in place."""
    clean = {"prefix": [0, "launcher/\n"], "head": [0, SHA + "\n"], "status": [0, ""], "ignored": [0, ""],
             "flags": [0, "H launcher/app/src/main/Main.java\nH launcher/settings.gradle\n"]}
    clean.update(changed)
    return {kind: answer for kind, answer in clean.items() if answer is not None}


# A stand-in for git that answers its place and the commit, then hangs (or hangs at once): the stamp asks with a time
# limit, so a git that never returns costs seconds, not the build.
HANGING_GIT = r"""
import sys, time
mode, args = sys.argv[1], sys.argv[2:]
if mode == "after-head" and "--show-prefix" in args:
    print("launcher/")
elif mode == "after-head" and "rev-parse" in args:
    print("%s")
else:
    time.sleep(120)
""" % SHA

# What a resolution yields, for the check of what a build from the file took (oytvSdkTakenProblems).
WANTED = "com.ownyourtv:sdk:0.1.0"
PIN = "a" * 64
MODULE = {"module": True, "name": WANTED, "from": WANTED, "dependencies": 0, "variants": 1}
AAR = {"name": "sdk-0.1.0.aar", "sha256": PIN}
JAR = {"name": "sdk-0.1.0-api.jar", "sha256": "d" * 64}
CLASSPATHS = ("releaseCompileClasspath", "releaseRuntimeClasspath")


def taken(module=None, both=None, files=None, pinned=PIN, unresolved=None):
    """A resolution of the release build's two classpaths, the published file in both unless changed."""
    found = both if both is not None else [dict(MODULE, **(module or {}))]
    given = {name: [AAR] for name in CLASSPATHS}
    given.update(files or {})
    return {"wanted": WANTED, "address": ADDRESS, "pinned": pinned,
            "graphs": {name: found for name in CLASSPATHS}, "unresolved": unresolved or {}, "files": given}


TAKEN = {
    "the published file": taken(),
    "a project": taken({"module": False, "name": "com.ownyourtv:sdk:6.6.6", "from": "project :standin"}),
    "another version": taken({"name": "com.ownyourtv:sdk:0.2.0"}),
    "two of them": taken(both=[MODULE, dict(MODULE, name="com.ownyourtv:other:1.0")]),
    "a dependency of its own": taken({"dependencies": 1}),
    "two variants": taken({"variants": 2}),
    "a wrong hash": taken(files={"releaseRuntimeClasspath": [dict(AAR, sha256="b" * 64)]}),
    "no pin": taken(pinned=None),
    "two files to run": taken(files={"releaseRuntimeClasspath": [AAR, dict(AAR, name="x.aar")]}),
    "no file to compile against": taken(files={"releaseCompileClasspath": []}),
    "a jar to compile against": taken(files={"releaseCompileClasspath": [JAR]}),
    "a jar to run": taken(files={"releaseRuntimeClasspath": [JAR]}),
    "none in one graph": dict(taken(), graphs={"releaseCompileClasspath": [MODULE], "releaseRuntimeClasspath": []}),
    "not fetched": taken(unresolved={"releaseRuntimeClasspath": [
        {"requested": WANTED, "cause": "UnknownHostException: sdk.example"}]}),
}

# The second reading of the commit stamp (oytvStampStillTrue): what the manifest says, and git's answer now.
STILL = {
    "the same": {"stamped": "commit:" + SHA, "now": {"commit": "commit:" + SHA, "changes": []}},
    "the same, with changes before and after": {"stamped": "commit:" + SHA + "+changes",
                                                 "now": {"commit": "commit:" + SHA + "+changes",
                                                         "changes": [" M a.txt", " M b.txt"]}},
    "no git both times": {"stamped": "commit:none", "now": {"commit": "commit:none", "changes": []}},
    "changed during the build": {"stamped": "commit:" + SHA,
                                 "now": {"commit": "commit:" + SHA + "+changes",
                                         "changes": [" M launcher/app/src/main/X.java", "?? notes.txt"]}},
    "committed during the build": {"stamped": "commit:" + SHA, "now": {"commit": "commit:" + "1" * 40,
                                                                       "changes": []}},
}

# The stamps read back out of packaged files (oytvPackagedStamps): this run's values and what each file says.
RUN_SDK, RUN_COMMIT = "published:0.1.0", "commit:" + SHA
PACKAGED = {
    "both, once, this run's": {BUILD_SDK: [RUN_SDK], BUILD_COMMIT: [RUN_COMMIT]},
    "an earlier clean stamp": {BUILD_SDK: [RUN_SDK], BUILD_COMMIT: ["commit:" + "1" * 40]},
    "another SDK label": {BUILD_SDK: ["unverified:0.1.0"], BUILD_COMMIT: [RUN_COMMIT]},
    "no commit stamp": {BUILD_SDK: [RUN_SDK], BUILD_COMMIT: []},
    "the commit stamp twice": {BUILD_SDK: [RUN_SDK], BUILD_COMMIT: [RUN_COMMIT, RUN_COMMIT]},
    "unreadable": {"error": "IllegalArgumentException: not binary XML"},
}


# --- Packaged files, made here: Android's binary XML (an APK's manifest) and protocol buffers (a bundle's). --------

def _short8(n):
    return bytes([n]) if n < 0x80 else bytes([0x80 | (n >> 8), n & 0xFF])


def binary_xml(elements, utf8=True):
    """A binary AndroidManifest.xml holding {elements}: [(tag, [(namespace or None, name, value)])], each value a
    string or an int (given as a typed integer). Only what the reader needs: the string pool and the start
    elements."""
    strings = []

    def index(text):
        if text not in strings:
            strings.append(text)
        return strings.index(text)

    nodes = b""
    for tag, attributes in elements:
        packed = b""
        for namespace, name, value in attributes:
            ns = 0xFFFFFFFF if namespace is None else index(namespace)
            if isinstance(value, int):
                packed += struct.pack("<IIIHBBI", ns, index(name), 0xFFFFFFFF, 8, 0, 0x10, value)
            else:
                packed += struct.pack("<IIIHBBI", ns, index(name), index(value), 8, 0, 0x03, index(value))
        ext = struct.pack("<IIHHHHHH", 0xFFFFFFFF, index(tag), 20, 20, len(attributes), 0, 0, 0)
        nodes += struct.pack("<HHIII", 0x0102, 16, 16 + len(ext) + len(packed), 1, 0xFFFFFFFF) + ext + packed
    data, offsets = b"", []
    for text in strings:
        offsets.append(len(data))
        if utf8:
            raw = text.encode("utf-8")
            data += _short8(len(text)) + _short8(len(raw)) + raw + b"\0"
        else:
            data += struct.pack("<H", len(text)) + text.encode("utf-16-le") + b"\0\0"
    data += b"\0" * (-len(data) % 4)
    start = 28 + 4 * len(strings)
    pool = (struct.pack("<HHIIIIII", 0x0001, 28, start + len(data), len(strings), 0, 0x100 if utf8 else 0, start, 0)
            + b"".join(struct.pack("<I", o) for o in offsets) + data)
    return struct.pack("<HHI", 0x0003, 8, 8 + len(pool) + len(nodes)) + pool + nodes


def _varint(n):
    out = b""
    while True:
        out += bytes([(n & 0x7F) | (0x80 if n > 0x7F else 0)])
        n >>= 7
        if not n:
            return out


def _field(number, payload):
    return _varint(number << 3 | 2) + _varint(len(payload)) + payload


def proto_xml(children):
    """A bundle's base/manifest/AndroidManifest.xml (aapt2's XmlNode) holding <manifest><application>{children}:
    [(tag, [(namespace, name, value)])]. Each attribute carries a resource id too (a number field), which the reader
    passes over."""
    def element(tag, attributes, nodes=()):
        body = _field(3, tag.encode())
        for namespace, name, value in attributes:
            body += _field(4, _field(1, namespace.encode()) + _field(2, name.encode()) + _field(3, value.encode())
                           + _varint(5 << 3) + _varint(0x01010003))
        for node in nodes:
            body += _field(5, node)
        return _field(1, body)

    application = element("application", [], [element(tag, attributes) for tag, attributes in children])
    return element("manifest", [], [application])


def stamps(sdk=RUN_SDK, commit=RUN_COMMIT):
    return [("meta-data", [(ANDROID, "name", BUILD_SDK), (ANDROID, "value", sdk)]),
            ("meta-data", [(ANDROID, "name", BUILD_COMMIT), (ANDROID, "value", commit)])]


def a_packaged_file(path, entry, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(path, "w") as z:
        z.writestr("classes.dex", b"dex\n")
        if entry is not None:
            z.writestr(entry, data)
    return str(path)


def packaged_files(folder):
    """{name: path} of the files the reader is given, and what each should read as."""
    host = [("manifest", [(None, "package", "com.ownyourtv.launcher")]),
            ("meta-data", [(ANDROID, "name", "com.ownyourtv.sdk.HOST"), (ANDROID, "value", "x.Host")])]
    out = {
        "an APK, UTF-8": a_packaged_file(folder / "utf8.apk", "AndroidManifest.xml", binary_xml(host + stamps())),
        "an APK, UTF-16": a_packaged_file(folder / "utf16.apk", "AndroidManifest.xml",
                                          binary_xml(host + stamps(), utf8=False)),
        "an APK with the commit twice": a_packaged_file(folder / "twice.apk", "AndroidManifest.xml",
                                                        binary_xml(stamps() + stamps()[1:])),
        "an APK with no commit stamp": a_packaged_file(folder / "nocommit.apk", "AndroidManifest.xml",
                                                       binary_xml(host + stamps()[:1])),
        "an APK with a number for a stamp": a_packaged_file(folder / "number.apk", "AndroidManifest.xml", binary_xml(
            [("meta-data", [(ANDROID, "name", BUILD_SDK), (ANDROID, "value", 7)])])),
        "an APK with a stamp outside Android's namespace": a_packaged_file(
            folder / "namespace.apk", "AndroidManifest.xml",
            binary_xml([("meta-data", [("http://example.com", "name", BUILD_SDK), (ANDROID, "value", RUN_SDK)])])),
        "an APK with a cut-off manifest": a_packaged_file(folder / "cut.apk", "AndroidManifest.xml",
                                                          binary_xml(host + stamps())[:-30]),
        "an APK with no manifest": a_packaged_file(folder / "none.apk", None, b""),
        "a bundle": a_packaged_file(folder / "bundle.aab", "base/manifest/AndroidManifest.xml",
                                    proto_xml(stamps())),
        "a bundle with no commit stamp": a_packaged_file(folder / "bundle-nocommit.aab",
                                                         "base/manifest/AndroidManifest.xml",
                                                         proto_xml(stamps()[:1])),
        "a bundle with a cut-off manifest": a_packaged_file(folder / "bundle-cut.aab",
                                                            "base/manifest/AndroidManifest.xml",
                                                            proto_xml(stamps())[:-9]),
    }
    if BUILT_APK.is_file():
        copy = folder / "built.apk"
        shutil.copy(BUILT_APK, copy)
        out["the APK last built here"] = str(copy)
    return out


# --- A small folder repository of stand-ins for the SDK, made here. -----------------------------------------------

def sha256_of(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def a_zip(path, entry):
    path.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(path, "w") as z:
        z.writestr(entry, "made by tests/test_sdk_stamp.py: %s\n" % path.name)


def a_pom(path, group, name, version, packaging, dependency=None):
    deps = ("<dependencies><dependency><groupId>%s</groupId><artifactId>%s</artifactId><version>%s</version>"
            "</dependency></dependencies>" % dependency) if dependency else ""
    write(path, '<?xml version="1.0" encoding="UTF-8"?>\n<project xmlns="http://maven.apache.org/POM/4.0.0">'
          "<!-- do_not_remove: published-with-gradle-metadata -->"
          "<modelVersion>4.0.0</modelVersion><groupId>%s</groupId><artifactId>%s</artifactId>"
          "<version>%s</version><packaging>%s</packaging>%s</project>\n" % (group, name, version, packaging, deps))


def a_module(path, version, api_file, runtime_file):
    """Gradle's description of a version whose two variants name the files given: what a changed .module can do."""
    variants = [{"name": name, "attributes": {"org.gradle.usage": usage}, "files": [{"name": f, "url": f}]}
                for name, usage, f in (("apiElements", "java-api", api_file),
                                       ("runtimeElements", "java-runtime", runtime_file))]
    write(path, json.dumps({"formatVersion": "1.1", "component": {"group": "com.ownyourtv", "module": "sdk",
                                                                  "version": version}, "variants": variants}))


def a_standin_repository(folder):
    """A folder repository with stand-ins made here (never committed: tests/test_no_prebuilt_binaries.py): the SDK
    7.7.7; 7.7.8 with a dependency of its own, and that dependency (POMs only); 7.7.9 whose description gives a JAR
    to compile against and the .aar to run, and 7.7.10 the other way round. {version: the .aar's SHA-256}."""
    out = {}
    for version in ("7.7.7", "7.7.8", "7.7.9", "7.7.10"):
        base = folder / "com" / "ownyourtv" / "sdk" / version
        a_zip(base / ("sdk-%s.aar" % version), "AndroidManifest.xml")
        out[version] = sha256_of(base / ("sdk-%s.aar" % version))
    a_pom(folder / "com/ownyourtv/sdk/7.7.7/sdk-7.7.7.pom", "com.ownyourtv", "sdk", "7.7.7", "aar")
    a_pom(folder / "com/ownyourtv/sdk/7.7.8/sdk-7.7.8.pom", "com.ownyourtv", "sdk", "7.7.8", "aar",
          ("org.example", "extra", "1.0"))
    for version, api, runtime in (("7.7.9", "sdk-7.7.9-api.jar", "sdk-7.7.9.aar"),
                                  ("7.7.10", "sdk-7.7.10.aar", "sdk-7.7.10-run.jar")):
        base = folder / "com" / "ownyourtv" / "sdk" / version
        jar = api if api.endswith(".jar") else runtime
        a_zip(base / jar, "Sdk.class")
        a_pom(base / ("sdk-%s.pom" % version), "com.ownyourtv", "sdk", version, "aar")
        a_module(base / ("sdk-%s.module" % version), version, api, runtime)
    extra = folder / "org" / "example" / "extra" / "1.0"
    a_zip(extra / "extra-1.0.jar", "Extra.class")
    a_pom(extra / "extra-1.0.pom", "org.example", "extra", "1.0", "jar")
    return out


def a_metadata(path, version, sha):
    write(path, '<?xml version="1.0" encoding="UTF-8"?>\n'
          '<verification-metadata xmlns="https://schema.gradle.org/dependency-verification"><components>'
          '<component group="com.ownyourtv" name="sdk" version="%s"><artifact name="sdk-%s.aar">'
          '<sha256 value="%s"/></artifact></component></components></verification-metadata>\n'
          % (version, version, sha))


def aapt2_stamps(apk):
    """{name: value} of the two stamps as aapt2 prints them, or None without the Android SDK's build tools."""
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or (
        os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk") if os.name == "nt" else "")
    tools = sorted(Path(sdk, "build-tools").glob("*")) if sdk and Path(sdk, "build-tools").is_dir() else []
    aapt2 = [t / ("aapt2.exe" if os.name == "nt" else "aapt2") for t in tools]
    aapt2 = [a for a in aapt2 if a.is_file()]
    if not aapt2:
        return None
    tree = subprocess.run([str(aapt2[-1]), "dump", "xmltree", "--file", "AndroidManifest.xml", str(apk)],
                          capture_output=True, text=True).stdout
    found = re.findall(r'android:name\(0x01010003\)="(com\.ownyourtv\.launcher\.BUILD_\w+)"[^\n]*\n[^\n]*'
                       r'android:value\(0x01010024\)="([^"]*)"', tree)
    return {name: [value for n, value in found if n == name] for name in (BUILD_SDK, BUILD_COMMIT)}


# --- The configuration cache: three starts of one project, run beside the other classes' starts. ----------------

_CACHED = {}


def _run_cached(java, folder):
    """Store, reuse, and a changed tree: [(exit, output)] of the three starts."""
    template = folder / "cached"
    template.mkdir(parents=True)
    if shutil.which("git") is not None:
        git(template, "init", "-q")
    write(template / ".gitignore", ".gradle/\nbuild/\n")
    project = template / "launcher"
    write(project / "app" / "src" / "main" / "Main.java", "class Main {}\n")
    write(project / "settings.gradle", "rootProject.name = 'sdk-stamp-cache'\ninclude 'app'\n")
    write(project / "build.gradle", "")
    write(project / "app" / "build.gradle", CACHED)
    write(project / "sdk-version.txt", "0.3.1\n")
    if shutil.which("git") is not None:
        git(template, "add", "-A")
        git(template, "commit", "-q", "-m", "cached")
    args = ["--configuration-cache", "-PstampScript=" + str(SCRIPT), ":app:stamp"]
    runs = [start(project, args, java, held=False), start(project, args, java, held=False)]
    write(project / "app" / "src" / "main" / "New.java", "class New {}\n")
    runs.append(start(project, args, java, held=False))
    _CACHED["head"] = head_of(template) if shutil.which("git") is not None else None
    return runs


def _prepare_settings(cls, java):
    """What SdkSettingsTest reads: the output of one real start of launcher/settings.gradle per setting it shows
    working end to end (every other case is its decision, oytv-sdk-settings.gradle, called in the stamp's start)."""
    cls.tmp = tempfile.mkdtemp(prefix="sdk-settings-")
    unittest.addModuleCleanup(shutil.rmtree, cls.tmp, True)
    folder = Path(cls.tmp)
    cls.repo = folder / "a repo folder"
    (cls.repo / "com" / "ownyourtv").mkdir(parents=True)
    write(folder / "probe.gradle", SETTINGS_PROBE)
    settings = {
        "default": [],
        "a folder path": ["-PoytvSdkRepo=" + str(cls.repo)],
        "a file address": ["-PoytvSdkRepo=" + cls.repo.as_uri()],
        "empty": ["-PoytvSdkRepo="],
        "the SDK's folder": ["-PoytvSdkDir=sdk"],
        "the SDK's folder and a good repository folder": ["-PoytvSdkDir=sdk", "-PoytvSdkRepo=" + str(cls.repo)],
    }
    jobs = {}
    for name in settings:
        project = folder / re.sub(r"\W+", "-", name) / "launcher"
        for module in ("app", "update", "setup"):
            (project / module).mkdir(parents=True)
        # A folder that looks like a module of the SDK: the setting is refused all the same.
        write(project / "sdk" / "build.gradle", "// a module\n")
        shutil.copy(SETTINGS, project / "settings.gradle")
        shutil.copy(PLACE, project / PLACE.name)
        write(project / "build.gradle", "")
        jobs[name] = project
    cls.out = {}
    with concurrent.futures.ThreadPoolExecutor(max_workers=len(settings)) as pool:
        futures = {name: pool.submit(start, jobs[name], args + ["-I", str(folder / "probe.gradle"), "help"], java)
                   for name, args in settings.items()}
        for name, future in futures.items():
            cls.out[name] = future.result()
    cls.jobs = jobs
    return cls


_PREPARED = {}


def setUpModule():
    """Every Gradle start of this file at once (the stamp's, the settings', the configuration cache's), in the
    background: one wave of starts costs less than one per class."""
    java = java_home()
    if java is None or not gradle_distribution_present():
        return
    folder = Path(tempfile.mkdtemp(prefix="sdk-stamp-cache-"))
    unittest.addModuleCleanup(shutil.rmtree, str(folder), True)
    pool = concurrent.futures.ThreadPoolExecutor(max_workers=3)
    _CACHED["future"] = pool.submit(_run_cached, java, folder)
    _PREPARED["stamp"] = pool.submit(_prepare_stamp, types.SimpleNamespace(), java)
    _PREPARED["settings"] = pool.submit(_prepare_settings, types.SimpleNamespace(), java)
    pool.shutdown(wait=False)


def _take(cls, name):
    """A test class's prepared values, once its starts are done; skipped where nothing could be started."""
    if name not in _PREPARED:
        if java_home() is None:
            raise unittest.SkipTest("no JDK (JAVA_HOME, or Android Studio's jbr) to run Gradle with")
        raise unittest.SkipTest("the wrapper's Gradle distribution is not on this machine; the start is offline")
    for key, value in vars(_PREPARED[name].result()).items():
        setattr(cls, key, value)


def _prepare_stamp(cls, java):
    """What SdkStampTest reads: its cases, and the results of its Gradle starts."""
    cls.tmp = tempfile.mkdtemp(prefix="sdk-stamp-")
    unittest.addModuleCleanup(shutil.rmtree, cls.tmp, True)
    folder = Path(cls.tmp)
    cls.has_git = shutil.which("git") is not None

    cases = {
        # BUILD_SDK.
        "published, checked": stamp_case(git_answers=answers()),
        "lenient": stamp_case(verification=dict(GOOD, mode="LENIENT"), git_answers=answers()),
        "off": stamp_case(verification=dict(GOOD, mode="OFF"), git_answers=answers()),
        "no fingerprint file": stamp_case(verification=dict(GOOD, file=False), git_answers=answers()),
        "asked to write fingerprints": stamp_case(verification=dict(GOOD, write=["sha256"]),
                                                  git_answers=answers()),
        "asked to write keys and fingerprints": stamp_case(verification=dict(GOOD, write=["pgp", "sha256"]),
                                                           git_answers=answers()),
        "asked to export keys": stamp_case(verification=dict(GOOD, exportKeys=True), git_answers=answers()),
        "another version": stamp_case(version="0.2.0-rc1", git_answers=answers()),
        # BUILD_COMMIT, from git's answers.
        "git cannot run": stamp_case(git_answers=None),
        "not a repository": stamp_case(git_answers=answers(prefix=[128, "fatal: not a git repository\n"])),
        "the repository's root": stamp_case(git_answers=answers(prefix=[0, "\n"])),
        "a copy under work/": stamp_case(git_answers=answers(prefix=[0, "work/copy/launcher/\n"])),
        "another folder named launcher": stamp_case(git_answers=answers(prefix=[0, "x/launcher/\n"])),
        "no commit yet": stamp_case(git_answers=answers(head=[128, ""])),
        "a head that is not a commit id": stamp_case(git_answers=answers(head=[0, "HEAD\n"])),
        "clean": stamp_case(git_answers=answers()),
        "clean, Windows line ends": stamp_case(git_answers=answers(prefix=[0, "launcher/\r\n"],
                                                                   head=[0, SHA + "\r\n"])),
        "a changed file": stamp_case(git_answers=answers(status=[0, " M launcher/app/build.gradle\n"])),
        "an untracked file": stamp_case(git_answers=answers(status=[0, "?? notes.txt\n"])),
        "status cannot answer": stamp_case(git_answers=answers(status=[128, ""])),
        "an ignored file under a source folder": stamp_case(
            git_answers=answers(ignored=[0, "app/src/main/assets/work/\n"])),
        "ls-files cannot answer": stamp_case(git_answers=answers(ignored=[128, ""])),
        "no source folders": stamp_case(git_answers=answers(ignored=[0, "app/src/x\n"]), folders=[]),
        "assume-unchanged": stamp_case(git_answers=answers(flags=[0, "H a\nh launcher/app/build.gradle\n"])),
        "skip-worktree": stamp_case(git_answers=answers(flags=[0, "S launcher/app/build.gradle\nH a\n"])),
        "flags cannot answer": stamp_case(git_answers=answers(flags=[128, ""])),
        "a task left out": stamp_case(git_answers=answers(), excluded=[":app:processReleaseMainManifest"]),
        "a task left out of a changed tree": stamp_case(git_answers=answers(status=[0, "?? notes.txt\n"]),
                                                        excluded=["lint"]),
        "a task left out, no git": stamp_case(git_answers=None, excluded=["lint"]),
    }
    if cls.has_git:
        repos = folder / "repos"
        clean = a_repository(repos / "clean")
        changed = a_repository(repos / "changed")
        write(changed / "launcher" / "app" / "src" / "main" / "Main.java", "class Main { int x; }\n")
        untracked = a_repository(repos / "untracked")
        write(untracked / "notes.txt", "a note\n")
        hidden = a_repository(repos / "ignored")
        write(hidden / "launcher" / "app" / "src" / "main" / "assets" / "work" / "x.txt", "hidden\n")
        elsewhere = a_repository(repos / "ignored-elsewhere")
        write(elsewhere / "work" / "notes.txt", "mine\n")
        write(elsewhere / "launcher" / "build" / "out.txt", "built\n")
        assumed = a_repository(repos / "assumed")
        git(assumed, "update-index", "--assume-unchanged", "launcher/app/src/main/Main.java")
        write(assumed / "launcher" / "app" / "src" / "main" / "Main.java", "class Main { int y; }\n")
        skipped = a_repository(repos / "skipped")
        git(skipped, "update-index", "--skip-worktree", "launcher/app/src/main/Main.java")
        write(skipped / "launcher" / "app" / "src" / "main" / "Main.java", "class Main { int z; }\n")
        # A changed tree whose commit git is told to read as another commit that holds the change (a
        # replacement object): git status sees nothing unless asked with --no-replace-objects, and HEAD still
        # names the first commit.
        replaced = a_repository(repos / "replaced")
        write(replaced / "launcher" / "app" / "src" / "main" / "Main.java", "class Main { int r; }\n")
        git(replaced, "add", "-A")
        other = git_out(replaced, "commit-tree", git_out(replaced, "write-tree"), "-p", "HEAD", "-m", "other")
        git(replaced, "replace", head_of(replaced), other)
        # A copy of the tree inside another repository's ignored work/ folder, as work/boxpass once was.
        host = a_repository(repos / "host")
        shutil.copytree(clean / "launcher", host / "work" / "copy" / "launcher")
        rooted = repos / "rooted" / "launcher"       # the repository's root is itself a folder named launcher
        rooted.mkdir(parents=True)
        git(rooted, "init", "-q")
        write(rooted / "settings.gradle", "// a launcher\n")
        git(rooted, "add", "-A")
        git(rooted, "commit", "-q", "-m", "one")
        empty = repos / "empty"
        empty.mkdir()
        git(empty, "init", "-q")
        (empty / "launcher").mkdir()
        nowhere = folder / "nowhere" / "launcher"
        nowhere.mkdir(parents=True)
        cls.heads = {name: head_of(path) for name, path in (
            ("clean", clean), ("changed", changed), ("untracked", untracked), ("ignored", hidden),
            ("ignored-elsewhere", elsewhere), ("assumed", assumed),
            ("skipped", skipped), ("replaced", replaced))}
        cls.replaced_status = git_out(replaced, "status", "--porcelain")
        for name, path, folders in (
                ("clean", clean, FOLDERS), ("changed", changed, FOLDERS), ("untracked", untracked, FOLDERS),
                ("ignored", hidden, FOLDERS), ("ignored-elsewhere", elsewhere, FOLDERS), ("assumed", assumed, FOLDERS),
                ("skipped", skipped, FOLDERS), ("replaced", replaced, FOLDERS)):
            cases["#real " + name] = stamp_case(real_git=path / "launcher", folders=folders)
        cases["#real copy under work/"] = stamp_case(real_git=host / "work" / "copy" / "launcher")
        cases["#real repository named launcher"] = stamp_case(real_git=rooted)
        cases["#real no commit"] = stamp_case(real_git=empty / "launcher")
        cases["#real no repository"] = stamp_case(real_git=nowhere)
    # A git that does not return: once at the first question, once after it named the commit.
    hanging = folder / "hanging_git.py"
    hanging.write_text(HANGING_GIT, encoding="utf-8")
    python = getattr(sys, "_base_executable", None) or sys.executable   # not a venv's launcher: its child
    for mode in ("at-once", "after-head"):                               # would outlive the stand-in's end
        cases["#hang " + mode] = dict(stamp_case(real_git=folder), command=[python, str(hanging), mode],
                                      seconds=1)
    cls.cases = cases
    inputs = {"cases": cases, "still": STILL, "taken": TAKEN, "versions": [
        "0.1.0", "0.1.0\n", " 1.0.0 \r\n", "0.2.0-rc1", "test-136", "", "\n", "V1.0.0", "1.0.0 2.0.0",
        "0.1.0\n0.2.0", "../0.1.0", "a" * 65],
        "packaged": {name: {"sdk": RUN_SDK, "commit": RUN_COMMIT, "found": {"app-release.apk": found}}
                     for name, found in PACKAGED.items()}}
    cls.files = packaged_files(folder / "packaged")
    inputs["files"] = cls.files
    cls.place_base = folder / "place" / "launcher"
    write(cls.place_base / "sdk" / "build.gradle", "// a module\n")
    cls.place_repo = folder / "place" / "a repo folder"
    (cls.place_repo / "com" / "ownyourtv").mkdir(parents=True)
    missing = str(folder / "place" / "no-such-folder")
    inputs["places"] = {
        "nothing named": {"dir": None, "repo": None},
        "a folder path": {"dir": None, "repo": str(cls.place_repo)},
        "a folder path with forward slashes": {"dir": None, "repo": cls.place_repo.as_posix()},
        "a relative folder path": {"dir": None, "repo": "../a repo folder"},
        "a file address": {"dir": None, "repo": cls.place_repo.as_uri()},
        "an https address": {"dir": None, "repo": "https://files.example.com/sdk/"},
        "empty": {"dir": None, "repo": ""},
        "blank": {"dir": None, "repo": "  "},
        "a missing folder": {"dir": None, "repo": missing},
        "an http address": {"dir": None, "repo": "http://files.example.com/sdk/"},
        "the SDK's folder": {"dir": "sdk", "repo": None},
        "the SDK's folder and a good repository folder": {"dir": "sdk", "repo": str(cls.place_repo)},
        "the SDK's folder and a missing repository folder": {"dir": "sdk", "repo": missing},
        "the SDK's folder and an http address": {"dir": "sdk", "repo": "http://files.example.com/sdk/"},
        "a folder that is no module": {"dir": "notsdk", "repo": None},
        "an empty SDK folder setting": {"dir": "", "repo": None},
        "an empty SDK folder setting and a good folder": {"dir": "", "repo": str(cls.place_repo)},
    }
    cls.standin = a_standin_repository(folder / "standin-repo")
    pins = {"good": folder / "pin-good.xml", "wrong": folder / "pin-wrong.xml",
            "withDependency": folder / "pin-dep.xml", "jarToCompile": folder / "pin-779.xml",
            "jarToRun": folder / "pin-7710.xml", "none": folder / "no-pin-file.xml"}
    for name, version in (("good", "7.7.7"), ("withDependency", "7.7.8"), ("jarToCompile", "7.7.9"),
                          ("jarToRun", "7.7.10")):
        a_metadata(pins[name], version, cls.standin[version])
    a_metadata(pins["wrong"], "7.7.7", "c" * 64)
    inputs["pins"] = {k: str(v) for k, v in pins.items()}
    for name, value in inputs.items():
        (folder / (name + ".json")).write_text(json.dumps(value), encoding="utf-8")
    cls.standin_address = (folder / "standin-repo").as_uri()

    # The project the entry is called in: launcher/ of a committed repository, with a version file and a
    # fingerprint file, as ours. Each start gets its own copy (Gradle writes into it); the copies are made
    # before the first start, so every one is the same committed tree.
    cls.here_version = "0.3.1"
    template = folder / "here-template"
    template.mkdir()
    if cls.has_git:
        git(template, "init", "-q")
    write(template / ".gitignore", ".gradle/\nbuild/\nwork/\n")
    project = template / "launcher"
    write(project / "app" / "src" / "main" / "Main.java", "class Main {}\n")
    write(project / "settings.gradle", "rootProject.name = 'sdk-stamp-test'\ninclude 'app'\n")
    write(project / "build.gradle", "")
    write(project / "app" / "build.gradle", HARNESS)
    write(project / "sdk-version.txt", cls.here_version + "\n")
    write(project / "gradle" / "verification-metadata.xml",
          (LAUNCHER / "gradle" / "verification-metadata.xml").read_text(encoding="utf-8"))
    if cls.has_git:
        git(template, "add", "-A")
        git(template, "commit", "-q", "-m", "here")
        cls.here_head = head_of(template)
    common = ["-PstampScript=" + str(SCRIPT), "-PplaceScript=" + str(PLACE), "-PplaceBase=" + str(cls.place_base),
              "-PourVersion=" + OUR_VERSION, "-PstandinRepo=" + cls.standin_address,
              "-PourMetadata=" + str(LAUNCHER / "gradle" / "verification-metadata.xml")]
    common += ["-P%s=%s" % (name, folder / (name + ".json")) for name in inputs]
    starts = {
        "default": [],
        "off": ["--dependency-verification=off"],
        "lenient as a Gradle property": ["-Dorg.gradle.dependency.verification=lenient"],
        "writing fingerprints": ["--write-verification-metadata", "sha256"],
        "exporting keys": ["--export-keys"],
        # Three readings in one start, each seen by its own line: the label, and the commit's two reasons.
        "no fingerprint file, an ignored file under app/src, a task left out": ["-x", "tasks"],
    }
    jobs = {}
    for name in starts:
        copy = folder / ("here-" + re.sub(r"\W+", "-", name))
        shutil.copytree(template, copy)
        if name.startswith("no fingerprint file"):
            (copy / "launcher" / "gradle" / "verification-metadata.xml").unlink()
            write(copy / "launcher" / "app" / "src" / "main" / "assets" / "work" / "x.txt", "hidden\n")
        jobs[name] = copy / "launcher"
    cls.starts = {}
    with concurrent.futures.ThreadPoolExecutor(max_workers=len(starts)) as pool:
        futures = {}
        for name, args in starts.items():
            results = folder / ("results-" + re.sub(r"\W+", "-", name) + ".json")
            more = common if name == "default" else common + ["-PhereOnly=true"]
            futures[name] = (results, pool.submit(start, jobs[name], args + more + [
                "-Presults=" + str(results), "help"], java))
        for name, (results, future) in futures.items():
            status, output = future.result()
            if status != 0 or not results.is_file():
                raise AssertionError("the Gradle start '%s' failed:\n%s" % (name, output))
            cls.starts[name] = json.loads(results.read_text(encoding="utf-8"))
    cls.results = cls.starts["default"]
    return cls


class SdkStampTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        _take(cls, "stamp")

    def stamp(self, name):
        result = self.results[name]
        self.assertIsNone(result["stopped"], "%s: %s" % (name, result))
        return result

    # BUILD_SDK.

    def test_the_published_file_really_checked_is_published(self):
        self.assertEqual("published:0.1.0", self.stamp("published, checked")["sdk"])
        self.assertEqual("published:0.2.0-rc1", self.stamp("another version")["sdk"])

    def test_each_way_a_changed_file_gets_through_is_unverified(self):
        for name in ("lenient", "off", "no fingerprint file", "asked to write fingerprints",
                     "asked to write keys and fingerprints", "asked to export keys"):
            with self.subTest(case=name):
                self.assertEqual("unverified:0.1.0", self.stamp(name)["sdk"])

    # BUILD_COMMIT, from git's answers.

    def test_no_git_no_repository_or_not_this_tree_s_own_is_none(self):
        for name in ("git cannot run", "not a repository", "the repository's root", "a copy under work/",
                     "another folder named launcher", "no commit yet", "a head that is not a commit id",
                     "a task left out, no git"):
            with self.subTest(case=name):
                self.assertEqual("commit:none", self.stamp(name)["commit"])

    def test_a_clean_tree_is_its_commit(self):
        self.assertEqual("commit:" + SHA, self.stamp("clean")["commit"])
        self.assertEqual("commit:" + SHA, self.stamp("clean, Windows line ends")["commit"])
        self.assertEqual("commit:" + SHA, self.stamp("no source folders")["commit"])

    def test_anything_else_in_the_tree_is_changes(self):
        for name in ("a changed file", "an untracked file", "status cannot answer",
                     "an ignored file under a source folder", "ls-files cannot answer", "assume-unchanged",
                     "skip-worktree", "flags cannot answer", "a task left out", "a task left out of a changed tree"):
            with self.subTest(case=name):
                self.assertEqual("commit:" + SHA + "+changes", self.stamp(name)["commit"])

    def test_a_task_left_out_is_named(self):
        self.assertEqual(["(tasks left out with -x: :app:processReleaseMainManifest)"],
                         self.stamp("a task left out")["changes"])
        self.assertEqual(["?? notes.txt", "(tasks left out with -x: lint)"],
                         self.stamp("a task left out of a changed tree")["changes"])

    def test_git_is_asked_in_launcher_for_its_place_first_and_only_then_for_the_rest(self):
        self.assertEqual(["rev-parse --show-prefix"], self.stamp("a copy under work/")["calls"])
        self.assertEqual(["rev-parse --show-prefix"], self.stamp("git cannot run")["calls"])
        calls = self.stamp("clean")["calls"]
        self.assertEqual(["rev-parse --show-prefix", "rev-parse --verify -q HEAD",
                          "status --porcelain --untracked-files=all",
                          "ls-files --others --ignored --exclude-standard --directory -- " + " ".join(FOLDERS),
                          "ls-files -v"], calls)
        self.assertNotIn("--ignored", " ".join(self.stamp("no source folders")["calls"]))

    def test_the_stamp_never_stops_the_build(self):
        for name in self.cases:
            with self.subTest(case=name):
                self.assertIsNone(self.results[name]["stopped"], self.results[name])

    def test_the_stamp_names_what_git_sees_besides_the_commit(self):
        self.assertEqual([], self.stamp("clean")["changes"])
        self.assertEqual([" M launcher/app/build.gradle"], self.stamp("a changed file")["changes"])
        self.assertEqual(["!! app/src/main/assets/work/"],
                         self.stamp("an ignored file under a source folder")["changes"])
        self.assertEqual(["h launcher/app/build.gradle"], self.stamp("assume-unchanged")["changes"])

    # BUILD_COMMIT, with git run for real.

    def real(self, name):
        if not self.has_git:
            self.skipTest("git is not on the PATH")
        return self.stamp("#real " + name)["commit"]

    def test_real_git_a_clean_tree_is_its_commit(self):
        if not self.has_git:
            self.skipTest("git is not on the PATH")
        self.assertEqual("commit:" + self.heads["clean"], self.real("clean"))
        # Ignored files outside the source folders (notes in work/, build output) change nothing.
        self.assertEqual("commit:" + self.heads["ignored-elsewhere"], self.real("ignored-elsewhere"))

    def test_real_git_changes_are_seen(self):
        if not self.has_git:
            self.skipTest("git is not on the PATH")
        for name in ("changed", "untracked", "ignored", "assumed", "skipped", "replaced"):
            with self.subTest(case=name):
                self.assertEqual("commit:" + self.heads[name] + "+changes", self.real(name))

    def test_a_replacement_object_hides_a_change_from_plain_git_status(self):
        # What the case above stands on: without --no-replace-objects git says the tree is the commit.
        if not self.has_git:
            self.skipTest("git is not on the PATH")
        self.assertEqual("", self.replaced_status)

    def test_real_git_a_tree_that_is_not_its_repository_s_launcher_is_none(self):
        for name in ("copy under work/", "repository named launcher", "no commit", "no repository"):
            with self.subTest(case=name):
                self.assertEqual("commit:none", self.real(name))

    # git that does not return.

    def test_a_git_that_hangs_is_given_up_on(self):
        at_once = self.stamp("#hang at-once")
        self.assertEqual("commit:none", at_once["commit"])
        self.assertLess(at_once["millis"], 10000)
        after = self.stamp("#hang after-head")
        self.assertEqual("commit:" + SHA + "+changes", after["commit"])
        self.assertLess(after["millis"], 15000)       # three questions of one second each, not three of 120

    # The version file.

    def test_the_version_file_holds_one_version(self):
        versions = self.results["#versions"]
        for text, version in (("0.1.0", "0.1.0"), ("0.1.0\n", "0.1.0"), (" 1.0.0 \r\n", "1.0.0"),
                              ("0.2.0-rc1", "0.2.0-rc1"), ("test-136", "test-136")):
            with self.subTest(text=text):
                self.assertEqual({"version": version}, versions[text])
        for text in ("", "\n", "V1.0.0", "1.0.0 2.0.0", "0.1.0\n0.2.0", "../0.1.0", "a" * 65):
            with self.subTest(text=text):
                self.assertIn("launcher/sdk-version.txt must hold one SDK version", versions[text]["stopped"])
        self.assertIn("launcher/sdk-version.txt does not exist", versions["#null"]["stopped"])

    # The build's own entry, called for real.

    def test_the_entry_reads_the_version_file_and_the_checks_of_a_real_start(self):
        here = self.starts["default"]["#here"]
        self.assertNotIn("source", here)
        self.assertEqual(self.here_version, here["version"])
        self.assertEqual("com.ownyourtv:sdk:" + self.here_version, here["module"])
        self.assertEqual("published:" + self.here_version, here["sdk"])
        self.assertEqual(["app/src"], here["folders"])
        self.assertEqual([], here["excluded"])

    def test_the_entry_sees_each_of_gradle_s_switches(self):
        for name in ("off", "lenient as a Gradle property", "writing fingerprints", "exporting keys",
                     "no fingerprint file, an ignored file under app/src, a task left out"):
            with self.subTest(start=name):
                here = self.starts[name]["#here"]
                self.assertEqual("unverified:" + self.here_version, here.get("sdk"), here)

    def test_the_entry_runs_git_in_launcher(self):
        if not self.has_git:
            self.skipTest("git is not on the PATH")
        self.assertEqual("commit:" + self.here_head, self.starts["default"]["#here"]["commit"])

    def test_the_entry_hands_its_source_folders_to_the_stamp_and_sees_a_task_left_out(self):
        if not self.has_git:
            self.skipTest("git is not on the PATH")
        start = self.starts["no fingerprint file, an ignored file under app/src, a task left out"]
        self.assertEqual("commit:" + self.here_head + "+changes", start["#here"]["commit"])
        self.assertEqual(["tasks"], start["#here"]["excluded"])
        for line in ("!! app/src/main/assets/work/", "(tasks left out with -x: tasks)"):
            self.assertIn(line, start["#changes"])

    # The stamp asked again once the file is packaged, and the stamps read back out of it.

    def test_the_second_reading_is_the_same_reading(self):
        if not self.has_git:
            self.skipTest("git is not on the PATH")
        for name in ("default", "no fingerprint file, an ignored file under app/src, a task left out"):
            with self.subTest(start=name):
                self.assertEqual(self.starts[name]["#here"]["commit"], self.starts[name]["#again"])

    def test_a_tree_that_did_not_change_passes(self):
        still = self.results["#still"]
        for name in ("the same", "the same, with changes before and after", "no git both times"):
            with self.subTest(case=name):
                self.assertIsNone(still[name])

    def test_a_tree_that_changed_says_what_git_says(self):
        still = self.results["#still"]
        message = still["changed during the build"]
        self.assertIn("the tree changed while this build ran: the manifest says commit:%s, and git now says "
                      "commit:%s+changes" % (SHA, SHA), message)
        self.assertIn("M launcher/app/src/main/X.java", message)
        self.assertIn("?? notes.txt", message)
        self.assertIn("git now says commit:" + "1" * 40, still["committed during the build"])

    def test_the_packaged_file_must_hold_this_run_s_stamps_once(self):
        packaged = self.results["#packaged"]
        self.assertIsNone(packaged["both, once, this run's"])
        for name, words in (("an earlier clean stamp", "app-release.apk says %s commit:%s, and this build is %s"
                             % (BUILD_COMMIT, "1" * 40, RUN_COMMIT)),
                            ("another SDK label", "app-release.apk says %s unverified:0.1.0, and this build is %s"
                             % (BUILD_SDK, RUN_SDK)),
                            ("no commit stamp", "app-release.apk holds 0 lines " + BUILD_COMMIT),
                            ("the commit stamp twice", "app-release.apk holds 2 lines " + BUILD_COMMIT),
                            ("unreadable", "the stamps of app-release.apk cannot be read (IllegalArgumentException")):
            with self.subTest(case=name):
                self.assertIn(words, packaged[name])

    def test_the_reader_reads_binary_xml_and_a_bundle_s_protocol_buffers(self):
        files = self.results["#files"]
        both = {BUILD_SDK: [RUN_SDK], BUILD_COMMIT: [RUN_COMMIT]}
        for name in ("an APK, UTF-8", "an APK, UTF-16", "a bundle"):
            with self.subTest(file=name):
                self.assertEqual(both, files[name])
        self.assertEqual([RUN_COMMIT, RUN_COMMIT], files["an APK with the commit twice"][BUILD_COMMIT])
        self.assertEqual([], files["an APK with no commit stamp"][BUILD_COMMIT])
        self.assertEqual([], files["a bundle with no commit stamp"][BUILD_COMMIT])
        self.assertEqual(["<type 0x10>"], files["an APK with a number for a stamp"][BUILD_SDK])
        self.assertEqual({BUILD_SDK: [], BUILD_COMMIT: []}, files["an APK with a stamp outside Android's namespace"])
        for name in ("an APK with a cut-off manifest", "a bundle with a cut-off manifest"):
            with self.subTest(file=name):
                self.assertIn("error", files[name])
        self.assertEqual({"error": "no manifest in it"}, files["an APK with no manifest"])

    def test_the_reader_reads_a_real_apk_as_aapt2_does(self):
        if "the APK last built here" not in self.files:
            self.skipTest("no APK has been built in launcher/app/build on this PC")
        expected = aapt2_stamps(self.files["the APK last built here"])
        if expected is None:
            self.skipTest("no aapt2 (the Android SDK's build tools) on this PC")
        read = self.results["#files"]["the APK last built here"]
        self.assertEqual(expected, read)
        self.assertEqual(1, len(read[BUILD_SDK]))
        self.assertEqual(1, len(read[BUILD_COMMIT]))

    # What a build from the file resolved.

    def test_the_published_file_is_taken(self):
        self.assertIsNone(self.results["#taken"]["the published file"])

    def test_anything_else_is_refused_with_what_it_is(self):
        taken = self.results["#taken"]
        for name, words in (("a project", "takes com.ownyourtv:sdk:6.6.6 from project :standin, not the published"),
                            ("another version", "takes com.ownyourtv:sdk:0.2.0"),
                            ("two of them", "holds 2 components of com.ownyourtv"),
                            ("a dependency of its own", "brings 1 dependencies of its own"),
                            ("two variants", "2 variants of com.ownyourtv:sdk:0.1.0"),
                            ("a wrong hash", "releaseRuntimeClasspath gets sdk-0.1.0.aar with the SHA-256 " + "b" * 64
                             + ", and gradle/verification-metadata.xml pins " + PIN),
                            ("no pin", "pins no .aar of com.ownyourtv:sdk:0.1.0"),
                            ("two files to run", "releaseRuntimeClasspath gets 2 files from com.ownyourtv"),
                            ("no file to compile against", "releaseCompileClasspath gets 0 files from com.ownyourtv"),
                            ("a jar to compile against", "releaseCompileClasspath gets sdk-0.1.0-api.jar with the "
                                                         "SHA-256 " + "d" * 64),
                            ("a jar to run", "releaseRuntimeClasspath gets sdk-0.1.0-api.jar with the SHA-256 "
                             + "d" * 64),
                            ("none in one graph", "releaseRuntimeClasspath holds no com.ownyourtv:sdk")):
            with self.subTest(case=name):
                self.assertIsNotNone(taken[name])
                self.assertIn(words, taken[name])
                self.assertIn("this build is to take the published file " + WANTED, taken[name])

    def test_an_sdk_that_cannot_be_fetched_is_named_with_the_way_on(self):
        message = self.results["#taken"]["not fetched"]
        self.assertEqual("the ad SDK %s could not be fetched from %s: UnknownHostException: sdk.example. Name "
                         "-PoytvSdkRepo=<folder or address> for a place that holds the SDK's published files."
                         % (WANTED, ADDRESS), message)

    def test_the_pin_is_read_from_the_fingerprint_file(self):
        pinned = self.results["#pinned"]
        metadata = (LAUNCHER / "gradle" / "verification-metadata.xml").read_text(encoding="utf-8")
        self.assertIn('<artifact name="sdk-%s.aar">\n            <sha256 value="%s"' % (OUR_VERSION, pinned["ours"]),
                      metadata)
        self.assertRegex(pinned["ours"], r"^[0-9a-f]{64}$")
        self.assertIsNone(pinned["other"])
        self.assertIsNone(pinned["none"])

    def test_a_real_resolution_from_a_folder_repository(self):
        resolved = self.results["#resolved"]
        self.assertIsNone(resolved["good"])
        self.assertIn("gets sdk-7.7.7.aar with the SHA-256 %s, and gradle/verification-metadata.xml pins %s"
                      % (self.standin["7.7.7"], "c" * 64), resolved["wrong pin"])
        self.assertIn("takes com.ownyourtv:sdk:7.7.7", resolved["another version wanted"])
        self.assertIn("pins no .aar of com.ownyourtv:sdk:7.7.7", resolved["no fingerprint file"])
        self.assertIn("com.ownyourtv:sdk:7.7.8 brings 1 dependencies of its own", resolved["a dependency of its own"])
        self.assertIn("the ad SDK com.ownyourtv:sdk:7.7.6 could not be fetched from " + self.standin_address,
                      resolved["not in the repository"])

    def test_a_real_resolution_with_a_jar_on_one_classpath(self):
        # A description that names a JAR to compile against and the pinned .aar to run (and the other way round):
        # each classpath is held to the pin by itself.
        resolved = self.results["#resolved"]
        self.assertIn("jarToCompileCompile gets sdk-7.7.9-api.jar with the SHA-256",
                      resolved["a jar to compile against"])
        self.assertNotIn("jarToCompileRuntime", resolved["a jar to compile against"])
        self.assertIn("jarToRunRuntime gets sdk-7.7.10-run.jar with the SHA-256", resolved["a jar to run"])
        self.assertNotIn("jarToRunCompile", resolved["a jar to run"])


class SdkConfigurationCacheTest(unittest.TestCase):
    """With Gradle's configuration cache: the stamp's git is an input, so a stored configuration is reused while the
    tree is the same and not once it changed."""

    @classmethod
    def setUpClass(cls):
        if "future" not in _CACHED:
            raise unittest.SkipTest("no JDK or no Gradle distribution on this machine")
        cls.runs = _CACHED["future"].result()

    def test_stored_reused_and_not_reused_after_a_change(self):
        stamps = []
        for status, output in self.runs:
            self.assertEqual(0, status, output)
            stamps.append(re.search(r"^OYTV-STAMP (\S+)$", output, re.M).group(1))
        self.assertIn("Configuration cache entry stored", self.runs[0][1])
        self.assertIn("Configuration cache entry reused", self.runs[1][1])
        self.assertNotIn("Configuration cache entry reused", self.runs[2][1])
        if _CACHED["head"] is None:
            self.skipTest("git is not on the PATH")
        self.assertEqual(["commit:" + _CACHED["head"]] * 2 + ["commit:" + _CACHED["head"] + "+changes"], stamps)


class SdkSettingsTest(unittest.TestCase):
    """launcher/settings.gradle, started for real in a temporary project for each way the SDK is named."""

    @classmethod
    def setUpClass(cls):
        _take(cls, "settings")
        stamp = _PREPARED["stamp"].result()
        cls.places, cls.place_base, cls.place_repo = stamp.results["#places"], stamp.place_base, stamp.place_repo

    def built(self, name):
        status, output = self.out[name]
        self.assertEqual(0, status, output)
        repos = dict(re.findall(r"^OYTV-REPO (\S+) (.*)$", output, re.M))
        projects = dict(re.findall(r"^OYTV-PROJECT (\S+) (.*)$", output, re.M))
        return repos, projects

    def stopped(self, name, *words):
        status, output = self.out[name]
        self.assertNotEqual(0, status, output)
        for word in words:
            self.assertIn(word, output)

    # The real starts.

    def test_the_sdk_comes_from_our_address_by_default_beside_google_and_maven_central(self):
        repos, projects = self.built("default")
        self.assertEqual(["Google", "MavenRepo", "OwnYourTvSdk"], sorted(repos))
        self.assertEqual(ADDRESS, repos["OwnYourTvSdk"].strip())
        self.assertEqual([":", ":app", ":setup", ":update"], sorted(projects))

    def test_the_setting_names_another_place_for_the_same_files(self):
        for name in ("a folder path", "a file address"):
            with self.subTest(setting=name):
                repos, _ = self.built(name)
                self.assertEqual(place(self.repo.resolve().as_uri()), place(repos["OwnYourTvSdk"]))

    def test_an_empty_place_stops_the_build(self):
        self.stopped("empty", "-PoytvSdkRepo is empty")

    def test_the_sdk_s_folder_setting_stops_the_build(self):
        for name in ("the SDK's folder", "the SDK's folder and a good repository folder"):
            with self.subTest(settings=name):
                self.stopped(name, NO_SDK_DIR)

    # The decision (oytv-sdk-settings.gradle) for every case, called in the stamp's start.

    def decided(self, name):
        result = self.places[name]
        self.assertIsNone(result["stopped"], "%s: %s" % (name, result))
        return result

    def refused(self, name, *words):
        result = self.places[name]
        self.assertIsNotNone(result["stopped"], "%s: %s" % (name, result))
        for word in words:
            self.assertIn(word, result["stopped"])

    def test_the_decision_names_our_address_unless_told_otherwise(self):
        self.assertEqual({"stopped": None, "address": ADDRESS}, self.decided("nothing named"))
        self.assertEqual("https://files.example.com/sdk/", self.decided("an https address")["address"])
        for name in ("a folder path", "a folder path with forward slashes", "a relative folder path",
                     "a file address"):
            with self.subTest(setting=name):
                self.assertEqual(place(self.place_repo.resolve().as_uri()), place(self.decided(name)["address"]))

    def test_the_decision_refuses_a_place_that_cannot_hold_the_files(self):
        self.refused("empty", "-PoytvSdkRepo is empty")
        self.refused("blank", "-PoytvSdkRepo is empty")
        self.refused("a missing folder", "which is not a folder on this computer")
        self.refused("an http address", "a plain http: address, which Gradle does not fetch from")

    def test_the_decision_refuses_the_sdk_s_folder_setting_whatever_it_names(self):
        for name in ("the SDK's folder", "the SDK's folder and a good repository folder",
                     "the SDK's folder and a missing repository folder", "the SDK's folder and an http address",
                     "a folder that is no module", "an empty SDK folder setting",
                     "an empty SDK folder setting and a good folder"):
            with self.subTest(settings=name):
                self.refused(name, NO_SDK_DIR)


def place(address):
    """An address as one folder: Gradle writes file:/C:/x, Python file:///C:/x."""
    return re.sub(r"^file:/+", "", address.strip()).rstrip("/").lower()


def statements(text):
    """The text with Groovy comments removed, for reading what the build does, not what it says (the // of an
    address stays)."""
    return re.sub(r"(?<!:)//[^\n]*", "", text)


class SdkWiringTest(unittest.TestCase):
    """What the starts cannot show, read from the files."""

    @classmethod
    def setUpClass(cls):
        cls.settings = statements(SETTINGS.read_text(encoding="utf-8"))
        cls.build = statements(BUILD.read_text(encoding="utf-8"))
        cls.script = SCRIPT.read_text(encoding="utf-8")
        cls.code = statements(cls.script)
        cls.manifest = MANIFEST.read_text(encoding="utf-8")

    def part(self, start, end=None):
        begin = self.code.index(start)
        return self.code[begin:self.code.index(end, begin) if end else len(self.code)]

    def test_only_our_group_comes_from_our_repository_and_from_nowhere_else(self):
        block = re.search(r"exclusiveContent \{(.*?)\n        \}", self.settings, re.S)
        self.assertIsNotNone(block, "settings.gradle has no exclusiveContent block")
        self.assertIn("url = oytvSdk.address", block.group(1))
        self.assertEqual(["com.ownyourtv"], re.findall(r"includeGroup '([^']+)'", block.group(1)))
        self.assertNotRegex(block.group(1), r"include(Module|GroupByRegex|ModuleByRegex|VersionByRegex)\b")
        self.assertEqual(1, self.settings.count("exclusiveContent"))


    def test_only_gradle_s_own_description_of_the_sdk_is_read(self):
        block = re.search(r"exclusiveContent \{(.*?)\n        \}", self.settings, re.S).group(1)
        self.assertIn("metadataSources { gradleMetadata() }", block)
        self.assertNotIn("mavenPom", block)

    def test_settings_take_the_decision_with_both_settings_as_given(self):
        self.assertIn("apply from: 'oytv-sdk-settings.gradle'", self.settings)
        self.assertIn("def oytvSdk = oytvSdkPlace([dir: providers.gradleProperty('oytvSdkDir').getOrNull(),",
                      self.settings)
        self.assertIn("repo: providers.gradleProperty('oytvSdkRepo').getOrNull(),", self.settings)
        self.assertIn("file: { String path -> file(path) }, uri: { String address -> uri(address) }])", self.settings)
        place = statements(PLACE.read_text(encoding="utf-8"))
        self.assertIn("String repo = given.repo", place)
        self.assertIn("def OYTV_SDK_ADDRESS = '%s'" % ADDRESS, place)

    def test_no_module_of_the_sdk_is_ever_included(self):
        self.assertNotIn(":sdk", self.settings)
        self.assertNotIn(":sdk", self.build)
        self.assertNotIn("oytvSdk.source", self.build)
        self.assertNotIn("sdk.source", self.code)

    def test_settings_hand_the_address_to_the_message(self):
        self.assertIn("gradle.ext.oytvSdkAddress = oytvSdk.address.toString()", self.settings)
        self.assertIn("gradle.ext.oytvSdkAddress", self.script)

    def test_build_gradle_takes_the_sdk_from_the_stamp_s_entry(self):
        apply = self.build.index("apply from: 'oytv-stamp.gradle'")
        entry = self.build.index("def oytvSdk = oytvSdkHere()")
        self.assertLess(self.build.index("def oytvBuild = oytvWhoseBuildHere()"), apply)
        self.assertLess(apply, entry)
        self.assertLess(entry, self.build.index("\nandroid {"))
        self.assertLess(entry, self.build.index("oytvHoldTheStamp(oytvSdk)\n"))
        self.assertEqual(1, self.build.count("oytvHoldTheStamp("))
        self.assertEqual(["implementation oytvSdk.module"],
                         re.findall(r"^\s*(implementation\b.*(?:sdk|oytvSdk).*)$", self.build, re.M))

    def test_the_two_lines_reach_the_manifest(self):
        self.assertRegex(self.build, r"manifestPlaceholders = \[oytvAllowCleartext:[^\]]*oytvBuildSdk: oytvSdk\.sdk, "
                                     r"oytvBuildCommit: oytvSdk\.commit\]")
        self.assertEqual(1, len(re.findall(r"manifestPlaceholders", self.build)))
        for name, placeholder in (("BUILD_SDK", "oytvBuildSdk"), ("BUILD_COMMIT", "oytvBuildCommit")):
            with self.subTest(line=name):
                self.assertIn('<meta-data android:name="com.ownyourtv.launcher.%s" android:value="${%s}" />'
                              % (name, placeholder), self.manifest)
        self.assertIn("static final String BUILD_SDK = 'com.ownyourtv.launcher.BUILD_SDK'", self.code)
        self.assertIn("static final String BUILD_COMMIT = 'com.ownyourtv.launcher.BUILD_COMMIT'", self.code)

    def test_git_is_run_without_its_lock_replacements_or_a_limitless_wait(self):
        self.assertIn("static final List<String> GIT = ['git', '--no-optional-locks', '--no-replace-objects']",
                      self.code)
        self.assertIn("static final long GIT_SECONDS = 5", self.code)
        run = self.part("static Map runGit(", "static Map gitStamp(")
        self.assertIn("new ProcessBuilder(command + args)", run)
        self.assertIn("if (!process.waitFor(seconds, java.util.concurrent.TimeUnit.SECONDS)) {", run)
        self.assertIn("ext.oytvGitIn = { File folder, List<String> command = OytvStamp.GIT, long seconds = "
                      "OytvStamp.GIT_SECONDS ->", self.code)

    def test_the_entry_asks_git_through_gradle_with_the_source_folders(self):
        here = self.part("ext.oytvSdkHere = ", "ext.oytvSdkPinned")
        for read in ("start.dependencyVerificationMode", "start.writeDependencyVerifications", "start.exportKeys",
                     "start.excludedTaskNames", "'gradle/verification-metadata.xml'", "'sdk-version.txt'"):
            with self.subTest(read=read):
                self.assertIn(read, here)
        self.assertIn("def folders = OytvStamp.SOURCE_FOLDERS.findAll { new File(root, it).isDirectory() }", here)
        self.assertIn("providers.of(OytvGitSource) {", here)
        for parameter in ("it.root.set(root.absolutePath)", "it.folders.set(folders)", "it.command.set(OytvStamp.GIT)",
                          "it.seconds.set(OytvStamp.GIT_SECONDS)"):
            with self.subTest(parameter=parameter):
                self.assertIn(parameter, here)
        self.assertIn("def stamp = OytvStamp.withExcluded(OytvStamp.decode(answer), excluded)", here)
        self.assertIn("static final List<String> SOURCE_FOLDERS = ['app/src', 'update/src', 'setup/src']", self.code)
        source = self.part("abstract class OytvGitSource", "class OytvSdkCheck")
        self.assertIn("OytvStamp.encode(OytvStamp.gitStamp(new File(parameters.root.get()), parameters.folders.get(),",
                      source)

    def test_every_packaging_checks_the_sdk_first(self):
        hold = self.part("ext.oytvHoldTheStamp = ")
        for variable, name in (("apk", "com.android.build.gradle.tasks.PackageAndroidArtifact"),
                               ("bundle", "com.android.build.gradle.internal.tasks.PackageBundleTask")):
            with self.subTest(type=name):
                self.assertIn("def %s = '%s'" % (variable, name), hold[:hold.index("def packaging")])
        self.assertIn("def packaging = [known(apk), known(bundle)].findAll()", hold[:hold.index("def writing")])
        checks = hold[hold.index("configurations.configureEach {"):hold.index("writing.each")]
        self.assertIn("resolutionStrategy.useGlobalDependencySubstitutionRules.set(false)", checks)
        self.assertIn("rootProject.file('gradle/verification-metadata.xml')", checks)
        self.assertIn("def names = [variant + 'CompileClasspath', variant + 'RuntimeClasspath']", checks)
        self.assertIn("doLast(checkOf('release'))", checks)
        self.assertIn("tasks.matching { it.name == 'preReleaseBuild' }.configureEach { dependsOn check }", checks)
        self.assertIn("tasks.matching { it.name == 'oytvCheckNotices' }.configureEach { mustRunAfter check }",
                      checks)
        self.assertIn("packaging.each { type ->", checks)
        self.assertIn("if (variant != null) task.doFirst(checkOf(variant))", checks)
        # Nothing of it depends on the form of the build: there is only the published file.
        self.assertNotIn("if (", hold[hold.index("configurations.configureEach {"):hold.index("def checkOf")])
        check = self.part("class OytvSdkCheck", "class OytvPackagedCheck")
        self.assertIn("def problem = OytvStamp.taken(version, metadata, address,", check)
        self.assertIn("throw new GradleException('OwnYourTV SDK: ' + problem)", check)

    def test_every_written_file_is_read_back_and_git_asked_again(self):
        hold = self.part("ext.oytvHoldTheStamp = ")
        for variable, name in (("apk", "com.android.build.gradle.tasks.PackageAndroidArtifact"),
                               ("signedBundle", "com.android.build.gradle.internal.tasks.FinalizeBundleTask"),
                               ("universalApk", "com.android.build.gradle.internal.tasks.BundleToStandaloneApkTask")):
            with self.subTest(type=name):
                self.assertIn("def %s = '%s'" % (variable, name), hold[:hold.index("def packaging")])
        self.assertIn("def writing = [known(apk), known(signedBundle), known(universalApk)].findAll()",
                      hold[hold.index("def writing"):hold.index("def variantOf")])
        after = hold[hold.index("writing.each"):]
        self.assertIn("task.doLast(new OytvPackagedCheck(sdk: sdk.sdk, commit: sdk.commit, root: sdk.root,", after)
        self.assertIn("variant.endsWith('AndroidTest') ? null : variant", hold)
        action = self.part("class OytvPackagedCheck", "ext.oytvSdkVersion")
        self.assertIn("def now = OytvStamp.withExcluded(OytvStamp.gitStamp(new File(root), folders, OytvStamp.GIT,",
                      action)
        self.assertIn("(OytvStamp.stillTrue(commit, now) ?: '')", action)
        self.assertIn("OytvStamp.packagedStamps(sdk, commit, written.collectEntries { [(it.name): "
                      "OytvStamp.fileStamps(it)] })", action)
        self.assertIn("def deleted = written.findAll { it.delete() }*.name", action)
        self.assertIn("it.name.endsWith('.apk') || it.name.endsWith('.aab')", action)
        self.assertIn("throw new GradleException(", action)

    def test_an_android_plugin_without_one_of_the_packaging_classes_stops_the_build(self):
        # The checks are attached to the plugin's tasks by their classes' names. A plugin version that renamed one
        # would leave its tasks unchecked in silence, so with the plugin applied every name must be found.
        hold = self.part("ext.oytvHoldTheStamp = ")
        held = hold[hold.index("def unknown"):hold.index("def packaging")]
        self.assertIn("def unknown = plugin == null ? [] : [apk, bundle, signedBundle, universalApk]"
                      ".findAll { known(it) == null }", held)
        self.assertIn("if (unknown) {", held)
        self.assertIn("throw new GradleException(", held)
        self.assertLess(hold.index("if (unknown) {"), hold.index("def packaging"))
        self.assertLess(hold.index("if (unknown) {"), hold.index("configurations.configureEach {"))

    def test_each_classpath_is_held_by_itself_and_every_file_of_the_sdk_counts(self):
        files = self.part("def oytvSdkFiles = ", "def oytvSdkRoot")
        self.assertIn("lenient = true", files)
        self.assertIn("it.group == OytvStamp.SDK_GROUP", files)
        self.assertNotIn("attributes", files)          # no request for one kind of file, which would hide another
        problems = self.part("static String takenProblems(", "static String taken(")
        self.assertIn("List files = (given.files ?: [:])[name] ?: []", problems)

    def test_the_notices_count_leaves_out_our_own_library_only(self):
        guard = statements(NOTICES_GUARD.read_text(encoding="utf-8"))
        self.assertIn("!(id.group == 'com.ownyourtv' && id.module == 'sdk')", guard)
        self.assertEqual(1, guard.count("com.ownyourtv"))

    def test_android_studio_s_files_are_ignored(self):
        lines = GITIGNORE.read_text(encoding="utf-8").splitlines()
        self.assertIn(".idea/", lines)
        self.assertIn("*.iml", lines)


if __name__ == "__main__":
    unittest.main()
