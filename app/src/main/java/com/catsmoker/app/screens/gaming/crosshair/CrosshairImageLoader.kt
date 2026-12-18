package com.catsmoker.app.screens.gaming.crosshair

import android.content.Context
import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.core.graphics.scale
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Decodes the bundled default, previously downloaded catalog images, and app-private imports.
 *
 * Bundled designs are read through [AssetManager], downloaded and imported images from files this app
 * wrote itself — never from a path supplied by the picker and never from a URL. Decoding is bounded
 * and results are cached per id, so the gallery decodes each thumbnail once and the overlay reuses
 * one bitmap for as long as the style is unchanged.
 */
@Singleton
class CrosshairImageLoader @Inject constructor(
    @ApplicationContext private val context: Context
) {

    private val cache = object : LruCache<String, Bitmap>(CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    /** The bitmap for [id], or null when it is not resolvable or fails to decode. */
    fun load(id: String): Bitmap? {
        val name = CrosshairAssets.normalize(id)
        cache.get(name)?.let { return it }
        val bitmap = decode(name) ?: return null
        cache.put(name, bitmap)
        return bitmap
    }

    /** A small preview decode for gallery tiles, sized to [targetPx] on its longest side. */
    fun preview(id: String, targetPx: Int): Bitmap? {
        val key = "${CrosshairAssets.normalize(id)}@$targetPx"
        cache.get(key)?.let { return it }
        val source = load(id) ?: return null
        val scale = targetPx.toFloat() / maxOf(source.width, source.height).coerceAtLeast(1)
        if (scale >= 1f) return source
        val scaled = source.scale(
            (source.width * scale).toInt().coerceAtLeast(1),
            (source.height * scale).toInt().coerceAtLeast(1)
        )
        cache.put(key, scaled)
        return scaled
    }

    fun invalidate(id: String) {
        val name = CrosshairAssets.normalize(id)
        cache.remove(name)
        cache.snapshot().keys
            .filter { it.startsWith("$name@") }
            .forEach(cache::remove)
    }

    private fun decode(id: String): Bitmap? = runCatching {
        if (CrosshairAssets.isBundled(id)) {
            context.assets.open("crosshair/$id").use { BitmapFactory.decodeStream(it) }
        } else if (CrosshairAssets.isDownloadedAsset(id)) {
            val file = File(File(context.filesDir, CrosshairAssets.LEGACY_DOWNLOAD_DIRECTORY), id)
            if (file.isFile) BitmapFactory.decodeFile(file.absolutePath) else null
        } else if (CrosshairAssets.isImported(id)) {
            val file = File(File(context.filesDir, CrosshairAssets.IMPORT_DIRECTORY), id)
            if (file.isFile) BitmapFactory.decodeFile(file.absolutePath) else null
        } else {
            null
        }
    }.getOrNull()

    private companion object {
        /** Enough for a screenful of 128 px thumbnails plus the live mark; small on purpose. */
        const val CACHE_BYTES = 8 * 1024 * 1024
    }
}
