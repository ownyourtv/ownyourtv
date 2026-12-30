# The whole Android toolchain, so the host needs nothing but Docker.
# Java 21, at one exact image: a release is rebuilt in this container and compared byte for byte
# with the published file (tools/release/rebuild.py), and another Java version gives other code.
# The digest is what fixes the image; a tag alone moves to a newer one. The host JDK is never read.
FROM eclipse-temurin:21-jdk@sha256:a23dfdaf46f0fed2a5332565fe504fc02cfe0149ca68f6a58722ab96020cf68d

ARG CMDLINE_TOOLS_VERSION=11076708
ARG COMPILE_SDK=34
ARG BUILD_TOOLS=34.0.0

ENV ANDROID_HOME=/opt/android-sdk \
    ANDROID_SDK_ROOT=/opt/android-sdk \
    GRADLE_USER_HOME=/gradle \
    DEBIAN_FRONTEND=noninteractive

# python3 runs tools/release/rebuild.py inside the container.
RUN apt-get update \
    && apt-get install -y --no-install-recommends unzip curl make git python3 \
    && rm -rf /var/lib/apt/lists/*

# sdkmanager insists on living at cmdline-tools/latest, and the zip unpacks to
# cmdline-tools/, so the move is not cosmetic.
RUN mkdir -p "$ANDROID_HOME/cmdline-tools" \
    && curl -fsSL -o /tmp/cmdline-tools.zip \
    "https://dl.google.com/android/repository/commandlinetools-linux-${CMDLINE_TOOLS_VERSION}_latest.zip" \
    && unzip -q /tmp/cmdline-tools.zip -d "$ANDROID_HOME/cmdline-tools" \
    && mv "$ANDROID_HOME/cmdline-tools/cmdline-tools" "$ANDROID_HOME/cmdline-tools/latest" \
    && rm /tmp/cmdline-tools.zip

ENV PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$PATH"

# Licences are accepted here so no build ever stops on a prompt.
RUN yes | sdkmanager --licenses > /dev/null \
    && sdkmanager --install \
    "platform-tools" \
    "platforms;android-${COMPILE_SDK}" \
    "build-tools;${BUILD_TOOLS}" \
    && sdkmanager --list_installed

# A rebuilt release must come out of the same Android files as the published one, and sdkmanager
# installs whatever revision Google offers under these two names on the day. When Google replaces
# one, the image's build stops here instead of building something that does not match.
ARG PLATFORM_REVISION=3
ARG BUILD_TOOLS_REVISION=34.0.0
RUN check_revision() { \
        found="$(sed -n 's/^Pkg\.Revision=//p' "$ANDROID_HOME/$1/source.properties")"; \
        [ "$found" = "$2" ] && return 0; \
        echo "ERROR: Google's download for $1 is revision ${found:-unknown}, and our releases are built with revision $2." >&2; \
        echo "A release rebuilt with other Android files may not match the published one, so the image's build stops here." >&2; \
        echo "A build of your own, which need not match a release, can go on: add --build-arg $3=${found:-unknown} to docker build." >&2; \
        return 1; \
    }; \
    check_revision "platforms/android-${COMPILE_SDK}" "$PLATFORM_REVISION" PLATFORM_REVISION \
    && check_revision "build-tools/${BUILD_TOOLS}" "$BUILD_TOOLS_REVISION" BUILD_TOOLS_REVISION

# The Gradle home is a named volume at run time. Making it world-writable here
# lets the container run as the caller's uid without root-owned files landing
# in the mounted source tree.
RUN mkdir -p /gradle && chmod 777 /gradle
RUN chmod -R a+rX "$ANDROID_HOME"

# Running as the caller's uid means there is no passwd entry and HOME falls back
# to "/", which is root-owned: the Android Gradle Plugin then dies trying to
# create /.android. Point both at the writable Gradle volume instead.
ENV HOME=/gradle \
    ANDROID_USER_HOME=/gradle/.android

WORKDIR /workspace
