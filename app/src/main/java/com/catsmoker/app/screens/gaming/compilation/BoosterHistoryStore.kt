package com.catsmoker.app.screens.gaming.compilation

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import com.catsmoker.app.format.ignoreFailure

/**
 * One finished dexopt sweep, as the device actually reported it.
 *
 * Every count comes from `BoosterState` at the moment the run ended — a tally of what the
 * shell answered, never of attempts made — and [outcome] keeps the BoosterOutcome distinction
 * the run itself makes: "cancelled after 12" and "completed" are different facts about the
 * same sweep.
 */
data class BoosterRun(
    /** Wall-clock start of the sweep. */
    val startedAt: Long,
    val durationMs: Long,
    /** The compile filter the sweep requested (`speed-profile` and friends). */
    val mode: String,
    val optimized: Int,
    val skipped: Int,
    val failed: Int,
    /** `completed` / `cancelled` / `failed` — the run's own outcome, spelled out. */
    val outcome: String
)

/**
 * Persistent history of dexopt sweeps, so "what did the last boost actually do" survives
 * process death — the in-memory booster log does not.
 *
 * From the reference project's `OptimizationLogger`
 * (`reference/gamingtools/art`, `com.tony.appbooster.data.util.OptimizationLogger`), which
 * caps its structured entries at 100 "to prevent memory bloat". The cap here is smaller and
 * on disk as well: a recurring sweep would otherwise grow this file forever, and with the
 * oldest aged out, the same way the reference chose to age its oldest entries out.
 *
 * Unavailable runs are deliberately not recorded — a sweep that never started (no privilege,
 * no apps) has nothing to look back on, and a history full of "could not run" would bury the
 * runs that did.
 */
class BoosterHistoryStore internal constructor(
    private val file: File,
    private val publish: (File, File) -> Unit = { staged, target ->
        Files.move(staged.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    }
) {

    constructor(context: Context) : this(File(context.filesDir, "booster_history.json"))

    private val gson = Gson()

    /** The saved runs, oldest first — the caller decides which end is "newest" for the UI. */
    fun load(): List<BoosterRun> {
        val type = object : TypeToken<List<BoosterRun>>() {}.type
        return runCatching {
            if (!file.exists()) return emptyList()
            gson.fromJson<List<BoosterRun>>(file.readText(), type).orEmpty().takeLast(MAX_RUNS)
        }.getOrDefault(emptyList())
    }

    /**
     * Appends one run and caps the file at [MAX_RUNS], newest kept.
     *
     * A failed write is swallowed on purpose: history must never be able to fail the sweep it
     * is describing. The in-memory copy is the caller's to update.
     */
    @Synchronized
    fun record(run: BoosterRun) {
        ignoreFailure {
            val updated = (load() + run).takeLast(MAX_RUNS)
            val staged = File.createTempFile("booster-history-", ".tmp", file.absoluteFile.parentFile)
            try {
                staged.outputStream().use {
                    it.write(gson.toJson(updated).toByteArray(Charsets.UTF_8))
                    it.fd.sync()
                }
                publish(staged, file)
            } finally {
                staged.delete()
            }
        }
    }

    internal companion object {
        const val MAX_RUNS = 20
    }
}
