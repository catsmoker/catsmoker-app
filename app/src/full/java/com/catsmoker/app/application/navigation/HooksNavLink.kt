package com.catsmoker.app.application.navigation

/**
 * Full variant: File Engineering's cross-link into the Engine & Memory Hooks section.
 *
 * The destination is the hooks screen itself ([SpoofRoutes.SPOOF_MEMORY_HOOKS]), not the
 * Spoofing & Hooks hub — a user who came from a game's editor wants that game's hook switches,
 * not a menu to walk through. Back pops straight to the editor they came from. Same
 * FQN/function as the playstore shim so shared screens can offer the link without importing
 * full-only spoof classes.
 */
fun memoryHooksRoute(): String = SpoofRoutes.SPOOF_MEMORY_HOOKS
