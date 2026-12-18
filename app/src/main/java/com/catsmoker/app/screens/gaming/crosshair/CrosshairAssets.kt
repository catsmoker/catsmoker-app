package com.catsmoker.app.screens.gaming.crosshair

import java.io.File

/**
 * Where a crosshair's pixels come from: the bundled collection, or an image the user imported.
 *
 * ## Why the collection is bundled
 *
 * These designs used to be downloaded at runtime from the project's GitHub repository — the same
 * repository that hosts the Full edition's installer. That made a purely cosmetic feature depend on
 * network access and made the app fetch files from the one host that also serves an updater, which is
 * impossible to explain to a reviewer and pointless for a 0.3 MiB gallery. Every design now ships in
 * `assets/crosshair/`, so the gallery works offline, in a fresh install, and cannot receive anything
 * that was not compiled into the APK.
 *
 * ## The two id spaces
 *
 * A bundled id is an asset filename from [CrosshairBuiltins] (`scope12.png`). An imported id is the
 * name this app gave the copy it made of a picked image (`import_ab12cd34.png`) — never the original
 * name, never a path, and never anything the picker returned. Both are validated against a strict
 * pattern before they are turned into a file path, so a stored id cannot be a traversal.
 */
internal object CrosshairAssets {

    /** The design a fresh install starts on, and the fallback for anything unresolvable. */
    const val DEFAULT_ASSET = CrosshairBuiltins.DEFAULT_ID

    /** App-private directory holding copies of imported images. */
    const val IMPORT_DIRECTORY = "crosshair_imports"

    /** The pre-migration download directory, read once to carry old selections forward. */
    const val LEGACY_DOWNLOAD_DIRECTORY = "crosshairs"

    private val importedName = Regex("""import_[a-z0-9]{4,32}\.png""")
    private val legacyDownload = Regex("""downloaded_(scope[1-9]\d*\.png)""", RegexOption.IGNORE_CASE)

    fun isBundled(id: String?): Boolean = id != null && CrosshairBuiltins.contains(id)

    fun isImported(name: String?): Boolean = name != null && importedName.matches(name)

    /** True when [name] names something this build can actually draw from its own storage. */
    fun isResolvable(name: String?): Boolean = isBundled(name) || isImported(name)

    /**
     * Maps any stored or imported value onto an id this build can draw.
     *
     * Legacy `downloaded_scope12.png` values resolve through the bundled catalog rather than being
     * treated as unknown: every design that used to be offered is now packaged, so the migration is a
     * filename translation and the user keeps the crosshair they chose.
     */
    fun normalize(raw: String?): String {
        val name = raw?.trim().orEmpty()
        if (name.isEmpty()) return DEFAULT_ASSET
        if (isResolvable(name)) return name
        legacyDownload.matchEntire(name)?.let { return it.groupValues[1].lowercase() }
        return DEFAULT_ASSET
    }

    /** The legacy download name for a design, so old profiles can be matched during migration. */
    fun legacyDownloadName(filename: String): String = "downloaded_$filename"

    fun legacyFilename(downloadedName: String): String? =
        legacyDownload.matchEntire(downloadedName)?.groupValues?.get(1)

    fun file(importsDirectory: File, id: String): File = File(importsDirectory, id)
}
