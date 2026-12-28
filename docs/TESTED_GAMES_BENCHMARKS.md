# Tested Games — File Engineering & FPS Results

> **Support status (updated for Spoofing & Hooks):** the FPS tables below measure File
> Engineering, Gaming Mode and Device Identity (profile spoofing). They do **not** measure the
> Engine & Memory Hooks, which are separate opt-in switches under **Spoofing & Hooks → Engine &
> Memory Hooks** (requires LSPosed):
>
> | Game | Memory hook | Status in the tables |
> |---|---|---|
> | **MHOutlanders** (`com.tencent.mhadv`) | Force Level 6/7 GPM quality tier | Hook implemented, **not benchmarked** — no File Engineering target |
> | **Delta Force Mobile (Global)** (`com.proxima.dfm`) | Force Level 6/7 GPM quality tier | Hook implemented, **not benchmarked** — no File Engineering target; **ACE ban risk** |
> | **OneState RP** (`com.Chillgaming.oneState`) | Unity frame-rate uncap (120 FPS) | Hook implemented, **not benchmarked** |
>
> A `?` in a table means “not measured”, never “not supported”. No hook is on by default.
>
> **Tencent GPM tier unlock (UE4 & UE5).** The hook probes both host class descriptors —
> `com.epicgames.unreal.GameActivity` (UE5) and `com.epicgames.ue4.GameActivity` (UE4, verified
> on Delta Force Mobile) — and installs only where the Tencent GPM/PerfSight thunks actually exist.
> Vanilla UE4/UE5 titles are untouched. **Anti-cheat warning:** GPM/PerfSight titles are often
> protected by Tencent **ACE** (`libanogs.so`); memory hooks are detectable — use at your own risk.

**CatSmoker Version:** v2.1.1 (versionCode 22)

## Test device

**POCO X3 NFC** (`M2007J20CG`, codename `surya`) — Snapdragon 732G, Adreno 618, 120 Hz panel.

| | |
|---|---|
| **ROM** | LineageOS 22.2 |
| **Android** | Android 15 |
| **Root** | Magisk 31.1 — root granted to CatSmoker |
| **Vector** | Vector 2.2 |
| **Shizuku** | Shizuku 13.6.0 |

**Active Magisk modules** (`/data/adb/modules`):

| Module ID | Module | Version |
|---|---|---|
| `playintegrityfix` | Play Integrity Fork | v19 |
| `rezygisk` | ReZygisk | v1.0.0 |
| `zygisk_vector` | Vector | v2.2 |
| `zygisk-assistant` | Zygisk Assistant | v2.1.4 |

## Why the POCO X3 NFC is the reference device

- **Open and developer-friendly.** Unlocking is supported and LineageOS ships official builds for it, so root, Zygisk/Vector and Magisk-module testing stay reproducible instead of fighting an OEM lockdown.
- **A real mid-range benchmark (Snapdragon 732G + 120 Hz panel).** A flagship brute-forces every game to its maximum frame rate, which proves nothing. Testing on hardware that actually hits its limits shows whether a change improves frame pacing, stability and rendering efficiency.
- **Flagship owners still benefit.** Thermal headroom management, thermal down-throttling control, refresh-rate locking and frame-pacing stability help high-end phones too.

---

*Every number in all four tables is a measured SurfaceFlinger FPS on this exact phone — never estimated or simulated.*

- **`?`** — Not tested yet.
- **CatSmoker** — Maximum FPS observed during a 30-second test.
- **Memory hooks are out of scope for these numbers.** The `Spoofing & Hooks → Engine &
  Memory Hooks` switches (Monster Hunter Outlanders GPM tier, OneState RP Unity frame-rate uncap)
  are RAM edits with their own toggle and require LSPosed; they were off for every measurement in
  Tables 0–3.

## Table 0 — Stock Baseline (Without CatSmoker)

*The measured stock FPS of each game **without CatSmoker active** — no File Engineering, no Gaming Mode and no Device Spoofing. These are the baseline reference numbers for the CatSmoker results in Tables 1, 2 and 3 below.*

| Game Name | Menu Cap | Stock FPS |
|---|---|---|
| **PUBG Mobile (Global)** | 60 | 62 |
| **One State RP** | 60 | 62 |
| **Genshin Impact** | 60 | 41 |
| **Honkai: Star Rail** | 60 | 35 |
| **Wuthering Waves** | 60 | ? |
| **Fortnite** | 30 | ? |
| **Delta Force Mobile (Global)** | ? | ? |
| **MHOutlanders** | ? | **?** |

## Table 1 — File Engineering & Gaming Mode Benchmarks (Available in Both Play Store & Full Editions)

*The main results, available in both editions. **CatSmoker Full includes everything in Table 1** — the same FPS gains — plus extra root/Xposed features (Device Spoofing, see Table 2).*

| Game Name | Menu Cap | CatSmoker |
|---|---|---|
| **PUBG Mobile (Global)** | 60 | **117** |
| **One State RP** | 60 | **72** |
| **Genshin Impact** | 60 | **50** |
| **Honkai: Star Rail** | 60 | **37** |
| **Wuthering Waves** | 60 | **?** |
| **Fortnite** | 30 | **?** |
| **Delta Force Mobile (Global)** | ? | **?** |
| **MHOutlanders** | ? | **?** |

## Table 2 — Standalone Device Spoofing Benchmarks (Full Edition Exclusive — Spoofing Only, Without File Engineering or Gaming Mode)

*Device Spoofing **alone**, with no File Engineering config tweaks and no Gaming Mode, spoofed to the **ASUS ROG Phone 9 Pro** preset (Snapdragon 8 Elite, Adreno 830), same SurfaceFlinger 15 s windows.*

| Game Name | Menu Cap | CatSmoker |
|---|---|---|
| **PUBG Mobile (Global)** | 120 | **89** |
| **Honkai: Star Rail** | 60 | **23** |
| **One State RP** | 60 | **?** |
| **Genshin Impact** | 60 | **?** |
| **Wuthering Waves** | 60 | **?** |
| **Fortnite** | 30 | **?** |
| **Delta Force Mobile (Global)** | ? | **?** |
| **MHOutlanders** | ? | **?** |

## Table 3 — Maximum FPS Stack: File Engineering + Gaming Mode + Device Spoofing Combined (Full Edition)

*All available layers active together, spoofed to the **ASUS ROG Phone 9 Pro** preset, same SurfaceFlinger 15 s windows.*

| Game Name | Menu Cap | CatSmoker |
|---|---|---|
| **PUBG Mobile (Global)** | 120 | **117** |
| **Honkai: Star Rail** | 60 | **42** |
| **One State RP** | 60 | **?** |
| **Genshin Impact** | 60 | **?** |
| **Wuthering Waves** | 60 | **40** |
| **Fortnite** | 30 | **30** |
| **Delta Force Mobile (Global)** | ? | **?** |
| **MHOutlanders** | ? | **?** |

## Notes

### General

- **Measurement basis.** **Table 0** is the stock baseline for all other tables. All **CatSmoker** columns report the maximum SurfaceFlinger FPS observed during a 30-second test on the POCO X3 NFC above; `?` marks configurations not tested yet.
- **CatSmoker File Engineering applies display pacing directly.** One tap synchronizes optimal display refresh-rate pacing behind the scenes while keeping Gaming Mode **OFF**.
- **Client-side 60 FPS caps (Genshin Impact & Honkai: Star Rail).** Both games are capped at 60 FPS by their own Android client engines, so **Device Spoofing** cannot raise their Menu Cap (`60` across all tables).
  - **Genshin Impact** gains come from **CatSmoker Gaming Mode**, not File Engineering.
  - **Honkai: Star Rail** requests a 60 Hz display frame-rate override even when its config asks for 120 FPS; its File Engineering editor was removed, so its gains come from **CatSmoker Gaming Mode** (and **Device Spoofing** in Table 3).
- **Device Spoofing (Full edition only).** Omitted from the Play Store edition for store policy reasons. Spoofing to presets such as **ASUS ROG Phone 9 Pro** unlocks higher graphics/FPS menu tiers where supported (raising **PUBG Mobile (Global)**'s Menu Cap from `60` in stock/Table 1 to `120` in Tables 2 and 3), though it cannot bypass hard client-side caps or GPU limits.
- **PUBG Mobile: New State (`com.pubg.newstate`)** is omitted from the tables because its integrity check (`rgivpiq`) aborts startup on rooted Magisk/LineageOS environments before any spoofing or file hook can run.
- **Fortnite (`com.epicgames.fortnite`)** cannot be benchmarked **in-match** on this device because matchmaking fails at Epic's anti-cheat (`libeac.so`, `FailedAnticheat code 0:11`) on rooted/custom-ROM LineageOS regardless of Gaming Mode or Device Spoofing (the same failure occurs with no layers active). Both the RedMagic 10S Pro and ASUS ROG Phone 9 Pro spoof presets load the 30 FPS-capped lobby without crashing.

### Delta Force Mobile (Global) — `com.proxima.dfm`

- **Title.** Delta Force Mobile (Global) — TiMi / Level Infinite, Unreal Engine 4 (`libUE4.so`).
- **Supported method: Device Spoofing only.** `com.proxima.dfm` is already in the Full edition's Xposed scope array (`app/src/full/res/values/spoof_scope.xml`). Use an existing verified preset — **ASUS ROG Phone 9 Pro** or **REDMAGIC 10S Pro** (see Table 2/Table 3) — and keep **GPU / CPU-memory spoofing OFF** if ACE appears sensitive to it; only `Build.MODEL`-class property spoofing is recommended.
- **Ban-risk warning.** The title is protected by Tencent **Anti-Cheat Expert (ACE)** (the installed APK ships `libanogs.so` and ACE runtime files). Xposed/LSPosed/memory hooks and `.ini` edits are prohibited — use Device Spoofing **at your own risk**.
- **Memory hook status.** The Unreal Tencent GPM tier unlock resolves Delta Force's UE4 host class (`com.epicgames.ue4.GameActivity`) in addition to the UE5 host (`com.epicgames.unreal.GameActivity`). It is **OFF by default** and unverified in-match — only enable it on an alt account at your own risk.
- **Live POCO test result (`M2007J20CG`, Android 15, Vector 2.2, hook enabled for test only):**
  - All 5 UE4 GPM thunks on `com.epicgames.ue4.GameActivity` hooked cleanly: `getDeviceLevelByQcc`, `getDeviceLevelByString`, and `getDeviceLevelSyncFromServerByQcc` → `6`; `setDeviceLevel` → `6`; `setQuality` arg `0` → `7` (`setQuality(II)` rewrites only the tier slot; `setTargetFramerate` is deliberately left alone).
  - Delta Force stayed alive with **0 crashes / 0 ANRs** through the login screen.
  - The lobby / graphics menu could **not** be reached (geo-blocked: *"unavailable in your country/region"*).
  - Runtime invocation of the 5 thunks is not yet logged, `apm_qcc_cache_sp.xml` stayed `level6 = 2`, and the QCC CDN returned `404`.
  - Logcat showed `E ActivityThread: Failed to find provider info for com.catsmoker.app.configprovider` because Android 11+ package visibility hides CatSmoker from `com.proxima.dfm` (`targetSdk=36`, no `<queries>` or `QUERY_ALL_PACKAGES`); `forceQueryable` stays `false` deliberately, and `Settings.Global` (`catsmoker_lsposed_*_b64`) is the readable fallback channel. `SpoofConfigProvider.isVisibleTo(context)` now skips the hidden `contentResolver.call` to silence that error.
- **Menu cap / FPS: `?`** — not measured on this device yet; no numbers are claimed.
- **Quick UX tip.** Set the phone display to **120 Hz**, lower the in-game graphics preset to **Smooth/Standard** to expose the 120 FPS option, and download the HD pack.

### Table 0 — Stock Baseline

- Measured with no CatSmoker layers active (File Engineering unapplied, Gaming Mode off, no spoofing).
- **PUBG Mobile (Global)** is capped at `60` in stock (its Lobby requests a 60 Hz display override).

### Table 1 — File Engineering & Gaming Mode

- **PUBG Mobile (Global)** (`117` FPS) and **One State RP** (`72` FPS) were measured with **File Engineering** only (Gaming Mode off).
- **Genshin Impact** (`50` FPS) and **Honkai: Star Rail** (`37` FPS) were measured with **CatSmoker Gaming Mode**.

### Table 2 — Standalone Device Spoofing

- Measured with **Device Spoofing** (`ASUS ROG Phone 9 Pro`) alone — no File Engineering and no Gaming Mode.
- **PUBG Mobile (Global)** (`89` FPS) and **Honkai: Star Rail** (`23` FPS) were measured on non-match **menu/title screens** (PUBG Mobile's Lobby, where a "Link Account" dialog blocks matchmaking, and Honkai: Star Rail's static Title screen).

### Table 3 — Maximum FPS Stack

- Measured with all applicable layers combined and spoofed to **ASUS ROG Phone 9 Pro**; spoofing scope and Gaming Mode were restored to stock afterward.
- **PUBG Mobile (Global)** (`117` FPS): File Engineering ("Unlock 120 FPS", Global) + Gaming Mode + Device Spoofing, measured on the spawn island of an **Erangel — Unranked, TPP, 4-player squad match** with Gaming Mode's 120 FPS display override active (`com.tencent.ig` temporarily removed from the Magisk DenyList so Vector injected `CatsmokerLSP: spoofing com.tencent.ig as ASUSAI2501B`).
- **Honkai: Star Rail** (`42` FPS): Gaming Mode + Device Spoofing (no File Engineering) in the **in-world combat-tutorial scene**.
- **Wuthering Waves** (`40` FPS) and **Fortnite** (`30` FPS, measured in the 30 FPS-capped lobby): Full stack active; in-match Fortnite gameplay remains blocked by anti-cheat as noted above.
