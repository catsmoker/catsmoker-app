package com.catsmoker.app.screens.gaming.crosshair

import java.io.File

import com.catsmoker.app.screens.gaming.crosshair.CrosshairCatalog

internal object CrosshairAssets {
    const val DEFAULT_ASSET = "scope7.png"
    const val IMPORT_DIRECTORY = "crosshair_imports"
    const val LEGACY_DOWNLOAD_DIRECTORY = "crosshairs"

    private val bundledAsset = Regex("""scope7\.png""", RegexOption.IGNORE_CASE)
    private val downloadedAsset = Regex("""downloaded_scope[1-9]\d*\.png""", RegexOption.IGNORE_CASE)
    private val importedAsset = Regex("""import_[a-z0-9]{4,32}\.png""")

    fun normalize(raw: String?): String {
        val name = raw?.trim() ?: return DEFAULT_ASSET
        return when {
            bundledAsset.matches(name) -> DEFAULT_ASSET
            downloadedAsset.matches(name) -> name.lowercase()
            importedAsset.matches(name) -> name
            else -> DEFAULT_ASSET
        }
    }

    fun downloadedAssetName(filename: String): String {
        require(CrosshairCatalog.isValidFilename(filename) && filename != DEFAULT_ASSET) {
            "Unsupported crosshair filename"
        }
        return "downloaded_$filename"
    }

    fun isDownloadedAsset(name: String): Boolean = downloadedAsset.matches(normalize(name))

    fun isBundled(name: String?): Boolean = name != null && bundledAsset.matches(name)

    fun isImported(name: String?): Boolean = name != null && importedAsset.matches(name)

    fun isResolvable(name: String?): Boolean =
        isBundled(name) || isDownloadedAsset(name.orEmpty()) || isImported(name)

    fun file(directory: File, id: String): File {
        require(isImported(id)) { "Unsupported imported crosshair id" }
        return File(directory, id)
    }
}
