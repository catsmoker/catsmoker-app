package com.catsmoker.app.screens.editgamefiles.games.pubg

import kotlin.text.Charsets

/**
 * The `UserSettings.ini` sound/water merger, ported from upstream `xenxaarn/cl-gfx`
 * (Ini.java's `faqAsset`, `SOUND`/`WATER` spinners and the `applySettings` writer).
 *
 * Unlike `UserCustom.ini`, this file stores CVars in plain text: keys and values are readable
 * and the game merges a section at a time. The upstream tool ships six `faqN.ini` fragments
 * (sound × water) and replaces the two sections wholesale. Here the same result is produced
 * by merging the two template sections into the file the game already wrote, so any other
 * section the user's file carries (`[GraphicQuality]`, per-device tweaks) survives untouched.
 *
 * The two mappings are the tool's, not invented: `SoundQualityType` is 0/1/2 (its `Ultra`
 * position collapses onto `High`, because the game exposes three values), and
 * `WaterReflectionSetting` is 0/1. [faqAsset] returns the upstream `faqN` index, which is the
 * 1-based pair numbering `1 + sound + 3 × water` — kept so the port can be checked against
 * the upstream asset names.
 */
object PubgUserSettings {

    /** The file this merger writes, in the same folder as `UserCustom.ini`. */
    const val FILE_NAME = "UserSettings.ini"

    const val SOUND_SECTION = "[SoundQuality]"
    const val ART_SECTION = "[ArtQuality]"
    const val SOUND_KEY = "SoundQualityType"
    const val WATER_KEY = "WaterReflectionSetting"

    private const val CVAR_PREFIX = "+CVars="

    /** SOUND spinner {Default,Low,High,Ultra} → `SoundQualityType` {0,1,2,2}. */
    fun soundQualityCvar(sound: Int): String = when {
        sound <= 0 -> "0"
        sound == 1 -> "1"
        else -> "2"
    }

    /** WATER spinner {Disable,Enable} → `WaterReflectionSetting` {0,1}. */
    fun waterReflectionCvar(water: Int): String = if (water > 0) "1" else "0"

    /**
     * The upstream `faqN` pair index for a sound/water selection, without the `faq`/`.ini`
     * decoration: `1 + sound + 3 × water`, both mapped as above.
     */
    fun faqAsset(sound: Int, water: Int): String {
        val soundValue = soundQualityCvar(sound).toInt()
        val waterValue = waterReflectionCvar(water).toInt()
        return (1 + soundValue + 3 * waterValue).toString()
    }

    /**
     * The template the merger writes: the two sections with the selected values, in upstream
     * key order. Sections the current file already has are updated in place; missing ones are
     * appended, and nothing outside these two sections is touched.
     */
    fun template(sound: Int, water: Int): ByteArray =
        (SOUND_SECTION + "\n" +
            CVAR_PREFIX + SOUND_KEY + "=" + soundQualityCvar(sound) + "\n" +
            ART_SECTION + "\n" +
            CVAR_PREFIX + WATER_KEY + "=" + waterReflectionCvar(water) + "\n")
            .toByteArray(Charsets.UTF_8)

    /**
     * Merge [template]'s sections into [current], preserving every other line and section.
     * A null or empty [current] means the game has not written the file yet: the template is
     * the whole file, exactly as upstream would create it.
     *
     * Matching is on the CVar key inside the section, not on the line, so a game-written line
     * with different spacing is still the value that gets replaced. The file's own line ending
     * is preserved; a LF file stays LF even if the template is LF.
     */
    fun merge(current: ByteArray?, template: ByteArray): ByteArray {
        if (current == null || current.isEmpty()) return template
        val currentText = String(current, Charsets.UTF_8)
        val templateText = String(template, Charsets.UTF_8)
        val newline = if (currentText.contains("\r\n")) "\r\n" else "\n"
        val lines = currentText.split("\n")
            .map { it.removeSuffix("\r") }
            .toMutableList()
        // split("\n") leaves a trailing empty element for a newline-terminated file; drop it
        // and remember the state so the write keeps the file's original ending.
        val trailingNewline = lines.lastOrNull() == ""
        if (trailingNewline) lines.removeAt(lines.lastIndex)

        for ((section, entries) in sections(templateText)) {
            val header = lines.indexOfFirst { it.trim() == section }
            if (header < 0) {
                lines += section
                entries.forEach { (key, value) -> lines += CVAR_PREFIX + key + "=" + value }
                continue
            }
            val end = (header + 1 until lines.size)
                .firstOrNull { lines[it].trimStart().startsWith("[") } ?: lines.size
            val missing = LinkedHashMap(entries)
            for (i in header + 1 until end) {
                val key = cvarKey(lines[i]) ?: continue
                val value = entries[key] ?: continue
                lines[i] = CVAR_PREFIX + key + "=" + value
                missing.remove(key)
            }
            var insertAt = end
            for ((key, value) in missing) {
                lines.add(insertAt, CVAR_PREFIX + key + "=" + value)
                insertAt++
            }
        }

        val body = lines.joinToString(newline)
        return (if (trailingNewline) body + newline else body).toByteArray(Charsets.UTF_8)
    }

    /**
     * What a merge of [template] into [current] would change, for the preview card.
     *
     * [sectionKeys] is how many CVar keys the template names (two), [matchedKeys] how many of
     * them the file already carries, and [changedKeys] how many of the matched ones hold a
     * different value. [removedKeys] is always zero: the merge appends missing sections and
     * rewrites values in place, so nothing the user's file holds is dropped.
     */
    data class Measure(
        val sectionKeys: Int,
        val matchedKeys: Int,
        val changedKeys: Int,
        val newline: String,
        val source: ByteArray?
    )

    fun measure(current: ByteArray?, template: ByteArray): Measure {
        // Keyed by (section, key), not by key alone: the merge only rewrites a CVar inside its
        // own section, so a same-named key under a different header is not already applied.
        val wanted = sections(String(template, Charsets.UTF_8))
            .flatMap { (section, entries) -> entries.map { (key, value) -> (section to key) to value } }
            .toMap()
        if (current == null || current.isEmpty()) {
            return Measure(wanted.size, 0, 0, "\n", null)
        }
        val currentText = String(current, Charsets.UTF_8)
        val existing = sections(currentText)
            .flatMap { (section, entries) -> entries.map { (key, value) -> (section to key) to value } }
            .toMap()
        val matched = wanted.keys.count { existing.containsKey(it) }
        val changed = wanted.count { (id, value) -> existing[id]?.let { it != value } == true }
        return Measure(
            sectionKeys = wanted.size,
            matchedKeys = matched,
            changedKeys = changed,
            newline = if (currentText.contains("\r\n")) "\r\n" else "\n",
            source = current
        )
    }

    /** Ordered section → (key → value) map of a plain-text INI, template order preserved. */
    private fun sections(text: String): LinkedHashMap<String, LinkedHashMap<String, String>> {
        val sections = LinkedHashMap<String, LinkedHashMap<String, String>>()
        var current: LinkedHashMap<String, String>? = null
        for (raw in text.split("\n")) {
            val line = raw.removeSuffix("\r").trim()
            if (line.startsWith("[") && line.endsWith("]")) {
                current = LinkedHashMap()
                sections[line] = current
                continue
            }
            val key = cvarKey(line) ?: continue
            val eq = line.indexOf('=', CVAR_PREFIX.length)
            if (eq <= CVAR_PREFIX.length) continue
            current?.put(key, line.substring(eq + 1).trim())
        }
        return sections
    }

    /** The CVar key of a `+CVars=Key=Value` line, or null for any other line. */
    private fun cvarKey(line: String): String? {
        val trimmed = line.trim()
        if (!trimmed.startsWith(CVAR_PREFIX)) return null
        val body = trimmed.substring(CVAR_PREFIX.length)
        val eq = body.indexOf('=')
        return if (eq > 0) body.substring(0, eq).trim() else null
    }
}
