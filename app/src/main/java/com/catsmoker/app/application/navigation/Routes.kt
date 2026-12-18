package com.catsmoker.app.application.navigation



object Routes {
    const val MAIN = "main"
    const val PERMISSION = "permission"
    const val GAMING_TOOLS = "gaming_tools"

    /** Section ids a caller can jump to inside Gaming Tools (`GamingSection.name`). */
    const val GAMING_SECTION_OVERLAYS = "OVERLAYS"

    /** Gaming Tools with an optional section; the section is a section id, not a route. */
    fun gamingTools(section: String? = null): String =
        if (section == null) GAMING_TOOLS else "$GAMING_TOOLS?section=$section"
    const val CROSSHAIR_LIBRARY = "crosshair_library"
    const val EDIT_GAME_FILES = "edit_game_files"
    const val ABOUT = "about"
    const val LICENSES = "licenses"
    const val PRIVACY = "privacy"
    const val TERMS = "terms"
    const val SETTINGS = "settings"
    const val LANGUAGE = "settings_language"
    const val LOGS = "logs"
    const val DONATE = "donate"
}
