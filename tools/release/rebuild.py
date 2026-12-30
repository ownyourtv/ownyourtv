#!/usr/bin/env python3
"""Rebuild a release from its source and verify that the result is byte-for-byte identical to the signed APK.

Building the Docker image automatically accepts the Android SDK licences (tools/docker/Dockerfile).

    git checkout release-<code>
    python tools/release/rebuild.py <code>                 a published release, downloaded
    python tools/release/rebuild.py <code> --apk <file>    the same checks against a signed APK on this computer
    python tools/release/rebuild.py --apk <file>           a signed APK that has no tag yet
                                    [--out <folder>]       where the files go (default work/rebuilt/, git-ignored)

What it verifies. The tool builds a release from its tagged commit, in a controlled build environment, and compares the
result with the published APK, whose signing certificate, version and tag it checks first. An APK's signature is a block
of bytes inside the file and is valid for that one file only, so the tool puts the existing signature of the published
release into the APK built here. When the result is byte-for-byte identical to the published release, that release is
reproducible from the tagged launcher source and the published binary of the advertising SDK. No private signing key is
distributed or required, and the tool signs nothing.

The APK written on a match is a byte-identical copy of the signed release. It is the official app: it installs and
updates as the download does, and has the same eligibility for advertising and earnings, because it is the same file.

What it does not verify. The verification covers the launcher source and the specific published SDK binary the build
takes. It does not establish what the closed-source SDK does internally, and it applies only to the release being
checked.

What it does, in order:

  1. The folder must be at the release's commit, with no change that git shows: git status must be empty, and the
     folder must be at the commit the APK says it was built from. What is built is that commit itself, from a fresh
     copy of it (step 5), so a file in the folder that git does not show (an ignored one, or one git was told to
     overlook) never gets into the result. Modified source makes a community build (docs/building.md), which this
     tool does not build.
  2. The signed APK: with a code alone it is downloaded from the address in launcher/release-platform.txt
     (<platform>/files/ownyourtv-<code>.apk, https, at most 32 MB); --apk names a file instead.
  3. Everything else runs in the repository's container (tools/docker/Dockerfile: one Java 21 image fixed by its
     digest, and Android files whose revisions it checks), so that every computer builds with the same tools. The
     image is built once, under a name made from the Dockerfile's content.
  4. The APK must be an official release: the official application id, signed with the official signing certificate
     (launcher/release-cert.sha256), and carrying the two stamps a release carries, published:<version> and
     commit:<40 hex> (launcher/app/oytv-stamp.gradle). With a code, its version code must be that code and the tag
     release-<code> must be at the stamped commit. Then this folder must be at that commit.
  5. The commit is cloned to the container's own disk and built there, as the official build without a signature:
     assembleRelease -PoytvOfficial=true -PoytvUnsigned=true. A clone, because the build stamps the commit only
     into a tree that is the commit and nothing else, and asks git, which is slow in a folder shared with the
     container.
  6. The two are compared by the rule of tools/release/apkbytes.py: the signed APK must be the APK built here with a
     signing block added and nothing else changed.

It writes, into the out folder, once the result is known:

    ownyourtv-<code>-unsigned.apk   the APK built here, without a signature (tools/release/release.py --rebuilt takes
                                    this file)
    ownyourtv-<code>-rebuilt.apk    on a match only: a byte-identical copy of the signed release (the APK built here
                                    with the release's existing signature), with the same SHA-256; the command that
                                    installs it is printed

Those two names are the only files it ever writes over, and it removes no file that was there. While it runs it keeps
the signed APK in a folder of this run's own inside the out folder (rebuild-run-...), which it removes when the run
ends, however it ends. So the signed APK may itself lie in the out folder: a run that is refused, does not match or
fails leaves it as it was. Under one name it cannot lie there, ownyourtv-<code>-unsigned.apk, where the built file
goes also when the two do not match: that is refused before anything is built.

It needs Python, git and Docker on this computer, and nothing else: no JDK, no Android SDK and no signing key.

Exit status: 0 match, 1 no match or refused (the message says which and why), 2 the check could not run.
"""
import argparse
import hashlib
import http.client
import os
import shlex
import shutil
import subprocess
import sys
import tempfile
import urllib.error
import urllib.request
from pathlib import Path, PurePosixPath, PureWindowsPath

sys.path.insert(0, str(Path(__file__).resolve().parent))
import apkbytes  # noqa: E402  (the folder of this file is put on the path first)
import release   # noqa: E402
from release import CannotRun, Refused  # noqa: E402

ROOT = Path(__file__).resolve().parents[2]
DOCKERFILE = ROOT / "tools" / "docker" / "Dockerfile"
DEFAULT_OUT = ROOT / "work" / "rebuilt"
# The image is named by the Dockerfile's content: a changed Dockerfile is another image, never an old one reused.
IMAGE_PREFIX = "ownyourtv-android-build-"
# Always x86-64, as tools/docker-build.sh builds it: the Android plugin's Linux tools exist for it only.
IMAGE_PLATFORM = "linux/amd64"
# The Gradle cache, kept between runs in the volume tools/docker-build.sh uses too.
GRADLE_VOLUME = "ownyourtv-gradle"
# Where the container sees the repository (read only) and the out folder.
IN_REPO, IN_OUT = "/repo", "/out"
# This run's own folder inside the out folder, where the container sees it: the signed APK is handed over in it, and
# a result file is written there before it takes its place. Its name starts with this and ends at random; it is the
# one thing a run removes.
RUN_FOLDER = "rebuild-run-"
SIGNED_NAME = "signed.apk"
APK_LARGEST = 32 * 1024 * 1024    # a release is at most 32 MB: the launcher stops a download there
BUILD = ("assembleRelease", "-PoytvOfficial=true", "-PoytvUnsigned=true")
BUILT_APK = Path("launcher") / "app" / "build" / "outputs" / "apk" / "release" / "app-release-unsigned.apk"
DIFFERING_SHOWN = 20


def image_name(dockerfile):
    """The image's name for a Dockerfile of these bytes."""
    return IMAGE_PREFIX + hashlib.sha256(dockerfile).hexdigest()[:12]


def install_line(host_os, apk):
    """The command that installs `apk` (its place on the computer) on a TV, run from the repository's folder."""
    if host_os == "windows":
        return f'powershell -ExecutionPolicy Bypass -File launcher\\build-and-install.ps1 -TvHost <tv ip> -Apk "{apk}"'
    return f"APK={shlex.quote(str(apk))} TV_HOST=<tv ip> launcher/build-and-install.sh"


def on_host(host_os, folder, name):
    """Where the file `name` of the out folder is on the computer, in the computer's own form of a path."""
    return str((PureWindowsPath if host_os == "windows" else PurePosixPath)(folder) / name)


# --- On the computer. ------------------------------------------------------------------------------------------------

class Computer:
    """What the tool does on the computer itself: git in the repository's folder, the download, docker. The one way
    it does them; tests hand in their own."""

    os_name = "windows" if os.name == "nt" else "posix"

    def git(self, *args):
        """(exit status, standard output) of git in the repository's folder."""
        try:
            done = subprocess.run(["git", "--no-optional-locks", "-C", str(ROOT), *args], capture_output=True,
                                  text=True, encoding="utf-8", errors="replace", timeout=120)
        except (OSError, subprocess.TimeoutExpired) as e:
            raise CannotRun(f"could not run git: {e}") from e
        return done.returncode, done.stdout

    def ordinary_clone(self):
        """True when the folder holds its own git repository: a clone, whose .git is a folder. A linked worktree
        keeps it elsewhere, where the container cannot read it."""
        return (ROOT / ".git").is_dir()

    def has_docker(self):
        return shutil.which("docker") is not None

    def docker(self, *args, quiet=False):
        """The exit status of `docker <args>`. Its output goes to the console unless `quiet`."""
        try:
            done = subprocess.run(["docker", *args], stdout=subprocess.DEVNULL if quiet else None,
                                  stderr=subprocess.DEVNULL if quiet else None)
        except OSError as e:
            raise CannotRun(f"could not run docker: {e}") from e
        return done.returncode

    def user(self):
        """The `--user` the container runs as: the caller's on Linux and macOS, so that the files it writes are the
        caller's and git trusts the mounted repository; none on Windows, where Docker Desktop maps the files."""
        return None if os.name == "nt" else f"{os.getuid()}:{os.getgid()}"

    def open(self, url):
        """The answer to a GET of `url`, to read from; a redirect is not followed (it comes back as an error)."""
        class NoRedirect(urllib.request.HTTPRedirectHandler):
            def redirect_request(self, *args, **kwargs):
                return None

        request = urllib.request.Request(url, headers={"User-Agent": "OwnYourTV-rebuild"})
        return urllib.request.build_opener(NoRedirect).open(request, timeout=120)

    def fetch(self, url, to):
        """Download `url` into the file `to`: https only, no redirect followed, at most 32 MB."""
        if not url.startswith("https://"):
            raise CannotRun(f"{url} is not an https address: a release is downloaded over https only")
        try:
            with self.open(url) as answer:
                data = answer.read(APK_LARGEST + 1)
                headers = getattr(answer, "headers", None)
                length = headers.get("Content-Length") if headers is not None else None
        except urllib.error.HTTPError as e:
            if e.code == 404:
                raise Refused(f"there is no such release: {url} answers 404. Check the version code") from None
            raise CannotRun(f"the release could not be downloaded: {url} answers with HTTP status {e.code}. Run this "
                            "again later, or name a copy of the signed APK with --apk") from None
        except (urllib.error.URLError, http.client.HTTPException, OSError) as e:
            raise CannotRun(f"{url} could not be downloaded ({getattr(e, 'reason', None) or e}). Check the connection "
                            "and run this again, or name a copy of the signed APK with --apk") from None
        if len(data) > APK_LARGEST:
            raise Refused(f"the file at {url} is larger than 32 MB, so it is not a release of the launcher")
        # A connection that drops ends the reading without an error: a file cut short is not the release, and must
        # not be judged as one.
        if length is not None and length.isdigit() and len(data) != int(length):
            raise CannotRun(f"the download of {url} was cut off ({len(data)} of {length} bytes): run this again")
        to.write_bytes(data)


def folder_commit(computer):
    """The commit the repository's folder is at. Refused when git sees a change in the folder."""
    if not computer.ordinary_clone():
        raise CannotRun(f"{ROOT} does not hold its own git repository: its .git is not a folder, as in a linked "
                        "worktree or a copy of the source without git. Use an ordinary clone of the launcher's "
                        "repository, made with git clone")
    status, head = computer.git("rev-parse", "--verify", "--quiet", "HEAD^{commit}")
    head = head.strip()
    if status != 0 or not release.GIT_ID.fullmatch(head):
        raise CannotRun(f"{ROOT} is not a git repository with a commit checked out. Use a clone of the launcher's "
                        "repository, at the release's tag")
    status, changes = computer.git("status", "--porcelain")
    if status != 0:
        raise CannotRun("git status failed in the repository's folder")
    lines = changes.splitlines()
    if lines:
        shown = "; ".join(line.strip() for line in lines[:5]) + ("; ..." if len(lines) > 5 else "")
        raise Refused(f"git sees {len(lines)} change{'s' if len(lines) != 1 else ''} in this folder ({shown}). A "
                      "release is verified against its unmodified source only: set the changes aside (git stash "
                      "--include-untracked) or use a fresh clone, and run this again. A build of modified source is "
                      "a community build (docs/building.md)")
    return head


def rebuild_on_computer(code, apk, out, computer):
    """The computer's part: the folder's state, the signed APK into the out folder, the image, the container.
    Returns the exit status of the run."""
    head = folder_commit(computer)
    if not computer.has_docker():
        raise CannotRun("docker is not installed or not on PATH. A release is rebuilt in the repository's "
                        "container: install Docker and run this again (tools/docker-build.md)")
    try:
        dockerfile = DOCKERFILE.read_bytes()
    except OSError:
        raise CannotRun(f"{DOCKERFILE} cannot be read") from None
    out = Path(out).resolve()
    out.mkdir(parents=True, exist_ok=True)
    # A folder of this run's own, and nothing else in the out folder is this run's to remove: a file that lies there
    # already, the signed APK itself among them, stays as it is.
    run = Path(tempfile.mkdtemp(prefix=RUN_FOLDER, dir=out))
    signed = run / SIGNED_NAME
    try:
        if apk is not None:
            apk = Path(apk)
            if not apk.is_file():
                raise CannotRun(f"no such APK: {apk}. Check the path given with --apk")
            shutil.copyfile(apk, signed)
            print(f"The signed APK: {apk}")
        else:
            url = f"{release.live_values()['platform']}/files/ownyourtv-{code}.apk"
            print(f"Downloading {url}")
            computer.fetch(url, signed)
        image = image_name(dockerfile)
        if computer.docker("image", "inspect", image, quiet=True) != 0:
            print(f"Building the container image {image} (needed once; this takes a few minutes)...")
            if computer.docker("build", "--platform", IMAGE_PLATFORM, "-t", image, str(DOCKERFILE.parent)) != 0:
                raise CannotRun("the container's image could not be built (see above)")
        status = computer.docker(*container_command(image, out, run.name, head, code, computer))
    finally:
        shutil.rmtree(run, ignore_errors=True)
    if status not in (0, 1, 2):
        raise CannotRun(f"docker could not run the container (exit status {status})")
    return status


def container_command(image, out, run, head, code, computer):
    """The arguments of the one `docker run`: the repository read only, the out folder, the Gradle cache, and this
    file run inside with what the computer knows. `run` is the name of this run's folder in the out folder."""
    args = ["run", "--rm", "--platform", IMAGE_PLATFORM]
    user = computer.user()
    if user:
        args += ["--user", user]
    args += ["-v", f"{ROOT.as_posix()}:{IN_REPO}:ro", "-v", f"{Path(out).as_posix()}:{IN_OUT}",
             "-v", f"{os.environ.get('GRADLE_VOLUME') or GRADLE_VOLUME}:/gradle",
             "-e", "PYTHONDONTWRITEBYTECODE=1", "-w", IN_REPO, image,
             "python3", f"{IN_REPO}/tools/release/rebuild.py", "--inside", "--head", head,
             "--host-out", str(out), "--host-os", computer.os_name, "--run", run]
    if code is not None:
        args.append(str(code))
    return args


# --- In the container. -----------------------------------------------------------------------------------------------

class Container:
    """What the tool does inside the container: reading the APK, git on the mounted repository, the build. The one
    way it does them; tests hand in their own."""

    def __init__(self):
        self.tools = release.Tools.find()
        # Git refuses a repository that belongs to another user unless told it is safe, and reads that only from its
        # own settings: a settings file of this run's, for every git it starts (the clone's two sides among them).
        settings = Path(tempfile.mkdtemp(prefix="oytv-rebuild-git-")) / "gitconfig"
        settings.write_text(f"[safe]\n\tdirectory = {IN_REPO}\n\tdirectory = {IN_REPO}/.git\n", encoding="utf-8")
        os.environ["GIT_CONFIG_GLOBAL"] = str(settings)

    def inspect(self, apk):
        return release.inspect(apk, self.tools)

    def certificate(self):
        return release.one_line(release.CERT_FILE)

    def tag_commit(self, code):
        """The commit the tag release-<code> is at, or None when the repository has no such tag."""
        done = subprocess.run(["git", "--no-replace-objects", "--no-optional-locks", "-C", str(ROOT), "rev-parse",
                               "--verify", "--quiet", f"refs/tags/release-{code}^{{commit}}"],
                              capture_output=True, text=True)
        commit = done.stdout.strip()
        return commit if done.returncode == 0 and release.GIT_ID.fullmatch(commit) else None

    def build(self, commit):
        """Clone `commit` to this disk and build it, unsigned. Returns the built APK's place."""
        source = Path(tempfile.mkdtemp(prefix="oytv-rebuild-")) / "source"
        for command in (["git", "clone", "--quiet", "--no-checkout", "--no-hardlinks", str(ROOT), str(source)],
                        ["git", "-C", str(source), "checkout", "--quiet", "--detach", commit]):
            if subprocess.run(command).returncode != 0:
                raise CannotRun(f"git could not make a copy of the repository at {commit} (see above)")
        sys.stdout.flush()
        if subprocess.run(["sh", "./gradlew", "--no-daemon", "--console=plain", *BUILD],
                          cwd=source / "launcher").returncode != 0:
            raise CannotRun("the build failed (see above)")
        built = source / BUILT_APK
        if not built.is_file():
            raise CannotRun(f"the build wrote no {BUILT_APK.as_posix()}")
        return built

    def stamps(self, apk):
        """The two stamps in an APK's manifest, {"sdk": ..., "commit": ...}; an unsigned APK is read too."""
        status, manifest = self.tools.manifest(apk)
        if status != 0:
            raise CannotRun("aapt2 could not read the built APK's manifest")
        return release.stamps_in_manifest(manifest)

    def java(self):
        done = subprocess.run([self.tools.java, "-version"], capture_output=True, text=True)
        return (done.stderr or done.stdout).splitlines()[0] if (done.stderr or done.stdout) else "an unknown Java"


def check_signed(found, certificate, code, head, tag_commit):
    """Raise Refused unless the signed APK that `inspect` describes this way is an official release that this folder
    can rebuild. Returns the commit it was built from. `tag_commit` is asked only when a code was given."""
    try:
        release.check_official(found, certificate)
    except Refused:
        # The release tool's own check decides; the words here are for a person who verifies a published release.
        if found["app"] != release.OFFICIAL_APP:
            raise Refused(f"the APK's application id is {found['app']}, not {release.OFFICIAL_APP}: it is not an "
                          "official release, and only an official release can be verified. An ordinary build of this "
                          "repository is a community build (docs/building.md)") from None
        raise Refused("the APK is not signed with the official signing certificate, so it is not an official release. "
                      f"Its certificate is {found['certificate']}, and launcher/release-cert.sha256 holds "
                      f"{certificate}. Official releases are published at https://ownyourtv.com/install/") from None
    stamped = release.CLEAN_COMMIT_STAMP.fullmatch(found["commit"] or "")
    if stamped is None or not release.PUBLISHED_STAMP.fullmatch(found["sdk"] or ""):
        raise Refused("the APK does not record that it was built from a commit without local changes and with the "
                      f"published SDK file (its stamps: {found['sdk']!a}, {found['commit']!a}): only a release that "
                      "carries published:<version> and commit:<40 hex> can be rebuilt")
    commit = stamped.group(1)
    if code is not None and found["code"] != code:
        raise Refused(f"the APK is release {found['code']}, not {code}: check the version code and the file")
    tag = f"release-{found['code']}"
    if code is not None:
        # The tag before the folder's commit: a folder that is at the tag, when the tag names another commit, must
        # hear that the tag is wrong and not be sent to check that same tag out again.
        tagged = tag_commit(code)
        if tagged is None:
            raise Refused(f"this repository has no tag {tag}: fetch the tags (git fetch --tags) and run this again")
        if tagged != commit:
            raise Refused(f"the tag {tag} is at commit {tagged}, and the APK was built from {commit}: the tag does not "
                          "name this APK's source, so the release cannot be verified. Verify the release in a fresh "
                          "clone. If the tag still differs there, report it with both commit ids")
    if head != commit:
        raise Refused(f"this folder is at commit {head}, and the APK was built from {commit}. Check out the release "
                      f"(git checkout {tag}) and run this again: the tool builds the commit that is checked out")
    return commit


def rebuild_in_container(signed_path, out, code, head, host_out, host_os, container, say=print):
    """The container's part: check the signed APK, build its commit, compare, write. Returns 0 for a match, 1 for
    none. `signed_path` is the signed APK in this run's own folder, which lies in the out folder. No file that is in
    the out folder is removed, and the two result files take their places only once the result is known."""
    signed_path, out = Path(signed_path), Path(out)
    run = signed_path.parent
    if not signed_path.is_file():
        raise CannotRun(f"no signed APK at {signed_path}")
    found = container.inspect(signed_path)
    stem = f"ownyourtv-{found['code']}"
    unsigned_name, rebuilt_name = f"{stem}-unsigned.apk", f"{stem}-rebuilt.apk"
    commit = check_signed(found, container.certificate(), code, head, container.tag_commit)
    signed = signed_path.read_bytes()
    # The built file is written under its name also when the two do not match. The signed APK itself must not lie
    # there (it may lie in the out folder under any other name): it would be written over. Found by its bytes, so
    # that it is found however the caller named or reached it.
    in_the_way = out / unsigned_name
    if in_the_way.is_file() and in_the_way.read_bytes() == signed:
        raise Refused(f"{on_host(host_os, host_out, unsigned_name)} is the signed APK itself, and this run "
                      "would write the APK it builds under that name: rename the signed APK, or choose another folder "
                      "with --out")
    # The out folder must take a file: found out now, not after a build of some minutes. The trial file has a name of
    # its own, so nothing that is there is touched.
    try:
        handle, trial = tempfile.mkstemp(prefix="rebuild-trial-", dir=out)
        os.close(handle)
        os.unlink(trial)
    except OSError as e:
        raise CannotRun(f"the out folder cannot be written to ({e.strerror or e}): choose another with --out, or "
                        "correct its owner and permissions") from None
    say(f"Rebuilding release {found['name']} (code {found['code']}) of {found['app']}")
    say(f"  commit   {commit}")
    say(f"  sdk      {found['sdk']}")
    say(f"  signed   sha256 {hashlib.sha256(signed).hexdigest()}")
    say("Building this commit from a fresh copy of the repository, without a signature...")

    built_path = container.build(commit)
    built = built_path.read_bytes()
    try:
        fits = apkbytes.fits(signed, built)
    except apkbytes.NotAnApk as e:
        raise Refused(f"the signed APK and the APK built here cannot be compared: {e}") from None
    # The result is known: only now does a result file take its place.
    put(run, out / unsigned_name, built)
    if not fits:
        say("NO MATCH: the APK built here does not reproduce the signed APK, so this run does not verify the release.\n"
            "What differs (the first is the signed APK, the second the APK built here):")
        try:
            lines = apkbytes.differing_entries(apkbytes.without_signature(signed), built)
        except apkbytes.NotAnApk as e:
            lines = [str(e)]
        for line in lines[:DIFFERING_SHOWN]:
            say(f"  {line}")
        if len(lines) > DIFFERING_SHOWN:
            say(f"  ... and {len(lines) - DIFFERING_SHOWN} more")
        if not lines:
            say("  the files inside are the same; the two APKs differ in how the files are packed")
        try:   # what helps to find the cause; a line that cannot be read is left out
            stamps = container.stamps(built_path)
            say(f"  the built APK's stamps: {stamps['sdk']!a}, {stamps['commit']!a}")
        except (Refused, CannotRun):
            pass
        say(f"  built with {container.java()}")
        say(f"  built    {on_host(host_os, host_out, unsigned_name)}")
        if (out / rebuilt_name).exists():
            say(f"  {on_host(host_os, host_out, rebuilt_name)} was there before this run and is not its result")
        return 1

    rebuilt = apkbytes.with_signature_of(built, signed)
    if rebuilt != signed:
        raise CannotRun("the APK built here, given the release's existing signature, is not identical to the signed "
                        "APK, although the comparison passed: this is an error in the tool. No rebuilt APK was "
                        "written")
    put(run, out / rebuilt_name, rebuilt)
    say("MATCH: the rebuilt APK is byte-for-byte identical to the signed release.")
    say(f"  sha256   {hashlib.sha256(rebuilt).hexdigest()}")
    say(f"  rebuilt  {on_host(host_os, host_out, rebuilt_name)}")
    say(f"  built    {on_host(host_os, host_out, unsigned_name)}  (without a signature; for release.py --rebuilt)")
    say("The rebuilt APK is the official app: the APK built here with the release's existing signature.\n"
        "To install it on a TV, run this from the repository's folder:")
    say(f"  {install_line(host_os, on_host(host_os, host_out, rebuilt_name))}")
    say("This command makes OwnYourTV the TV's Home and switches the TV's own launcher off. docs/building.md lists")
    say("what it needs first (the tools' Python environment, and debugging switched on at the TV). docs/restore.md,")
    say("\"After the install script alone, with no clean-up list\", explains how to undo it.")
    return 0


def put(run, place, data):
    """Write `data` as the file `place`, whole or not at all: written in this run's folder first, then moved into
    its place, so that no half-written file ever stands under a result's name."""
    part = Path(run) / Path(place).name
    part.write_bytes(data)
    os.replace(part, place)


def main(argv=None):
    parser = argparse.ArgumentParser(
        description="Rebuild a release from its tagged source in the repository's container and verify that the "
                    "result is byte-for-byte identical to the signed APK. On a match, a byte-identical copy of the "
                    "signed release is written, using the release's existing signature; no signing key is needed. "
                    "The verification covers the launcher source and the published SDK binary, not what the "
                    "closed-source SDK does internally. Building the Docker image automatically accepts the "
                    "Android SDK licences.")
    parser.add_argument("code", type=int, nargs="?", help="the release's version code, for example 160")
    parser.add_argument("--apk", type=Path,
                        help="a signed APK on this computer, instead of the download; without a code, its version "
                             "and tag are not checked")
    parser.add_argument("--out", type=Path, default=DEFAULT_OUT, help="where the files go (default: work/rebuilt)")
    # What the computer's part tells the container's part; not for the command line.
    parser.add_argument("--inside", action="store_true", help=argparse.SUPPRESS)
    parser.add_argument("--head", help=argparse.SUPPRESS)
    parser.add_argument("--host-out", help=argparse.SUPPRESS)
    parser.add_argument("--host-os", choices=("windows", "posix"), help=argparse.SUPPRESS)
    parser.add_argument("--run", help=argparse.SUPPRESS)
    args = parser.parse_args(argv)
    for stream in (sys.stdout, sys.stderr):   # a path or a value the console's code page lacks still prints
        if hasattr(stream, "reconfigure"):
            stream.reconfigure(errors="backslashreplace", line_buffering=True)
    if not args.inside and args.code is None and args.apk is None:
        parser.error("give a release's version code, or name a signed APK with --apk")
    try:
        if args.inside:
            return rebuild_in_container(Path(IN_OUT) / (args.run or "") / SIGNED_NAME, IN_OUT, args.code,
                                        args.head, args.host_out, args.host_os, Container())
        return rebuild_on_computer(args.code, args.apk, args.out, Computer())
    except Refused as e:
        print(f"REFUSED: {e}", file=sys.stderr)
        return 1
    except CannotRun as e:
        print(f"ERROR: {e}", file=sys.stderr)
        return 2
    except OSError as e:   # a file or folder that cannot be read or written: the check could not run
        print(f"ERROR: {e}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
