package com.catsmoker.app.screens.gaming.crosshair

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * The two switchable presets, designs saved from the editor, and app-private imported images.
 *
 * ## Migration from the legacy selection
 *
 * Older builds stored the selected filename under `selected_scope` and kept downloaded PNGs in
 * `filesDir/crosshairs`. The preference is copied into the primary style once, on first access after
 * the upgrade:
 *
 * - the saved selection is normalized to the catalog filename format;
 * - downloaded files remain in place and are still loadable.
 *
 * Nothing is cleared when the stored value cannot be understood: [CrosshairStyle.decode] falls back to
 * its own default and the user keeps the rest of their settings.
 */
@Singleton
class CrosshairStyleStore @Inject constructor(
    @ApplicationContext private val context: Context
) {

    private val prefs = context.getSharedPreferences("AppPrefs", Context.MODE_PRIVATE)

    /**
     * The two presets and which one is live, as observable state.
     *
     * This flow is the single authoritative answer to "which crosshair is active". The floating
     * toolbox lives in the overlay service and the chips live in a ViewModel, so before this both
     * kept a copy: switching from inside a game changed the overlay and left the app showing the
     * other preset until it was reopened, which made the two screens describe different marks.
     *
     * Everything now reads this flow and every writer goes through [setPresets], so a switch made in
     * either place is seen by the other immediately, with no extra intent and no polling. The
     * persisted JSON stays the storage format — the flow is initialised from it and written back to
     * it, so existing saved presets (and any other process reading them) are unaffected.
     */
    private val _presets = MutableStateFlow(loadPresets())
    val presetsFlow: StateFlow<CrosshairPresets> = _presets.asStateFlow()

    private val importsDirectory: File
        get() = File(context.filesDir, CrosshairAssets.IMPORT_DIRECTORY).apply { mkdirs() }

    /** The active style, after migration. */
    fun activeStyle(): CrosshairStyle = _presets.value.active

    fun presets(): CrosshairPresets = _presets.value

    fun setPresets(presets: CrosshairPresets) {
        prefs.edit { putString(KEY_PRESETS, presets.encode()) }
        _presets.value = presets
    }

    private fun loadPresets(): CrosshairPresets {
        migrateIfNeeded()
        return CrosshairPresets.decode(prefs.getString(KEY_PRESETS, null))
    }

    fun updateActiveStyle(style: CrosshairStyle) {
        setPresets(presets().withActive(style.sanitized()))
    }

    /** Swaps which preset is live. Explicit only — nothing in this app switches it automatically. */
    fun switchPreset(): CrosshairPresets {
        val swapped = presets().swapped()
        setPresets(swapped)
        return swapped
    }

    fun selectPreset(secondary: Boolean): CrosshairPresets {
        val current = presets()
        val next = current.copy(secondaryActive = secondary)
        setPresets(next)
        return next
    }

    /** Whether the overlay should be drawn; the toolbox's show/hide toggles this. */
    var visible: Boolean
        get() = prefs.getBoolean(KEY_VISIBLE, true)
        set(value) = prefs.edit { putBoolean(KEY_VISIBLE, value) }

    // ---- saved vector designs -------------------------------------------------------------

    fun designs(): List<CrosshairDesignPreset> {
        val raw = prefs.getString(KEY_DESIGNS, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val id = item.optString("id")
                if (!DESIGN_ID.matches(id)) return@mapNotNull null
                CrosshairDesignPreset(
                    id = id,
                    name = item.optString("name").take(MAX_DESIGN_NAME),
                    style = CrosshairStyle.decode(item.optString("style")).copy(assetId = null)
                )
            }
        }.getOrDefault(emptyList())
    }

    fun saveDesign(preset: CrosshairDesignPreset): List<CrosshairDesignPreset> {
        val existing = designs().filterNot { it.id == preset.id }
        val updated = (existing + preset.copy(style = preset.style.copy(assetId = null))).take(MAX_DESIGNS)
        writeDesigns(updated)
        return updated
    }

    fun deleteDesign(id: String): List<CrosshairDesignPreset> {
        val updated = designs().filterNot { it.id == id }
        writeDesigns(updated)
        return updated
    }

    private fun writeDesigns(designs: List<CrosshairDesignPreset>) {
        val array = JSONArray()
        designs.forEach { design ->
            array.put(
                JSONObject()
                    .put("id", design.id)
                    .put("name", design.name)
                    .put("style", design.style.encode())
            )
        }
        prefs.edit { putString(KEY_DESIGNS, array.toString()) }
    }

    // ---- imported images ------------------------------------------------------------------

    fun importedIds(): List<String> = importsDirectory.listFiles().orEmpty()
        .filter { it.isFile && CrosshairAssets.isImported(it.name) }
        .map { it.name }
        .sorted()

    fun deleteImport(id: String): Boolean {
        if (!CrosshairAssets.isImported(id)) return false
        return CrosshairAssets.file(importsDirectory, id).delete()
    }

    fun importFile(id: String): File = CrosshairAssets.file(importsDirectory, id)

    // ---- migration ------------------------------------------------------------------------

    private fun migrateIfNeeded() {
        val version = prefs.getInt(KEY_MIGRATION, 0)
        if (version >= MIGRATION_VERSION) return

        val legacy = prefs.getString(KEY_LEGACY_SELECTED, null)
        val savedPresets = prefs.getString(KEY_PRESETS, null)
        val current = CrosshairPresets.decode(savedPresets)
        val migrated = if (savedPresets == null) {
            val selected = CrosshairAssets.normalize(legacy ?: CrosshairAssets.DEFAULT_ASSET)
            current.copy(primary = CrosshairStyle(assetId = selected))
        } else current

        prefs.edit {
            putString(KEY_PRESETS, migrated.encode())
            putInt(KEY_MIGRATION, MIGRATION_VERSION)
        }
    }

    private companion object {
        const val KEY_PRESETS = "crosshair_presets"
        const val KEY_DESIGNS = "crosshair_designs"
        const val KEY_VISIBLE = "crosshair_visible"
        const val KEY_MIGRATION = "crosshair_migration"
        const val KEY_LEGACY_SELECTED = "selected_scope"
        const val MIGRATION_VERSION = 1
        const val MAX_DESIGNS = 8
        const val MAX_DESIGN_NAME = 32
        val DESIGN_ID = Regex("""design_[a-z0-9]{4,32}""")
    }
}
