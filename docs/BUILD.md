# Build From Source

Requirements, commands and release notes for building CatSmoker locally. For how the
code is organized see [ARCHITECTURE.md](ARCHITECTURE.md); for permission and privacy
handling see [PRIVACY_AND_PERMISSIONS.md](PRIVACY_AND_PERMISSIONS.md).

## Contents

- [Prerequisites](#prerequisites)
- [Key versions](#key-versions)
- [Variants](#variants)
- [Build](#build)
- [Local configuration](#local-configuration)
- [Release manifest guard](#release-manifest-guard)
- [Running unit tests](#running-unit-tests)
- [Lint](#lint)
- [Release checklist](#release-checklist)
- [Troubleshooting](#troubleshooting)

## Prerequisites

- **Android Studio** (stable) or a standalone Android SDK setup.
- **JDK 21** for the Gradle daemon toolchain. Kotlin/Java bytecode targets **Java 17**
  (`compileOptions` in `app/build.gradle.kts`); Android Studio's bundled JBR is fine.
- **Android SDK** with the platform/build-tools for Compile SDK 37.2.
- **Android NDK** `28.2.13676358` (pinned in `app/build.gradle.kts`; used with
  `ndk-build`, CMake is not required).
- **`app/google-services.json`** (gitignored, local-only). Both flavors use the same
  Firebase project, and Gradle configuration fails without this file.

On Windows, use `.\gradlew.bat` and, if the default JVM is rejected, point
`JAVA_HOME` at Android Studio's bundled runtime:

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
```

## Key versions

| Item              | Value                                  |
| ----------------- | -------------------------------------- |
| AGP               | 9.5.3                                  |
| Gradle wrapper    | 9.9.3                                  |
| Kotlin            | 2.5.0                                  |
| KSP               | 2.3.14                                 |
| Compose BOM       | 2026.12.00                             |
| Min SDK           | 27 (Android 8.1)                       |
| Target SDK        | 37                                     |
| Compile SDK       | 37.2                                   |
| Version           | 2.1.1 (code 22)                        |
| NDK               | 28.2.13676358                          |
| Java bytecode     | 17                                     |
| Gradle daemon JVM | 21 (`gradle/gradle-daemon-jvm.properties`) |

## Variants

One branch builds two distribution flavors (see [FLAVOR_WORKFLOW.md](FLAVOR_WORKFLOW.md)):
`full` (complete GitHub app) and `playstore` (Play-safe build). Shared code lives in
`app/src/main/`; variant code lives in `app/src/full/` and `app/src/playstore/`.

Firebase Analytics is shared (same project, same `app/google-services.json`); ads are
per-variant (Start.io on `full`, AdMob on `playstore`). Only the locales listed in
`app/build.gradle.kts` (`localeFilters`) and `app/src/main/res/xml/locales_config.xml`
are packaged; the in-app picker is driven by `Languages.SHIPPED_TAGS`. See
[FLAVOR_WORKFLOW.md](FLAVOR_WORKFLOW.md) for the flavor boundaries and how to add
feature code, resources, tests and dependencies.

## Build

From the repository root:

```bash
./gradlew :app:assembleFullDebug :app:assemblePlaystoreDebug
./gradlew :app:assembleFullRelease :app:assemblePlaystoreRelease
```

On Windows:

```powershell
.\gradlew.bat :app:assembleFullDebug :app:assemblePlaystoreDebug
```

Debug builds write per-ABI split APKs plus a universal APK:

```text
app/build/outputs/apk/full/debug/
  app-full-universal-debug.apk
  app-full-arm64-v8a-debug.apk
  app-full-armeabi-v7a-debug.apk
  app-full-x86_64-debug.apk

app/build/outputs/apk/playstore/debug/
  app-playstore-universal-debug.apk
  app-playstore-arm64-v8a-debug.apk
  app-playstore-armeabi-v7a-debug.apk
  app-playstore-x86_64-debug.apk
```

Release builds are minified (`isMinifyEnabled = true`, `isShrinkResources = true`).
Without a gitignored `signing.properties` (`storeFile`, `storePassword`, `keyAlias`,
`keyPassword`) they stay debug-signed so any clone still builds. Play Store release
tasks (`assemblePlaystoreRelease`, `bundlePlaystoreRelease`) are the exception: they
fail fast until the upload keystore is configured.

App bundles (`:app:bundleFullRelease`, `:app:bundlePlaystoreRelease`) also work: ABI
splits switch off automatically when a bundle task is requested because a bundle
already carries every ABI in its base module. The full universal APK is named
`app-full-universal-release.apk`; GitHub releases publish it as
`app-full-release.apk`, the filename the self-updater expects.

### Native debug symbols

`buildTypes.release` sets `ndk.debugSymbolLevel = "SYMBOL_TABLE"`, so an `.aab`
carries the `.sym` files of every library this project builds (the full-only JNI
bridge) under `BUNDLE-METADATA/`. An APK build also writes
`app/build/outputs/native-debug-symbols/<variant>/native-debug-symbols.zip` for a
manual Play upload. The metadata never reaches devices, so install size is unchanged.

Play Console may still warn “This App Bundle contains native code, and you've not
uploaded debug symbols” for the Play release. Its only native code is
`libandroidx.graphics.path.so` (Compose) and `libdatastore_shared_counter.so`
(DataStore); both AARs ship those libraries already stripped (no `.symtab` and no
`.debug_*` sections, verified with `llvm-readelf -S` from NDK 28.2.13676358). There
is nothing in this repository to extract or upload for them, and dropping the
libraries would break path rendering on API < 34 and DataStore respectively. The
warning is advisory and does not block publishing.

## Local configuration

| File / property | Purpose |
| --- | --- |
| `app/google-services.json` | Required for both flavors; same Firebase project. Copy from a trusted checkout. |
| `signing.properties` | Optional production keystore (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`; template: `signing.properties.example`). Missing ⇒ debug-signed release; `verifyPlaystoreReleaseSigning` blocks Play release builds without it. Values still set to `CHANGE_ME` count as unset. Keep the keystore outside the repo and point `storeFile` at it with forward slashes. |
| `local.properties` | Optional `sdk.dir`, `NOTHING_API_KEY` and the full-flavor `STARTIO_APP_ID`; never commit this file. |
| `secrets.properties` | Git-ignored Play AdMob units (template: `secrets.properties.example`). Required by Play release builds. |
| `STARTIO_APP_ID` | Full release Start.io app ID. |
| `ADMOB_APP_ID`, `ADMOB_BANNER_ID` | Play release AdMob application and Home banner IDs, from `secrets.properties`.
| `ADMOB_HOME_PORTRAIT_BANNER_ID`, `ADMOB_HOME_EXPANDED_BANNER_ID`, `ADMOB_HOME_LANDSCAPE_BANNER_ID` | Optional Home banner placements; unset placements silently reuse `ADMOB_BANNER_ID`. |
| `ADMOB_GAMING_TOOLS_BANNER_ID`, `ADMOB_ABOUT_BANNER_ID` | Optional Gaming Tools/About banner placements; missing values log a Gradle warning and reuse `ADMOB_BANNER_ID`. |
| `ADMOB_TEST_DEVICE_ID` | Test-build AdMob device hash. A production build always compiles an empty value; use `-PadsTestDevice=<hash>` for a one-off diagnostic build against a production unit. |
| `NOTHING_API_KEY` | Nothing Glyph Developer Kit key (both flavors). Missing ⇒ dummy value; registration fails and LEDs stay dark, never a build failure. |

### Ad IDs and signing

Ads follow the build type per flavor:

- **Play (AdMob)** reads `secrets.properties` for release builds and compiles Google's
  sample units for every debug build, so a test build can never request a real ad.
  `verifyPlaystoreReleaseAdsSecrets` fails a Play release build when
  `secrets.properties` is missing or still contains the sample publisher
  `3940256099942544`. Unset Home placement banner IDs reuse `ADMOB_BANNER_ID`.
- **Full (Start.io)** still follows the signing key: only a release build signed with
  the production keystore (`signing.properties` or Android Studio's signed-build
  wizard) compiles `STARTIO_APP_ID`; everything else serves the test app ID
  `205489527`. A production build missing the key logs a Gradle warning and falls
  back to the test ID.
- A debug-signed build hitting a real ad unit is invalid traffic and can lose the ad
  account. Never ship an unsigned/debug-signed build to users.

| Build | Full (Start.io) | Play (AdMob) |
| --- | --- | --- |
| debug, either key | test app ID `205489527` | Google demo units `ca-app-pub-3940256099942544/*` |
| release + production key | `STARTIO_APP_ID` | `ADMOB_APP_ID`, `ADMOB_BANNER_ID`, `ADMOB_GAMING_TOOLS_BANNER_ID`, `ADMOB_ABOUT_BANNER_ID` from `secrets.properties` |

### Privacy and consent dependencies

Firebase configuration is shared, but its automatic startup provider is removed.
`AnalyticsConsent` initializes it only after terms have been accepted and a current
opt-in has been saved, then re-applies the saved choice on later launches. UMP is a
pinned Play-only dependency; the account privacy message and production ad
identifiers must be configured separately in Play Console. A debug unit-test run
does not rebuild or certify release bundles.

Nothing publishes no licence text for the vendored
`app/libs/glyph-matrix-sdk-2.0.aar`; see [GAMING_WORKSPACE.md](GAMING_WORKSPACE.md)
for the project's capability notes.

## Release manifest guard

`testFullReleaseManifestSecurity` and `testPlaystoreReleaseManifestSecurity` are
registered as `ReleaseManifestSecurityTest` tasks in `app/build.gradle.kts`. They run
automatically on release `assemble`, `bundle` and `check` tasks. The tasks hard-code
the allowed permissions and exported components for each flavor; adding a permission
or exported component requires updating that task.

The guard also rejects `BIND_NOTIFICATION_LISTENER_SERVICE` in every release and
rejects `VpnFirewallService` / `BIND_VPN_SERVICE` in the Play release. See
[FLAVOR_WORKFLOW.md](FLAVOR_WORKFLOW.md) for the flavor boundary rules and
[GAMING_WORKSPACE.md](GAMING_WORKSPACE.md) for the privilege/capability matrix.

## Running unit tests

```bash
./gradlew :app:testFullDebugUnitTest :app:testPlaystoreDebugUnitTest
```

Run only the focused classes affected by a task rather than the entire suite by
default. A single shared test class:

```bash
./gradlew :app:testFullDebugUnitTest --tests "com.catsmoker.app.screens.gaming.GameSettingsTest"
```

- Shared tests live in `app/src/test/java/com/catsmoker/app/` and run against both
  flavors. They cover pure-Kotlin logic such as parsers, FileService codec policy,
  permission requirement rules, game settings, audio and crosshair style behavior.
- `src/test/` must not reference `full`-only classes.
- Variant-specific tests belong in `app/src/testFull/` (full-only: spoof/Xposed/
  Magisk) and `app/src/testPlaystore/` (Play-only: Billing/AdMob policy). Those two
  directories are gitignored and local-only; a clean clone only contains the shared
  suite.

## Lint

Android Lint reports errors and warnings without failing the build
(`abortOnError = false`, `checkReleaseBuilds = true`). Check both flavors:

```bash
./gradlew :app:lintFullDebug :app:lintPlaystoreDebug
```

Review the reports under `app/build/reports/`, even when Gradle exits successfully.

Review `ProtectedPermissions` findings before changing manifest declarations.
`PACKAGE_USAGE_STATS` requires a user-granted AppOp, and `WRITE_SECURE_SETTINGS`
declares an optional grant users can make explicitly through ADB; Android does not
grant it on install. Removing either declaration changes supported behavior. Grant
boundaries and live requirement handling are implemented in
`app/src/main/java/com/catsmoker/app/platform/permissions/`; manifest declarations
live in `app/src/main/AndroidManifest.xml`, `app/src/full/AndroidManifest.xml` and
`app/src/playstore/AndroidManifest.xml`.

### Local-only audit tools

This public tree does not include a `tools/` directory. Local development checkouts
may add ignored helpers such as `tools/audit_app.py`,
`tools/check_playstore_boundary.py` and `tools/inspect_distribution_artifact.py`.
They are not required to build or test the app, and commands that name them only
work when those local copies are present. Any dated audit report applies only to the
artifact it inspected; a new build or dependency change needs a fresh check.

## Release checklist

- **GitHub Release rule**: publish ONLY `full` variant assets — the universal
  `app-full-release.apk` plus the per-ABI split APKs
  (`app-full-arm64-v8a-release.apk`, `app-full-armeabi-v7a-release.apk`,
  `app-full-x86_64-release.apk`). NEVER attach a `playstore` artifact
  (`app-playstore-release.apk` / `.aab`) to GitHub Releases; the Play variant is
  built exclusively for Google Play Console.
- Build release artifacts with the production signing key and production ad IDs
  before publishing; verify the signing certificate and that no test IDs were used.
- Google Play uploads use the Play AAB (`:app:bundlePlaystoreRelease`). Play policy
  omissions (no `MANAGE_EXTERNAL_STORAGE`, no `VpnFirewallService`, Data Saver
  instead of VPN) are enforced by the manifest guard and described in
  [FLAVOR_WORKFLOW.md](FLAVOR_WORKFLOW.md).
- `isMinifyEnabled = true` and `isShrinkResources = true` apply to release builds;
  without `signing.properties` the release APK stays debug-signed.

## Troubleshooting

- **NDK not found** — install NDK `28.2.13676358` via SDK Manager.
- **Platform/build-tools missing** — let Android Studio sync and install the
  requested SDK 37.2 components.
- **Wrong JVM / toolchain error** — install JDK 21 and set `JAVA_HOME` as shown
  above; do not rely on an older system JDK.
- **Xposed API not resolving** — `de.robv.android.xposed:api` is `fullCompileOnly`
  (full variant only); it resolves from remote repositories and must compile but is
  never packaged.
- **`google-services.json` missing** — Firebase is shared by both flavors, so the
  gitignored `app/google-services.json` must exist locally or configuration fails
  with "File google-services.json is missing". Copy it from a trusted checkout.
