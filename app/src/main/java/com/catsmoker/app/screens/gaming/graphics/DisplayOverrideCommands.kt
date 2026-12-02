package com.catsmoker.app.screens.gaming.graphics

import com.catsmoker.app.platform.display.DisplayMetricsProvider

/** Window Manager argv shared by the resolution executor and its command inspector. */
internal object DisplayOverrideCommands {
    private val sizePattern = Regex("""(\d+)x(\d+)""")
    val readback = listOf(listOf("wm", "size"), listOf("wm", "density"))
    val reset = readback.map { it + "reset" }

    data class Readback(
        val physical: DisplayMetricsProvider.Snapshot,
        private val forcedSize: Pair<Int, Int>?,
        private val forcedDensity: Int?
    ) {
        val override: DisplayMetricsProvider.Snapshot? =
            if (forcedSize == null && forcedDensity == null) null else physical.copy(
                widthPixels = forcedSize?.first ?: physical.widthPixels,
                heightPixels = forcedSize?.second ?: physical.heightPixels,
                densityDpi = forcedDensity ?: physical.densityDpi
            )

        val restoreCommands: List<List<String>>
            get() = listOf(
                readback[0] + (forcedSize?.let { (width, height) -> "${width}x$height" } ?: "reset"),
                readback[1] + (forcedDensity?.toString() ?: "reset")
            )
    }

    // Window Manager reports size and density independently; an absent override means
    // reset only when the corresponding command returned a valid physical value.
    fun parseReadback(sizeOutput: String, densityOutput: String): Readback? {
        val (width, height) = parseSize(lineValue(sizeOutput, "Physical size:")) ?: return null
        val density = parsePositiveInt(lineValue(densityOutput, "Physical density:")) ?: return null
        val forcedSize = lineValue(sizeOutput, "Override size:")?.let { parseSize(it) ?: return null }
        val forcedDensity = lineValue(densityOutput, "Override density:")?.let { parsePositiveInt(it) ?: return null }
        return Readback(
            DisplayMetricsProvider.Snapshot(width, height, density, DisplayMetricsProvider.Source.SHELL_WM),
            forcedSize,
            forcedDensity
        )
    }

    private fun lineValue(output: String, prefix: String): String? =
        output.lineSequence().map(String::trim).firstOrNull { it.startsWith(prefix) }
            ?.substringAfter(prefix)?.trim()

    private fun parseSize(value: String?): Pair<Int, Int>? {
        val (width, height) = sizePattern.matchEntire(value ?: return null)?.destructured ?: return null
        return (parsePositiveInt(width) ?: return null) to (parsePositiveInt(height) ?: return null)
    }

    private fun parsePositiveInt(value: String?): Int? = value?.toIntOrNull()?.takeIf { it > 0 }

    fun apply(target: DisplayMetricsProvider.Snapshot): List<List<String>> =
        listOf(readback[0] + target.sizeLabel, readback[1] + target.densityDpi.toString())

    fun render(commands: List<List<String>>, stopOnFailure: Boolean): String =
        commands.joinToString(if (stopOnFailure) " &&\n" else "\n") { it.joinToString(" ") }
}
