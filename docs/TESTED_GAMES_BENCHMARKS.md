# Tested Games — File Engineering & FPS Results

**CatSmoker Version:** v2.1.1 (versionCode 22)

## Test environment

**Test device:** POCO X3 NFC (`M2007J20CG`, codename `surya`) — Snapdragon 732G, Adreno 618, 120 Hz panel.

| | |
|---|---|
| **ROM** | **LineageOS 22.2** (`22.2-20261214-NIGHTLY-surya`) — a custom AOSP-based ROM, **not** stock Xiaomi MIUI/HyperOS (only the vendor fingerprint keeps the MIUI 12 base: `POCO/surya_eea/surya:12/RKQ1.211019.001/V14.0.5.0.SJGEUXM`) |
| **Android** | Android 15 (API 35) |
| **Root** | **Magisk 31.1** — root granted to CatSmoker (`uid 10318`, Magisk policy `allow`) |
| **Xposed framework** | **Vector 2.2** (`org.matrix.vector.manager`, Zygisk module `zygisk_vector` v2.2 by JingMatrix) — Xposed-compatible hooking framework, running on Zygisk |
| **Shizuku** | **Shizuku 13.6.0** (`shizuku_server` running) — rootless privileged channel |

**Active Magisk modules** (`/data/adb/modules`, read via `su`):

| Module | Version |
|---|---|
| Play Integrity Fork | v19 |
| ReZygisk | v1.0.0 |
| Vector | v2.2 |
| Zygisk Assistant | v2.1.4 |

## Why the POCO X3 NFC is our reference test device

- **Open and developer-friendly.** Bootloader unlocking is supported and LineageOS has official builds for it, which makes root, Zygisk/Xposed (Vector) and Magisk-module testing reproducible instead of fighting an OEM lockdown.
- **A real-world mid-range benchmark (Snapdragon 732G + 120 Hz panel).** A $1,200 flagship runs every game at its maximum frame rate by brute force, which tells nobody anything. Testing on hardware that actually hits its limits is the only way to prove whether a tweak genuinely improves frame pacing, stability and rendering efficiency.
- **Flagship owners still benefit.** Thermal headroom management, bypassing OEM thermal down-throttling, custom refresh-rate locking, frame-pacing stability and Device Spoofing are all useful on high-end phones too.

---

*Every number below is a measured SurfaceFlinger FPS on this exact phone — never estimated or simulated.*

| Game | In-Game Cap | Stock FPS | CatSmoker FPS | Method Used |
|---|---|---|---|---|
| **Genshin Impact** | 60 FPS | 40.6 FPS | 49.5 FPS | Android Game Mode (120 Hz pacing) |
| **PUBG Mobile (Global)** | Extreme (60) | 62.3 FPS | 62.4 FPS | File Engineering (Shizuku) — no gain |
| **One State RP** | 60 FPS | 31.4 FPS | 31.9 FPS (120 UI unlocked) | File Engineering (120 FPS Target) |

---

> **Note:** These games were tested on our POCO device because users requested them. Want another game supported in File Engineering? Feel free to open a request!
>
> **Full vs. Play Store:** CatSmoker **Full** (GitHub) is **not** limited to this File Engineering list—you can also use **Device Spoofing** to push higher FPS in many other supported games. That Device Spoofing capability is omitted from the **Play Store** edition due to store policy.

---

## How these numbers were measured

- **Tool:** `dumpsys SurfaceFlinger --timestats` per-layer block (`averageFPS`, `present2present` histogram, `droppedFrames`),
  `dumpsys display` (`frameRateOverride`, active display mode) and `dumpsys thermalservice`.
  1% low = 1000 / p99 present interval. Panel was at 120 Hz for every run; thermal status 0 throughout.

- **Genshin Impact** (`com.miHoYo.GenshinImpact` v7.3.0): open world, standing still, Graphics Quality *Custom*, FPS 60.
  Gaming Mode was started and stopped through CatSmoker's own power button on the Shizuku channel
  (`cmd game` mode `performance`, `Fps:120`, 10 of 18 changes confirmed and 2 named refusals: Do Not Disturb
  consent not granted, steady-speed mode refused by the phone).
  - Same-session A/B, night scene: stock **40.63 / 40.76 FPS** at `frameRateOverride` 60.00 Hz → **49.52 / 46.78 FPS**
    at 120.00 Hz.
  - Daylight scene, same spot: stock **32.76 / 32.10 FPS** → **49.65 / 48.04 FPS**. The scene's day/night lighting
    moves the baseline, which is why both pairs are listed; neither is cherry-picked.
  - The in-game FPS list is 24/30/45/60 only, and `hardware_model_config.json` changes neither the rendering API
    (Adreno 618 is not in `vulkan_gpu_list_config.txt` → OpenGL ES) nor the cap. Genshin is therefore not offered
    in File Engineering.

- **PUBG Mobile (Global)** (`com.tencent.ig` v4.7.0, guest account, Europe): **lobby only**, 30 s windows on the
  `SurfaceView[com.tencent.ig/com.epicgames.ue4.GameActivity](BLAST)` layer, **Shizuku only** (root denied in Magisk),
  **no Game Mode** (`cmd game list-modes` → `standard`, no intervention) and **no Device Spoofing**.
  - Stock: **62.27 FPS**, 1% low 58.8, `frameRateOverride` 60.00 Hz.
  - **`Active.sav` only** (`BattleFPS`/`LobbyFPS`/`FPSLevel` = 8 written by the app's payload): **62.33 FPS**,
    1% low 58.8. PUBG rewrote the save at launch — `FPSLevel` back to 4 — and the override stayed at 60.00 Hz.
  - **`UserCustom.ini` only** (the five `r.PUBGDeviceFPS*` CVars = 120): **62.42 FPS**, 1% low 58.8. The file was
    rewritten back to `r.PUBGDeviceFPSVerySmooth=60` at launch; override 60.00 Hz.
  - **Both files together**: **62.46 FPS**, 1% low 62.5. Save rewritten (`FPSLevel` → 4), ini rewritten; 60.00 Hz.
  - **Applied through CatSmoker's own UI** (`Unlock 120 FPS`, Shizuku, with `cmd game reset` before the run so no
    Game Mode pacing was in effect): **62.37 FPS**, 1% low 62.5; same rewrite; 60.00 Hz. The profile itself also
    syncs `UserCustom.ini` and issues `cmd game set --fps 120`; that override is what lifted FPS to 83–103 in
    earlier testing, and it is Android Game Mode, not File Engineering.
  - **`UserSettings.ini` (Audio & Water)**: written cleanly via Shizuku; after launch `WaterReflectionSetting=1`
    survived while `SoundQualityType` was rewritten back to 1.
  - **`Tablet View (Wide)`** is refused on this save: v4.7.0 does not carry `TpViewValue`/`FpViewValue`, and the
    app reports "Not applied — the layout of the save could not be verified for TpViewValue …" instead of writing.
  - **Read-only lock**: `chmod 440` through `/sdcard` exits 0 and leaves the mode at 660 on FUSE (Android 15), so
    the lock only works through root on `/data/media/0`; with Shizuku it is a no-op.
  - Restore: every file returned to its pre-test bytes (SHA-256 verified) after the run.

- **One State RP** (`com.Chillgaming.oneState` v1.5.0), 30 s windows in the 3D world:
  - Ultra preset, stock: **31.38 FPS**, 1% low **20.0**. Patched (`targetFrameRate [120,120]` + `cmd game` custom
    `Fps:120`): **31.88 FPS**, 1% low **23.8**, `frameRateOverride` 120 Hz.
  - Medium preset, stock: **47.41 FPS**. Low preset, patched: **49.03 FPS**.
  - With the patch applied the in-game *Frame rate limit* row showed **120** instead of `30 / 60`; restore returned
    the byte-identical stock config.

## Per-game verdicts

- **Genshin Impact:** Android Game Mode 120 Hz pacing (CatSmoker's Gaming Tools) is the only real, safe gain on
  this phone: same-scene A/B went from 40.6 to 49.5 FPS. The in-game cap is 60 FPS and cannot be lifted by File
  Engineering, so Genshin is not offered there.
- **PUBG Mobile:** File Engineering alone does **not** raise lobby FPS on v4.7.0 — the game rewrites `Active.sav`
  and `UserCustom.ini` at launch and keeps requesting 60 Hz (`62.3 → 62.4 FPS`, within noise). The real lever is
  the Android Game Mode 120 Hz override (88–103 FPS in-match, measured previously); Device Spoofing additionally
  unlocks the hidden `Extreme+`/`Ultra Extreme` menu tiers but does not by itself change the frame rate.
- **One State RP:** the config patch works, survives launches, changes the in-game frame-rate limit control from
  `30/60` to `120` and moves the compositor override to 120 Hz, with a byte-exact restore — but the phone stays
  GPU-bound below 60 FPS in the sampled world scenes, so no >60 FPS result is measured.

---

## About Device Spoofing

Separate from File Engineering, CatSmoker **Full** (GitHub) also includes **Device Spoofing** (omitted from the
Play Store edition due to store policy). It unlocks higher FPS presets in many games that restrict options by
device model (for example, unlocking `Extreme+` / `Ultra Extreme` in PUBG Mobile). However, it cannot lift hard
client-side caps that a game does not ship on Android (like Genshin Impact's 60 FPS cap) or bypass hardware GPU
limits.
