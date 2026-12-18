package com.catsmoker.app.screens.gaming.compilation

/**
 * What an App Compile Optimization run covers.
 *
 * Three scopes replaced a two-chip selector that also re-listed every game inside the card. The
 * card sits in a workspace that already has one game picker at the top; a second list of games in
 * here meant choosing the same game twice and gave the two choices a way to disagree. The scope now
 * describes a *set*, and the set's single-game member is resolved from the profile that is already
 * selected.
 */
enum class CompileScope {
    /** Only the package of the profile currently selected. */
    ThisGame,

    /** Every game CatSmoker recognises, and nothing else. */
    AllGames,

    /** Every eligible app the backend can compile, games included. */
    AllApps
}

/** Why a scope cannot be selected right now. */
enum class CompileScopeBlock {
    /** The Global profile is selected, so there is no single game to compile. */
    NoGameProfile,

    /** No recognised game is installed or added. */
    NoGames
}

/**
 * A scope plus what it resolves to.
 *
 * [packages] is the explicit target list, or null when the scope means "everything the engine
 * considers eligible". Making the resolution a value is what keeps selecting a scope from being
 * able to start anything: a scope produces a [CompileTarget], and only an explicit start turns that
 * into a run.
 */
data class CompileTarget(
    val scope: CompileScope,
    val packages: List<String>?,
    val block: CompileScopeBlock? = null
) {
    val selectable: Boolean get() = block == null
}

/**
 * Pure resolution of a scope against the current workspace state.
 *
 * Kept out of the ViewModel so the three rules that matter can be tested directly: This Game has no
 * meaning without a profile, All Games never includes a non-game package, and All Apps never
 * pretends to be a fixed list.
 */
object CompileScopes {

    /**
     * Resolves [scope] for [selectedGame] (the profile's package, null under Global) and the
     * recognised [games] registry.
     *
     * The selected package is *filtered out* of All Games when it is not itself a recognised game,
     * because the profile can point at any app the user picked. That keeps "All Games" from
     * quietly compiling a browser.
     */
    fun resolve(
        scope: CompileScope,
        selectedGame: String?,
        games: List<String>
    ): CompileTarget = when (scope) {
        CompileScope.ThisGame -> when {
            selectedGame == null ->
                CompileTarget(scope, emptyList(), CompileScopeBlock.NoGameProfile)
            else -> CompileTarget(scope, listOf(selectedGame))
        }
        CompileScope.AllGames -> {
            val distinct = games.distinct()
            if (distinct.isEmpty()) {
                CompileTarget(scope, emptyList(), CompileScopeBlock.NoGames)
            } else {
                CompileTarget(scope, distinct)
            }
        }
        // Null, not a list: the eligible set is the engine's own inventory (system apps excluded,
        // overlays excluded, this app excluded), which the UI cannot enumerate without lying about
        // which of them the backend will actually accept.
        CompileScope.AllApps -> CompileTarget(scope, null)
    }
}
