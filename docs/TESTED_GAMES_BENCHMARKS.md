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

*Every number in all three tables is a measured SurfaceFlinger FPS on this exact phone — never estimated or simulated.*

## File Engineering & Gaming Mode Benchmarks (Available in Both Play Store & Full Editions)

*The main results, available in both editions. **CatSmoker Full includes everything in this table** — the same FPS gains — plus extra root/Xposed features (Device Spoofing, see Table 2).*

| Game Name | Menu Cap | Stock FPS | CatSmoker |
|---|---|---|---|
| **PUBG Mobile (Global)** | 60 | 62 | **78–117** |
| **One State RP** | 60 | 59–62 | **72** |
| **Genshin Impact** | 60 | 33–41 | **50** |
| **Honkai: Star Rail** | 60 | 43 | **44** |

**Notes:** PUBG Mobile (Global) and One State RP were measured with **File Engineering**; Genshin Impact and Honkai: Star Rail were measured with **CatSmoker Gaming Mode** — both are capped at 60 FPS by their own client engine on Android (Genshin's own cap; HSR requests a 60 Hz display frame-rate override even when its config asks for 120 FPS).

## Standalone Device Spoofing Benchmarks (Full Edition Exclusive — Spoofing Only, Without File Engineering or Gaming Mode)

*Device Spoofing **alone**, with no File Engineering config tweaks and no Gaming Mode, spoofed to the **ASUS ROG Phone 9 Pro** preset (Snapdragon 8 Elite, Adreno 830), same SurfaceFlinger 15 s windows.*

| Game Name | Menu Cap | Stock FPS | CatSmoker |
|---|---|---|---|
| **PUBG Mobile (Global)** | 60 | 62 | **51** |
| **Honkai: Star Rail** | 60 | 43 | 23 |

**Notes:** These numbers were measured on non-match menu/title screens, not in-match gameplay: PUBG Mobile's 60 Hz-capped Lobby (761 frames / 15 s; the game requests a 60 Hz display override; the Lobby is blocked by a "Link Account" dialog) and Honkai: Star Rail's static Title screen (341 frames / 15 s; the 60 Hz override is unchanged by spoofing).

## Maximum FPS Stack: File Engineering + Gaming Mode + Device Spoofing Combined (Full Edition)

*All available layers active together, spoofed to the **ASUS ROG Phone 9 Pro** preset, same SurfaceFlinger 15 s windows.*

| Game Name | Menu Cap | Stock FPS | CatSmoker |
|---|---|---|---|
| **PUBG Mobile (Global)** | 60 | 62 | **45–60** |
| **Honkai: Star Rail** | 60 | 43 | **33** |

**Notes:**
- **PUBG Mobile (Global):** File Engineering's "Unlock 120 FPS" profile was **refused** on this device — the Save Editor reported *"This save does not carry the fields for this setting"* (the POCO's `Active.sav` no longer carries the verified GVAS `BattleFPS` layout). The measured row is therefore **Gaming Mode + Device Spoofing without File Engineering**: in-match (pre-game spawn island) 717 / 676 / 896 frames per 15 s, 60 Hz display override.
- **Honkai: Star Rail:** Gaming Mode + Device Spoofing (File Engineering = N/A, its File Engineering editor was removed): 494 / 494 / 493 frames per 15 s in the in-world combat-tutorial scene, 60 Hz display override.

## Notes

- **CatSmoker File Engineering applies the refresh-rate pacing itself.** One tap synchronizes the optimal display pacing behind the scenes, so Gaming Mode stays **OFF** while the 120 Hz display pacing is applied directly.
- **Genshin Impact is capped at 60 FPS by its own client engine on Android.** Its gain is achieved through **CatSmoker Gaming Mode**, not through the config file.
- **Honkai: Star Rail is capped at 60 FPS by its own client engine on Android.** It requests a 60 Hz display frame-rate override even when its config asks for 120 FPS, so its gain is measured under **CatSmoker Gaming Mode** (43 FPS stock → 44 FPS in the same in-world scene). Its File Engineering editor was removed.
- **Device Spoofing (Full edition only).** CatSmoker **Full** (GitHub) also ships Device Spoofing, which can unlock higher graphics/FPS tiers on restricted devices where the game itself supports them. It is omitted from the Play Store edition for store policy reasons. It cannot raise a hard client-side cap (such as Genshin Impact's 60 FPS) or push a GPU past its own limit.
- **PUBG Mobile: New State (`com.pubg.newstate`) cannot be benchmarked on this test device.** Its own integrity check (`rgivpiq`) aborts the process at startup on rooted Magisk/LineageOS environments, before any spoofing or file hook can run.
