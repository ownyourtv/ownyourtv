# Third-party notices

Third-party parts of this repo and of the app are listed in this file or beside the files themselves. CleanYourTV,
which this fork is built on, has its own notice in [LICENSE](LICENSE); the Outfit font, the Fluent Emoji pictures and
the Material icons have theirs in `launcher/`.
The last two sections list the libraries that the release build links into the launcher: those OwnYourTV's own
modules brought in, then AndroidX and the rest.

The notices travel inside the APK, as two text files. `assets/oytv-notices.txt` (committed as
`launcher/app/src/main/assets/oytv-notices.txt`) carries the notices of everything third-party in the launcher. It is
written by `tools/oytv_notices_asset.py` from the list `launcher/oytv-notices.json`, with each licence's text taken
verbatim from the files named here. The release build fails when that list and what the build links differ by a
module or a version (`launcher/app/oytv-notices.gradle`), and `tools/release/release.py` refuses an APK whose copy of
the file is missing or differs. The ad SDK carries the notices of its own third-party parts itself: its own asset is
packed into the published library and reaches the APK as `assets/oytv-sdk-notices.txt`, beside the launcher's.
`tests/test_apk_notices.py` holds this file, the list and the launcher's asset together.

## Material icons

Ten of the launcher's small icons are from Google's Material Design icons
(https://github.com/google/material-design-icons), under the Apache License 2.0: `ic_ethernet`, `ic_input`,
`ic_livetv`, `ic_lock`, `ic_lock_open`, `ic_picture`, `ic_settings`, `ic_swap_vert`, `ic_wifi`, and `ic_av`, which is
adapted from one of them (`settings_input_component`). All are `.xml` files in
`launcher/app/src/main/res/drawable/`. Their notice, with what was changed in them and the licence text, is
[launcher/ICONS-LICENSE-MATERIAL.txt](launcher/ICONS-LICENSE-MATERIAL.txt).

## Libraries linked from Maven Central

Not copied into the repository: Gradle downloads them from Maven Central when the launcher is built, and R8 puts
what is used of them into the APK. The setup module (`launcher/setup`, the assistant that makes OwnYourTV the TV's
Home from the TV itself) uses dadb to talk to the TV's own ADB; dadb is written in Kotlin and brings okio and the
Kotlin standard library with it. Only `DadbShell` uses it, and the version is pinned exactly in
`launcher/setup/build.gradle` (`tests/test_home_setup_module.py`); a new version is a reviewed change. The Kotlin
standard library was in the build before, through AndroidX (`androidx.core:core-ktx`); dadb raises it to 1.9.20.

Each licence is the one its POM declares; the sizes and SHA-256 are of the jars in the Gradle cache
(`~/.gradle/caches/modules-2/files-2.1/`) on 6 December 2026.

| Library | Jar | Bytes | SHA-256 | Licence |
|---|---|---|---|---|
| `dev.mobile:dadb:2.0.0` (https://github.com/mobile-dev-inc/dadb) | `dadb-2.0.0.jar` | 131977 | `14b6a8416f2ff4bfe6138b4a23ee39bc369fcdde088c6275c0d1944176201924` | Apache-2.0 |
| `com.squareup.okio:okio:2.10.0` (https://github.com/square/okio) | `okio-jvm-2.10.0.jar` | 256875 | `a27f091d34aa452e37227e2cfa85809f29012a8ef2501a9b5a125a978e4fcbc1` | Apache-2.0 |
| `org.jetbrains.kotlin:kotlin-stdlib:1.9.20` (https://kotlinlang.org/) | `kotlin-stdlib-1.9.20.jar` | 1718949 | `28a35bcdff46d864f80f346a617e486284b208d17378c41900dfb1de95a90e6c` | Apache-2.0 |
| `org.jetbrains.kotlin:kotlin-stdlib-jdk7:1.9.20` | `kotlin-stdlib-jdk7-1.9.20.jar` | 966 | `c5451d67a27f33afd09913c67e1ceba3897ae70884b24ef0ff71157e55b60865` | Apache-2.0 |
| `org.jetbrains.kotlin:kotlin-stdlib-jdk8:1.9.20` | `kotlin-stdlib-jdk8-1.9.20.jar` | 972 | `f833fcc94f0bb1c31b9e78bd4bda7ea23f579ff3408ae1a94e2eb5747086a2ab` | Apache-2.0 |
| `org.jetbrains:annotations:13.0` (http://www.jetbrains.org) | `annotations-13.0.jar` | 17536 | `ace2a10dc8e2d5fd34925ecac03e4988b2c0f851650c94b8cef49ba1bd111478` | Apache-2.0 |

`org.jetbrains.kotlin:kotlin-stdlib-common:1.9.20` is in the dependency graph too, but brings no jar on Android (its
module metadata has no JVM file); its POM also declares Apache-2.0.

The full text of the Apache License 2.0 is in [launcher/LICENSE-APACHE-2.0.txt](launcher/LICENSE-APACHE-2.0.txt),
copied verbatim from https://www.apache.org/licenses/LICENSE-2.0.txt (SHA-256
cfc7749b96f63bd31c3c42b5c471bf756814053e847c10f3eb003417bc523d30, 11358 bytes). The notice each library gives:

```text
Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.
```

## AndroidX and the other libraries of the release build

The launcher's own dependencies `androidx.recyclerview:recyclerview:1.3.2` and
`androidx.dynamicanimation:dynamicanimation:1.0.0` (declared in `launcher/app/build.gradle`) bring the rest of these
with them. Gradle downloads them from Google's Maven repository and Maven Central; R8 puts what is used of them into
the APK. The list is the release runtime classpath as the Android Gradle plugin records it
(`launcher/app/build/outputs/sdk-dependencies/release/sdkDependencies.txt`) on 9 December 2026. Each licence is the
one its POM declares (for `com.google.guava:listenablefuture:1.0`, its parent POM `guava-parent` 26.0-android, as
its own names none); the text is the Apache License 2.0 above.

| Library | Licence |
|---|---|
| `androidx.annotation:annotation:1.2.0` | Apache-2.0 |
| `androidx.annotation:annotation-experimental:1.1.0` | Apache-2.0 |
| `androidx.arch.core:core-common:2.1.0` | Apache-2.0 |
| `androidx.arch.core:core-runtime:2.1.0` | Apache-2.0 |
| `androidx.collection:collection:1.0.0` | Apache-2.0 |
| `androidx.concurrent:concurrent-futures:1.0.0` | Apache-2.0 |
| `androidx.core:core:1.7.0` | Apache-2.0 |
| `androidx.core:core-ktx:1.5.0` | Apache-2.0 |
| `androidx.customview:customview:1.0.0` | Apache-2.0 |
| `androidx.customview:customview-poolingcontainer:1.0.0` | Apache-2.0 |
| `androidx.documentfile:documentfile:1.0.0` | Apache-2.0 |
| `androidx.dynamicanimation:dynamicanimation:1.0.0` | Apache-2.0 |
| `androidx.legacy:legacy-support-core-utils:1.0.0` | Apache-2.0 |
| `androidx.lifecycle:lifecycle-common:2.3.1` | Apache-2.0 |
| `androidx.lifecycle:lifecycle-livedata:2.0.0` | Apache-2.0 |
| `androidx.lifecycle:lifecycle-livedata-core:2.0.0` | Apache-2.0 |
| `androidx.lifecycle:lifecycle-runtime:2.3.1` | Apache-2.0 |
| `androidx.lifecycle:lifecycle-viewmodel:2.0.0` | Apache-2.0 |
| `androidx.loader:loader:1.0.0` | Apache-2.0 |
| `androidx.localbroadcastmanager:localbroadcastmanager:1.0.0` | Apache-2.0 |
| `androidx.print:print:1.0.0` | Apache-2.0 |
| `androidx.recyclerview:recyclerview:1.3.2` | Apache-2.0 |
| `androidx.versionedparcelable:versionedparcelable:1.1.1` | Apache-2.0 |
| `com.google.guava:listenablefuture:1.0` | Apache-2.0 |

`org.jetbrains.kotlin:kotlin-bom:1.9.20` is in the graph too, a list of versions with no code (Apache-2.0 by its
POM).
