# Privacy and permissions

This guide is the engineering map for CatSmoker's data handling and permission model:
what the app stores locally, which consents and Android grants gate each capability,
what leaves the device, and where the user-facing legal text lives. The in-app Privacy
Policy and Terms & Conditions are the user notice; this page explains how the code
implements them and what to keep in sync when changing behavior.

## Contents

- [Local-first data model](#local-first-data-model)
- [Consent and onboarding](#consent-and-onboarding)
- [Manifest permissions](#manifest-permissions)
- [Privileged access and requirement gates](#privileged-access-and-requirement-gates)
- [Local files, logs and sharing](#local-files-logs-and-sharing)
- [Advertising, analytics and billing](#advertising-analytics-and-billing)
- [Backups and data extraction](#backups-and-data-extraction)
- [Legal screens and sources](#legal-screens-and-sources)
- [Related guides](#related-guides)

## Local-first data model

CatSmoker has no accounts, no sign-in and no project-operated backend. Settings,
game profiles, backups, diagnostics and logs are kept in app-private storage on the
device. There is no automatic uploader for logs, crash reports or game-config backups;
those files leave the device only when the user explicitly shares or exports them.

Network paths are limited to the integrations the user is told about:

- **Firebase Analytics** (both flavors) only after an explicit analytics opt-in that
  also requires accepted terms; see [Advertising, analytics and billing](#advertising-analytics-and-billing).
- **Advertising providers**: Start.io in Full, AdMob in Play, subject to each flavor's
  own controls.
- **Updates (Full only)**: the self-updater queries the public GitHub Releases API
  (revealing the device IP address and app version to GitHub) and downloads the chosen
  APK after user confirmation. Play never checks GitHub for updates.
- **External links and donations**: GitHub, website, Discord, Telegram, PayPal, Binance
  and crypto links open outside the app and are handled by those services.
- **User-initiated sharing**: files and diagnostic reports are sent through Android's
  share sheet or a chosen destination.

Clearing app data or uninstalling removes local data; existing cloud backups or
manufacturer migration copies from before the current rules cannot be deleted by the
app (see [Backups and data extraction](#backups-and-data-extraction)).

## Consent and onboarding

`application/privacy/PrivacyPolicy.kt` defines the single policy version currently in
use: `PrivacyPolicy.VERSION = 1`. That version is stored beside analytics and gaming
access choices; a stored choice from an old/missing version is not treated as consent.

Onboarding (`screens/permissions`, `OnboardingState` and `PermissionViewModel`) is a
fixed sequence of steps: **language**, **theme**, **agreement**, **permission access**
and **permission system**. The checklist is split across two non-scrolling pages. A
checked draft is a pending choice, not consent or an Android grant; only the explicit
actions below persist anything.

**Agreement and analytics.** The agreement step continues only when the terms checkbox
is checked. `AnalyticsConsent.acceptAgreement` writes `terms_accepted`, the applied
`analytics_enabled` choice and `analytics_choice_version = PrivacyPolicy.VERSION` to
`app_prefs` before the SDK sees either. Analytics defaults to off
(`AnalyticsConsent.DEFAULT_ENABLED = false`), and `AnalyticsConsent.isEnabled` requires
all three of: terms accepted, enabled flag, and the current choice version. A change
made later in Settings uses `AnalyticsConsent.setEnabled` (persist first, then apply);
`AnalyticsConsent.sync` runs on every process start in `CatsmokerApp.onCreate`.
Disabling analytics stops future collection but does not erase data already received by
Google.

**Gaming access choices.** `GamingAccessConsent` stores `inventory`, `usage`,
`gaming_dnd` (exposed as the `NOTIFICATIONS` constant for compatibility) and
`choice_version` in `gaming_access_consent`. The rules implemented in
`PermissionViewModel` and `GamingAccessRules` are:

- **Installed apps (`inventory`)** is consent-only: turning it on stores the opt-in
  immediately; turning it off revokes immediately.
- **Foreground app (`usage`)** and **Do Not Disturb during games (`gaming_dnd`)** need
  the matching Android grant. Turning the row on opens the Android settings screen and
  stores consent only after the OS reports the grant on return; backing out leaves the
  choice off and writes nothing. Turning either off revokes the stored consent at once,
  even while a tool is running.
- Finishing onboarding writes only the choices that are actually allowed (usage and DND
  are re-checked against the live OS status), then clears the onboarding draft and sets
  `is_first_run = false`.

`PermissionManager` combines these stored consents with live Android access
(`AndroidAccess`), and feature gates use the result. For example, `GameSessionService`
requires usage consent, the `PACKAGE_USAGE_STATS` app-op and a privileged channel
before it can watch the foreground app, and `GameAutomation` requires accepted terms and
current inventory consent before accepting any automation request.

## Manifest permissions

The shared manifest (`app/src/main/AndroidManifest.xml`) declares the common
permissions. Flavor manifests add only their own entries; the release manifest guard in
`app/build.gradle.kts` hard-codes the allowed set for release builds and must be
updated deliberately when a permission or exported component changes (see
[BUILD.md](BUILD.md)).

| Permission | Declared in | Use and gate |
| --- | --- | --- |
| `com.nothing.ketchum.permission.ENABLE` | `main` | Normal-protection permission granted by Nothing's Glyph service; lets `GlyphController` bind and drive the LEDs. GDK calls are gated on API 34+ and the feature is a no-op without it |
| `BLUETOOTH_CONNECT` | `main` | Bluetooth audio device/codec controls and output identification |
| `INTERNET`, `ACCESS_NETWORK_STATE` | `main` | Update checks, ads/analytics SDKs and network-related tools |
| `MODIFY_AUDIO_SETTINGS` | `main` | Volume boost, band EQ and per-app audio controls |
| `RECORD_AUDIO` | `main` | Optional output Visualizer (not a recording feature); Android runtime permission |
| `POST_NOTIFICATIONS` | `main` | Ongoing notifications and actions for foreground services and user-visible prompts |
| `ACCESS_NOTIFICATION_POLICY` | `main` | Do Not Disturb during Gaming Mode, only with the DND access grant and `gaming_dnd` consent |
| `READ_EXTERNAL_STORAGE`, `WRITE_EXTERNAL_STORAGE` | `main` (`maxSdkVersion="29"`) | Legacy shared-storage access on Android 8.1–10 only |
| `SYSTEM_ALERT_WINDOW` | `main` | Performance and crosshair overlays; user-granted overlay permission |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE` | `main` | User-enabled `specialUse` foreground services (overlay, crosshair, auto-force-stop, Gaming Mode, game session, app compilation; Full also VPN) |
| `PACKAGE_USAGE_STATS` | `main` | App-op for foreground-app detection; requires usage consent as well |
| `WRITE_SECURE_SETTINGS` | `main` | Signature/privileged permission declared so an explicit ADB grant can work; root and Shizuku are the normal channels for cards such as animation scale and Private DNS |
| `RECEIVE_BOOT_COMPLETED` | `main` | `OverlayBootReceiver` (restores a running overlay after reboot/update) and `BootRecoveryReceiver` (restores apps left suspended by Gaming Mode) |
| `moe.shizuku.manager.permission.API_V23` | `main` | Shizuku API permission |
| `REQUEST_INSTALL_PACKAGES` | `full` | GitHub self-updater launching the package installer |
| `MANAGE_EXTERNAL_STORAGE` | `full` | All-files access for Full cleaner/file paths; deliberately absent from Play, which uses SAF/MediaStore (`StorageAccess` returns unavailable) |

Play's flavor manifest adds only AdMob's `APPLICATION_ID` metadata; it declares no
`uses-permission` entries of its own. Third-party libraries contribute their own
merged permissions (for example advertising ID permissions), which is why the release
manifest guard allow-lists the merged result. The local VPN is Full-only: its
`VpnFirewallService` is declared in `src/full/AndroidManifest.xml` with the
service-level `android.permission.BIND_VPN_SERVICE` and `android.net.VpnService` intent
filter; Play omits the service and uses Data Saver commands instead. No flavor declares
a notification-listener permission; the release guard rejects one.

## Privileged access and requirement gates

Root and Shizuku are optional, user-granted privileged channels handled by
`platform/shell/ShellRunner` (`RootAccess`, `ShizukuAccess`). Root is requested only
from an explicit Grant action; Shizuku permission is requested through the Shizuku
provider and verified before each privileged session. `ShellRunner` prefers root, then
Shizuku, then an explicitly allowed app-UID shell; callers can require privileged
execution and receive a distinct `NO_PRIVILEGE` result instead of a silent app fallback.
The detailed transport and helper-session behavior is in
[ARCHITECTURE.md](ARCHITECTURE.md); the per-UID capability matrix is in
[GAMING_WORKSPACE.md](GAMING_WORKSPACE.md).

`PermissionManager` probes live OS status for each `AppPermission` and publishes the
combined state; `RequirementGate` checks the requirements a feature declares (Android
permission, feature consent, root, Shizuku, root-or-Shizuku alternatives, VPN consent,
install-unknown-apps or SAF URI) and returns satisfied/missing/unsupported items with
the appropriate fix action. A refused or unavailable requirement blocks the write and
explains why rather than faking success. Storage access follows the same rule:
`PermissionManager.hasFileAccessChannel()` is true only when a storage grant exists or
a privileged channel is available, so clearing/file tools do not silently assume root.

## Local files, logs and sharing

Local data lives in the app sandbox. The cross-cutting preference stores are listed in
[ARCHITECTURE.md](ARCHITECTURE.md); in particular `game_automation_access` holds the
local automation token unless the user revokes it, and `game_settings_v1` holds
per-game profiles even after a game is removed.

Diagnostics and user-shared artifacts:

- **Live logs.** `AppLogCollector` runs one own-UID `logcat` reader for the process via
  `LogcatStreamer`. It uses no root/Shizuku and writes nothing to disk; snapshots are
  filtered to this app's process and held in an in-memory buffer capped at 2000 lines.
  The Logs screen can copy, share, export or clear the in-memory buffer.
- **Crash records.** `CrashLogStore` installs an uncaught-exception handler that writes
  the exception/stack trace, device facts and up to the last 150 app log lines to
  `filesDir/crash_reports`, then always delegates to the previous platform handler.
  Retention is at most 5 files, pruned on crash and again on export.
- **Diagnostic ZIP.** `BugReportExporter` creates a ZIP in `cacheDir/shared` containing
  `report.html`, `logs.txt`, `device.txt` and a `crashes/` copy of retained crash
  records, and keeps the newest 3 report ZIPs. Sharing proceeds through a `FileProvider`
  URI, not a raw path.
- **Config backups.** `ConfigBackupStore` saves the pre-overwrite bytes of a game
  configuration under `filesDir/config_backups` before a supported overwrite and keeps
  the newest 10 entries per target file. Backups stay local unless the user shares them.
- **FileProvider surface.** The non-exported `FileProvider` (`${applicationId}.fileprovider`,
  `grantUriPermissions="true"`) exposes only the paths in `res/xml/file_paths.xml`:
  external files, `cache/shared`, `cache/shared_apk` (Share App copy) and the legacy
  `files/session_logs` directory. Access is granted per URI by the share action.
- **Shared device profiles (Full).** Full accepts `ACTION_SEND` / `ACTION_VIEW` profile
  JSON only when the content carries the `catsmoker-device-profile` marker and stays
  within the reader's byte cap; it is parsed into an in-memory inbox for the import
  preview. Play's `ProfileShareHandler` is a no-op, and Play's manifest has no share
  filters.

Logs may contain device and system details and shared files may contain personal data;
the user is responsible for reviewing them before sharing. The in-app policy also notes
that new backup rules cannot delete backups created before they existed.

## Advertising, analytics and billing

**Analytics (both flavors).** Both builds bundle Firebase Analytics, but the automatic
`FirebaseInitProvider` is removed from the manifest, collection defaults are set to
`false`, and `AnalyticsConsent` is the only owner of the choice. Collection requires
accepted terms, a stored opt-in and the current `PrivacyPolicy.VERSION`. When enabled,
`AnalyticsConsent.sync` sets analytics storage to granted and sets ad storage, ad user
data and ad personalization to **denied**; when disabled it does not initialize Firebase
at all. The app adds no custom analytics events. Users can turn analytics off in
Settings at any time; revocation stops future collection but does not erase data Google
already received.

**Full ads (Start.io).** `AdsInit` initializes Start.io with `STARTIO_APP_ID` after
deferred startup when the app ID is present. The manifest removes Start.io's automatic
init provider and sets `com.startapp.sdk.RETURN_ADS_ENABLED=false`, so return
ads/WebViews are disabled. The ads-off toggle lives in `app_prefs:ads_enabled`
(default `true`) and `AdManager.adsEnabled` gates every banner the app places itself
immediately. Turning banners off does not remove the Start.io SDK or erase data the
provider already holds. Full has no Google Play Billing purchase.

**Play ads (AdMob + UMP).** Play's `AdsInit.init` is intentionally inert. Instead,
`DistributionPrivacyGate` runs `AdConsentManager.gather(activity)` once onboarding is
complete (`is_first_run` is false) and refreshes on preference changes. `AdConsentManager`
requests a consent-info update and loads/shows the UMP form if required; loading is
fail-closed: `AdConsentPolicy.canLoad` requires onboarding complete, a successful
consent update, `canRequestAds()` and not ad-free, and loading is additionally gated on
a completed `MobileAds.initialize`. When
UMP reports that privacy options are required, Settings shows the privacy-options row
that opens `UserMessagingPlatform.showPrivacyOptionsForm`; showing the form disposes
banners first and re-evaluates eligibility afterward. `MobileAds.initialize` runs only
through this path. A test device can be registered only when a local
`ADMOB_TEST_DEVICE_ID` is configured; production release builds carry no test
configuration.

**Play billing / remove ads.** Play's `RemoveAdsRepository` uses Google Play Billing
for the one-time `remove_ads` product and stores the verified entitlement in
`app_prefs:remove_ads_entitled`; `BillingAcknowledgementWorker` handles purchase
acknowledgement. Play's `AdManager` checks only that verified entitlement and ignores the
legacy `ads_enabled` preference, so a hand-edited preference cannot disable ads.
Restoring/refreshing purchases happens from Settings and the Billing flow; donations are
separate, voluntary and processed externally.

## Backups and data extraction

The application element sets `android:allowBackup="false"` plus
`android:fullBackupContent="@xml/backup_rules"` and
`android:dataExtractionRules="@xml/data_extraction_rules"`. Both rule files exclude
every listed domain (`root`, `file`, `database`, `sharedpref`, `external`, and the
device-transfer domains `device_root`, `device_file`, `device_database`,
`device_sharedpref`) for old full backup and for Android 12+ cloud backup/device
transfer. As the in-app policy notes, manufacturer migration tools can still behave
differently, and these rules cannot remove copies that already exist in older backups.
The automation token, game profiles, consents and diagnostics therefore are not
intended to travel through Android backup or transfer.

## Legal screens and sources

The in-app legal screens live under `screens/legal/` and are reachable from **About →
Legal**: Privacy Policy (`Routes.PRIVACY`), Terms & Conditions (`Routes.TERMS`) and
open-source licenses (`Routes.LICENSES`). Their text comes from localized string
resources, primarily `res/values*/strings_legal.xml` and `strings_policy.xml`, with
flavor overrides in `app/src/full/res/values*/strings_legal.xml` and
`app/src/playstore/res/values*/strings_legal.xml` (for example, Play describes Data
Saver and omits VPN/spoofing wording). Every override must be mirrored in every shipped
locale, including `values-en-rGB`; a default-only override would let translated shared
wording leak through (see [FLAVOR_WORKFLOW.md](FLAVOR_WORKFLOW.md)).

The policy identifies Google/Firebase, Start.io, AdMob and Google Play Billing as
third-party services according to flavor, lists the support contact
`catsmoker.lab@gmail.com`, and carries its own "last updated" date in the string
resources. The separate external legal page at `https://catsmoker.vercel.app/legal` is
maintained in another project and is intentionally general; the installed app's legal
strings remain the flavor-specific notice. When changing a permission, SDK, retention
limit or sharing path, update the implementation, the in-app legal strings (all
locales/flavors) and the docs on this page together.

## Related guides

- [ARCHITECTURE.md](ARCHITECTURE.md) — source layout, startup, DI, privilege model, gaming pipeline, telemetry and localization
- [BUILD.md](BUILD.md) — local configuration, ad IDs, release manifest guard, tests and lint
- [FLAVOR_WORKFLOW.md](FLAVOR_WORKFLOW.md) — flavor boundaries, manifest/resource overrides and release rules
- [GAMING_WORKSPACE.md](GAMING_WORKSPACE.md) — privilege/capability matrix and Gaming Tools behavior
- [GAME_AUTOMATION.md](GAME_AUTOMATION.md) — automation token and intent security contract
