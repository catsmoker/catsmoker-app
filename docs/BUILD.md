# Build From Source

Requirements and commands for building CatSmoker locally.

## Prerequisites

- **Android Studio** (stable).
- **JDK 17**.
- **Android SDK** with the platform/NDK versions referenced below.
- **Android NDK** `28.2.13676358` (set in `app/build.gradle.kts`).

## Key versions

| Item        | Value                    |
| ----------- | ------------------------ |
| AGP         | 9.5.2                    |
| Kotlin      | 2.4.21                   |
| KSP         | 2.3.14                   |
| Compose BOM | 2026.11.01               |
| Min SDK     | 27 (Android 8.1)         |
| Target SDK  | 37                       |
| Compile SDK | 37.2                     |
| Version     | 2.0.10-beta.1 (code 16)  |
| NDK         | 28.2.13676358            |

## Variants

One branch builds two distribution flavors (see `FLAVOR_WORKFLOW.md`):
`full` (complete GitHub app) and `playstore` (Play-safe build). Shared code
lives in `app/src/main/`; variant code in `app/src/full/` / `app/src/playstore/`.
Firebase Analytics is shared (same project, `app/google-services.json` is
gitignored/local-only and must be present to build); ads are per-variant
(Start.io on full, AdMob on playstore).

## Build

From the repository root:

```bash
./gradlew :app:assembleFullDebug :app:assemblePlaystoreDebug
./gradlew :app:assembleFullRelease :app:assemblePlaystoreRelease
```

(On Windows: `.\gradlew.bat …`.)

Debug APKs are produced at:

```
app/build/outputs/apk/full/debug/app-full-debug.apk
app/build/outputs/apk/playstore/debug/app-playstore-debug.apk
```

Release builds are minified (`isMinifyEnabled = true`, `isShrinkResources =
true`); without a gitignored `signing.properties` (storeFile, storePassword,
keyAlias, keyPassword) they stay debug-signed so any clone still builds.

App bundles (`:app:bundleFullRelease`, `:app:bundlePlaystoreRelease`) also
work: ABI splits switch off automatically when a bundle task is requested,
because a bundle already carries every ABI in its base module. Gradle names
the universal split APK `app-full-universal-release.apk`; GitHub releases
publish it as `app-full-release.apk`, the name the self-updater expects.

### Native debug symbols

`buildTypes.release` sets `ndk.debugSymbolLevel = "SYMBOL_TABLE"`, so a bundle
carries the `.sym` files of every library this project builds (the full-only JNI
bridge) under `BUNDLE-METADATA/` inside the `.aab`, and an APK build also writes
`app/build/outputs/native-debug-symbols/<variant>/native-debug-symbols.zip` for
a manual Play upload. The metadata never reaches devices, so install size is
unchanged.

Play Console may still warn “This App Bundle contains native code, and you've
not uploaded debug symbols” for the Play release. Its only native code is
`libandroidx.graphics.path.so` (Compose) and `libdatastore_shared_counter.so`
(DataStore), and both AARs ship those already stripped: no `.symtab` and no
`.debug_*` sections, verified with `llvm-readelf -S` from NDK 28.2.13676358. There
is nothing in this repository to extract or upload for them, and dropping the
libraries would break path rendering on API < 34 and DataStore respectively. The
warning is advisory — it does not block publishing.

## Running unit tests

```bash
./gradlew :app:testFullDebugUnitTest :app:testPlaystoreDebugUnitTest
```

Tests live in `app/src/test/java/com/catsmoker/app/` (shared, runs against
both variants) and `app/src/testFull/` (full-only: spoof/Xposed/Magisk) and
cover pure-Kotlin logic: parsers, config templates, the Magisk module builder,
gaming interventions, and related utilities.

Play-only tests live in `app/src/testPlaystore/`. Run only the focused classes
affected by a task, not this entire example suite by default.

Firebase configuration is shared, but its automatic startup provider is removed.
`AnalyticsConsent` initializes it only after terms have been accepted and a current
opt-in has been saved. It re-applies the saved choice on subsequent launches.
UMP is a pinned Play-only dependency; the account privacy message and production
ad identifiers must be configured separately. See `PLAY_POLICY_REMEDIATION.md`
for focused checks and external gates; a debug test run does not rebuild or
certify release bundles.

## Lint

Android Lint reports errors and warnings without failing the build
(`abortOnError = false`, `checkReleaseBuilds = true`). To check both flavors:

```bash
./gradlew :app:lintFullDebug :app:lintPlaystoreDebug
```

Review the reports under `app/build/reports/`, even when Gradle exits successfully.

For a single source-audit command, run `python tools/audit_app.py`. It inventories
the app and Gradle inputs present in the working tree, runs lint on both debug
flavors, and checks the Play source boundary. It exits nonzero if either lint
report is missing, unreadable, or reports errors; warnings remain in the reports.
Add `--with-unit-tests` to run both full JVM unit suites. The inventory is not a
coverage report: hardware behavior, external services, vendored binaries, and
release artifacts require separate checks.

Review `ProtectedPermissions` findings before changing manifest declarations.
Usage Access depends on `PACKAGE_USAGE_STATS` and a user-granted AppOp.
`WRITE_SECURE_SETTINGS` declares an optional grant users can explicitly make
through ADB; Android does not grant it on install. Removing either declaration
changes supported behavior. See [Security](SECURITY.md) for the grant boundaries.

## Release notes

- `isMinifyEnabled = true` and `isShrinkResources = true` for the release
  build type; without `signing.properties` the release APK stays debug-signed
  (see above).
- **GitHub Release rule**: GitHub Releases must publish ONLY the `full` variant assets: the universal `app-full-release.apk` along with all per-ABI split APK files (`app-full-arm64-v8a-release.apk`, `app-full-armeabi-v7a-release.apk`, `app-full-x86_64-release.apk`). NEVER attach the `playstore` variant (`app-playstore-release.apk` / `.aab`) to GitHub Releases; the Play variant is built exclusively for Google Play Console upload.
- **Ad IDs follow the signing, not the build type.** A release build made with
  the production keystore (from `signing.properties` or Android Studio's signed
  build wizard) serves the production IDs in `local.properties`; every other
  build — debug, and a release build that fell back to AGP's debug key — serves
  only the platform's test IDs. A debug-signed build hitting a real unit is
  invalid traffic, which is the one way to lose an ad account.

  | Build | Full (Start.io) | Play (AdMob) |
  | --- | --- | --- |
  | debug, either key | test app ID `205489527` | Google demo units `ca-app-pub-3940256099942544/*` |
  | release + production key | `STARTIO_APP_ID` | `ADMOB_APP_ID`, `ADMOB_BANNER_ID`, `ADMOB_HOME_PORTRAIT_BANNER_ID`, `ADMOB_HOME_EXPANDED_BANNER_ID`, `ADMOB_HOME_LANDSCAPE_BANNER_ID`, `ADMOB_GAMING_TOOLS_BANNER_ID`, `ADMOB_ABOUT_BANNER_ID` |

  A production build that is missing one of those keys logs a Gradle warning and
  falls back to the test ID for that placement, so a shipping APK can never point
  at a unit nobody configured. Unset Gaming Tools, About and the three Home
  placement banner IDs reuse the Home banner ID (`ADMOB_BANNER_ID`) without a
  warning — the shared unit is still valid, just less granular. AdMob reports per
  ad unit, so each placement gets its own key as soon as you create the unit:
  Home portrait, Home expanded (tablet/desktop dashboard) and Home landscape each
  appear as a separate line in the earnings reports.
  `ADMOB_TEST_DEVICE_ID` (the device hash AdMob prints in logcat)
  is compiled in only for builds that serve test units — a production build
  carries an empty string.
- Nothing's Glyph Developer Kit API key comes from `NOTHING_API_KEY` in
  `local.properties` (both variants; falls back to a dummy that only makes the
  GDK refuse registration). Nothing stopped requiring it from Android 16, so a
  missing key is not a build failure. Nothing publishes no licence text for the
  vendored `app/libs/glyph-matrix-sdk-2.0.aar` — see `GAMING_MODE.md`.

## Troubleshooting

- **NDK not found** — ensure the NDK version above is installed via SDK Manager.
- **Platform/build-tools missing** — let Android Studio sync and install what
  it asks for.
- **Xposed API not resolving** — the `de.robv.android.xposed:api` dependency
  is `fullCompileOnly` (full variant only); it resolves from remote repos and
  only needs to compile, not package.
- **google-services.json missing** — Firebase is shared by both variants, so
  the gitignored `app/google-services.json` must exist locally or configuration
  fails with "File google-services.json is missing". Copy it from a trusted
  checkout (same `com.catsmoker.app` project for both variants).
