package com.catsmoker.app.application.startup

import android.content.Context
import com.catsmoker.app.R
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Release notes entry for a specific version.
 */
data class ReleaseNotesEntry(
    val version: String,
    val title: String,
    val features: List<String> = emptyList(),
    val improvements: List<String> = emptyList(),
    val bugFixes: List<String> = emptyList()
) {
    /** Returns true if there is any content to display. */
    val hasContent: Boolean
        get() = features.isNotEmpty() || improvements.isNotEmpty() || bugFixes.isNotEmpty()
}

/**
 * Loads and parses release notes from the bundled JSON resource.
 *
 * Parsed explicitly from [JsonObject] rather than through Gson into [ReleaseNotesEntry]:
 * Gson instantiates Kotlin data classes via Unsafe without running default initializers or
 * constructor null checks, so a JSON entry with an omitted/null list field would leave a
 * non-null Kotlin `List` holding null and crash [ReleaseNotesEntry.hasContent]. Missing or
 * malformed fields are normalized to empty lists instead.
 */
object ReleaseNotesRepository {

    private val rawResource = R.raw.release_notes

    /**
     * Gets release notes for a specific version, or null if not found.
     */
    suspend fun getForVersion(context: Context, version: String): ReleaseNotesEntry? = withContext(Dispatchers.IO) {
        loadEntries(context)[version]
    }

    /**
     * Gets all available release notes versions, sorted newest first by numeric version parts.
     */
    suspend fun getAllVersions(context: Context): List<String> = withContext(Dispatchers.IO) {
        loadEntries(context).keys.sortedWith(VERSION_COMPARATOR.reversed())
    }

    private fun loadEntries(context: Context): Map<String, ReleaseNotesEntry> = try {
        val json = context.resources.openRawResource(rawResource)
            .bufferedReader()
            .use { it.readText() }
        val root = JsonParser.parseString(json).takeIf { it.isJsonObject }?.asJsonObject
            ?: return emptyMap()
        val entries = LinkedHashMap<String, ReleaseNotesEntry>()
        for ((version, element) in root.entrySet()) {
            val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            entries[version] = obj.toEntry(version)
        }
        entries
    } catch (_: Exception) {
        emptyMap()
    }

    private fun JsonObject.toEntry(version: String): ReleaseNotesEntry = ReleaseNotesEntry(
        version = version,
        title = stringOrNull("title")?.takeIf { it.isNotBlank() } ?: "CatSmoker $version",
        features = stringList("features"),
        improvements = stringList("improvements"),
        bugFixes = stringList("bugFixes")
    )

    private fun JsonObject.stringOrNull(key: String): String? {
        val element = get(key) ?: return null
        if (element.isJsonNull || !element.isJsonPrimitive) return null
        return runCatching { element.asString }.getOrNull()
    }

    private fun JsonObject.stringList(key: String): List<String> {
        val array = get(key)?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
        return array.toStrings()
    }

    private fun JsonArray.toStrings(): List<String> = buildList {
        for (element in this@toStrings) {
            if (element.isJsonNull || !element.isJsonPrimitive) continue
            val text = runCatching { element.asString }.getOrNull()?.trim().orEmpty()
            if (text.isNotEmpty()) add(text)
        }
    }

    private val VERSION_COMPARATOR: Comparator<String> = Comparator { a, b ->
        val left = a.split('.')
        val right = b.split('.')
        for (i in 0 until maxOf(left.size, right.size)) {
            val l = left.getOrNull(i)?.toIntOrNull()
            val r = right.getOrNull(i)?.toIntOrNull()
            val cmp = when {
                l != null && r != null -> l.compareTo(r)
                else -> (left.getOrNull(i) ?: "").compareTo(right.getOrNull(i) ?: "")
            }
            if (cmp != 0) return@Comparator cmp
        }
        0
    }
}
