package com.catsmoker.app.screens.editgamefiles.games.wutheringwaves

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Keeps the community packs the user imported, newest first, capped at [MAX_PACKS].
 *
 * Store shape (Gson in `filesDir`, `synchronized` around every
 * mutation, insert-at-0 with a trim, a load that falls back to empty on a corrupt file, and a
 * save that lands in a temp sibling and is rename(2)'d over the store so a crash mid-write can
 * never leave it truncated).
 *
 * The pack *contents* live here, not the SAF grant that imported them: the import is a one-shot
 * walk of the picked folder (no persistable permission is taken), so a pack stays deployable
 * after the picker's grant is gone and the app never accumulates tree grants it no longer
 * needs. These are the user's own imports — nothing here is bundled or shipped with the app,
 * and the pack's README travels with it verbatim, disclaimer and all.
 */
class WuwaCommunityPackStore internal constructor(
    private val storeFile: File,
    private val publish: (staged: File, target: File) -> Unit
) {

    constructor(storeFile: File) : this(storeFile, { staged, target ->
        Files.move(staged.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    })

    constructor(context: Context) : this(File(context.filesDir, FILE_NAME))

    /** One imported pack, addressed by id. */
    data class StoredPack(
        val id: String,
        /** The picked folder's own name — the community pack's identity, not ours. */
        val name: String,
        val importedAt: Long,
        val readmes: Map<String, String>,
        val variants: List<WuwaCommunityPack.Variant>,
        val unknownFiles: List<String> = emptyList()
    ) {
        fun formattedImportedAt(): String =
            SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(Date(importedAt))
    }

    private val gson = Gson()
    private val lock = Any()

    fun add(pack: StoredPack): Boolean {
        return synchronized(lock) {
            val packs = loadLocked()
            packs.add(0, pack)
            while (packs.size > MAX_PACKS) packs.removeAt(packs.size - 1)
            saveLocked(packs)
        }
    }

    fun getAllPacks(): List<StoredPack> = synchronized(lock) { loadLocked().toList() }

    fun delete(id: String): Boolean {
        return synchronized(lock) {
            val packs = loadLocked()
            val before = packs.size
            packs.removeAll { it.id == id }
            if (packs.size == before) false else saveLocked(packs)
        }
    }

    /** A corrupt or absent file is an empty list, not a crash — the next save replaces it. */
    private fun loadLocked(): MutableList<StoredPack> {
        if (!storeFile.exists()) return mutableListOf()
        return try {
            val type = object : TypeToken<MutableList<StoredPack>>() {}.type
            val loaded: List<StoredPack>? = gson.fromJson(storeFile.readText(), type)
            loaded.orEmpty()
                .filter { (it as Any?) != null }
                .mapNotNull { pack ->
                    val id = (pack.id as String?) ?: return@mapNotNull null
                    if (id.isBlank()) return@mapNotNull null
                    val readmes: Map<String, String>? = pack.readmes
                    val variants: List<WuwaCommunityPack.Variant>? = pack.variants
                    val unknown: List<String>? = pack.unknownFiles
                    pack.copy(
                        id = id,
                        name = (pack.name as String?) ?: "",
                        readmes = readmes ?: emptyMap(),
                        variants = variants ?: emptyList(),
                        unknownFiles = unknown.orEmpty()
                    )
                }.toMutableList()
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    /** A failed save is reported, not swallowed: the caller must not announce an imported pack that was never persisted. */
    private fun saveLocked(packs: List<StoredPack>): Boolean = try {
        storeFile.writeAtomicLocked(gson.toJson(packs))
        true
    } catch (_: Exception) {
        false
    }

    private fun File.writeAtomicLocked(text: String) {
        val tmp = File.createTempFile("$name.", ".tmp", absoluteFile.parentFile)
        try {
            tmp.outputStream().use { stream ->
                stream.writer(Charsets.UTF_8).use { writer ->
                    writer.write(text)
                    writer.flush()
                    stream.fd.sync()
                }
            }
            publish(tmp, this)
        } finally {
            tmp.delete()
        }
    }

    companion object {
        private const val FILE_NAME = "wuwa_community_packs.json"

        /** Generous beside the history cap: a pack is bigger than a record, but still bounded. */
        const val MAX_PACKS = 10

        fun newId(): String = UUID.randomUUID().toString()
    }
}
