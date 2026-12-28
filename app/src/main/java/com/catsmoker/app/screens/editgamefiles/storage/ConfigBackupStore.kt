package com.catsmoker.app.screens.editgamefiles.storage

import android.content.Context
import com.catsmoker.app.platform.io.MAX_USER_FILE_BYTES
import com.catsmoker.app.platform.io.readBoundedBytes
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.security.DigestInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Constants accessible throughout the file
private const val STAGING_PREFIX = ".config-backup-"
private const val FORMAT_DIR = "snapshots"
private const val FORMAT_VERSION = 1
private const val DIGEST_BYTES = 32
private const val MAX_PER_FILE = 10
private val saveLock = Any()

/**
 * Timestamped backups of the game config files this screen overwrites, kept in the app's own
 * storage so restoring never needs a second privileged write to make the backup in the first
 * place.
 *
 * From the references' safety-backup systems — `reference/gamingtools/hsrgraphicdroid-main`
 * ("Safety Backup System", snapshot before every write) and
 * `reference/gamingtools/WuWa-Config-Android-main/config/BackupStore.kt` (timestamped files,
 * newest-first listing, a retention cap). Both agree on the part that matters here: the backup
 * is taken *before* the overwrite, from the bytes the device actually had — not from the asset
 * this app was about to push, which would make "restore" a second copy of the thing being
 * reverted.
 *
 * Every overwrite channel in [EditGameFilesViewModel] hands this store the current file's
 * bytes it already pulled for its own prefer-existing logic, so the backup costs one extra
 * local write, not an extra privileged round-trip. A channel that cannot read the current file
 * backs up nothing rather than backing up the wrong thing — an unread config means the restore
 * path could not have put it back anyway.
 */
class ConfigBackupStore @Inject constructor(
    @ApplicationContext private val context: Context
) {

    private val rootDir = File(context.filesDir, "config_backups")
    private val versionName: (String) -> String? = { packageName ->
        runCatching { context.packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull()
    }

    /** One saved config file. [timestamp] is when the backup was taken, not the file's own mtime. */
    data class Entry(
        val file: File,
        val timestamp: Long,
        val sizeBytes: Long,
        val gameVersion: String? = null
    ) {
        val originalName: String get() = file.name.substringAfter('_')

        /** Human-readable "5 Sep 2026, 14:03" for the restore dialog. */
        fun formattedTimestamp(): String =
            SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(Date(timestamp))

        fun formattedSize(): String = when {
            sizeBytes >= 1024 -> "${sizeBytes / 1024} KB"
            else -> "$sizeBytes B"
        }
    }

    /**
     * Saves the bytes the game's config file held immediately before an overwrite.
     *
     * @return the entry saved, or null when the bytes could not be written — a failed backup is
     *   reported to the caller and never silently treated as "no backup needed".
     */
    fun save(packageName: String, saveFile: String, bytes: ByteArray): Entry? = synchronized(saveLock) {
        if (bytes.isEmpty() || !isFileComponent(packageName) || !isFileComponent(saveFile)) {
            return@synchronized null
        }
        try {
            val gameDir = File(rootDir, packageName)
            val dir = File(gameDir, FORMAT_DIR)
            if (!dir.isDirectory && !dir.mkdirs()) return@synchronized null
            for (backupDir in listOf(gameDir, dir)) {
                backupDir.listFiles()?.forEach { staged ->
                    if (staged.name.startsWith(STAGING_PREFIX) && staged.name.endsWith(".tmp")) {
                        staged.delete()
                    }
                }
            }
            // The timestamp is both the name and the sort key, so "newest first" survives the
            // directory listing without a stat per file. Two saves in the same millisecond
            // would otherwise land on the same name and silently overwrite the first backup;
            // walking forward one millisecond keeps the name format and the sort order.
            var timestamp = System.currentTimeMillis()
            var file = File(dir, backupName(timestamp, saveFile))
            while (file.exists() || File(gameDir, file.name).exists()) {
                timestamp += 1
                file = File(dir, backupName(timestamp, saveFile))
            }
            val entry = Entry(file, timestamp, bytes.size.toLong(), versionName(packageName)?.takeIf { it.isNotEmpty() })
            val staged = File.createTempFile(STAGING_PREFIX, ".tmp", dir)
            try {
                staged.outputStream().use { stream ->
                    val digest = MessageDigest.getInstance("SHA-256")
                    val output = DataOutputStream(DigestOutputStream(stream, digest))
                    output.writeInt(FORMAT_VERSION)
                    output.writeUTF(packageName)
                    output.writeUTF(entry.originalName)
                    output.writeLong(entry.timestamp)
                    output.writeUTF(entry.gameVersion.orEmpty())
                    output.writeInt(bytes.size)
                    output.write(bytes)
                    stream.write(digest.digest())
                    stream.fd.sync()
                }
                if (readSnapshot(staged, entry, packageName)?.contentEquals(bytes) != true) {
                    return@synchronized null
                }
                Files.move(staged.toPath(), file.toPath(), ATOMIC_MOVE)
            } finally {
                staged.delete()
            }
            // Retention is per target file, not per game: a WuWa deploy writes five INIs in one
            // action, and a game-wide cap would evict the earlier files' only snapshots before
            // the next deploy. Grouping by the original file name keeps that rotation independent
            // while leaving the legacy flat-file layout readable.
            list(packageName).groupBy { it.originalName }.values.forEach { entries ->
                entries.drop(MAX_PER_FILE).forEach { delete(it) }
            }
            entry
        } catch (_: Exception) {
            null
        }
    }

    /** The saved backups for one game, newest first. */
    fun list(packageName: String): List<Entry> {
        if (!isFileComponent(packageName)) return emptyList()
        val dir = File(rootDir, packageName)
        val legacy = dir.listFiles().orEmpty().mapNotNull { file ->
            listedTimestamp(file)?.let { Entry(file, it, file.length()) }
        }
        val snapshots = File(dir, FORMAT_DIR).listFiles().orEmpty().mapNotNull { file ->
            val timestamp = listedTimestamp(file) ?: return@mapNotNull null
            runCatching {
                DataInputStream(file.inputStream().buffered()).use { input ->
                    readHeader(input, Entry(file, timestamp, 0), packageName)
                }
            }.getOrNull()
        }
        return (snapshots + legacy).sortedByDescending { it.timestamp }
    }

    fun readBytes(entry: Entry, expectedPackage: String? = null): ByteArray? {
        val packageName = packageOf(entry) ?: return null
        if (expectedPackage != null && packageName != expectedPackage) return null
        if (entry.file.parentFile?.name == FORMAT_DIR) return readSnapshot(entry.file, entry, packageName)
        return runCatching {
            entry.file.inputStream().use { it.readBoundedBytes(MAX_USER_FILE_BYTES) }.takeIf { it.isNotEmpty() && it.size.toLong() == entry.sizeBytes }
        }.getOrNull()
    }

    fun delete(entry: Entry): Boolean = packageOf(entry) != null &&
        runCatching { entry.file.delete() }.getOrDefault(false)

    private fun readSnapshot(file: File, entry: Entry, packageName: String): ByteArray? {
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            val checked = DigestInputStream(file.inputStream().buffered(), digest)
            DataInputStream(checked).use { input ->
                if (readHeader(input, entry, packageName) != entry) return@use null
                if (entry.sizeBytes > file.length() - DIGEST_BYTES) return@use null
                val bytes = ByteArray(entry.sizeBytes.toInt()).also { input.readFully(it) }
                checked.on(false)
                val storedDigest = ByteArray(DIGEST_BYTES).also { input.readFully(it) }
                bytes.takeIf { input.read() == -1 && storedDigest.contentEquals(digest.digest()) }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun readHeader(input: DataInputStream, entry: Entry, packageName: String): Entry? {
        if (input.readInt() != FORMAT_VERSION || input.readUTF() != packageName ||
            input.readUTF() != entry.originalName || input.readLong() != entry.timestamp
        ) return null
        val version = input.readUTF().ifEmpty { null }
        val size = input.readInt().takeIf { it > 0 } ?: return null
        return entry.copy(sizeBytes = size.toLong(), gameVersion = version)
    }

    private fun packageOf(entry: Entry): String? {
        if (listedTimestamp(entry.file) != entry.timestamp) return null
        val dir = entry.file.parentFile ?: return null
        val gameDir = if (dir.name == FORMAT_DIR) dir.parentFile ?: return null else dir
        return gameDir.name.takeIf { isFileComponent(it) && gameDir.parentFile == rootDir }
    }

    private fun listedTimestamp(file: File): Long? =
        file.name.substringBefore('_').toLongOrNull()
            ?.takeIf { file.isFile && isFileComponent(file.name.substringAfter('_', "")) }

    private fun isFileComponent(name: String): Boolean =
        name.isNotBlank() && name != "." && name != ".." && '/' !in name && '\\' !in name

    private fun backupName(timestamp: Long, saveFile: String): String = "${timestamp}_$saveFile"
}