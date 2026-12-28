# Architecture overview

This guide maps how CatSmoker's shared Android module is organized and how a request
moves from startup through navigation, privileged execution and the Gaming Mode
pipeline. It describes the current source tree; build commands and release checks live in
[BUILD.md](BUILD.md), flavor rules in [FLAVOR_WORKFLOW.md](FLAVOR_WORKFLOW.md), and data
handling in [PRIVACY_AND_PERMISSIONS.md](PRIVACY_AND_PERMISSIONS.md).

## Contents

- [Source layout](#source-layout)
- [Startup and application lifecycle](#startup-and-application-lifecycle)
- [Navigation and screens](#navigation-and-screens)
- [Dependency injection and service seams](#dependency-injection-and-service-seams)
- [Privilege and permission model](#privilege-and-permission-model)
- [Spoofing and memory hooks: three pillars](#spoofing-and-memory-hooks-three-pillars)
- [Gaming and automation pipeline](#gaming-and-automation-pipeline)
- [Settings and local persistence](#settings-and-local-persistence)
- [Telemetry and diagnostics](#telemetry-and-diagnostics)
- [Distribution and localization](#distribution-and-localization)
- [Related guides](#related-guides)

## Source layout

The app is a single Gradle module (`:app`) written in Kotlin with Jetpack Compose and
Hilt, with `minSdk 27`. Shared code is under `app/src/main`; flavor-specific code is
under `app/src/full` and `app/src/playstore`.

```text
app/src/
├── main/java/com/catsmoker/app/
│   ├── application/   # startup, appearance/locales, privacy/consent, navigation, DI, sharing
│   ├── features/      # reusable feature logic (for example file engineering service codecs)
│   ├── format/        # small formatting and failure helpers
│   ├── integrations/  # shared integration seams (ads, and other third-party adapters)
│   ├── logging/       # log parsing and formatting
│   ├── platform/      # shell, permissions, storage, display, device, apps, io, thermal
│   ├── screens/       # Compose screens and feature state
│   ├── system/        # Application, MainActivity, system configuration helpers
│   ├── telemetry/     # MetricsEngine, metric parsers and models
│   └── ui/            # theme and reusable Compose components
├── main/res/          # shared resources, split strings_*.xml, locale tables
├── main/jni/Android.mk# native build selector
├── full/              # Full-only Kotlin, resources, manifest and native sources
└── playstore/         # Play-only Kotlin, resources and manifest overrides
```

Feature screens live in `screens/` (`about`, `donate`, `editgamefiles`, `gaming`,
`home`, `legal`, `logs`, `permissions`, `settings`). The `screens/gaming/` tree is
the largest area and contains the Gaming Tools workspace (`GAMING_WORKSPACE.md`) plus
its engines: mode, display, audio, automation, cache, cleaning, compilation, crosshair,
glyph, graphics, network, performance overlay and schedule.

Flavor differences are kept behind same-FQN seams rather than shared-code checks. For
example, `ProfileShareHandler`, `AdsInit`, `AdManager`, `DistributionPrivacyGate`,
`StorageAccess` and `VariantCapabilities` have `main`, `full` and/or `playstore`
implementations with identical package and signature. Shared code never imports a class
that exists only in `src/full`. See [FLAVOR_WORKFLOW.md](FLAVOR_WORKFLOW.md) for the
complete boundary rules.

## Startup and application lifecycle

`system/CatsmokerApp.kt` is the Hilt application (`@HiltAndroidApp`) and also a
WorkManager `Configuration.Provider`, because the default WorkManager initializer is
removed in the manifest so `HiltWorkerFactory` can construct `@HiltWorker` workers. The
configuration is built lazily per read, not in `onCreate`.

Order of startup work:

1. **`attachBaseContext`** applies `LocaleHelper.wrap(base)` so the saved language also
   reaches app-context resources (services and notifications), then initializes
   `AppearanceStore` with the wrapped context.
2. **`onCreate`** opts libsu into stderr redirection and sets a 30-second default shell
   timeout, starts `PermissionManager`, pre-warms `MetricsEngine` on a background
   dispatcher, deletes the removed legacy `AutoForceStopPrefs` preference file, and runs
   `AnalyticsConsent.sync(this)` so the stored analytics choice is applied (or, when
   disabled, does not initialize Firebase).
3. **Diagnostics and recovery** start an own-UID log reader through
   `AppLogCollector.ensureStarted()`, install `CrashLogStore`, and ask
   `BootRecoveryReceiver` to enqueue recovery work for suspended apps left behind by a
   previous session.
4. **Deferred work** runs from `CatsmokerApp.initDeferredTasks()`, called by
   `MainActivity` once the startup screen finishes. It waits 500 ms on the IO
   dispatcher, pre-warms `MetricsEngine`, and calls the flavor `AdsInit` seam. Full
   initializes Start.io here; Play's `AdsInit` is deliberately inert because Play
   initializes Mobile Ads only through the Activity-owned consent gate.

`system/MainActivity.kt` installs the splash screen, increments the launch count,
handles incoming intents, and chooses the navigation start destination: a first run
(`app_prefs:is_first_run`) starts at `Routes.PERMISSION`, otherwise at `Routes.MAIN`.
The Activity's `attachBaseContext` also wraps its context with `LocaleHelper.wrap`.

While the Activity runs it:

- shows `StartupScreen` on a fresh launch, then calls `initDeferredTasks()`;
- shows the **What's New** dialog after an app update when release notes exist for the
  installed version (`AppVersionTracker` + `ReleaseNotesRepository`);
- shows the voluntary support prompt on schedule (every fifth launch, with a
  "never ask again" option from its second showing);
- handles `ACTION_SEND` / `ACTION_VIEW` device-profile shares through the variant
  `ProfileShareHandler` (Full parses marked `.catsmoker.json` content into an inbox;
  Play is a no-op);
- turns the overlay pill's `ACTION_OPEN_OVERLAY_SETTINGS` intent into a one-shot
  `NavigationRequests.gamingSection` request for the Overlays section;
- hosts `AppNavHost` and, beside it, `DistributionPrivacyGate` (Play's UMP consent gate;
  a no-op in Full).

## Navigation and screens

`application/navigation/Routes.kt` owns the route names and `AppNavHost.kt` wires them
to Compose destinations. Navigation transitions are disabled; destinations are:

| Route | Destination |
| --- | --- |
| `main` | Home dashboard and entry points |
| `permission` | First-run onboarding wizard or the permission checklist opened from Settings |
| `gaming_tools` (optional `?section=<id>`) | Gaming Tools workspace |
| `crosshair_library` | Crosshair gallery and designer |
| `edit_game_files` | File Engineering / game configuration editor |
| `spoofGraph(navController)` | Variant destination seam: Full spoof graph, Play empty block with the same FQN |
| `about`, `licenses`, `privacy`, `terms` | About, open-source licenses, in-app legal screens |
| `settings`, `settings_language` | Settings and language picker |
| `logs` | Live system logs and diagnostic export |
| `donate` | Donation links |

A `gaming_tools?section=` argument is a `GamingSection` id, not a separate route, so
external or overlay entry points can land directly on a section. Screen destinations
keep their state in Hilt ViewModels and feature stores; the navigation layer only passes
callbacks and route arguments.

## Dependency injection and service seams

Hilt modules install into the singleton component. The main modules are:

| Module | Provides |
| --- | --- |
| `application/di/EngineModule.kt` | Singletons `MetricsEngine` (with `ShellRunner`, refresh-rate provider, diagnostics and `GamingModeObservation` active package) and `GamingEngine` (shell, background-data restrictor, game interventions, suspend stores, refresh controller, `GameSettingsStore`, observation) |
| `application/di/ServiceModule.kt` | Singletons `AudioBoostController`, `AudioBackendProvider` and `LogcatStreamer` |
| `playstore: integrations/ads/PlayReviewModule.kt`; `full: integrations/ads/NoOpInAppReviewManager.kt` | Play review flow adapter (Play compiles the real one; Full compiles the no-op) |

`ServiceModule`'s `AudioBackendProvider` selects an audio backend per operation: a
privileged Shizuku/root `UserService` backend when available, otherwise the app-UID
`dumpsys` + `DynamicsProcessing` path, and swaps when access changes. `LogcatStreamer`
is injectable so unit tests can replace the process reader. Other features use
constructor injection for stores, repositories and shell access; ViewModels are
`@HiltViewModel` and screens collect their `StateFlow` state with lifecycle awareness.

Variant construction and variant entry points are wired through the same-FQN seams
described in [FLAVOR_WORKFLOW.md](FLAVOR_WORKFLOW.md); for example, `AppNavHost` calls
`spoofGraph(navController)` from both flavors, and `MainActivity` calls
`ProfileShareHandler` without referencing spoof classes.

## Privilege and permission model

`platform/shell/ShellRunner.kt` is the single entry point for privileged execution.
It prefers **root**, then **Shizuku**, then an explicitly requested unprivileged
app-UID libsu shell, and never retries downward after a root path fails. Results carry
the backend transport (`APP`, `SHIZUKU`, `DIRECT_ROOT`), exit code, stdout/stderr, and a
distinct `NO_PRIVILEGE` result (exit code `-2`) when a caller forbids the app fallback.
Root and Shizuku access are managed by `RootAccess` and `ShizukuAccess`; their state is
re-exported through `PermissionManager` for screens and requirement checks.

Privileged helper work (for example file or audio `UserService` calls through
`IFileService`) is only bound for a verified Shizuku session matching the expected
session, so a stale grant or a different server UID is not reused. The capability matrix
in [GAMING_WORKSPACE.md](GAMING_WORKSPACE.md) records what each UID may do; the app
does not promote a Shizuku UID to a general write backend without operation-specific
verification.

`platform/permissions/PermissionManager.kt` is a process-wide singleton that probes the
OS state live rather than trusting an earlier result. It tracks `AppPermission` values
(`NOTIFICATIONS`, `RECORD_AUDIO`, `BLUETOOTH`, `LEGACY_STORAGE`, `ALL_FILES`,
`BATTERY_EXEMPTION`, `OVERLAY`, `USAGE`, `DO_NOT_DISTURB`, `WRITE_SETTINGS`,
`WRITE_SECURE_SETTINGS`, `DEVELOPER_OPTIONS`), registers app-op/content observers and
an activity lifecycle callback to refresh on foreground return, and combines Android
grants with feature consent in `AndroidAccess` (for example, `canMonitorGames` requires
both usage consent and the usage app-op). Storage availability follows the flavor seam:
Full can use Android 11+ `MANAGE_EXTERNAL_STORAGE`; Play reports it unavailable and
uses SAF/MediaStore. Legacy external-storage permissions only apply on API 27–29.

`platform/permissions/RequirementGate.kt` evaluates feature requirements declaratively:
Android permissions, feature consent keys, `Root`, `Shizuku`, root-or-Shizuku variants,
`WriteSettings`/`WriteSecureSettings` alternatives, VPN consent (Full), install-unknown-
apps (Full), SAF URI grants, and `AnyOf` alternatives. It reports satisfied, missing and
unsupported items with a fix type so a tool can show a real next step instead of failing
silently. The privacy side of these gates is covered in
[PRIVACY_AND_PERMISSIONS.md](PRIVACY_AND_PERMISSIONS.md).

## Spoofing and memory hooks: three pillars

The Full variant's `Spoofing & Hooks` destination (`screens/spoofing/`) is deliberately split into
three independent pillars. A feature belongs to exactly one of them, and a change in one pillar
never silently changes another.

| Pillar | Scope | Where it runs | Access |
|---|---|---|---|
| **File Engineering** (`screens/editgamefiles/`) | Disk-level configuration and save edits — the game's own files are rewritten | The app process + shell/SAF | Root, Shizuku or SAF |
| **Device Identity** (`screens/spoofing/profiles`, `…/appassignment`) | OS-level device identity: `Build.*`, system properties, `getprop`, GL strings, per-app profiles | Xposed module (`XposedModule.kt`) or a generated Magisk module | Root + an Xposed framework |
| **Engine & Memory Hooks** (`screens/spoofing/hooks`, `…/games`) | In-memory runtime method hooks for game engines — nothing is written to disk | Xposed module, inside the game's process | Root + LSPosed/Vector |

### The consent rule for memory hooks

Every memory hook is a user toggle, OFF by default, persisted to a `Settings.Global` flag
(`MemoryHooks.kt`) because the module runs inside the target game's own
process and cannot read this app's private preferences. `XposedModule.reload()` installs a hook
only when the package passes the system-package and Safe Mode gates **and** its global flag (`catsmoker_unity_fps_enabled` or `catsmoker_unreal_hook_enabled`) is `"1"`; a disabled hook logs that it is disabled
and installs nothing. An app being in the Xposed scope is not consent. A spoof profile assignment
is not consent for a memory hook either. Safe Mode skips both device spoofing and universal memory hooks for excluded apps.

| Universal Hook | Global Flag | What it does | Toggle |
|---|---|---|---|
| **Universal Unity FPS Uncap** | `catsmoker_unity_fps_enabled` / `catsmoker_unity_fps_target` | Raises Unity's target frame rate (90 / 120 / Unlimited) | Spoofing & Hooks → Engine & Memory Hooks |
| **Unreal Tencent GPM Tier Unlock** | `catsmoker_unreal_hook_enabled` | Forces Tencent GPM device level 6 / quality tier 7 for UE4/UE5 | Spoofing & Hooks → Engine & Memory Hooks |

`UnityFrameRateDelivery` also runs for any package with an assigned spoof profile (raise-only,
inside that game's process); that is the Device Identity pillar's own frame-rate delivery, and the
OneState switch is the additional gate on the explicit OneState hook.

### Cross-linking rule

A game that needs both pillars must say so in both places instead of selling either as complete:

- **File Engineering → hooks.** A game editor that owns only disk values carries a note naming the
  RAM hook that lifts the remaining cap (OneState RP's editor links to the hooks screen).
- **Hooks → File Engineering.** A memory-hook entry carries a note pointing at the game's disk
  configuration for textures and quality presets.

`memoryHooksRoute()` (same-FQN `main`/`full`/`playstore` seam) is the only link shared code uses;
the Play variant returns an empty route so the cross-link is hidden instead of navigating to a
destination the Play build does not contain.

## Gaming and automation pipeline

All gaming activation paths — manual Gaming Mode, the automatic game monitor, the
Automation workspace, external broadcasts/Activity requests and shortcuts — converge on
the same pipeline:

```text
GameAutomation -> GamingModeJobRunner -> GamingEngine
```

- **`GamingModeJobRunner`** owns an application-process coroutine scope with no parent
  job, so a ViewModel being cleared cannot cancel a half-written activation or restore.
  It activates/deactivates the engine, starts `GamingModeService` only after the engine
  reaches `GamingModeState.Active`, reverts if the foreground start is refused, triggers
  per-game cache preloading after activation, and refreshes developer-option state.
- **`GamingEngine`** owns the session state (`state`, `recovery`, `sessionOpen`,
  `suspendedPackages`, `report` and related flows), snapshots prior values before writes,
  restores recorded priors, suspends/restores selected apps, and persists a session
  record that recovery reads after process death or reboot. Recorded CPU governor/tunable
  priors are part of this engine path (see [GAMING_WORKSPACE.md](GAMING_WORKSPACE.md)).
- **`GamingModeService`** is a non-exported `specialUse` foreground service that holds
  the ongoing notification while a session is active and handles prepare/stop and
  automation intents. Stopping or losing the service reverts owned settings.
- **`GameSessionService`** is the automatic game monitor: a non-exported `specialUse`
  foreground service polling the foreground app every 3 seconds. It starts only when
  usage consent, the usage app-op and a privileged channel are all live, drives the
  engine only for a package it owns, and leaves a manual session alone.
- **`BootRecoveryReceiver`** runs on boot and restores apps suspended by a previous
  Gaming Mode session even if the user never opens the app.

`GameAutomation` gates the exported automation surface (`GameAutomationActivity` and
`GameAutomationReceiver`). `AutomationAccess` stores a random 256-bit bearer token
(64 lowercase hex characters) in `game_automation_access`; `AutomationProtocol` accepts
only the string extras `token`, `operation`, `game`, `request_id` and `hz` for action
`com.catsmoker.app.GAME_AUTOMATION` (protocol version 2, including display-rate
operations). `GameAutomation` checks token, extras, agreement, current inventory consent
and package availability before constructing the engine, serializes work, limits
broadcast mutation bursts, and exposes status/receipt JSON. The full contract and
caller setup are in [GAME_AUTOMATION.md](GAME_AUTOMATION.md).

## Settings and local persistence

Feature stores use app-private `SharedPreferences` and app-private files. The
important cross-cutting stores are:

| Store | Preference file | Contents |
| --- | --- | --- |
| `AppearanceStore` / `LocaleHelper` | `appearance_prefs` | theme mode and selected language tag; locale wrapping is applied in `Application.attachBaseContext` and `MainActivity.attachBaseContext` |
| `AnalyticsConsent` / `MainActivity` / onboarding | `app_prefs` | `terms_accepted`, `analytics_enabled`, `analytics_choice_version`, onboarding `is_first_run`, launch/support prompt counters, Full `ads_enabled`, Play `remove_ads_entitled` |
| `GamingAccessConsent` | `gaming_access_consent` | `inventory`, `usage`, `gaming_dnd` (`NOTIFICATIONS` constant), and `choice_version` (currently `PrivacyPolicy.VERSION = 1`) |
| `GameSettingsStore` / `GameSettingsRepository` | `game_settings_v1` | `defaults_v1` (Global profile), `game:<package>` per-game profiles, `selected_package` (Global is stored as `@global`), `recent_packages` (maximum 24), `selection_initialized` |
| `DisplayRateStore` | `display_rates` | saved refresh rate per game, external display, DeX and global scope |
| `AutomationAccess` / `GameAutomation` | `game_automation_access`, `game_automation_status` | automation token and last execution/delivery receipts |
| app-private game files | `AppPrefs` keys | Your Games membership/removal sets used by library and automation availability checks |

`GameSettingsStore` also reads legacy `gaming_engine_prefs` values
(`intervention_downscale`, `pointer_speed_choice`) once to seed Global defaults; the
repository freezes `defaults_v1` on first upgrade so one game's edits never leak into
another. Removing a game does not delete its saved package profile, and clearing app
data/uninstalling removes all of it.

Diagnostic and shareable artifacts are kept outside preferences:

- `ConfigBackupStore` writes pre-overwrite game-config backups under
  `filesDir/config_backups`, retaining the newest 10 entries per target file.
- `CrashLogStore` writes uncaught-exception records under `filesDir/crash_reports`,
  keeping at most 5 files (each with the last 150 app log lines).
- `BugReportExporter` stages diagnostic ZIPs under `cacheDir/shared` and keeps the
  newest 3 archives; `FileProvider` shares them through URIs only.
- `AppLogCollector` reads own-process logcat into an in-memory buffer capped at 2000
  lines; it does not use privilege or write logs to disk.

Backup/transfer rules exclude app state and files, and the data-handling details are in
[PRIVACY_AND_PERMISSIONS.md](PRIVACY_AND_PERMISSIONS.md).

## Telemetry and diagnostics

`telemetry/MetricsEngine.kt` is a singleton that publishes `StateFlow` snapshots
(`MetricsState` plus FPS/CPU/RAM/temperature/ping histories). It combines root and
Shizuku state from `ShellRunner`, polls separate heavy, system and high-cadence loops so
expensive reads do not block cheap ones, resolves the target package through
`GamingModeObservation`, and asks multiple frame-rate providers (including
SurfaceFlinger/TimeStats and ftrace paths) before falling back to another source.

Readings are never fabricated: unavailable or failed sources carry a
`MetricReadStatus` reason (`PrivilegeDenied`, `RootUnauthorized`, `ShizukuUnauthorized`,
`PermissionRequired`, `Unsupported`, `NoRenderingSurface`, `TemporarilyUnavailable` and
others) instead of a misleading zero. `MetricDiagnostics` records the last FPS provider
and diagnostic context for the overlay/settings surfaces.

`AppLogCollector` + `LogcatStreamer` provide the single live-log pipeline for the Logs
screen, filtering snapshots to the app's own process; `CrashLogStore` and
`BugReportExporter` build the local diagnostic artifacts described above. None of these
uploads automatically; see [PRIVACY_AND_PERMISSIONS.md](PRIVACY_AND_PERMISSIONS.md).

## Distribution and localization

The `main` branch builds two distribution flavors from the same code:

- **`full`** (GitHub releases only): adds spoofing/Xposed/Magisk wiring, Start.io ads,
  GitHub self-updater, `MANAGE_EXTERNAL_STORAGE`, the local VPN firewall, and the other
  Full-only manifest components/native sources.
- **`playstore`** (Google Play only): omits the restricted capabilities, uses AdMob with
  UMP consent and Google Play Billing for the one-time remove-ads purchase, and uses
  Data Saver (root/Shizuku `cmd netpolicy`) instead of a local VPN.

Resources and manifests are merged per flavor; flavor-specific string overrides
(especially legal and Data Saver wording) must be mirrored in every locale. Native
builds use `app/src/main/jni/Android.mk` only as a selector: Full passes
`CATSMOKER_FULL=1` and compiles `app/src/full/jni/*.c`; Play builds no app native module.
Dependencies follow flavor boundaries (`fullImplementation`/`fullCompileOnly` for Full,
`playstoreImplementation` for Play). The release manifest guard in `app/build.gradle.kts`
hard-codes allowed permissions and exported components and rejects notification listeners
everywhere and VPN components in Play; see [BUILD.md](BUILD.md) and
[FLAVOR_WORKFLOW.md](FLAVOR_WORKFLOW.md).

Localization is driven by `application/appearance/Languages.kt`: `SHIPPED_TAGS` covers the
20 shipped language standards (English plus 19 translated languages: Arabic, German, Spanish,
Persian, Hindi, Indonesian, Italian, Japanese, Korean, Malay, Polish, Portuguese, Russian,
Thai, Turkish, Ukrainian, Vietnamese, Simplified Chinese and Traditional Chinese). With
`values-en-rGB` kept as an English regional mirror in `localeFilters`, the app ships 20
non-default locale tables in every flavor: `ar`, `b+zh+Hant`, `de`, `en-rGB`, `es`, `fa`,
`hi`, `in`, `it`, `ja`, `ko`, `ms`, `pl`, `pt-rBR`, `ru`, `th`, `tr`, `uk`, `vi`, `zh-rCN`.
`locales_config.xml` advertises the same standards to Android 13+ system per-app language
settings. Strings are
split across `strings_*.xml` under `app/src/main/res/values*`; adding a language requires
a full `values-*` table, a `SHIPPED_TAGS` entry, `locales_config.xml` and the
`localeFilters` list in `app/build.gradle.kts`. French is intentionally not offered.

## Related guides

- [BUILD.md](BUILD.md) — prerequisites, versions, build commands, signing, tests, lint and release checks
- [FLAVOR_WORKFLOW.md](FLAVOR_WORKFLOW.md) — flavor boundaries, source sets, shims and release audit
- [GAMING_WORKSPACE.md](GAMING_WORKSPACE.md) — Gaming Tools sections, capability matrix and lab notes
- [GAME_AUTOMATION.md](GAME_AUTOMATION.md) — automation token, intent contract, Tasker/MacroDroid/ADB and display-rate operations
- [PRIVACY_AND_PERMISSIONS.md](PRIVACY_AND_PERMISSIONS.md) — permissions, consent, local data, sharing, ads and legal sources
