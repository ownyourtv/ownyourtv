# Building OwnYourTV

[Back to the README](../README.md)

This page covers building the launcher from source, reproducing and verifying a published release, and where the
advertising SDK comes from. [by-hand.md](by-hand.md) is the guide to installing a community build on a TV and cleaning
the TV from a computer. [OwnYourTV releases](releasing.md) explains how to identify and verify a release.

What you build from this repository is one of two things:

- **A community build** is what an ordinary Gradle build produces, even from unchanged source. Its advertising is
  disabled by default. Under the rules of the revenue-sharing program it is not eligible to earn, and neither is any
  modified build.
- **A verified rebuild** is a published release that you have
  [rebuilt and verified](#reproducing-and-verifying-a-published-release). It is byte-for-byte identical to the official
  download from [ownyourtv.com/install](https://ownyourtv.com/install/), so it has the same eligibility for advertising, earnings
  and automatic updates.

The [Viewer Terms](https://my.ownyourtv.com/terms) set out who can earn and under which conditions.

## Building a community APK

From `launcher/`, on Linux and macOS:

```bash
./gradlew --no-daemon assembleRelease
```

On Windows, in PowerShell:

```powershell
.\gradlew.bat --no-daemon assembleRelease
```

The APK is written to `launcher/app/build/outputs/apk/release/app-release.apk`. The build needs:

- **A full JDK, 17 through 22.** The Android Gradle plugin needs `jlink`, which a JRE lacks even when `java -version`
  reports 17. Gradle 8.9, which this project uses, does not run on JDK 23 or newer. Homebrew's `openjdk@17` is keg-only,
  so point `JAVA_HOME` at it (`export JAVA_HOME=$(brew --prefix openjdk@17)`). On Windows, the JDK in Android Studio's
  `jbr` folder works if its version is in that range.
- **Android SDK platform 34 and build-tools 34.0.0 or any newer 34.x.** Android Studio's SDK Manager installs both. On
  macOS without Android Studio: `brew install openjdk@17 android-commandlinetools`, then
  `sdkmanager "platforms;android-34" "build-tools;34.0.0"`; with the newer command-line tools the form is
  `android sdk install platforms/android-34 build-tools/34.0.0`.
- **The location of that SDK.** Set `ANDROID_HOME` (`ANDROID_HOME=~/Android/Sdk ./gradlew --no-daemon assembleRelease`,
  or `$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"` in PowerShell), or put `sdk.dir=<sdk>` in the git-ignored
  file `launcher/local.properties`. With neither, Gradle stops at `SDK location not found`. The install script
  `launcher/build-and-install.sh` writes that file for you.
- **Network access for the first build,** to download the libraries and the advertising SDK.
  [Building offline](#building-offline) covers the rest.

**Without a JDK or an Android SDK,** you can use Docker. Building the image
[accepts the Android SDK licences automatically](../tools/docker-build.md#build).
Run `tools/docker-build.sh launcher` (`tools\docker-build.ps1` on Windows) to build the APK in a container
and write it to the same place. The container keeps its own debug key. Android refuses an update signed with another key
(`INSTALL_FAILED_UPDATE_INCOMPATIBLE`). Either build one app the same way every time, or share the key as the guide
shows.

## Build types and signing

Every build is a community build unless `-PoytvOfficial=true` is given. The rules are in
[`launcher/app/oytv-whose-build.gradle`](../launcher/app/oytv-whose-build.gradle).

| | Community build | Official build |
|---|---|---|
| **Selected with** | the default | `-PoytvOfficial=true` |
| **Application id** | `com.ownyourtv.launcher.community`, or the one `-PlauncherApplicationId` names; never the official one | `com.ownyourtv.launcher` |
| **Signed with** | the debug key, or a key of your own; never the release signing key | the release signing key, or nothing with `-PoytvUnsigned=true` |
| **Servers** | none configured by default | the production platform and ad server |
| **On a TV** | a separate app, installed beside the official one | the app viewers install from [ownyourtv.com/install](https://ownyourtv.com/install/) |

**Signing a community build with your own key.** `-PoytvKeystoreProperties=<file>` names a properties file with
`storeFile` (relative to that file), `storePassword`, `keyAlias` and `keyPassword`. Android Studio's "signed APK" dialog
works too.

**The signed official build** needs the release signing key, the private key that signs our releases. It is not in this
repository. [`launcher/release-cert.sha256`](../launcher/release-cert.sha256) holds the SHA-256 fingerprint of the
matching official signing certificate, and the build stops when it is given any other key.

**The unsigned official build** is open to everyone: `-PoytvOfficial=true -PoytvUnsigned=true` makes the same build
without a signature and reads no key. Android does not install an unsigned APK. This build exists to be compared with a
published release, which the rebuild tool below does for you.

**Server addresses.** The official build takes the platform's address from
[`launcher/release-platform.txt`](../launcher/release-platform.txt) and the sponsored screensaver's switch from
[`launcher/release-ad-screensaver.txt`](../launcher/release-ad-screensaver.txt). The ad server's address and channel are
part of the advertising SDK.

By default, a community build has no ad server and no platform, and makes no advertising, update or usage requests. For
testing, you can point it at a test server of your own with `-PoytvAdServer=<address>`,
`-PoytvPlatform=<address>` (the ad server's address when left out) and `-PoytvAdChannel=<channel>`;
`-PoytvAllowCleartext=true` allows plain HTTP. This repository does not include a test server, and naming a server does
not make a community build eligible for revenue sharing.

<a id="rebuilding-a-release-and-checking-it-against-the-source"></a>

## Reproducing and verifying a published release

You can rebuild releases from 160 onwards in this repository and compare them with the official download. A successful run gives you an APK, built on your own computer, that is byte-for-byte identical to the
published release.

### What you need

- **A current Python 3 release, git and Docker** (Docker Desktop on Windows). You need no JDK, no Android SDK and no
  signing key.
- **An ordinary clone of this repository, with its tags.** A source archive without git, or a linked worktree, does not
  work. If a release's tag is missing, run `git fetch --tags`.
- **Network access and about 1.5 GB of disk space** for the build container's image. The first run builds that image,
  which takes a few minutes; later runs reuse it.

The container is x86-64. An Apple Silicon Mac or another ARM computer runs it under emulation; the
[Docker guide](../tools/docker-build.md#on-an-apple-silicon-mac-or-another-arm-computer) has the settings for that.

### Running it

**Before you rebuild**, check that you agree to the Android SDK licences. When Docker builds the image, the
[Dockerfile](../tools/docker/Dockerfile) runs `yes | sdkmanager --licenses` to accept them without prompting you.

Releases are tagged `release-<code>`. To rebuild release 160 on Linux or macOS, run these commands from the
repository's folder.

```bash
git checkout release-160
python3 tools/release/rebuild.py 160
```

On Windows:

```powershell
git checkout release-160
python tools\release\rebuild.py 160
```

### What it does

1. **Checks your clone.** It must be at the release's commit, and `git status` must show no changes. The tool does not
   build a modified tree: that would be a community build.
2. **Downloads the published APK** over HTTPS from the platform address in `launcher/release-platform.txt`.
3. **Starts the build container** ([`tools/docker/Dockerfile`](../tools/docker/Dockerfile)), so that every computer
   builds with the same tools. A different Java version, for example, would produce different code. The Java 21 image is
   fixed by digest, and the revisions of the Android platform and build-tools are checked when the image is built.
4. **Verifies the published APK:** the official application id, the official signing certificate, the version you asked
   for, and that the commit the APK records is both the one your clone is at and the one the tag `release-160` points
   to.
5. **Builds the release's commit** as the official build without a signature. It builds from a fresh copy of that
   commit, so an ignored file in your folder cannot enter the result.
6. **Compares the two files.** An APK's signature is one block of bytes inside the file. The published APK must be the
   APK built here with that block inserted and nothing else changed.

### When the release matches

The tool prints the SHA-256, ends with exit status 0 and writes two files into `work/rebuilt/`:

| File | What it is |
|---|---|
| `ownyourtv-160-unsigned.apk` | The APK built on your computer, without a signature |
| `ownyourtv-160-rebuilt.apk` | The same APK with the existing signature from the published release inserted: a byte-identical copy of the signed release, with the same SHA-256 |

No private signing key is involved. The signature is already part of the published file, and it fits only an APK that is
identical to the one that was signed.

**What this establishes.** The release you checked is reproducible from the tagged launcher source and the published SDK
binary that its build takes. It does not establish what the closed-source SDK does internally;
[advertising.md](advertising.md) describes that, and its source code is not public. The result applies to the release
you checked and to no other. [Limitations](#limitations) has more.

### When it does not

| Outcome | Exit status | What happens |
|---|---|---|
| **Refused** | 1 | A check failed before the build: the clone has changes or is at another commit, the tag is missing, no such release is published, or the APK is not the official release. The message says which, and nothing is built |
| **No match** | 1 | The tool lists the files that differ. The unsigned APK it built is kept for comparison, and no rebuilt APK is written |
| **Could not run** | 2 | Docker is missing, for example, a download was cut off or the build failed. This says nothing about the release |

The tool overwrites only the two result files named above and removes no file that was already in the output folder. If
a rebuilt APK from an earlier run is still there after a mismatch, the tool points out that it is not this run's result.

### Options

- `--apk <file>` verifies a signed APK on your computer instead of downloading one, such as a copy you already have:
  `python3 tools/release/rebuild.py 160 --apk <file>`.
- `--out <folder>` writes the results to another folder.

The text at the top of [`tools/release/rebuild.py`](../tools/release/rebuild.py) describes each step in full.

### Installing the verified APK

**Skip these installation steps on a TV whose device name (`getprop ro.product.device`) is `R4_GTV`, `R3_GTV`, `R3GS` or
`R10G`:** some Acer, Panasonic, Kalley, Artel and PRISM+ sets. With the TV's own launcher off, the screen can
[stay black after a restart](TROUBLESHOOTING.md). The install script refuses them.

Once the release matches, switch back to `main` for the current installer and its Home checks. The verified APK
stays in `work/rebuilt/`. The installer needs [USB debugging on the TV](install/typed-commands.md#before-you-start-on-the-tv)
and the Python environment for the tools. The second command in each example sets up that environment once.
Replace `192.168.1.50` with your TV's address.

**Linux and macOS**

```bash
git checkout main
python3 -m venv tools/venv && tools/venv/bin/pip install -r tools/requirements.txt
APK=work/rebuilt/ownyourtv-160-rebuilt.apk TV_HOST=192.168.1.50 launcher/build-and-install.sh
```

**Windows PowerShell**

```powershell
git checkout main
python -m venv tools\venv; tools\venv\Scripts\python.exe -m pip install -r tools\requirements.txt
powershell -ExecutionPolicy Bypass -File launcher\build-and-install.ps1 -TvHost 192.168.1.50 -Apk work\rebuilt\ownyourtv-160-rebuilt.apk
```

The script does more than copy the app. On the TV it:

- installs the app and starts it.
- attempts to grant it location access, permission to install its own updates, and `WRITE_SECURE_SETTINGS`
  ([what the app uses its permissions for](advertising.md#permissions)). The installer warns if it cannot confirm that
  `WRITE_SECURE_SETTINGS` was granted.
- switches off the TV's own launcher and makes OwnYourTV the Home screen. If Home does not then open OwnYourTV, it
  tries to switch the TV's own launcher back on and make it Home again, and says whether that worked.

Before you disconnect, press Home on the remote and check that a home screen opens. If the script reported that its
recovery was incomplete, follow what it printed: the commands that finish the job are in the file it names, or in the
message itself. They need the debugging connection.

It prints the name of the launcher it switches off (`Stock launcher: ...`). Keep that line: it is useful if you restore
the TV later. [by-hand.md](by-hand.md#doing-it-by-hand) covers connecting to the TV in more detail. When the app is
installed and Home works, [switch debugging off](by-hand.md#isnt-adb-access-a-security-hole).

### Restoring the TV

This route applies no clean-up list and saves no record of the TV, so `tools/restore.sh` is not the way to undo it. Use
the steps for [the install script alone](restore.md#after-the-install-script-alone-with-no-clean-up-list) instead. They
give the TV its screensaver back, then switch the TV's own launcher on and make it Home again, and they end with a
check that it opens. Switch debugging off again afterwards
([how](by-hand.md#isnt-adb-access-a-security-hole)).

The app stays installed. Before you clear its data or uninstall it, make sure the TV's own home screen works, and
connect an account or save your recovery code privately: without either, you may lose access to your guest earnings.

## SDK provenance and dependency verification

The advertising SDK is the proprietary library `com.ownyourtv:sdk`. We publish it at `https://sdk.ownyourtv.com/` as one
compiled library per version, with most of the names inside it shortened. Its source code is not public.
[LICENSE-SDK.txt](../LICENSE-SDK.txt) says what you may do with it, and [advertising.md](advertising.md) describes what
it does on a TV. Every build of the launcher contains it.

**Which SDK a build takes** is recorded in this repository:

- [`launcher/sdk-version.txt`](../launcher/sdk-version.txt) names the version.
- [`launcher/gradle/verification-metadata.xml`](../launcher/gradle/verification-metadata.xml) pins the SHA-256
  fingerprints of the library and of the files that describe it. Gradle stops the build when a file differs.
- [`launcher/settings.gradle`](../launcher/settings.gradle) takes the group `com.ownyourtv` from that address only, and
  nothing else from it.

**The build then checks the SDK again itself**
([`launcher/app/oytv-stamp.gradle`](../launcher/app/oytv-stamp.gradle)), immediately before it packages any APK or
bundle. On both the compile and the runtime classpath, the SDK must be `com.ownyourtv:sdk` in the named version and
consist of exactly one file with the pinned fingerprint. This holds even when Gradle's own verification has been switched
off, by an init script for example. Gradle's automatic replacement of a dependency by an `--include-build` project of
the same name is switched off as well.

**Only the SDK is pinned by fingerprint.** Every other dependency, including the Android Gradle plugin, lint, AAPT2,
AndroidX and dadb, comes from Google's Maven repository, Maven Central or the Gradle Plugin Portal and is trusted
without a fingerprint check. Gradle itself is checked against the SHA-256 in
`launcher/gradle/wrapper/gradle-wrapper.properties` when the wrapper downloads it.

### Building offline

Once a build has downloaded everything, later builds work from Gradle's cache.

The SDK can also come from a folder: `-PoytvSdkRepo=<folder or address>` names another place that holds the same
published files (`com/ownyourtv/sdk/<version>/...`). It takes a folder, relative to `launcher/`, or a `file:` or `https:`
address. The fingerprints decide whether a file is accepted, wherever it comes from. Two things to know:

- The setting covers the SDK only. Gradle and the other dependencies still have to be in Gradle's cache.
- A build from a folder does not fill the cache for the usual address. Keep the folder and the setting until a build has
  fetched the SDK from `https://sdk.ownyourtv.com/` once.

To make the setting permanent, put `oytvSdkRepo=` and the folder's full path (with forward slashes, on Windows too) in
the `gradle.properties` file of your Gradle user home. It then applies to every command-line build on that computer.
When the SDK cannot be fetched, the build says so and names this setting.

## What every APK records about its build

Two entries in an APK's manifest say which SDK it contains and which commit it was built from. You can read them with
`aapt2 dump xmltree --file AndroidManifest.xml <apk>`, from the Android build-tools.

| Entry | Value | Meaning |
|---|---|---|
| `com.ownyourtv.launcher.BUILD_SDK` | `published:<version>` | The published SDK, with its fingerprints checked by Gradle |
| | `unverified:<version>` | Gradle did not check the fingerprints: strict verification was off, the fingerprint file was missing, or `--write-verification-metadata` or `--export-keys` was given |
| `com.ownyourtv.launcher.BUILD_COMMIT` | `commit:<id>` | That commit, with no changes |
| | `commit:<id>+changes` | That commit, but git sees changes in the tree, ignores a file under a module's `src` folder or was told to overlook a change, or a Gradle task was left out with `-x` |
| | `commit:none` | No git, no repository, or a copy of the tree inside another repository |

A build without git still works; it says `commit:none`. After packaging, the build reads both entries back from the file
and asks git again. If they no longer agree, it deletes the file and stops.
The [rebuild tool](releasing.md#the-build-entries-in-detail) also checks the commit against the release tag.

## Limitations

- **A match says what a release was built from, not how it behaves.** It does not replace reading the source, and it
  says nothing about the servers the app talks to.
- **The SDK cannot be rebuilt.** You can verify that a release contains the published SDK binary, but not that binary
  against its source.
- **Shared tools are not examined.** Most dependencies are trusted without a fingerprint, as described above. A match
  cannot reveal a problem in a tool or library that both builds used.
- **The check depends on downloads from others.** If Google replaces the Android packages that our releases are built
  with, a new container image cannot be built, and the tool reports that it could not run.
- **Each release is checked on its own.** This repository includes release tags from 160 onwards.
  The official app also [updates itself](updates.md), so a TV with a verified rebuild later receives releases that you
  have not checked. Verify each one from its own tag.
- **Pre-release verification.** We record whether we performed [the rebuild check](releasing.md#the-rebuild-check)
  before publishing each release. You can run it independently.
