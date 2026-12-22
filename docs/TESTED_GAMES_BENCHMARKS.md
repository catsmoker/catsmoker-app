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

*All benchmark numbers below are real measured SurfaceFlinger / atrace FPS on this exact phone — never estimated or simulated.*

| Game | In-Game Cap | Stock FPS | CatSmoker FPS | Method Used |
|---|---|---|---|---|
| **Genshin Impact** | 60 FPS | 40.7 FPS | 50.3 FPS | Android Game Mode (120 Hz pacing) |
| **PUBG Mobile (Global)** | Extreme (60) | 62.3 FPS | 103.0 FPS | Device Spoofing + Game Mode 120 Hz |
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
  - Stock pacing: **40.71 / 40.83 FPS**, 1% low **30.3** (`frameRateOverride` 60 Hz).
  - CatSmoker Gaming Mode on: **50.09 / 50.28 / 50.34 FPS**, 1% low **40.0** (`frameRateOverride` 120 Hz).
  - The in-game FPS list is 24/30/45/60 only, and `hardware_model_config.json` changes neither the
    rendering API (Adreno 618 is not in `vulkan_gpu_list_config.txt` → OpenGL ES) nor the cap.
- **PUBG Mobile (Global)** (`com.tencent.ig` v4.7.0, guest account, Europe): Graphics *Super Smooth*, 30 s windows on the
  `SurfaceView[com.tencent.ig/com.epicgames.ue4.GameActivity](BLAST)` layer.
  - Stock identity, `Extreme`: lobby **62.34 FPS**, in-match plane **62.17 FPS**, `frameRateOverride` **60.00 Hz**.
  - **Device Spoofing → ASUS ROG Phone 9 Pro (`ASUSAI2501B`)** unlocks `Extreme+` and `Ultra Extreme` plus a Manual
    Adjust slider up to `120`, but the game still requests 60 Hz — FPS stays ~62 until the pacing override is applied.
  - **With Android Game Mode pacing** (`cmd game set --fps 120 com.tencent.ig` → `frameRateOverride` **120.00 Hz**):
    lobby **83.10 FPS** / in-match plane **98.59–102.98 FPS** / parachute **88.61 FPS**.
  - File Engineering *Unlock 120 FPS* alone: the game rewrites `FPSLevel` back to 4 on launch, and `chmod 444` is a
    no-op on `/sdcard` (FUSE keeps `660`).
- **One State RP** (`com.Chillgaming.oneState` v1.5.0), 30 s windows in the 3D world:
  - Ultra preset, stock: **31.38 FPS**, 1% low **20.0**. Patched (`targetFrameRate [120,120]` + `cmd game` custom
    `Fps:120`): **31.88 FPS**, 1% low **23.8**, `frameRateOverride` 120 Hz.
  - Medium preset, stock: **47.41 FPS**. Low preset, patched: **49.03 FPS**.
  - With the patch applied the in-game *Frame rate limit* row showed **120** instead of `30 / 60`; restore returned the
    byte-identical stock config.

## Per-game verdicts

- **Genshin Impact:** the only real, safe gain on this phone is Android Game Mode 120 Hz pacing (shipped in CatSmoker's Gaming Tools). The in-game cap is 60 FPS and cannot be lifted by File Engineering, so Genshin is no longer offered there.
- **PUBG Mobile:** the real lever is Android Game Mode 120 Hz pacing. Device Spoofing to a flagship profile unlocks the hidden `Extreme+` (90) and `Ultra Extreme` (120) tiers and the Manual Adjust slider in the game menu — verified on-device — but FPS stays ~62 until the 120 Hz Game Mode override is applied (then 88–103 FPS).
- **One State RP:** the config patch works, survives launches, changes the in-game frame-rate limit control from `30/60` to `120` and moves the compositor override to 120 Hz, with a byte-exact restore — but the phone stays GPU-bound below 60 FPS in the sampled world scenes, so no >60 FPS result is measured.
