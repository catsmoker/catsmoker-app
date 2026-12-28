package com.catsmoker.app.platform.io

import android.system.Os
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest

/**
 * The single staging writer for files a privileged process replaces on the device.
 *
 * Every write follows the same shape:
 * 1. stage in a temporary file in the target's own directory;
 * 2. flush and fsync the staged bytes;
 * 3. copy the existing target's owner/mode (or the parent directory's owner + 0660 for a new
 *    file) onto the staged inode;
 * 4. rename the staged file over the target; and
 * 5. read the target back and compare it with what was written.
 *
 * The shell script in [SHELL_SCRIPT] mirrors the direct Java implementation so root, Shizuku
 * user-service, remote-shell and SAF-adjacent calls cannot drift into different replacement
 * rules. [md5Hex] is used by the shell verification because `md5sum` is available on every
 * supported Android shell.
 */
internal object AtomicFileWriter {

    private data class Metadata(
        val uid: Int? = null,
        val gid: Int? = null,
        val permissions: Set<PosixFilePermission>? = null,
        val mode: Int? = null
    )

    /** Writes [data] over [target] through a sibling temp + fsync + atomic rename + read-back. */
    fun write(target: File, data: ByteArray): Boolean {
        val absolute = target.absoluteFile
        val parent = absolute.parentFile ?: return false
        if (!parent.isDirectory && !parent.mkdirs()) return false

        val metadata = if (absolute.exists()) {
            readMetadata(absolute)
        } else {
            val parentMetadata = readMetadata(parent)
            if (parentMetadata.uid == null && parentMetadata.gid == null &&
                parentMetadata.permissions == null && parentMetadata.mode == null
            ) {
                parentMetadata
            } else {
                parentMetadata.copy(
                    permissions = PosixFilePermissions.fromString("rw-rw----"),
                    mode = 0b110110000 // 0660
                )
            }
        }

        var staged: File? = null
        return try {
            staged = File.createTempFile(".catsmoker-stage-", ".tmp", parent)
            FileOutputStream(staged).use { out ->
                out.write(data)
                out.flush()
                out.fd.sync()
            }
            applyMetadata(staged, metadata)
            try {
                Files.move(
                    staged.toPath(),
                    absolute.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(staged.toPath(), absolute.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            staged = null
            syncDirectory(parent)
            restoreSelabelBestEffort(absolute)
            verifyBytes(absolute, data)
        } catch (_: Throwable) {
            false
        } finally {
            staged?.delete()
        }
    }

    /** Shell script arguments: `$1` input path or `-` for stdin, `$2` target, `$3` expected MD5. */
    const val SHELL_SCRIPT: String = """
set -e
input="${'$'}1"
target="${'$'}2"
expected="${'$'}3"
dir="${'$'}{target%/*}"
[ -n "${'$'}dir" ] || dir=/
[ -d "${'$'}dir" ] || exit 1
if [ -f "${'$'}target" ] && [ ! -L "${'$'}target" ]; then
  meta="${'$'}(stat -c '%u:%g:%a' -- "${'$'}target")" || exit 1
else
  owner="${'$'}(stat -c '%u:%g' -- "${'$'}dir")" || exit 1
  meta="${'$'}owner:660"
fi
uid="${'$'}{meta%%:*}"
rest="${'$'}{meta#*:}"
gid="${'$'}{rest%%:*}"
mode="${'$'}{rest#*:}"
stage_dir="${'$'}(mktemp -d "${'$'}dir/.catsmoker-stage.XXXXXXXX")" || exit 1
stage="${'$'}stage_dir/payload"
cleanup() {
  rm -f -- "${'$'}stage"
  rmdir -- "${'$'}stage_dir" 2>/dev/null || true
}
trap cleanup EXIT
trap 'exit 1' HUP INT TERM
if [ "${'$'}input" = "-" ]; then
  cat > "${'$'}stage"
else
  cp -f -- "${'$'}input" "${'$'}stage" || exit 1
fi
sync "${'$'}stage" 2>/dev/null || sync
[ "${'$'}(md5sum "${'$'}stage" | cut -d' ' -f1)" = "${'$'}expected" ] || exit 1
if [ "${'$'}(stat -c '%u:%g' -- "${'$'}stage")" != "${'$'}uid:${'$'}gid" ]; then
  chown "${'$'}uid:${'$'}gid" -- "${'$'}stage" || exit 1
fi
if [ "${'$'}(stat -c '%a' -- "${'$'}stage")" != "${'$'}mode" ]; then
  chmod "${'$'}mode" -- "${'$'}stage" || exit 1
fi
if [ -f "${'$'}target" ]; then
  ctx="${'$'}(ls -Zd -- "${'$'}target" 2>/dev/null | cut -d' ' -f1)"
  case "${'$'}ctx" in
    *:*:*) chcon "${'$'}ctx" -- "${'$'}stage" 2>/dev/null || true;;
  esac
fi
sync
mv -f -- "${'$'}stage" "${'$'}target" || exit 1
sync
restorecon "${'$'}target" 2>/dev/null || true
[ "${'$'}(md5sum "${'$'}target" | cut -d' ' -f1)" = "${'$'}expected" ] || exit 1
""".trimIndent() + "\n"

    /** Builds a POSIX shell command that runs [SHELL_SCRIPT] with safely quoted arguments. */
    fun shellCommand(input: String, target: String, expectedMd5: String): String =
        "sh -c " + quote(SHELL_SCRIPT) + " catsmoker-atomic " +
            quote(input) + " " + quote(target) + " " + quote(expectedMd5)

    fun md5Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("MD5").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    private fun verifyBytes(target: File, expected: ByteArray): Boolean = try {
        target.inputStream().use { it.readBoundedBytes(expected.size + 1).contentEquals(expected) }
    } catch (_: Throwable) {
        false
    }

    /** restorecon is best-effort: some filesystems/ROMs do not ship it or forbid relabeling. */
    private fun restoreSelabelBestEffort(file: File) {
        if (!isAndroidRuntime) return
        try {
            val process = ProcessBuilder("/system/bin/restorecon", file.absolutePath)
                .redirectErrorStream(true)
                .start()
            try {
                process.inputStream.use { it.drainBoundedBytes(4096) }
                if (!process.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) {
                    process.destroyForcibly()
                }
            } finally {
                if (process.isAlive) process.destroyForcibly()
            }
        } catch (_: Throwable) {
            // Inherited directory context remains in place when restorecon is unavailable.
        }
    }

    private fun syncDirectory(directory: File) {
        try {
            java.nio.channels.FileChannel.open(directory.toPath(), java.nio.file.StandardOpenOption.READ).use {
                it.force(true)
            }
        } catch (_: Throwable) {
            // Directory fsync is best-effort; the file itself was already fsynced before rename.
        }
    }

    // Android's default FileSystem does not reliably expose POSIX attribute views; android.system.Os
    // is present on every supported API level. The JVM unit-test path uses NIO and treats missing
    // Unix attributes (Windows) as no-ops.
    private val isAndroidRuntime: Boolean
        get() = System.getProperty("java.vm.name")?.let { it == "Dalvik" || it == "ART" } == true

    private fun readMetadata(file: File): Metadata {
        if (isAndroidRuntime) {
            return runCatching {
                val stat = Os.stat(file.absolutePath)
                Metadata(uid = stat.st_uid, gid = stat.st_gid, mode = stat.st_mode and 0xFFF)
            }.getOrNull() ?: Metadata()
        }
        val path = file.toPath()
        val uid = runCatching {
            (Files.getAttribute(path, "unix:uid", LinkOption.NOFOLLOW_LINKS) as? Number)?.toInt()
        }.getOrNull()
        val gid = runCatching {
            (Files.getAttribute(path, "unix:gid", LinkOption.NOFOLLOW_LINKS) as? Number)?.toInt()
        }.getOrNull()
        val permissions = runCatching { Files.getPosixFilePermissions(path) }.getOrNull()
        val mode = runCatching {
            (Files.getAttribute(path, "unix:mode", LinkOption.NOFOLLOW_LINKS) as? Number)?.toInt()
        }.getOrNull()
        return Metadata(uid, gid, permissions, mode)
    }

    private fun applyMetadata(file: File, metadata: Metadata) {
        if (isAndroidRuntime) {
            val current = runCatching { Os.stat(file.absolutePath) }.getOrNull()
            val ownerDiffers = current == null ||
                (metadata.uid != null && current.st_uid != metadata.uid) ||
                (metadata.gid != null && current.st_gid != metadata.gid)
            if (ownerDiffers && (metadata.uid != null || metadata.gid != null)) {
                Os.chown(file.absolutePath, metadata.uid ?: -1, metadata.gid ?: -1)
            }
            val modeDiffers = current == null ||
                (metadata.mode != null && (current.st_mode and 0xFFF) != (metadata.mode and 0xFFF))
            if (modeDiffers && metadata.mode != null) Os.chmod(file.absolutePath, metadata.mode and 0xFFF)
            return
        }
        val path = file.toPath()
        if (metadata.uid != null) Files.setAttribute(path, "unix:uid", metadata.uid)
        if (metadata.gid != null) Files.setAttribute(path, "unix:gid", metadata.gid)
        if (metadata.permissions != null) {
            Files.setPosixFilePermissions(path, metadata.permissions)
        } else if (metadata.mode != null) {
            Files.setAttribute(path, "unix:mode", metadata.mode and 0xFFF)
        }
    }
}
