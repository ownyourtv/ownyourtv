"""tools/release/rebuild.py: a release is rebuilt from its source and compared with the signed APK.

The tool has two parts. On the computer it looks at the folder, gets the signed APK and starts the container; in
the container it checks the APK, builds its commit and compares. Neither docker nor a build runs here: both parts
take what they do to the outside world from an object (`Computer`, `Container`), and the tests hand in their own.
So what is held is the tool's own rules: what it refuses, what it asks docker for, what it writes and says.

The APKs are small zip files with a made-up signing block, put in as Android's signer does
(tests/test_apkbytes.py holds the compare rule itself).
"""
import contextlib
import importlib.util
import io
import struct
import tempfile
import unittest
import urllib.error
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SPEC = importlib.util.spec_from_file_location("oytv_rebuild", ROOT / "tools" / "release" / "rebuild.py")
rebuild = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(rebuild)
apkbytes, release = rebuild.apkbytes, rebuild.release

CERTIFICATE = "7f" * 32
COMMIT = "a1" * 20
OTHER_COMMIT = "b2" * 20
PLATFORM = "https://tv.example.com"


def unsigned_apk(code=b"the launcher's code " * 400):
    out = io.BytesIO()
    with zipfile.ZipFile(out, "w") as z:
        for name, data in (("AndroidManifest.xml", b"<manifest/>" * 30), ("classes.dex", code),
                           ("res/raw/note.txt", b"stored as it is")):
            info = zipfile.ZipInfo(name, date_time=(1981, 1, 1, 1, 1, 2))
            info.compress_type = zipfile.ZIP_DEFLATED
            z.writestr(info, data)
    return out.getvalue()


def signed_of(unsigned, payload=b"\x07" * 4072):
    """The unsigned zip with a signing block put in before the directory, as Android's signer does."""
    size = len(payload) + 24
    block = struct.pack("<Q", size) + payload + struct.pack("<Q", size) + b"APK Sig Block 42"
    end, directory, _ = apkbytes.end_record(unsigned)
    out = bytearray(unsigned[:directory] + block + unsigned[directory:])
    struct.pack_into("<I", out, end + len(block) + 16, directory + len(block))
    return bytes(out)


def found(**changes):
    """What `release.inspect` says of a release of ours built from COMMIT."""
    described = {"certificate": CERTIFICATE, "app": "com.ownyourtv.launcher", "code": 157, "name": "0.1.0",
                 "min_sdk": 26, "sdk": "published:0.2.5", "commit": f"commit:{COMMIT}"}
    described.update(changes)
    return described


class FakeComputer:
    """Stands in for the computer: git's answers are given, docker's calls are kept, nothing is downloaded."""
    os_name = "posix"

    def __init__(self, head=COMMIT, changes="", image_there=True, run_status=0, docker=True, user="1000:1000",
                 download=b"the published file", clone=True):
        self.head, self.changes, self.image_there, self.run_status = head, changes, image_there, run_status
        self.clone = clone
        self.docker_there, self.the_user, self.download = docker, user, download
        self.calls, self.fetched, self.input_during_run, self.run_folder = [], [], None, None

    def git(self, *args):
        if args[0] == "rev-parse":
            return (0, self.head + "\n") if self.head else (128, "")
        if args[0] == "status":
            return 0, self.changes
        raise AssertionError(f"git {args} was not expected")

    def ordinary_clone(self):
        return self.clone

    def has_docker(self):
        return self.docker_there

    def docker(self, *args, quiet=False):
        self.calls.append(list(args))
        if args[:2] == ("image", "inspect"):
            return 0 if self.image_there else 1
        if args[0] == "build":
            return 0
        if args[0] == "run":
            out = Path(args[args.index("-v") + 3].rsplit(":", 1)[0])   # the second -v is the out folder
            self.run_folder = out / args[args.index("--run") + 1]
            waiting = self.run_folder / rebuild.SIGNED_NAME
            self.input_during_run = waiting.read_bytes() if waiting.is_file() else None
            return self.run_status
        raise AssertionError(f"docker {args} was not expected")

    def user(self):
        return self.the_user

    def fetch(self, url, to):
        self.fetched.append(url)
        to.write_bytes(self.download)


class FakeContainer:
    """Stands in for the container: what the APK is said to be, where the tag is, and the APK a build gives."""

    def __init__(self, described, built, tag=COMMIT, certificate=CERTIFICATE, build_fails=False):
        self.described, self.built, self.tag, self.the_certificate = described, built, tag, certificate
        self.build_fails = build_fails
        self.built_commits, self.folder = [], Path(tempfile.mkdtemp(prefix="oytv-test-rebuild-"))
        self.out, self.out_at_build = None, None    # the out folder to look into when the build starts

    def inspect(self, apk):
        return self.described

    def certificate(self):
        return self.the_certificate

    def tag_commit(self, code):
        return self.tag

    def build(self, commit):
        self.built_commits.append(commit)
        self.out_at_build = ({p.name: p.read_bytes() for p in self.out.iterdir() if p.is_file()}
                             if self.out else None)
        if self.build_fails:
            raise release.CannotRun("the build failed (see above)")
        path = self.folder / "app-release-unsigned.apk"
        path.write_bytes(self.built)
        return path

    def stamps(self, apk):
        return {"sdk": "published:0.2.5", "commit": f"commit:{COMMIT}+changes"}

    def java(self):
        return 'openjdk version "21.0.1"'


class NamesTest(unittest.TestCase):
    def test_the_image_is_named_by_the_dockerfile_s_content(self):
        one, other = rebuild.image_name(b"FROM a\n"), rebuild.image_name(b"FROM b\n")
        self.assertEqual(one, rebuild.image_name(b"FROM a\n"))
        self.assertNotEqual(one, other)
        self.assertRegex(one, r"^ownyourtv-android-build-[0-9a-f]{12}$")

    def test_the_install_line_is_the_computer_s_own(self):
        self.assertEqual(rebuild.install_line("posix", "/home/me/own your tv/work/rebuilt/ownyourtv-157-rebuilt.apk"),
                         "APK='/home/me/own your tv/work/rebuilt/ownyourtv-157-rebuilt.apk' TV_HOST=<tv ip> "
                         "launcher/build-and-install.sh")
        self.assertEqual(rebuild.install_line("windows", r"C:\src\work\rebuilt\ownyourtv-157-rebuilt.apk"),
                         r'powershell -ExecutionPolicy Bypass -File launcher\build-and-install.ps1 -TvHost <tv ip> '
                         r'-Apk "C:\src\work\rebuilt\ownyourtv-157-rebuilt.apk"')

    def test_a_file_s_place_is_written_in_the_computer_s_form(self):
        self.assertEqual(rebuild.on_host("windows", r"C:\src\work\rebuilt", "a.apk"), r"C:\src\work\rebuilt\a.apk")
        self.assertEqual(rebuild.on_host("posix", "/src/work/rebuilt", "a.apk"), "/src/work/rebuilt/a.apk")


class OnTheComputerTest(unittest.TestCase):
    def setUp(self):
        self.out = Path(tempfile.mkdtemp(prefix="oytv-test-rebuild-out-"))
        self.apk = self.out.parent / f"{self.out.name}-signed.apk"
        self.apk.write_bytes(b"a signed APK")
        self.addCleanup(self.apk.unlink, missing_ok=True)
        live = release.live_values
        release.live_values = lambda *a, **k: {"platform": PLATFORM, "ad_screensaver": True}
        self.addCleanup(setattr, release, "live_values", live)

    def run_it(self, computer, code=157, apk=None):
        with contextlib.redirect_stdout(io.StringIO()):
            return rebuild.rebuild_on_computer(code, apk, self.out, computer)

    def test_a_folder_git_sees_a_change_in_is_refused_before_anything_else(self):
        computer = FakeComputer(changes=" M launcher/app/build.gradle\n?? notes.txt\n")
        with self.assertRaises(release.Refused) as refused:
            self.run_it(computer)
        self.assertIn("git sees 2 changes in this folder", str(refused.exception))
        self.assertIn("M launcher/app/build.gradle", str(refused.exception))
        self.assertIn("community build", str(refused.exception))
        self.assertEqual((computer.calls, computer.fetched), ([], []))

    def test_a_folder_that_is_no_repository_cannot_be_rebuilt(self):
        with self.assertRaises(release.CannotRun):
            self.run_it(FakeComputer(head=""))

    def test_a_linked_worktree_is_told_that_a_clone_is_needed(self):
        computer = FakeComputer(clone=False)
        with self.assertRaises(release.CannotRun) as cannot:
            self.run_it(computer)
        self.assertIn("ordinary clone", str(cannot.exception))
        self.assertEqual((computer.calls, computer.fetched), ([], []))

    def test_without_docker_nothing_is_downloaded(self):
        computer = FakeComputer(docker=False)
        with self.assertRaises(release.CannotRun) as cannot:
            self.run_it(computer)
        self.assertIn("docker is not installed", str(cannot.exception))
        self.assertEqual(computer.fetched, [])

    def test_a_code_alone_downloads_that_release_from_the_platform_s_address(self):
        computer = FakeComputer()
        self.assertEqual(self.run_it(computer), 0)
        self.assertEqual(computer.fetched, [f"{PLATFORM}/files/ownyourtv-157.apk"])
        self.assertEqual(computer.input_during_run, b"the published file")

    def test_a_file_named_is_handed_over_and_nothing_is_downloaded(self):
        computer = FakeComputer()
        self.assertEqual(self.run_it(computer, apk=self.apk), 0)
        self.assertEqual(computer.fetched, [])
        self.assertEqual(computer.input_during_run, b"a signed APK")

    def test_the_run_s_own_folder_is_gone_when_the_run_ends_however_it_ends(self):
        for status in (0, 1, 2, 125):
            with self.subTest(status=status):
                computer = FakeComputer(run_status=status)
                with contextlib.suppress(release.CannotRun):
                    self.run_it(computer, apk=self.apk)
                self.assertTrue(computer.run_folder.name.startswith(rebuild.RUN_FOLDER))
                self.assertEqual(list(self.out.iterdir()), [], "nothing of the run is left in the out folder")
        self.assertEqual(self.apk.read_bytes(), b"a signed APK")

    def test_each_run_has_a_folder_of_its_own(self):
        one, other = FakeComputer(), FakeComputer()
        self.run_it(one)
        self.run_it(other)
        self.assertNotEqual(one.run_folder, other.run_folder)

    def test_a_file_that_lies_in_the_out_folder_is_never_removed(self):
        # Also one with the name an earlier version of this tool kept its copy under, and the two result files' names.
        there = {name: f"mine: {name}".encode() for name in
                 ("rebuild-input.apk", "ownyourtv-157-rebuilt.apk", "ownyourtv-157-unsigned.apk", "notes.txt")}

        def assert_all_there():
            self.assertEqual({p.name: p.read_bytes() for p in self.out.iterdir()}, there)

        for name, data in there.items():
            (self.out / name).write_bytes(data)
        with self.assertRaises(release.CannotRun):       # stopped before anything is handed over
            self.run_it(FakeComputer(), apk=self.out / "no-such.apk")
        assert_all_there()
        for status in (0, 1, 2, 125):
            with self.subTest(status=status):
                with contextlib.suppress(release.CannotRun):
                    self.run_it(FakeComputer(run_status=status))
                assert_all_there()

    def test_the_signed_apk_may_lie_in_the_out_folder_under_any_name(self):
        for name in ("ownyourtv-157-rebuilt.apk", "rebuild-input.apk", "signed.apk"):
            for status in (0, 1, 2, 125):
                with self.subTest(name=name, status=status):
                    mine = self.out / name
                    mine.write_bytes(b"my signed APK")
                    computer = FakeComputer(run_status=status)
                    with contextlib.suppress(release.CannotRun):
                        self.run_it(computer, apk=mine)
                    self.assertEqual(computer.input_during_run, b"my signed APK")
                    self.assertEqual(mine.read_bytes(), b"my signed APK")
                    self.assertEqual([p.name for p in self.out.iterdir()], [name])
                    mine.unlink()

    def test_a_missing_file_cannot_run(self):
        with self.assertRaises(release.CannotRun):
            self.run_it(FakeComputer(), apk=self.out / "no-such.apk")

    def test_the_image_is_built_only_when_it_is_missing(self):
        there, missing = FakeComputer(image_there=True), FakeComputer(image_there=False)
        self.run_it(there)
        self.run_it(missing)
        self.assertEqual([c[0] for c in there.calls], ["image", "run"])
        self.assertEqual([c[0] for c in missing.calls], ["image", "build", "run"])
        build = missing.calls[1]
        self.assertEqual(build[:4], ["build", "--platform", "linux/amd64", "-t"])
        self.assertEqual(build[4], rebuild.image_name(rebuild.DOCKERFILE.read_bytes()))
        self.assertEqual(Path(build[5]), rebuild.DOCKERFILE.parent)

    def test_the_container_gets_the_repository_read_only_the_out_folder_and_what_the_computer_knows(self):
        computer = FakeComputer()
        self.run_it(computer)
        run = computer.calls[-1]
        image = rebuild.image_name(rebuild.DOCKERFILE.read_bytes())
        self.assertEqual(run[:6], ["run", "--rm", "--platform", "linux/amd64", "--user", "1000:1000"])
        self.assertIn(f"{rebuild.ROOT.as_posix()}:/repo:ro", run)
        self.assertIn(f"{self.out.resolve().as_posix()}:/out", run)
        self.assertIn("ownyourtv-gradle:/gradle", run)
        self.assertEqual(run[run.index(image):],
                         [image, "python3", "/repo/tools/release/rebuild.py", "--inside", "--head", COMMIT,
                          "--host-out", str(self.out.resolve()), "--host-os", "posix",
                          "--run", computer.run_folder.name, "157"])

    def test_without_a_code_the_container_is_given_none(self):
        computer = FakeComputer()
        self.run_it(computer, code=None, apk=self.apk)
        self.assertEqual(computer.calls[-1][-2:], ["--run", computer.run_folder.name])

    def test_on_windows_the_container_runs_as_docker_desktop_maps_it(self):
        computer = FakeComputer(user=None)
        self.run_it(computer)
        self.assertNotIn("--user", computer.calls[-1])

    def test_the_container_s_answer_is_the_tool_s(self):
        for status in (0, 1, 2):
            self.assertEqual(self.run_it(FakeComputer(run_status=status)), status)

    def test_a_container_docker_could_not_run_is_not_an_answer(self):
        with self.assertRaises(release.CannotRun):
            self.run_it(FakeComputer(run_status=125))


class DownloadTest(unittest.TestCase):
    class Answer(io.BytesIO):
        headers = None

    def computer(self, answer, length=None):
        """A computer whose download gives `answer`: bytes (said to be `length` long, when given), or an error."""
        computer = rebuild.Computer()
        if isinstance(answer, Exception):
            def fail(url):
                raise answer
            computer.open = fail
        else:
            def open_it(url):
                response = self.Answer(answer)
                if length is not None:
                    response.headers = {"Content-Length": str(length)}
                return response
            computer.open = open_it
        return computer

    def setUp(self):
        self.to = Path(tempfile.mkdtemp(prefix="oytv-test-rebuild-get-")) / "got.apk"

    def answered(self, url, status, words):
        """The error urllib raises for an answer that is not 200, closed when the test ends."""
        error = urllib.error.HTTPError(url, status, words, {}, io.BytesIO())
        self.addCleanup(error.close)
        return error

    def test_only_an_https_address_is_downloaded(self):
        with self.assertRaises(release.CannotRun):
            self.computer(b"x").fetch("http://tv.example.com/files/ownyourtv-157.apk", self.to)
        self.assertFalse(self.to.exists())

    def test_the_file_is_written_as_it_came(self):
        self.computer(b"the bytes").fetch(f"{PLATFORM}/files/ownyourtv-157.apk", self.to)
        self.assertEqual(self.to.read_bytes(), b"the bytes")

    def test_a_release_that_is_not_there_is_refused(self):
        gone = self.answered(f"{PLATFORM}/files/ownyourtv-999.apk", 404, "Not Found")
        with self.assertRaises(release.Refused) as refused:
            self.computer(gone).fetch(f"{PLATFORM}/files/ownyourtv-999.apk", self.to)
        self.assertIn("no such release", str(refused.exception))

    def test_a_redirect_or_another_answer_cannot_run(self):
        moved = self.answered(f"{PLATFORM}/files/ownyourtv-157.apk", 302, "Found")
        with self.assertRaises(release.CannotRun):
            self.computer(moved).fetch(f"{PLATFORM}/files/ownyourtv-157.apk", self.to)

    def test_a_download_that_was_cut_off_is_not_judged_as_the_release(self):
        with self.assertRaises(release.CannotRun) as cannot:
            self.computer(b"x" * 400, length=1000).fetch(f"{PLATFORM}/files/ownyourtv-157.apk", self.to)
        self.assertIn("cut off (400 of 1000 bytes)", str(cannot.exception))
        self.assertFalse(self.to.exists())
        self.computer(b"x" * 400, length=400).fetch(f"{PLATFORM}/files/ownyourtv-157.apk", self.to)
        self.assertEqual(len(self.to.read_bytes()), 400)

    def test_a_connection_that_breaks_cannot_run(self):
        import http.client
        with self.assertRaises(release.CannotRun):
            self.computer(http.client.IncompleteRead(b"part")).fetch(f"{PLATFORM}/files/ownyourtv-157.apk", self.to)

    def test_a_host_that_does_not_answer_cannot_run(self):
        with self.assertRaises(release.CannotRun):
            self.computer(urllib.error.URLError("no route")).fetch(f"{PLATFORM}/files/ownyourtv-157.apk", self.to)

    def test_more_than_32_mb_is_not_a_release(self):
        with self.assertRaises(release.Refused):
            self.computer(b"\x00" * (rebuild.APK_LARGEST + 1)).fetch(f"{PLATFORM}/files/ownyourtv-157.apk", self.to)
        self.assertFalse(self.to.exists())


class CheckSignedTest(unittest.TestCase):
    def check(self, described=None, code=157, head=COMMIT, tag=COMMIT, certificate=CERTIFICATE):
        return rebuild.check_signed(described or found(), certificate, code, head, lambda asked: tag)

    def refused(self, **given):
        with self.assertRaises(release.Refused) as refused:
            self.check(**given)
        return str(refused.exception)

    def test_a_release_of_ours_at_this_folder_s_commit_gives_its_commit(self):
        self.assertEqual(self.check(), COMMIT)

    def test_another_application_id_is_refused(self):
        message = self.refused(described=found(app="com.ownyourtv.launcher.community"))
        self.assertIn("application id is com.ownyourtv.launcher.community, not com.ownyourtv.launcher", message)
        self.assertIn("it is not an official release", message)

    def test_another_key_is_refused(self):
        message = self.refused(described=found(certificate="00" * 32))
        self.assertIn("not signed with the official signing certificate", message)
        self.assertIn("00" * 32, message)

    def test_an_apk_that_does_not_name_a_commit_as_it_is_cannot_be_rebuilt(self):
        for stamps in ({"commit": f"commit:{COMMIT}+changes"}, {"commit": "commit:none"}, {"commit": None},
                       {"sdk": "unverified:0.2.5"}, {"sdk": None}):
            with self.subTest(stamps=stamps):
                self.assertIn("only a release that carries", self.refused(described=found(**stamps)))

    def test_another_version_than_the_one_asked_for_is_refused(self):
        self.assertEqual(self.refused(code=158),
                         "the APK is release 157, not 158: check the version code and the file")

    def test_a_folder_at_another_commit_is_refused_and_told_the_tag(self):
        message = self.refused(head=OTHER_COMMIT)
        self.assertIn(f"this folder is at commit {OTHER_COMMIT}", message)
        self.assertIn(f"built from {COMMIT}", message)
        self.assertIn("git checkout release-157", message)

    def test_a_missing_tag_is_refused(self):
        self.assertIn("git fetch --tags", self.refused(tag=None))

    def test_a_tag_at_another_commit_is_refused(self):
        message = self.refused(tag=OTHER_COMMIT)
        self.assertIn(f"the tag release-157 is at commit {OTHER_COMMIT}", message)
        self.assertIn(f"built from {COMMIT}", message)
        self.assertIn("fresh clone", message)

    def test_a_folder_at_a_tag_that_names_another_commit_hears_about_the_tag(self):
        # `git checkout release-157` was done, and the tag is at another commit than the APK's. Sending the reader to
        # check that same tag out again would go round in a circle.
        message = self.refused(head=OTHER_COMMIT, tag=OTHER_COMMIT)
        self.assertIn(f"the tag release-157 is at commit {OTHER_COMMIT}", message)
        self.assertNotIn("git checkout", message)

    def test_a_missing_tag_is_said_before_a_checkout_of_it_is_advised(self):
        message = self.refused(head=OTHER_COMMIT, tag=None)
        self.assertIn("git fetch --tags", message)
        self.assertNotIn("git checkout", message)

    def test_the_tool_never_tells_a_reader_to_overwrite_what_git_holds(self):
        # A tag that differs is the finding. Fetching over it would remove the evidence, and other tags with it.
        self.assertNotIn("--force", Path(rebuild.__file__).read_text(encoding="utf-8"))

    def test_without_a_code_neither_the_version_nor_the_tag_is_asked(self):
        def no_tag(code):
            raise AssertionError("the tag was asked for")
        self.assertEqual(rebuild.check_signed(found(), CERTIFICATE, None, COMMIT, no_tag), COMMIT)


class InTheContainerTest(unittest.TestCase):
    def setUp(self):
        self.out = Path(tempfile.mkdtemp(prefix="oytv-test-rebuild-in-"))
        self.unsigned = unsigned_apk()
        self.signed = signed_of(self.unsigned)
        self.run_folder = self.out / (rebuild.RUN_FOLDER + "test")
        self.run_folder.mkdir()
        self.signed_path = self.run_folder / rebuild.SIGNED_NAME
        self.signed_path.write_bytes(self.signed)
        self.said = []

    def in_out(self):
        """The files in the out folder, by name; this run's own folder is not one of them."""
        return {p.name: p.read_bytes() for p in self.out.iterdir() if p.is_file()}

    def run_it(self, container, code=157, head=COMMIT, host_os="posix", host_out="/src/work/rebuilt"):
        return rebuild.rebuild_in_container(self.signed_path, self.out, code, head, host_out, host_os, container,
                                            say=self.said.append)

    def test_a_match_writes_the_built_file_and_the_official_app(self):
        container = FakeContainer(found(), self.unsigned)
        self.assertEqual(self.run_it(container), 0)
        self.assertEqual(container.built_commits, [COMMIT])
        self.assertEqual((self.out / "ownyourtv-157-unsigned.apk").read_bytes(), self.unsigned)
        self.assertEqual((self.out / "ownyourtv-157-rebuilt.apk").read_bytes(), self.signed)
        text = "\n".join(self.said)
        self.assertIn("MATCH: the rebuilt APK is byte-for-byte identical to the signed release.", text)
        self.assertIn(f"commit   {COMMIT}", text)
        self.assertIn("APK=/src/work/rebuilt/ownyourtv-157-rebuilt.apk TV_HOST=<tv ip> "
                      "launcher/build-and-install.sh", text)
        # What the install does, and where its needs and the way back are, come with the command.
        self.assertIn("makes OwnYourTV the TV's Home and switches the TV's own launcher off", text)
        self.assertIn("docs/building.md", text)
        self.assertIn("docs/restore.md", text)
        self.assertEqual([p.name for p in self.run_folder.iterdir()], [rebuild.SIGNED_NAME])

    def test_on_windows_the_install_line_is_powershell_s_with_the_computer_s_path(self):
        self.run_it(FakeContainer(found(), self.unsigned), host_os="windows", host_out=r"C:\src\work\rebuilt")
        self.assertIn(r'powershell -ExecutionPolicy Bypass -File launcher\build-and-install.ps1 -TvHost <tv ip> '
                      r'-Apk "C:\src\work\rebuilt\ownyourtv-157-rebuilt.apk"', "\n".join(self.said))

    def test_another_build_is_no_match_and_no_official_app_is_written(self):
        other = unsigned_apk(b"changed code " * 500)
        self.assertEqual(self.run_it(FakeContainer(found(), other)), 1)
        self.assertEqual(self.in_out(), {"ownyourtv-157-unsigned.apk": other})
        text = "\n".join(self.said)
        self.assertIn("NO MATCH: the APK built here does not reproduce the signed APK", text)
        self.assertNotIn("was there before this run", text)
        self.assertIn("classes.dex: differs", text)
        self.assertIn(f"commit:{COMMIT}+changes", text)
        self.assertIn('built with openjdk version "21.0.1"', text)
        self.assertNotIn("build-and-install", text)

    def test_a_build_that_came_out_signed_is_no_match(self):
        self.assertEqual(self.run_it(FakeContainer(found(), signed_of(self.unsigned, b"\x09" * 4072))), 1)
        self.assertFalse((self.out / "ownyourtv-157-rebuilt.apk").exists())

    def test_an_apk_that_is_refused_is_never_built(self):
        container = FakeContainer(found(app="com.ownyourtv.launcher.community"), self.unsigned)
        with self.assertRaises(release.Refused):
            self.run_it(container)
        self.assertEqual(container.built_commits, [])
        self.assertEqual(self.in_out(), {})

    # No file that is in the out folder is removed, and a result file takes its place only once the result is known:
    # the files of an earlier run, or the caller's own (the signed APK itself, given again to be checked), outlive a
    # run that is refused, fails or does not match.

    def leave(self):
        left = {"ownyourtv-157-unsigned.apk": b"an earlier run's build", "ownyourtv-157-rebuilt.apk": self.signed,
                "notes.txt": b"mine"}
        for name, data in left.items():
            (self.out / name).write_bytes(data)
        return left

    def test_a_refused_run_leaves_every_file_as_it_was(self):
        left = self.leave()
        for container, head in ((FakeContainer(found(), self.unsigned), OTHER_COMMIT),
                                (FakeContainer(found(app="com.ownyourtv.launcher.community"), self.unsigned), COMMIT),
                                (FakeContainer(found(), self.unsigned, tag=None), COMMIT)):
            with self.assertRaises(release.Refused):
                self.run_it(container, head=head)
            self.assertEqual(self.in_out(), left)

    def test_a_build_that_fails_leaves_every_file_as_it_was(self):
        left = self.leave()
        container = FakeContainer(found(), self.unsigned, build_fails=True)
        container.out = self.out
        with self.assertRaises(release.CannotRun):
            self.run_it(container)
        self.assertEqual(container.out_at_build, left, "nothing may be touched before the build either")
        self.assertEqual(self.in_out(), left)

    def test_a_run_that_does_not_match_keeps_the_file_that_was_there_and_says_whose_it_is(self):
        left = self.leave()
        other = unsigned_apk(b"changed code " * 500)
        self.assertEqual(self.run_it(FakeContainer(found(), other)), 1)
        # The built file is this run's and takes its place; the rebuilt file that was there is not this run's.
        self.assertEqual(self.in_out(), dict(left, **{"ownyourtv-157-unsigned.apk": other}))
        self.assertIn("/src/work/rebuilt/ownyourtv-157-rebuilt.apk was there before this run and is not its result",
                      "\n".join(self.said))

    def test_a_match_puts_this_run_s_two_files_in_the_place_of_an_earlier_run_s(self):
        left = self.leave()
        container = FakeContainer(found(), self.unsigned)
        container.out = self.out
        self.assertEqual(self.run_it(container), 0)
        self.assertEqual(container.out_at_build, left, "the earlier files stand until the result is known")
        self.assertEqual(self.in_out(), dict(left, **{"ownyourtv-157-unsigned.apk": self.unsigned,
                                                      "ownyourtv-157-rebuilt.apk": self.signed}))

    def test_the_signed_apk_under_the_built_file_s_name_is_refused_before_it_is_written_over(self):
        # The one name under which the caller's signed APK would be lost: the built file goes there, match or not.
        mine = self.out / "ownyourtv-157-unsigned.apk"
        mine.write_bytes(self.signed)
        for built in (self.unsigned, unsigned_apk(b"changed code " * 500)):
            container = FakeContainer(found(), built)
            with self.assertRaises(release.Refused) as refused:
                self.run_it(container)
            self.assertIn("/src/work/rebuilt/ownyourtv-157-unsigned.apk is the signed APK itself",
                          str(refused.exception))
            self.assertEqual(container.built_commits, [])
            self.assertEqual(self.in_out(), {"ownyourtv-157-unsigned.apk": self.signed})

    def test_the_signed_apk_under_the_rebuilt_file_s_name_is_checked_as_any_other(self):
        (self.out / "ownyourtv-157-rebuilt.apk").write_bytes(self.signed)
        self.assertEqual(self.run_it(FakeContainer(found(), self.unsigned)), 0)
        self.assertEqual(self.in_out(), {"ownyourtv-157-rebuilt.apk": self.signed,
                                         "ownyourtv-157-unsigned.apk": self.unsigned})

    def test_an_out_folder_that_takes_no_file_is_found_before_the_build(self):
        container = FakeContainer(found(), self.unsigned)
        with self.assertRaises(release.CannotRun) as cannot:
            rebuild.rebuild_in_container(self.signed_path, self.out / "not there", 157, COMMIT, "/src/out", "posix",
                                         container, say=self.said.append)
        self.assertIn("the out folder cannot be written to", str(cannot.exception))
        self.assertEqual(container.built_commits, [])

    def test_a_folder_at_another_commit_is_never_built(self):
        container = FakeContainer(found(), self.unsigned)
        with self.assertRaises(release.Refused):
            self.run_it(container, head=OTHER_COMMIT)
        self.assertEqual(container.built_commits, [])

    def test_without_a_signed_apk_it_cannot_run(self):
        self.signed_path.unlink()
        with self.assertRaises(release.CannotRun):
            self.run_it(FakeContainer(found(), self.unsigned))


class MainTest(unittest.TestCase):
    def run_main(self, argv, computer):
        made = rebuild.Computer
        rebuild.Computer = lambda: computer
        self.addCleanup(setattr, rebuild, "Computer", made)
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            status = rebuild.main(argv)
        return status, out.getvalue(), err.getvalue()

    def test_neither_a_code_nor_a_file_is_a_usage_error(self):
        with self.assertRaises(SystemExit) as stopped, contextlib.redirect_stderr(io.StringIO()):
            rebuild.main([])
        self.assertEqual(stopped.exception.code, 2)

    def test_a_refusal_is_said_and_answers_1(self):
        status, _, err = self.run_main(["157"], FakeComputer(changes=" M README.md\n"))
        self.assertEqual(status, 1)
        self.assertIn("REFUSED: git sees 1 change in this folder", err)

    def test_a_file_error_is_an_error_of_the_run_and_answers_2(self):
        not_a_folder = Path(tempfile.mkdtemp(prefix="oytv-test-rebuild-main-")) / "a file"
        not_a_folder.write_bytes(b"")
        status, _, err = self.run_main(["157", "--out", str(not_a_folder)], FakeComputer())
        self.assertEqual(status, 2)
        self.assertIn("ERROR: ", err)

    def test_what_cannot_run_is_said_and_answers_2(self):
        status, _, err = self.run_main(["157"], FakeComputer(docker=False))
        self.assertEqual(status, 2)
        self.assertIn("ERROR: docker is not installed", err)


if __name__ == "__main__":
    unittest.main()
