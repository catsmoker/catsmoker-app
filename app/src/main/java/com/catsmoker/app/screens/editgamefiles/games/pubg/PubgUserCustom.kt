package com.catsmoker.app.screens.editgamefiles.games.pubg

import com.catsmoker.app.screens.editgamefiles.model.GameType
import kotlin.text.Charsets
import java.util.LinkedHashMap

/**
 * The `UserCustom.ini` write shape the closed-source PUBG GFX tools use, plus the generator
 * that produces the profile (backlog items M190/M191; implementation shipped).
 *
 * The game's file carries two sections: `[UserCustom DeviceProfile]` (the active profile, all
 * values in the native `+CVars=<hex>` encoding) and `[BackUp DeviceProfile]` (the profile the
 * game had before the user's custom one). The eu tool's writer reads the current file, keeps
 * everything from the `[BackUp DeviceProfile]` marker on, and writes `template + "\n" + tail` —
 * which is exactly [mergePreservingBackup].
 *
 * GENERATOR (Phase 18): no template is bundled any more. The active section is generated from
 * upstream `xenxaarn/cl-gfx` (Ini.java), ported verbatim: one of two templates (STANDARD, 38
 * keys; LITE, 57 keys) is parsed into an ordered map and the user's options are `put` over it —
 * a value is replaced in place, so key order stays template order. The body encoding is PUBG's
 * native XOR-0x79 hex (not obfuscation — the game decodes it at runtime, proven by the pinned
 * fixtures in `app/src/test/resources/pubg_usercustom_*.ini`).
 *
 * [build] follows Ini.java exactly: preset (standard first; for Lite the preset is applied
 * LAST and wins, because the Lite presets carry their own MaterialQualityLevel/ShadowQuality),
 * then resolution → fps → aa → style → rendering → shadows → shadowDistance → movingShadows →
 * particle → spawn → mesh → foliage → color. The upstream china FPS branch has no caller here:
 * the app ships no china package. A foreign file is still never interpreted — [inspect]
 * validates and [diff]/[preview] measure the container only, and the previous file always goes
 * to `ConfigBackupStore` before a write.
 */
object PubgUserCustom {

    /** Header the active profile carries. */
    const val ACTIVE_SECTION = "[UserCustom DeviceProfile]"

    /** The marker the game writes above its pre-custom profile; everything from here on is kept. */
    const val BACKUP_SECTION = "[BackUp DeviceProfile]"

    private const val CVAR_PREFIX = "+CVars="

    /** A cvar body is an even-length, upper-case hex string — the shape every reference emits. */
    private val HEX_BODY = Regex("^[0-9A-F]+$")

    /**
     * Why a picked or on-device `UserCustom.ini` cannot be written. [inspect] reporting `null`
     * is the only state the write paths accept.
     */
    enum class Problem {
        EMPTY,
        /** No `[UserCustom DeviceProfile]` section anywhere in the file. */
        NO_ACTIVE_SECTION,
        /** The section exists, but another section (usually the backup) opens the file. */
        ACTIVE_SECTION_NOT_FIRST,
        /** The active section is present and well formed but carries no cvar line. */
        NO_CVARS,
        /** A `+CVars=` line whose body is empty, odd-length, or not upper-case hex. */
        MALFORMED_CVAR,
        /** The same `+CVars=` line appears twice in the active section. */
        DUPLICATE_CVAR
    }

    /**
     * What [inspect] found: the first blocking [problem] (null when the file is writable), how
     * many cvar lines the active section carries, and the file's own line ending so a write can
     * match it instead of mixing LF into a CRLF file.
     */
    data class Inspection(
        val problem: Problem?,
        val activeCvars: Int,
        val newline: String
    ) {
        val isUsable: Boolean get() = problem == null
    }

    /**
     * The active copy [mergePreservingBackup] would replace, counted against the profile.
     */
    data class Preview(
        val profileLines: Int,
        val deviceLines: Int,
        val droppedLines: Int,
        val hasBackupSection: Boolean
    ) {
        /** True when an existing profile really is being replaced (a fresh install is not). */
        val replacesDeviceSection: Boolean get() = deviceLines > 0
    }

    /**
     * Structural check of [bytes] as a `UserCustom.ini`. Never throws, and never looks inside a
     * cvar body — the hex is opaque by design.
     *
     * A line before the active section may be blank or a `;`/`#` comment; anything else means
     * the file is not the shape the game writes. Inside the active section, a non-`[` line that
     * is not a `+CVars=` entry is accepted as an entry this editor does not interpret, so a
     * game version that adds one is preserved rather than rejected.
     */
    fun inspect(bytes: ByteArray): Inspection {
        if (bytes.isEmpty()) return Inspection(Problem.EMPTY, 0, "\n")
        val text = bytes.toString(Charsets.UTF_8)
        val newline = newlineOf(text)
        val lines = text.split('\n').map { it.removeSuffix("\r") }

        var header = -1
        for (index in lines.indices) {
            val line = lines[index].trim()
            if (line.isEmpty() || line.startsWith(";") || line.startsWith("#")) continue
            if (line == ACTIVE_SECTION) header = index
            break
        }
        if (header < 0) {
            val present = lines.any { it.trim() == ACTIVE_SECTION }
            return Inspection(
                if (present) Problem.ACTIVE_SECTION_NOT_FIRST else Problem.NO_ACTIVE_SECTION,
                0,
                newline
            )
        }

        val cvars = mutableListOf<String>()
        var index = header + 1
        while (index < lines.size) {
            val line = lines[index].trim()
            if (line.startsWith("[")) break
            if (line.isNotEmpty() && !line.startsWith(";") && !line.startsWith("#")) {
                if (line.startsWith(CVAR_PREFIX)) {
                    val body = line.removePrefix(CVAR_PREFIX).trim()
                    if (body.length < 2 || body.length % 2 != 0 || !HEX_BODY.matches(body)) {
                        return Inspection(Problem.MALFORMED_CVAR, cvars.size, newline)
                    }
                    cvars += line
                }
            }
            index++
        }

        return Inspection(
            problem = when {
                cvars.isEmpty() -> Problem.NO_CVARS
                cvars.size != cvars.toSet().size -> Problem.DUPLICATE_CVAR
                else -> null
            },
            activeCvars = cvars.size,
            newline = newline
        )
    }

    /**
     * Bytes to write: [template] verbatim, a blank line, then everything the device's current
     * file holds from [BACKUP_SECTION] on. A file without the marker — or no file at all — gets
     * the template alone (a fresh install has no backup section to keep).
     *
     * The template's line endings follow [current]'s: a device file that uses CRLF gets a CRLF
     * head, so the write never leaves one file with two conventions. The backup tail is copied
     * byte for byte and is never re-terminated.
     */
    fun mergePreservingBackup(current: ByteArray?, template: ByteArray): ByteArray {
        val currentText = current?.toString(Charsets.UTF_8)
        val newline = newlineOf(currentText)
        val templateText = String(template, Charsets.UTF_8)
            .replace("\r\n", "\n")
            .let { if (it.endsWith("\n")) it else it + "\n" }
        val head = if (newline == "\n") templateText else templateText.replace("\n", newline)
        val marker = currentText?.indexOf(BACKUP_SECTION) ?: -1
        if (currentText == null || marker < 0) return head.toByteArray(Charsets.UTF_8)
        return (head + newline + currentText.substring(marker)).toByteArray(Charsets.UTF_8)
    }

    /**
     * What [mergePreservingBackup] would do to [current]: how many cvar lines the destination's
     * active section holds today, how many the profile carries, and how many of the device's
     * lines the profile does not contain (the ones a write drops).
     *
     * The counts exist because the profiles are templates: a live 4.6.0 `UserCustom.ini` held 43
     * active lines, the shipped profile 35, and only 20 of them the same — so a push replaces 23
     * lines the game wrote. That is the reference tools' own behaviour (they push a template
     * too) and the whole file is backed up first, but the number belongs in front of the user
     * rather than discovered after a settings change that does not behave as expected.
     */
    fun preview(current: ByteArray?, template: ByteArray): Preview {
        val measure = diff(current, template)
        return Preview(
            profileLines = measure.profileCount,
            deviceLines = measure.deviceCount,
            droppedLines = measure.removed.size,
            hasBackupSection = current?.toString(Charsets.UTF_8)?.contains(BACKUP_SECTION) == true
        )
    }

    /**
     * The exact lines [mergePreservingBackup] keeps, adds and drops, by whole-line comparison.
     *
     * A `+CVars=` line is one entry and its body is opaque, so the finest distinction the format
     * permits is presence: a line is either in both files ([kept]) or in one of them ([added],
     * [removed]). A setting the game *changed* shows up as one removed line and one added line
     * with the same position - it cannot be reported as "changed", because pairing two opaque
     * bodies would claim an identity the bytes do not establish. Saves are the shape where a
     * change is directly observable, which is why [PubgProfilePreview] reports their fields with
     * both values.
     *
     * Order is preserved as the file holds it; duplicates are counted per occurrence, because a
     * duplicate is a structural problem [inspect] already refuses.
     */
    fun diff(current: ByteArray?, template: ByteArray): Diff {
        val profile = cvarLines(String(template, Charsets.UTF_8))
        val device = cvarLines(current?.toString(Charsets.UTF_8) ?: "")
        val profileSet = profile.toSet()
        val deviceSet = device.toSet()
        return Diff(
            kept = device.filter { it in profileSet },
            added = profile.filter { it !in deviceSet },
            removed = device.filter { it !in profileSet },
            profileCount = profile.size,
            deviceCount = device.size
        )
    }

    /**
     * What a push would keep, add and remove, with the lines themselves. [kept] is the
     * intersection in the device's order, so `kept.size + removed.size == deviceCount` and
     * `kept.size + added.size == profileCount`.
     */
    data class Diff(
        val kept: List<String>,
        val added: List<String>,
        val removed: List<String>,
        val profileCount: Int,
        val deviceCount: Int
    )

    /** The `+CVars=` lines of the active section in [text], trimmed, at their file order. */
    private fun cvarLines(text: String): List<String> {
        val marker = text.indexOf(BACKUP_SECTION)
        val active = if (marker >= 0) text.substring(0, marker) else text
        return active.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith(CVAR_PREFIX) }
            .toList()
    }

    /** The first line ending this text uses, so a rewrite can keep the file's convention. */
    private fun newlineOf(text: String?): String =
        if (text != null && text.contains("\r\n")) "\r\n" else "\n"

    // =========================================================================================
    // GENERATOR: XOR-0x79 codec + template build (verbatim from xenxaarn/cl-gfx Ini.java)
    // =========================================================================================

    private const val HEX_DIGITS = "0123456789ABCDEF"

    /**
     * PUBG's native body encoding: every UTF-8 byte XOR 0x79, as two uppercase hex digits.
     * All template text is ASCII, so the byte/char distinction never bites here.
     */
    fun hexXorEncode(plain: String): String {
        val bytes = plain.toByteArray(Charsets.UTF_8)
        val out = StringBuilder(bytes.size * 2)
        for (v in bytes) {
            val x = (v.toInt() xor 0x79) and 0xFF
            out.append(HEX_DIGITS[x ushr 4]).append(HEX_DIGITS[x and 0xF])
        }
        return out.toString()
    }

    /** Reverse of [hexXorEncode]: uppercase hex → UTF-8 string. */
    fun hexXorDecode(hex: String): String {
        if (hex.isEmpty()) return ""
        val bytes = ByteArray(hex.length / 2)
        for (i in 0 until bytes.size) {
            bytes[i] = (hex.substring(i * 2, i * 2 + 2).toInt(16) xor 0x79).toByte()
        }
        return String(bytes, Charsets.UTF_8)
    }

    /**
     * The user's generator selections, as upstream spinner positions (0-based, matching
     * Ini.java's `Options`). Position 0 is each list's Default/lowest entry.
     */
    data class GeneratorOptions(
        /** 0=Smooth (template values kept), 1=Balanced, 2=HD, 3=HDR, 4=Ultra. */
        val preset: Int = 0,
        /** 0=Default … 11=2560x1440; the scale always lands in the file. */
        val resolution: Int = 0,
        /** 0=30, 1=40, 2=60, 3="90 FPS (if supported)" — the tool writes 60; real 90/120
         * support flows through the `Active.sav` FPS fields ([PubgSavePatcher]). */
        val fps: Int = 0,
        /** 0=Disable (template AA kept), 1=2X, 2=4X (both map to the same MSAA profile). */
        val aa: Int = 0,
        /** 0=Classic, 1=Colorful, 2=Realistic, 3=Soft, 4=Movie (upstream value 5 never emitted). */
        val style: Int = 0,
        /** 0=Low, 1=Medium, 2=High. */
        val rendering: Int = 0,
        /** 0=Disable … 5=Extreme. */
        val shadows: Int = 0,
        /** 0=Low … 4=Extreme. */
        val shadowDistance: Int = 0,
        /** 0=Disable, 1=Enable. */
        val movingShadows: Int = 0,
        /** 0=Default (template kept), 1=Low (template kept), 2=Medium, 3=High. */
        val particle: Int = 0,
        /** 0=Default (template kept), 1=Low (template kept), 2=Medium, 3=High. */
        val spawn: Int = 0,
        /** 0=Default (template kept), 1=Low (template kept), 2=Medium, 3=High. */
        val mesh: Int = 0,
        /** 0=Default (template kept), 1=Low (template kept), 2=Medium, 3=High. */
        val foliage: Int = 0,
        /** 0=Default (template kept), 1=32-bit, 2=64-bit. */
        val color: Int = 0
    )

    /** Upstream eu-tool template for the non-Lite variants, verbatim (38 keys). */
    private const val STANDARD_TEMPLATE =
        "r.MaxAnisotropy=2\n" +
            "r.MobileSimpleShader=1\n" +
            "r.MobileNumDynamicPointLights=0\n" +
            "r.DepthOfFieldQuality=0\n" +
            "r.RefractionQuality=0\n" +
            "foliage.MinLOD=0\n" +
            "r.ParticleLODBias=2\n" +
            "r.DetailMode=0\n" +
            "r.EmitterSpawnRateScale=0.5\n" +
            "foliage.LODDistanceScale=0.6\n" +
            "r.MSAACount=4.0\n" +
            "r.DefaultFeature.AntiAliasing=0.0\n" +
            "r.Mobile.SceneColorFormat=0.0\n" +
            "r.Streaming.PoolSize=150\n" +
            "diy.SetDecalBakingRTSizeInLobby=1024\n" +
            "r.UserQualitySetting=0\n" +
            "r.PUBGDeviceFPSLow=30\n" +
            "r.PUBGDeviceFPSMid=30\n" +
            "r.PUBGDeviceFPSHigh=30\n" +
            "r.PUBGDeviceFPSHDR=30\n" +
            "r.MobileContentScaleFactor=1.0\n" +
            "r.MobileHDR=0\n" +
            "r.PUBGLDR=1\n" +
            "r.UserHDRSetting=1\n" +
            "r.ACESStyle=1\n" +
            "r.LightShaftQuality=0\n" +
            "r.UserMSAASetting=0\n" +
            "r.MobileMSAA=1.0\n" +
            "r.MaterialQualityLevel=0\n" +
            "r.UserShadowSwitch=0\n" +
            "r.ShadowQuality=0\n" +
            "r.Shadow.MaxCSMResolution=4\n" +
            "r.Shadow.CSM.MaxMobileCascades=0\n" +
            "r.Shadow.DistanceScale=0.3\n" +
            "r.Mobile.DynamicObjectShadow=0\n" +
            "r.UserMSAAValue=0\n" +
            "r.StaticMeshLODDistanceScale=1.3\n" +
            "r.UserVulkanSetting=1"

    /** Upstream Lite template, verbatim (57 keys). */
    private const val LITE_TEMPLATE =
        "r.PUBGMSAASupport=1\n" +
            "r.PUBGDeviceFPSLow=60\n" +
            "r.PUBGDeviceFPSMid=40\n" +
            "r.PUBGDeviceFPSHigh=40\n" +
            "r.PUBGDeviceFPSHDR=40\n" +
            "r.DeviceFPSLevel=6\n" +
            "r.Mobile.EnablePostProcessing=1\n" +
            "r.UserMSAASetting=0\n" +
            "r.PUBGQualityLevel=2\n" +
            "r.PUBGMaxSupportQualityLevel=2\n" +
            "r.UserQualitySetting=0\n" +
            "r.MobileContentScaleFactor=1\n" +
            "r.MaterialQualityLevel=0\n" +
            "r.ShadowQuality=0\n" +
            "r.Shadow.MaxCSMResolution=1024\n" +
            "r.Shadow.CSM.MaxMobileCascades=2\n" +
            "r.Shadow.DistanceScale=0.7\n" +
            "r.DepthOfFieldQuality=0\n" +
            "r.RefractionQuality=0\n" +
            "r.StaticMeshLODDistanceScale=0.8\n" +
            "foliage.LODDistanceScale=1.0\n" +
            "foliage.MinLOD=0\n" +
            "r.DetailMode=2\n" +
            "r.MaxAnisotropy=4\n" +
            "r.Streaming.PoolSize=100\n" +
            "r.EmitterSpawnRateScale=1.0\n" +
            "r.ParticleLODBias=0\n" +
            "landscape.LandscapeMixFactor=1\n" +
            "r.Landscape.DistanceFactorScale=1\n" +
            "r.GlobalParticleSystemCullingScreenSize=0\n" +
            "r.MobileNumDynamicPointLights=2\n" +
            "r.Mobile.EnableMovableSpotlights=1\n" +
            "r.PUBGVersion=3\n" +
            "r.Mobile.SceneColorFormat=0.0\n" +
            "r.DefaultFeature.AntiAliasing=0.0\n" +
            "r.MobileMSAA=1.0\n" +
            "r.MSAACount=4.0\n" +
            "r.ACESStyle=1\n" +
            "grass.LandscapeGrassWeightMode=2\n" +
            "r.PUBGLimit=1\n" +
            "r.PUBGCRLRuntmieMinMem=2.5\n" +
            "r.PUBGRenderSwitch=1\n" +
            "r.Mobile.EarlyZPass=1\n" +
            "r.AndroidOpenglDeleteUnusedShader=1\n" +
            "r.Streaming.MaxTempMemoryAllowed=15\n" +
            "grass.densityScale=0.6\n" +
            "r.ParticleDynamicInstance=0\n" +
            "r.Particle.DynamicInstanceES3=0\n" +
            "r.Particle.DynamicInstanceES2=0\n" +
            "landscape.SafeDistance=150\n" +
            "landscape.SafeLODLevel=3\n" +
            "Slate.EnableLayoutCaching=0\n" +
            "r.Mobile.SubSectionFrustumCull=1\n" +
            "p.DelayedFocusPlayerPawnTime=2.01\n" +
            "r.UserShadowSwitch=1\n" +
            "r.MobileHDR=0.0\n" +
            "r.UserHDRSetting=1"

    /** Upstream `RESOLUTION_SCALE` — one entry per [GeneratorOptions.resolution] position. */
    private val RESOLUTION_SCALE = arrayOf(
        "1.0", "0.60", "0.75", "0.80", "1.0", "1.20", "1.30", "1.35", "1.40", "1.44", "1.49", "1.49"
    )

    /**
     * Build a `UserCustom.ini` body from [options], exactly as upstream `build` does: the
     * template is parsed into an ordered map, the appliers `put` over it (a replaced value
     * keeps its template position), and the result is encoded.
     *
     * Order follows Ini.java: preset (standard first; for Lite the preset runs LAST and
     * wins, because the Lite presets carry their own MaterialQualityLevel/ShadowQuality),
     * then resolution → fps → aa → style → rendering → shadows → shadowDistance →
     * movingShadows → particle → spawn → mesh → foliage → color.
     */
    fun build(options: GeneratorOptions, isLite: Boolean): ByteArray {
        val m = parse(if (isLite) LITE_TEMPLATE else STANDARD_TEMPLATE)
        if (!isLite) applyPreset(m, options, lite = false)
        applyResolution(m, options)
        applyFps(m, options, isLite)
        applyAa(m, options)
        applyStyle(m, options)
        applyRendering(m, options)
        applyShadows(m, options)
        applyShadowDistance(m, options)
        applyMovingShadows(m, options)
        applyParticle(m, options)
        applySpawn(m, options)
        applyMesh(m, options)
        applyFoliage(m, options)
        applyColor(m, options)
        if (isLite) applyPreset(m, options, lite = true)
        return encode(m)
    }

    /** The default-option standard profile (38 entries), as the push plan's merge template. */
    fun generateStandardTemplate(): ByteArray = build(GeneratorOptions(), isLite = false)

    /** The default-option Lite profile (57 entries). */
    fun generateLiteTemplate(): ByteArray = build(GeneratorOptions(), isLite = true)

    /** `"[UserCustom DeviceProfile]\n"` + one `+CVars=<hex>` line per entry, `\n`-terminated. */
    private fun encode(m: LinkedHashMap<String, String>): ByteArray {
        val sb = StringBuilder(ACTIVE_SECTION).append('\n')
        for ((key, value) in m) {
            sb.append(CVAR_PREFIX).append(hexXorEncode("$key=$value")).append('\n')
        }
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    // --- Value tables, verbatim from Ini.java ---

    /** Upstream FPS spinner → written value (the "90 FPS (if supported)" entry writes 90). */
    private val FPS_TABLE = arrayOf("30", "40", "60", "90", "120")

    /** The frame rate a spinner index selects; the save editor's GameManager lift reads the same tiers. */
    fun fpsValue(index: Int): Int = FPS_TABLE[index.coerceIn(0, FPS_TABLE.lastIndex)].toInt()

    /** Upstream style spinner → r.UserHDRSetting / r.ACESStyle value (5 is never emitted). */
    private val STYLE_HDR = arrayOf("1", "2", "3", "4", "6")

    /** Upstream rendering spinner → r.MaterialQualityLevel (Medium and High are swapped). */
    private val RENDERING_MQL = arrayOf("0", "2", "1")

    /** Upstream shadow tiers 1..5 → MaxCSMResolution / MaxMobileCascades. */
    private val SHADOW_TABLE = arrayOf(
        arrayOf("128", "1"), arrayOf("512", "1"), arrayOf("512", "2"),
        arrayOf("1024", "2"), arrayOf("2048", "2")
    )

    /** Upstream shadow-distance spinner → r.Shadow.DistanceScale. */
    private val SHADOW_DISTANCE_SCALE = arrayOf("0.3", "0.5", "0.7", "0.85", "1.0")

    private fun applyPreset(m: MutableMap<String, String>, o: GeneratorOptions, lite: Boolean) {
        if (lite) {
            // The Lite presets carry their own MaterialQualityLevel/ShadowQuality.
            when (o.preset) {
                1 -> {
                    m["r.UserQualitySetting"] = "1"
                    m["r.MaterialQualityLevel"] = "2"
                }
                2 -> {
                    m["r.UserQualitySetting"] = "2"
                    m["r.MaterialQualityLevel"] = "1"
                    m["r.ShadowQuality"] = "3"
                }
                else -> {}
            }
            return
        }
        when (o.preset) {
            1 -> m["r.UserQualitySetting"] = "1"
            2 -> m["r.UserQualitySetting"] = "2"
            3 -> {
                m["r.UserQualitySetting"] = "2"
                m["r.MobileHDR"] = "1"
                // Not in the standard template: appended at the end (40 lines for preset 3/4).
                m["r.Mobile.TonemapperFilm"] = "1"
                m["r.BloomQuality"] = "0"
            }
            4 -> {
                m["r.MaxAnisotropy"] = "4"
                m["r.ParticleLODBias"] = "0"
                m["r.EmitterSpawnRateScale"] = "1.0"
                m["r.Streaming.PoolSize"] = "300"
                m["r.UserQualitySetting"] = "3"
                m["r.MobileHDR"] = "1"
                m["r.Mobile.TonemapperFilm"] = "1"
                m["r.BloomQuality"] = "0"
            }
            else -> {}
        }
    }

    private fun applyResolution(m: MutableMap<String, String>, o: GeneratorOptions) {
        // Always writes: even "Default" pins the template's 1.0 scale.
        m["r.MobileContentScaleFactor"] = RESOLUTION_SCALE[o.resolution.coerceIn(0, RESOLUTION_SCALE.lastIndex)]
    }

    private fun applyFps(m: MutableMap<String, String>, o: GeneratorOptions, isLite: Boolean) {
        // The upstream china branch (FPS_CHINA, 30..120) has no caller here: the app ships
        // no china package. The 90 spinner entry writes 90 - real high-refresh support flows
        // through the Active.sav FPS fields (PubgSavePatcher).
        val fps = FPS_TABLE[o.fps.coerceIn(0, FPS_TABLE.lastIndex)]
        m["r.PUBGDeviceFPSLow"] = fps
        m["r.PUBGDeviceFPSMid"] = fps
        m["r.PUBGDeviceFPSHigh"] = fps
        if (isLite) {
            // Lite only rewrites Low/Mid/High; HDR keeps the template value (40).
            return
        }
        m["r.PUBGDeviceFPSHDR"] = fps
    // The Very Smooth preset reads its own ceiling: without this key it stays at the template's
    // 60 whatever the other per-tier keys say, which is what pinned the game to 60 fps.
    m["r.PUBGDeviceFPSVerySmooth"] = fps
    }

    private fun applyAa(m: MutableMap<String, String>, o: GeneratorOptions) {
        if (o.aa <= 0) return
        // Both 2X and 4X map to the same PUBG MSAA profile.
        m["r.DefaultFeature.AntiAliasing"] = "3.0"
        m["r.UserMSAASetting"] = "1"
        m["r.MobileMSAA"] = "2.0"
        m["r.UserMSAAValue"] = "2"
    }

    private fun applyStyle(m: MutableMap<String, String>, o: GeneratorOptions) {
        val v = STYLE_HDR[o.style.coerceIn(0, STYLE_HDR.lastIndex)]
        m["r.UserHDRSetting"] = v
        m["r.ACESStyle"] = v
    }

    private fun applyRendering(m: MutableMap<String, String>, o: GeneratorOptions) {
        m["r.MaterialQualityLevel"] = RENDERING_MQL[o.rendering.coerceIn(0, RENDERING_MQL.lastIndex)]
    }

    private fun applyShadows(m: MutableMap<String, String>, o: GeneratorOptions) {
        val i = o.shadows.coerceIn(0, 5)
        if (i == 0) {
            m["r.UserShadowSwitch"] = "0"
            m["r.ShadowQuality"] = "0"
            m["r.Shadow.MaxCSMResolution"] = "4"
            m["r.Shadow.CSM.MaxMobileCascades"] = "0"
            return
        }
        m["r.UserShadowSwitch"] = "1"
        m["r.ShadowQuality"] = "1"
        val row = SHADOW_TABLE[(i - 1).coerceIn(0, SHADOW_TABLE.lastIndex)]
        m["r.Shadow.MaxCSMResolution"] = row[0]
        m["r.Shadow.CSM.MaxMobileCascades"] = row[1]
    }

    private fun applyShadowDistance(m: MutableMap<String, String>, o: GeneratorOptions) {
        m["r.Shadow.DistanceScale"] = SHADOW_DISTANCE_SCALE[o.shadowDistance.coerceIn(0, SHADOW_DISTANCE_SCALE.lastIndex)]
    }

    private fun applyMovingShadows(m: MutableMap<String, String>, o: GeneratorOptions) {
        // Not in the Lite template: appended at the end when lite=true (58 lines total).
        m["r.Mobile.DynamicObjectShadow"] = if (o.movingShadows > 0) "1" else "0"
    }

    private fun applyParticle(m: MutableMap<String, String>, o: GeneratorOptions) {
        // Default (0) and Low (1) keep the template value; Medium/High reduce the LOD bias.
        if (o.particle >= 2) {
            m["r.ParticleLODBias"] = if (o.particle >= 3) "0" else "1"
        }
    }

    private fun applySpawn(m: MutableMap<String, String>, o: GeneratorOptions) {
        if (o.spawn >= 2) {
            m["r.EmitterSpawnRateScale"] = if (o.spawn >= 3) "1.0" else "0.75"
        }
    }

    private fun applyMesh(m: MutableMap<String, String>, o: GeneratorOptions) {
        if (o.mesh >= 2) {
            m["r.StaticMeshLODDistanceScale"] = if (o.mesh >= 3) "0.8" else "1.1"
        }
    }

    private fun applyFoliage(m: MutableMap<String, String>, o: GeneratorOptions) {
        if (o.foliage >= 2) {
            m["foliage.LODDistanceScale"] = if (o.foliage >= 3) "1.0" else "0.8"
        }
    }

    private fun parse(template: String): LinkedHashMap<String, String> {
        val m = LinkedHashMap<String, String>()
        for (line in template.split("\n")) {
            val eq = line.indexOf('=')
            if (eq > 0) {
                m[line.substring(0, eq)] = line.substring(eq + 1)
            }
        }
        return m
    }

    private fun applyColor(m: MutableMap<String, String>, o: GeneratorOptions) {
        if (o.color <= 0) return
        m["r.Mobile.SceneColorFormat"] = if (o.color == 1) "1.0" else "2.0"
    }

    /**
     * Updates the FPS ceiling in an existing on-device `UserCustom.ini` without a full rebuild.
     *
     * The generated template ([build]) already writes `r.PUBGDeviceFPSVerySmooth` (line 546), but
     * a user who already has a profile on the device should not lose their other custom CVars
     * (sensitivity, HDR, etc.) when only the FPS tier changes. This function decodes the active
     * section's XOR-0x79 CVars, updates the four per-tier keys and the VerySmooth ceiling to the
     * target FPS, re-encodes, and returns the modified file — preserving the `[BackUp DeviceProfile]`
     * tail and the file's original line ending exactly as [mergePreservingBackup] does.
     *
     * @param current The device's current `UserCustom.ini` bytes (must pass [inspect]).
     * @param fps     Target FPS value (30, 40, 60, 90, 120). Values outside the known tiers are
     *                clamped to the nearest tier the template recognises.
     * @return Modified ini bytes, or null if [current] is not a writable UserCustom.ini.
     */
    fun syncFpsInExistingIni(current: ByteArray?, fps: Int): ByteArray? {
        if (current == null || current.isEmpty()) return null
        val inspection = inspect(current)
        if (!inspection.isUsable) return null

        val text = current.toString(Charsets.UTF_8)
        val newline = inspection.newline
        val lines = text.split("\n").map { it.removeSuffix("\r") }.toMutableList()

        // Locate the active section and the backup marker
        val headerIdx = lines.indexOfFirst { it.trim() == ACTIVE_SECTION }
        if (headerIdx < 0) return null
        val backupIdx = lines.indexOfFirst { it.trim() == BACKUP_SECTION }

        // Target FPS as string for the CVars
        val fpsStr = when (fps) {
            in 0..35 -> "30"
            in 36..50 -> "40"
            in 51..75 -> "60"
            in 76..105 -> "90"
            else -> "120"
        }

        // The five FPS CVars we manage in the active section
        val fpsKeys = listOf(
            "r.PUBGDeviceFPSLow",
            "r.PUBGDeviceFPSMid",
            "r.PUBGDeviceFPSHigh",
            "r.PUBGDeviceFPSHDR",
            "r.PUBGDeviceFPSVerySmooth"
        )

        // Walk the active section, decode+update matching CVars in place
        for (i in headerIdx + 1 until (backupIdx.takeIf { it > headerIdx } ?: lines.size)) {
            val line = lines[i].trim()
            if (line.startsWith("[")) break
            if (!line.startsWith(CVAR_PREFIX)) continue
            val body = line.removePrefix(CVAR_PREFIX).trim()
            val decoded = hexXorDecode(body)
            val eq = decoded.indexOf('=')
            if (eq <= 0) continue
            val key = decoded.substring(0, eq)
            if (key in fpsKeys) {
                val newDecoded = "$key=$fpsStr"
                val newBody = hexXorEncode(newDecoded)
                lines[i] = CVAR_PREFIX + newBody
            }
        }

        // Reconstruct with original line ending, preserving backup tail byte-for-byte.
        // split("\n") yields a trailing empty element when the file ends with a newline; joining
        // back reproduces the exact original structure, so no extra terminator is appended.
        val activeEnd = (backupIdx.takeIf { it > headerIdx } ?: lines.size)
        val head = lines.subList(0, activeEnd).joinToString(newline)
        val tail = if (backupIdx > headerIdx) {
            newline + lines.subList(backupIdx, lines.size).joinToString(newline)
        } else ""
        return (head + tail).toByteArray(Charsets.UTF_8)
    }
}