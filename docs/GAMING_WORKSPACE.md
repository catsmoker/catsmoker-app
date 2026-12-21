# Gaming Tools workspace and capability notes

## Contents

- [Workspace layout](#workspace-layout)
- [Sections](#sections)
- [Commands and profile scope](#commands-and-profile-scope)
- [Capability matrix](#capability-matrix)
- [Research decisions](#research-decisions)
- [Lab setup](#lab-setup)

## Workspace layout

Gaming Tools is organized into seven sections: **Profile**, **Display**, **Speed**,
**Audio**, **Overlays**, **Network** and **Clean**. A profile selector stays pinned
above the section switcher on every section: it shows **Global** or the selected
game, and tapping it opens the **Your Games** sheet. The sheet filters by name or
package, adds games, and selects a profile (or Global) as the editing context.
Selecting a profile never launches, compiles or activates anything; those actions
stay on each game tile's own menu. The active Gaming Mode session keeps its own
package until restored.

The section switcher is a tab row on phones and a side rail on wide or short
windows. The window breakpoints are:

| Content width / height | Behavior |
| --- | --- |
| `>= 1180 dp` wide | Section switcher becomes a side rail. |
| `>= 600 dp` wide and `< 360 dp` high | Section switcher becomes a side rail even on narrow windows. |
| `>= 1200 dp` wide | Two-column layout for **Profile** (Gaming Mode / Fixed Performance + cache), **Overlays** (FPS + crosshair) and **Network** (network cards / Background Apps). |

Below those widths each section stacks its cards in one column. The selected
section and each section's scroll position survive tab switches and window-size
changes. The game picker sheet is a modal bottom sheet whose grid uses 4, 5, 6 or 7
columns as window width reaches 600, 840 and 1000 dp (sheet max width 640 dp, or
720 dp from 840 dp). The header also exposes **Find a tool** search, which jumps to
the owning section, and the **Automation** entry. This is a layout for resizable
Android windows, not a new launcher or Samsung DeX integration. Existing
external-display guards remain in force: do not change the phone's resolution or
assume it owns a desktop display's refresh and brightness. Desktop AVD results do
not certify Samsung DeX.

## Sections

**Profile** contains Gaming Mode (manual start/stop, automatic game session,
read-back report, recovery/rescue, and the keep/extra-freeze lists behind
**Advanced**), the standalone **Fixed Performance Mode** switch, and the
experimental per-game **Cache preloading** card. Fixed Performance Mode uses
Android's `cmd power set-fixed-performance-mode-enabled` on Android 11+; the vendor
power HAL chooses a sustainable operating point, not a guaranteed boost ceiling.

**Display** contains **Screen Resolution** (size/density override, render scale and
pointer-speed preferences for the selected game, read-back and external-display
guard) and the refresh-rate card for the display in use.

**Speed** contains **App Compile Optimisation** (ART/`cmd package compile` for this
game, all games or all apps, with optional schedule) and **Developer Options**
(animation scales, always-finish-activities, background process limit, forced peak
refresh rate, game default frame-rate switch, HWUI renderer and per-game ANGLE
driver).

**Audio** contains the per-app audio mixer (live gain, saved Gaming Mode volume,
split audio routing), the Bluetooth device card (codec switching, sample
rate/bit-depth/channel mode, battery where reported), and Volume Boost / Band EQ.
Audio effects are device-dependent; the privileged mixer/routing and codec rows
require Root or Shizuku and say so when unavailable.

**Overlays** contains the FPS/performance overlay (metric selection, move mode,
customisation) and the crosshair overlay (library, designer, presets A/B, imported
images, motion effects, move/recentre). Crosshairs are static visual overlays and
do not modify game files.

**Network** contains Do Not Disturb, background-network controls (Data Saver on
Play, local VPN firewall on Full), gaming DNS provider controls, and the Background
Apps auto-force-stop switch (Usage Access plus privilege).

**Clean** contains the categorized cleaner (scan, keep list, clean patterns,
schedule), RAM boost and storage trim. It works through an available storage
channel or a privileged backend, not silently through root.

## Commands and profile scope

**Display → Screen Resolution → View commands** shows the actual argument lists
used for that draft, reset and readback. Apply requires a valid reading from both
`wm size` and `wm density` before changing either. It writes size first and, if the
density write fails, tries to restore the prior size and density overrides
independently. The status reports when either reading is unverified. Explicit Reset
attempts to remove both overrides, even if one fails. The execution log records the
resolved backend and exit code for each write, then the measured result. A copied
command runs under the identity of the caller's shell, outside CatSmoker's
confirmations and external-display guard. No global shell transcript is collected.
This inspector covers physical resolution, not every CatSmoker action.

The **Automation** workspace copies the one-broadcast template for the selected
package, shows the latest run separately from its delivery outcome, and can request
the same preparation used by the UI. See [Game Automation](GAME_AUTOMATION.md) for
the actual contract, Tasker and MacroDroid setup. Applying a profile means applying
the saved Gaming Mode inputs; manual resolution, file deployment and app compilation
are not included.

## Capability matrix

“Eligible” describes code routing, not OEM permission or a verified write.
Read-back, Android permissions, DAC and SELinux still decide the outcome.

| Capability | App UID / public API | Authorized Shizuku UID 2000 | Authorized Shizuku UID 1000 | UID 0 |
| --- | --- | --- | --- | --- |
| FPS/performance overlay and crosshair | Overlay permission draws the overlay; FPS/GPU/frame-time reads need Root or Shizuku | Eligible for privileged metric reads | Diagnostic identity only; no general dispatch | Eligible |
| Volume Boost / Band EQ | Device audio effect through the app's own audio session; no privilege required | Not used | Not used | Not used |
| Per-app audio mixer, split routing, Bluetooth codec switch | No | Eligible where the audio service permits | Diagnostic identity only; no general dispatch | Eligible |
| Screen resolution, density and refresh rate | No general write access; external-display guard applies | Eligible for existing shell-routed `wm`/display operations | Diagnostic identity only; no general dispatch | Eligible; some operations require the original owning UID on restore |
| Gaming Mode session, CPU governor/tuning, fixed performance | No general backend | Eligible for existing shell-routed operations | Diagnostic identity only; no general dispatch | Eligible; restore reads recorded priors and reports unresolved kernel nodes |
| App compilation (`cmd package` / ART) | No general access | Eligible where the command is supported | Not enabled | Eligible through the existing engine |
| Game cache preload | Bounded reads of app-accessible files and SAF grants | Not required or used | Not required or used | Not required or used |
| Private game files and Spoof Device | Not available through this route | Not a substitute for private file access | Not enabled | Existing direct-root feature gates; spoofing stays Full-only |
| Cleaner, RAM boost, storage trim | Storage channel (SAF/MediaStore or legacy) where enough | Eligible where shell commands are supported | Diagnostic identity only; no general dispatch | Eligible |

The normal shell fallback is an explicitly non-root libsu shell. A Binder execution
that loses its result is not replayed on another transport. A Shizuku manager can
report UID 1000; the app does not promote that identity to a write backend without
operation-specific verification. No backend acquires UID 1000 for the user or
modifies SELinux.

Gaming Mode records the prior value of each CPU governor/tunable and only switches a
policy to `performance` when the kernel's own `scaling_available_governors` lists
it. Restore reads each recorded kernel node first: one that still holds its captured
prior is left alone, so a write the apply path refused is not later reported as a
failed restore, while a node that still holds the gaming value without root stays
listed as unresolved. There is no fixed-frequency or min/max write tool outside this
recorded-prior path.

For how consents and Android grants are persisted and probed, see
[PRIVACY_AND_PERMISSIONS.md](PRIVACY_AND_PERMISSIONS.md); for the runtime map of the
engines and services, see [ARCHITECTURE.md](ARCHITECTURE.md).

## Research decisions

| Reference | Relevant implementation and decision |
| --- | --- |
| [Now in Android](https://github.com/android/nowinandroid), [Compose Samples](https://github.com/android/compose-samples), [Adaptive Apps Samples](https://github.com/android/adaptive-apps-samples) | First-party Apache-2.0 samples. Nia and JetNews separate window-derived navigation from saved state. The adaptive samples include navigation-suite and desktop input examples. Referenced the pane/state separation; no Navigation migration or copied sample code. |
| [Shizuku](https://github.com/RikkaApps/Shizuku), [Shizuku API](https://github.com/RikkaApps/Shizuku-API), [Sui](https://github.com/RikkaApps/Sui) | Upstream permission is required independently of Binder availability. Root-started and shell-started backends differ. Retained existing authorized API, no alternate broker. |
| [libsu 6.0.0](https://github.com/topjohnwu/libsu/blob/6.0.0/core/src/main/java/com/topjohnwu/superuser/Shell.java) | Apache-2.0. Explicit non-root builder avoids the default main-shell `su` attempt. Direct `newJob()` requires output destinations for readback. |
| [AxManager](https://github.com/fahrez182/AxManager/tree/7ed7f508464076d2617a9172c9de5bca2e7bcf7a) | Apache-2.0 plugin host and shell broker. Neither advertised Shizuku compatibility nor an installed plugin verifies access to CPUFreq. No plugin or scripts imported. |
| [UltDroid Shell](https://github.com/DroidEverything/UltDroid_shell/tree/5da38cfd4bbf5d81db1ba56c906e229e901cb3f0) | No observed redistribution license. Shell presets and cache trimming are distinct from APK page warming; no code reused or executed. |
| [XyloOSGameCore](https://github.com/HexXylo/XyloOSGameCore/tree/a6171a39bec1f787cb98a62f92dc748d53e42d84), [Nebula](https://github.com/galangjs-id/Nebula-Plugin/releases/tag/v4.0.0-rebuild) | Xylo's public repository has no implementation and contains inconsistent licensing text. Nebula's published payload includes thermal overrides and fixed resets rather than recorded priors. No scripts or binaries were executed or integrated. |
| [vmtouch](https://github.com/hoytech/vmtouch/blob/af86e27675843b3c7e4ddfee66ddbaf44eff43c4/vmtouch.c), [Linux CPUFreq](https://docs.kernel.org/admin-guide/pm/cpufreq.html) | Reference only. vmtouch (BSD-3-Clause) page touching and CatSmoker's bounded reads use the same reclaimable page cache. Kernel tables and measured ownership drive CPU decisions. No new binary, eviction or lock daemon. |
| [Perfetto](https://github.com/google/perfetto), [AOSP Simpleperf](https://developer.android.com/ndk/guides/simpleperf), [stress-ng](https://github.com/ColinIanKing/stress-ng) | Perfetto and Simpleperf are Apache-2.0 lab tools; stress-ng is GPL-2.0-or-later and is not a game benchmark. The CLI captured a short valid desktop trace, but no paired cold/warm runs on a retail game were run. Don't infer FPS from a capture or from the fixture app. |

## Lab setup

The Windows 11 x64 test host has WHPX acceleration, Android Studio Rabbit 2
2026.2.2 Patch 2, the project's Gradle wrapper (9.9.3 in the current tree), JDK 21,
NDK 28.2.13676358 (ndk-build; CMake not required), Android Emulator 37.3.10 and
platform-tools 37.0.3. The Google Android CLI (1.1.16919734) and Android SDK
Command-line Tools 23 were installed per-user and tested. The CLI can see the
running Studio project. APK Analyzer, AVD Manager and SDK Manager are supplied by
those tools. Android CLI/ADB can capture screens and drive devices without adding a
redundant device-control MCP or scrcpy. Context7 was installed in OpenCode and
answered the Jetpack Compose constraint query without an API key.

Google's Android skills were installed with `android skills add --all --agent
opencode` into `~/.config/opencode/skills/`. Applied `android-cli`, `adaptive`,
`android-intent-security`, and `testing-setup`, plus the repository's `verify`. The
reviewed upstream Android skills snapshot was `7f7b21730a605`; the CLI installs its
published bundle, not a version-pinned Git checkout. Google has no native OpenCode
plugin for the Android CLI; OpenCode uses the installed official skill and
executable. No third-party skill scripts or tools were added.

The connected POCO X3 NFC (Android 15, arm64) reported that its ADB shell was UID 0
in the `su` domain, not UID 2000. Read-only inspection found `osm-cpufreq` policies
0 and 6 (not the brief's 0, 4 and 7). A shell writability probe is not a verified
write. No CPU sysfs writes or Android configuration changes were made on the
physical device.

The desktop lab uses Google APIs Desktop (Preview) 37.1 x86_64 in a
`desktop_api37` profile. The default GPU startup did not reach ADB;
`-no-window -gpu swiftshader` booted the actual Android desktop guest. Its desktop
shell operates in user 10. For lab broadcasts use `--user current` when that user is
not user 0. The guest's dedicated test game and automation sender are local
fixtures, not third-party packages.
