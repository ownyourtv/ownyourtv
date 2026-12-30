# Building in Docker

`tools/docker-build.sh` (and its twin `tools/docker-build.ps1`) builds the launcher inside a container that has
JDK 21, Android SDK 34 and build-tools 34.0.0. For the build, this computer needs Docker and nothing else: no JDK,
no Android Studio, no `ANDROID_HOME`. The APK is built from this checkout, on this computer, and lands where a native
build puts it. Putting it on a TV is a separate step with requirements of its own: [Install](#install).

**The result is a community build:** application id `com.ownyourtv.launcher.community`, signed with a debug key, with
advertising disabled by default. It is not a verified rebuild, even from unchanged source. To reproduce a published
release and compare it with the official APK, use `tools/release/rebuild.py`, which runs a container of its own
([guide](../docs/building.md#reproducing-and-verifying-a-published-release)).

## Build

**Before you build**, check that you agree to the Android SDK licences. When Docker builds the image,
the [Dockerfile](docker/Dockerfile) runs `yes | sdkmanager --licenses` to accept them without prompting you.

```bash
tools/docker-build.sh                                          # the launcher (assembleRelease)
tools/docker-build.sh launcher testReleaseUnitTest lintRelease assembleRelease   # its unit tests and lint too
```

```powershell
tools\docker-build.ps1
tools\docker-build.ps1 -Project launcher -Tasks testReleaseUnitTest,lintRelease,assembleRelease
```

Everything after the project is handed to Gradle as it is (in the PowerShell twin, everything in `-Tasks`), so a
Gradle setting (`-P...`) goes there too. The launcher's build fetches the ad SDK, a published library checked by
its fingerprints, from `https://sdk.ownyourtv.com/`; the container is online, so that needs nothing.
`-PoytvSdkRepo` takes the same files from a folder instead: the container sees the repository at `/repo`, so a
folder inside it is named from there, as in `tools/docker-build.sh launcher assembleRelease
-PoytvSdkRepo=/repo/work/sdk-files` for `work/sdk-files`, and a folder outside it is not seen at all.

The first run builds the image from `tools/docker/Dockerfile` (a few minutes, about 1.5 GB) and Gradle downloads its
distribution into the `ownyourtv-gradle` volume; later builds reuse both. On Linux and macOS the container runs as
your user, so the build output is not owned by root.

| Variable | Default | What it changes |
|---|---|---|
| `IMAGE` | `ownyourtv-android-build` | The image name |
| `GRADLE_VOLUME` | `ownyourtv-gradle` | The Docker volume that keeps Gradle's caches and the signing key |
| `KEY_DIR` | `/gradle/.android` | Where the debug signing key is kept inside the container |
| `HOST_KEY_DIR` | (none) | A folder on this computer to take the key from instead, such as `~/.android` |

## On an Apple Silicon Mac or another ARM computer

The Linux AAPT2 that the Android Gradle plugin downloads is built for x86-64 only, so both scripts build and run
the image as `linux/amd64` whatever the computer is; Docker Desktop runs it under Rosetta (turn on "Use Rosetta for
x86_64/amd64 emulation" in its settings) or QEMU, and Colima needs
`colima start --vm-type vz --vz-rosetta`. On an M-series Mac the first build took about 7 minutes and
later ones well under a minute ([#2941](https://github.com/Gathin23/cleanyourtv/issues/2941)). An arm64 image
stops at `:app:mergeReleaseResources` with `AAPT2 aapt2-8.5.2-11315950-linux Daemon #0: Daemon startup failed` or
`rosetta error: failed to open elf at /lib64/ld-linux-x86-64.so.2`.

A native build works on these computers too: Homebrew's `openjdk@17` and an Android SDK with platform 34 and
build-tools 34.0.0, which the install script below finds on its own when run without `SKIP_BUILD`.

## Install

The launcher's install script runs on this computer, not in the container, and reaches the TV over your network.
`SKIP_BUILD=1` makes it install the APK built in Docker instead of building one. It then needs no JDK and no Android
SDK, but it still needs:

- **a current Python 3 release, and the tools' Python environment.** The first command below creates the environment,
  once. The script does not work without it.
- **USB debugging** switched on at the TV
  ([the steps](../docs/install/typed-commands.md#before-you-start-on-the-tv)).

From the repository's folder, on Linux and macOS:

```bash
python3 -m venv tools/venv && tools/venv/bin/pip install -r tools/requirements.txt
SKIP_BUILD=1 TV_HOST=<tv ip> launcher/build-and-install.sh
```

On Windows, in PowerShell:

```powershell
python -m venv tools\venv; tools\venv\Scripts\python.exe -m pip install -r tools\requirements.txt
$env:SKIP_BUILD = '1'; launcher\build-and-install.ps1 -TvHost <tv ip>
```

Everything else the script does (the check of the TV's Android version, the Home guard, switching off the stock
launcher) is unchanged. [by-hand.md](../docs/by-hand.md#doing-it-by-hand) covers the tools, the connection to the TV
and the Windows setup in more detail, and [restore.md](../docs/restore.md) has the way back.

## The signing key

A community build is signed with a debug key, and Android only installs an update signed with the same key as the app
already on the TV. Docker and a native build each have a key of their own:

| Community build made | Debug key |
|---|---|
| In Docker | In the Gradle volume, `ownyourtv-gradle`. Deleting the volume deletes the key |
| Natively | `~/.android/debug.keystore` on this computer |

To Android both are the same app, so installing one over the other fails with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`.
The official app and a verified rebuild are not affected: they have another application id and the release signature.

- Build one app the same way every time, or
- sign Docker builds with your native key: `HOST_KEY_DIR=~/.android tools/docker-build.sh`, or
- move the TV to the other key once, [as described below](#moving-a-tv-to-the-other-key).

The folder in `HOST_KEY_DIR` has to be one Docker can mount, so both twins refuse it before anything is built when it
is not there or not written in full: Docker makes a missing folder itself (empty, and owned by root on Linux) and reads
a relative path as the name of a volume, so either mistake would sign the build with a new key - the failure
above, reached without a word. Write the path in full, `~/.android` inside quotes is not expanded.

To see which key an installed app carries, compare
`apksigner verify --print-certs` on the APK with `keytool -list -v -keystore <dir>/debug.keystore -storepass android`.

### Moving a TV to the other key

The installed app has to be uninstalled before Android accepts one signed with another key. **Put the TV's own home
screen back first:** the install script normally switches the TV's own launcher off, so uninstalling the app too early
can leave the TV with no working home screen. In this order:

1. **Keep guest earnings.** An ordinary community build has no account and no earnings. If the app you are removing has
   an Earnings page, connect an account or save your recovery code privately first
   ([Before you start](../docs/restore.md#before-you-start)). Without either, you may lose access to your guest
   earnings.
2. **Put the TV's own home screen back,** in the way that fits the install:
   - with the install script alone:
     [After the install script alone](../docs/restore.md#after-the-install-script-alone-with-no-clean-up-list);
   - with a clean-up list as well: [Undoing a clean-up list](../docs/restore.md#undoing-a-clean-up-list), and
     [When OwnYourTV was Home before the list](../docs/restore.md#when-ownyourtv-was-home-before-the-list) if the
     install script ran first;
   - with "Set up as Home" on the TV itself:
     [Putting the TV's own Home back](../docs/install/on-tv-setup.md#putting-the-tvs-own-home-back).
3. **Check it.** Press Home on the remote: the TV's own home screen must open. Do not go on until it does.
4. **Uninstall the community build** in the TV's Settings → Apps. Its settings on the TV are lost. If the official app
   is installed too, both are listed as OwnYourTV: make sure you remove the right one.
5. **Install the new build** [as above](#install).
