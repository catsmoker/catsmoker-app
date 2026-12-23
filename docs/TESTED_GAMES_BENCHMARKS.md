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
| **PUBG Mobile (Global)** | Extreme (60) — no menu unlock without spoofing | 62.3 FPS | 117.5 FPS (lobby, `cmd game` 120 Hz) | Android Game Mode — `.sav`/`.ini` alone stayed 62.4 FPS |
| **One State RP** | 60 FPS (shows `30 \| 120` with CatSmoker's `[30,120]`) | 62.5 FPS (main menu, 60 Hz) | 71.6 FPS (main menu, 120 Hz via `cmd game`) | File Engineering (engine cap 120) + Android Game Mode (display) |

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
  - Root-only audit of `/data/data/com.miHoYo.GenshinImpact` (Magisk root, File Engineering only: `cmd game` mode
    `standard`, no configs, `game_overlay` null, no spoofing). `shared_prefs/com.miHoYo.GenshinImpact.v2.playerprefs.xml`
    holds **21 keys and none is an FPS or rendering-API switch**. The graphics keys are `UnityGraphicsQuality = 4`,
    `ShaderQualityStr = 4`, `graphicsDeviceType = OpenGLES3`, `Screenmanager Resolution 1920x864`, and `GENERAL_DATA`
    → `graphicsData` = `currentVolatielGrade: -1` plus 16 `customVolatileGrades` quality grades
    (`volatileVersion OSRELAndroid7.3.0`). A recursive search for `fps|framerate|frame_rate|targetframerate` over
    `/data/data/**` and `/data/media/0/Android/data/**` (xml/json/txt/ini/cfg) returns nothing.
  - Vulkan is refused by allowlist, not by a pref: `vulkan_gpu_list_config.txt` and `..._engine.txt` list Xclipse 920+,
    Adreno 72x/73x/8xx and Mali-G610+ only (no Adreno 618), the engine logs `set vulkan allow: False` on launch, and
    `dumpsys gpu` shows `createdGlesContext = 1`, `cpuVulkanInUse = 0`, `createdVulkanDevice = 0`.
  - Baseline re-measured with **no Game Mode** (30 s, same standing spot): **35.02 FPS**, 1% low 30.3,
    `frameRateOverride` 60.00 Hz, panel 120 Hz peak, thermal status 0 — the GPU stays far below the 60 FPS cap, so no
    cap edit could produce >60 FPS here anyway.
  - Nothing was modified: the only diff in the pref file after the session is the game's own
    `unity.player_session_count` 18 → 19, `unity.player_sessionid`, and `lastShowDoorProgress` 0.56 → 0.57
    (`graphicsData` byte-identical, owner `10319:10319`, mode `660`, SELinux `u:object_r:app_data_file:s0:c63,c257,c512,c768`).

- **PUBG Mobile (Global)** (`com.tencent.ig` v4.7.0, guest account, Europe): **lobby only**, 30 s windows on the
  `SurfaceView[com.tencent.ig/com.epicgames.ue4.GameActivity](BLAST)` layer, **Shizuku only** (root denied in Magisk),
  **no Game Mode** (`cmd game list-modes` → `standard`, no intervention) and **no Device Spoofing**.
  - Stock: **62.27 FPS**, 1% low 58.8, `frameRateOverride` 60.00 Hz.
  - **`Active.sav` only** (`BattleFPS`/`LobbyFPS`/`FPSLevel` = 8 written by the app's payload): **62.33 FPS**,
    1% low 58.8. PUBG rewrote the save at launch — `FPSLevel` back to 4 — and the override stayed at 60.00 Hz.
  - **`UserCustom.ini` only** (the five `r.PUBGDeviceFPS*` CVars = 120): **62.42 FPS**, 1% low 58.8. The file was
    rewritten back to `r.PUBGDeviceFPSVerySmooth=60` at launch; override 60.00 Hz.
  - **Both files together**: **62.46 FPS**, 1% low 62.5. Save rewritten (`FPSLevel` → 4), ini rewritten; 60.00 Hz.
  - **`SettingConfig_Slot.sav`** (12,580 B) is a mirror of `Active.sav`: same GVAS IntProperties (`BattleFPS 8`,
    `LobbyFPS 7`, `FPSLevel 4`, `MainCityFPS 5`, `BattleRenderQuality 1`, `LobbyRenderQuality 1`), differing in only
    two bytes (`GameVersion` "4.6.0" vs "4.7.0" and one `AmmoRemain` length byte). Written together with `Active.sav`
    (`BattleFPS 8` / `LobbyFPS 8` / `FPSLevel 8`): after the launch PUBG **keeps `LobbyFPS = 8`** in `Active.sav`,
    **clamps `FPSLevel` back to 4**, and restores `SettingConfig_Slot.sav` to stock. Settings → Graphics still shows
    the same five Frame Rate options (Power Saving → **Extreme**), no `Extreme+`/`Ultra Extreme`. Lobby 30 s:
    **62.46 FPS**, 1% low 58.8, 60.00 Hz with `cmd game` off.
  - **Both saves + `UserCustom.ini`** (five `r.PUBGDeviceFPS*` = 120, `t.MaxFPS = 120`): after the launch
    `UserCustom.ini` is regenerated back to 4275 B (`r.PUBGDeviceFPSVerySmooth = 60`, the added CVars gone), the
    slot mirror is restored, `FPSLevel` is back to 4; Settings UI unchanged. Lobby **62.39 FPS**, 1% low 40.0, 60.00 Hz.
  - **Lobby at 120 Hz (`cmd game set --fps 120`, Shizuku shell, no root/spoofing)**: **117.45 / 110.46 FPS** in the
    first runs (1% low 62.5 / 40.0) and **89.08 / 81.18 FPS** with stock files, then **80.02 / 78.44 FPS** with the
    patched saves again — the spread is the rotating lobby banner, and stock vs patched files measured the same in
    both directions. Files alone never move the lobby off its 60 Hz vote; the override is what lifts it.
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

- **One State RP** (`com.Chillgaming.oneState` v1.5.0), 30 s windows in the 3D world, **File Engineering only**
  (no `cmd game`, no spoofing):
  - Menu/splash, stock: **62.49 FPS**, 1% low 62.5. In-world stock (`targetFrameRate [30,60]`, in-game FPS 60):
    **Ultra 31.79 FPS** (1% low 20.0) and **Low preset 50.17 FPS** (1% low 30.3), `frameRateOverride` 60.00 Hz.
  - With `targetFrameRate [120,120]` surviving the launch (Low preset, **no `cmd game`**): **54.58 FPS**, 1% low
    30.3. The game's layer still votes `frameRate = 0.00`, so `frameRateOverride` stays **60.00 Hz** — the engine
    cap rises, the display does not. 1% low 30.3 at that preset in both cases.
  - The field is read as an index: `[30,120]` with every preset's `targetFps = 0` measured **exactly 30.3 FPS**
    (895 of 901 frames at 33 ms), so the cap is honoured — the GPU is what holds it under 60.
  - **The frame-rate row is a two-slot table, not a list.** Settings → Graphics draws one option per array slot
    (`[0]`, `[1]`) and highlights the slot named by the current preset's `targetFps`; entries past index 1 are
    ignored and an out-of-range index highlights nothing. Measured with screenshots: `[30,120]` + `targetFps 1`
    shows **`30 | 120` with `120` selected**; `[30,60,120]` + index 2 shows only `30 | 60` and no selection (same for
    `[30,60,90,120]` + index 3); `[120,120]` + index 0 shows `120` twice with the first highlighted. Earlier runs
    that reported the row "disappearing" had simply scrolled past it — the row never hides.
  - `graphicsApi: 1` is **ignored** by v1.5.0: with it written to `common` and all four presets the Unity player
    still initialised OpenGL ES (identical `GL_OES_*` start-up dump, `dumpsys gpu` → `cpuVulkanInUse = 0`).
  - **Main menu at 120 Hz (`cmd game set --fps 120`)**: stock `[30,60]` + Ultra `targetFps 1` measured **62.42 FPS**
    (1% low 58.8, 16 ms cadence — engine self-capped at 60); `[30,120]` / `[120,120]` / `[30,60,120]` with the cap at
    120 measured **71.56 / 71.59 / 71.88 FPS** (1% low 62.5, 8 ms present cadence). With `cmd game` off the menu sits
    at **62.49 FPS** at 60 Hz whatever the file says.
  - Earlier runs that reported 120 Hz pacing did so because the app also issued `cmd game set --fps 120`; that is
    Android Game Mode, not the file.

## Per-game verdicts

- **Genshin Impact:** Android Game Mode 120 Hz pacing (CatSmoker's Gaming Tools) is the only real, safe gain on
  this phone: same-scene A/B went from 40.6 to 49.5 FPS. The in-game cap is 60 FPS and cannot be lifted by File
  Engineering, so Genshin is not offered there.
- **PUBG Mobile:** File Engineering alone does **not** raise lobby FPS on v4.7.0 — the game keeps only
  `LobbyFPS = 8`, clamps `FPSLevel` back to 4, restores `SettingConfig_Slot.sav` and regenerates `UserCustom.ini`,
  and keeps voting 60 Hz (`62.3 → 62.4 FPS`, within noise). The real lever is the Android Game Mode 120 Hz override
  (`cmd game set --fps 120`): the lobby then runs 78–117 FPS depending on the rotating banner (117.45 measured),
  with stock and patched files alike (88–103 FPS in-match, measured previously). Device Spoofing additionally
  unlocks the hidden `Extreme+`/`Ultra Extreme` menu tiers but does not by itself change the frame rate.
- **One State RP:** the config edit works and survives launches with a byte-exact restore, and with the two-slot
  table it makes the game's own Settings row read `30 | 120` with `120` selected (and `[30, 60]` + index 0 restores
  the stock `30 | 60`). It raises the engine's own cap — Low preset `50.2 → 54.6 FPS` in-world, main menu
  `62.4 → 71.6–71.9 FPS` at 120 Hz — but it does **not** get past 60 FPS on its own: the game keeps voting 0 Hz so
  the compositor stays at 60 Hz, the GPU stays under 60 in-world at every preset, and the file's `graphicsApi` is
  ignored (Unity always runs OpenGL ES). >60 Hz needs Android Game Mode (`cmd game set --fps 120`), which lifts the
  display override.

---

## About Device Spoofing

Separate from File Engineering, CatSmoker **Full** (GitHub) also includes **Device Spoofing** (omitted from the
Play Store edition due to store policy). It unlocks higher FPS presets in many games that restrict options by
device model (for example, unlocking `Extreme+` / `Ultra Extreme` in PUBG Mobile). However, it cannot lift hard
client-side caps that a game does not ship on Android (like Genshin Impact's 60 FPS cap) or bypass hardware GPU
limits.
