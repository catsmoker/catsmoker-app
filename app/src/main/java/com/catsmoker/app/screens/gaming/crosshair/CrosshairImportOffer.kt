package com.catsmoker.app.screens.gaming.crosshair

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.graphics.scale
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

/**
 * Accepts a user-picked image as a crosshair, and nothing else.
 *
 * ## What "validated" means here
 *
 * The picker returns a URI that may point at anything the user can reach, so the bytes are fetched
 * into memory under a hard cap and then checked rather than trusted: the file must start with a PNG,
 * JPEG or WebP signature, must decode as an image, and must be within the dimension bounds below. A
 * file that merely ends in `.png` and contains something else fails the signature check; a file with a
 * correct signature but a corrupt body fails the decode. Only after both pass is a **re-encoded copy**
 * written into app-private storage — the original is never referenced again, and what the overlay
 * loads is a PNG this app produced.
 *
 * ## What it can never be
 *
 * The result is a bitmap and a filename. There is no field in [CrosshairStyle] for a path, a command,
 * a URL or an intent, so an imported file cannot become anything other than pixels; the app writes it
 * into its own directory under a name it chose ([importIdFor]), and the loader reads only names
 * matching `import_[a-z0-9]{4,32}.png`.
 */
internal object CrosshairImportOffer {

    /** Hard cap on bytes read from the picker, before validation. */
    const val MAX_BYTES = 2 * 1024 * 1024

    /** Longest side the stored copy may have. Larger sources are scaled down, not rejected. */
    const val MAX_DIMENSION = 512

    /** Above this the source is refused rather than scaled: a hugely decompressed bitmap is a memory risk. */
    const val MAX_SOURCE_DIMENSION = 8192

    const val MIN_DIMENSION = 8

    sealed interface Outcome {
        data class Success(val id: String) : Outcome
        data object TooLarge : Outcome
        data object Unsupported : Outcome
        data object Corrupt : Outcome
        data object Unreadable : Outcome
    }

    /**
     * A stable id derived from the source, so importing the same file twice does not accumulate
     * copies. Hex of a digest keeps it inside the id pattern the loader accepts.
     */
    fun importIdFor(seed: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(Charsets.UTF_8))
        val hex = buildString {
            digest.take(8).forEach { byte -> append("%02x".format(byte)) }
        }
        return "import_$hex.png"
    }

    /** True when [bytes] begin with a PNG, JPEG or WebP signature. */
    fun hasSupportedSignature(bytes: ByteArray): Boolean {
        if (bytes.size < 12) return false
        val png = bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
        val jpeg = bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()
        val webp = bytes[0] == 0x52.toByte() && bytes[1] == 0x49.toByte() &&
            bytes[2] == 0x46.toByte() && bytes[3] == 0x46.toByte() &&
            bytes[8] == 0x57.toByte() && bytes[9] == 0x45.toByte() &&
            bytes[10] == 0x42.toByte() && bytes[11] == 0x50.toByte()
        return png || jpeg || webp
    }

    fun isValidDimension(width: Int, height: Int): Boolean =
        width in MIN_DIMENSION..MAX_SOURCE_DIMENSION && height in MIN_DIMENSION..MAX_SOURCE_DIMENSION

    /**
     * Copies [uri] into app-private storage and returns the id the style can reference.
     *
     * Runs on the caller's dispatcher; the caller is expected to be off the main thread.
     */
    fun import(context: Context, uri: Uri, importsDirectory: File): Outcome {
        val bytes = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val buffer = ByteArrayOutputStream()
                val chunk = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(chunk)
                    if (read < 0) break
                    if (buffer.size() + read > MAX_BYTES) return Outcome.TooLarge
                    buffer.write(chunk, 0, read)
                }
                buffer.toByteArray()
            }
        }.getOrNull() ?: return Outcome.Unreadable

        if (bytes.isEmpty()) return Outcome.Unreadable
        if (!hasSupportedSignature(bytes)) return Outcome.Unsupported

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return Outcome.Corrupt
        if (!isValidDimension(bounds.outWidth, bounds.outHeight)) return Outcome.Corrupt

        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) }
            .getOrNull() ?: return Outcome.Corrupt
        return try {
            val scaled = scaleToFit(decoded)
            val id = importIdFor(bytes.contentHashCode().toString() + uri.toString())
            if (!importsDirectory.exists() && !importsDirectory.mkdirs()) return Outcome.Unreadable
            val target = File(importsDirectory, id)
            val temporary = File.createTempFile("import-", ".png", importsDirectory)
            try {
                temporary.outputStream().use { out ->
                    if (!scaled.compress(Bitmap.CompressFormat.PNG, 100, out)) return Outcome.Corrupt
                }
                if (target.exists()) target.delete()
                if (!temporary.renameTo(target)) return Outcome.Unreadable
            } finally {
                if (temporary.exists()) temporary.delete()
            }
            if (scaled !== decoded) scaled.recycle()
            Outcome.Success(id)
        } finally {
            decoded.recycle()
        }
    }

    private fun sampleSizeFor(width: Int, height: Int): Int {
        var sample = 1
        var longest = maxOf(width, height)
        while (longest / 2 >= MAX_DIMENSION) {
            longest /= 2
            sample *= 2
        }
        return sample
    }

    private fun scaleToFit(bitmap: Bitmap): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= MAX_DIMENSION) return bitmap
        val ratio = MAX_DIMENSION.toFloat() / longest
        return bitmap.scale(
            (bitmap.width * ratio).toInt().coerceAtLeast(1),
            (bitmap.height * ratio).toInt().coerceAtLeast(1)
        )
    }
}
