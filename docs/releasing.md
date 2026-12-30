# OwnYourTV releases

The first release you can verify from this repository is 160. Each release has a numbered Git tag.
For example, `release-160` identifies the source used to build release 160.

## The rebuild check

Choose the tag for your version and follow the [rebuild instructions](building.md#reproducing-and-verifying-a-published-release).
The tool compares your build with the official download. Later changes to `main` won't affect that release.

A successful rebuild produces a byte-for-byte copy of the signed app, with the same eligibility for
advertising, earnings and updates. You can verify which SDK binary the app includes. Its source code
is private.

We normally compare each release with a rebuild before publishing it. If we skip this step, we record
that decision. You can still run the check yourself.

## The build entries in detail

The signed APK records the exact Git commit and the version of the proprietary advertising SDK.
The [build guide](building.md#what-every-apk-records-about-its-build) explains how to read both entries.
The rebuild tool checks that the tag, the source you checked out and the APK all name the same commit.

[Install OwnYourTV](https://ownyourtv.com/install/) · [Updates and usage reports](updates.md)
