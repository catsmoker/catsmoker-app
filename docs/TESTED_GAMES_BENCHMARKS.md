# Tested Games — File Engineering & FPS Results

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

## Table 0 — Stock Baseline (Without CatSmoker)

*The measured stock FPS of each game **without CatSmoker active** — no File Engineering, no Gaming Mode and no Device Spoofing. These are the baseline reference numbers for the CatSmoker results in Tables 1, 2 and 3 below.*

| Game Name | Menu Cap | Stock FPS |
|---|---|---|
| **PUBG Mobile (Global)** | 60 | 62 |
| **One State RP** | 60 | 62 |
| **Genshin Impact** | 60 | 41 |
| **Honkai: Star Rail** | 60 | 35 |
| **Wuthering Waves** | 60 | 25 |
| **Fortnite** | 30 | ? |

**Notes:**
- Measured with **nothing from CatSmoker applied**: no File Engineering config, Gaming Mode off, no spoofing active — same phone, same SurfaceFlinger 15 s windows as every other table.
- **PUBG Mobile (Global)** is 60 Hz-capped in stock (the Lobby requests a 60 Hz display override); the **120** Menu Cap shown in Tables 2 and 3 comes from the spoofed **ASUS ROG Phone 9 Pro** preset, not from stock.
- **Honkai: Star Rail** is capped at 60 FPS by its own client engine, and its stock FPS is scene-dependent: **35 FPS** in the scene used for Table 1, and **43 FPS** in the in-world scene used for the Gaming Mode measurement (43 stock → 44 FPS, see the notes below).
- **Fortnite** cannot be benchmarked on this test device (Epic anti-cheat fails on rooted/LineageOS — see the Fortnite note at the end), so its stock FPS is unknown.

## Table 1 — File Engineering & Gaming Mode Benchmarks (Available in Both Play Store & Full Editions)

*The main results, available in both editions. **CatSmoker Full includes everything in Table 1** — the same FPS gains — plus extra root/Xposed features (Device Spoofing, see Table 2).*

| Game Name | Menu Cap | CatSmoker |
|---|---|---|
| **PUBG Mobile (Global)** | 60 | **117** |
| **One State RP** | 60 | **72** |
| **Genshin Impact** | 60 | **50** |
| **Honkai: Star Rail** | 60 | **37** |
| **Wuthering Waves** | 60 | **28** |
| **Fortnite** | 30 | **?** |

**Notes:**
- Stock baselines for every row are in **Table 0** above.
- PUBG Mobile (Global) and One State RP were measured with **File Engineering**; Genshin Impact and Honkai: Star Rail were measured with **CatSmoker Gaming Mode**.
- Genshin Impact and Honkai: Star Rail are capped at 60 FPS by their own client engine on Android (Genshin's own cap; HSR requests a 60 Hz display frame-rate override even when its config asks for 120 FPS).

## Table 2 — Standalone Device Spoofing Benchmarks (Full Edition Exclusive — Spoofing Only, Without File Engineering or Gaming Mode)

*Device Spoofing **alone**, with no File Engineering config tweaks and no Gaming Mode, spoofed to the **ASUS ROG Phone 9 Pro** preset (Snapdragon 8 Elite, Adreno 830), same SurfaceFlinger 15 s windows.*

| Game Name | Menu Cap | CatSmoker |
|---|---|---|
| **PUBG Mobile (Global)** | 120 | 89 |
| **Honkai: Star Rail** | 60 | 23 |
| **One State RP** | 60 | ? |
| **Genshin Impact** | 60 | ? |
| **Wuthering Waves** | 60 | ? |
| **Fortnite** | 30 | ? |

**Notes:** Stock baselines for every row are in **Table 0** above. These numbers were measured on non-match **menu/title screens**, not in-match gameplay: PUBG Mobile's 60 Hz-capped Lobby (761 frames / 15 s; the game requests a 60 Hz display override; the Lobby is blocked by a "Link Account" dialog) and Honkai: Star Rail's static Title screen (341 frames / 15 s; the 60 Hz override is unchanged by spoofing).

## Table 3 — Maximum FPS Stack: File Engineering + Gaming Mode + Device Spoofing Combined (Full Edition)

*All available layers active together, spoofed to the **ASUS ROG Phone 9 Pro** preset, same SurfaceFlinger 15 s windows.*

| Game Name | Menu Cap | CatSmoker |
|---|---|---|
| **PUBG Mobile (Global)** | 120 | **117** |
| **Honkai: Star Rail** | 60 | **37** |
| **One State RP** | 60 | ? |
| **Genshin Impact** | 60 | ? |
| **Wuthering Waves** | 60 | ? |
| **Fortnite** | 30 | **29** |

**Notes:**
- **PUBG Mobile (Global):** File Engineering ("Unlock 120 FPS", Global) + Gaming Mode + Device Spoofing. Entered an **Erangel — Unranked, TPP, 4-player squad match** on the spawn island: **694 / 854 / 982 frames per 15 s** (≈ 46–66 FPS), with the 120 FPS display override from Gaming Mode's game intervention. Vector injected into the game after temporarily removing `com.tencent.ig` from the Magisk DenyList (`CatsmokerLSP: spoofing com.tencent.ig as ASUSAI2501B`). Pre-match Lobby on the same stack: 456 / 458 / 455 frames per 15 s (≈ 30 FPS).
- **Honkai: Star Rail:** Gaming Mode + Device Spoofing (File Engineering = N/A, its File Engineering editor was removed). In the **in-world combat-tutorial scene**: **446 / 443 / 446 frames per 15 s** (≈ 29.7 FPS), client-locked 60 Hz display override.
- Spoofing scope and Gaming Mode were restored to stock after the run; the measurements were taken with the layers applied exactly as described.

## Notes

- **CatSmoker File Engineering applies the refresh-rate pacing itself.** One tap synchronizes the optimal display pacing behind the scenes, so Gaming Mode stays **OFF** while the 120 Hz display pacing is applied directly.
- **Genshin Impact is capped at 60 FPS by its own client engine on Android.** Its gain is achieved through **CatSmoker Gaming Mode**, not through the config file.
- **Honkai: Star Rail is capped at 60 FPS by its own client engine on Android.** It requests a 60 Hz display frame-rate override even when its config asks for 120 FPS, so its gain is measured under **CatSmoker Gaming Mode** (43 FPS stock → 44 FPS in the same in-world scene). Its File Engineering editor was removed.
- **Device Spoofing (Full edition only).** CatSmoker **Full** (GitHub) also ships Device Spoofing, which can unlock higher graphics/FPS tiers on restricted devices where the game itself supports them. It is omitted from the Play Store edition for store policy reasons. It cannot raise a hard client-side cap (such as Genshin Impact's 60 FPS) or push a GPU past its own limit.
- **PUBG Mobile: New State (`com.pubg.newstate`) cannot be benchmarked on this test device.** Its own integrity check (`rgivpiq`) aborts the process at startup on rooted Magisk/LineageOS environments, before any spoofing or file hook can run.
- **Fortnite (`com.epicgames.fortnite`) cannot be benchmarked on this test device.** Matchmaking fails at Epic's anti-cheat (`libeac.so`, `FailedAnticheat code 0:11`) on rooted/custom-ROM LineageOS regardless of Gaming Mode or Device Spoofing; the same failure occurs with no layers active. Gaming Mode's suspend sweep does not touch Fortnite (it is the active game while playing) and both the RedMagic 10S Pro and ASUS ROG Phone 9 Pro spoof presets loaded the lobby without crashing.
