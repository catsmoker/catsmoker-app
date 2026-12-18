package com.catsmoker.app.screens.gaming.crosshair

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Whether the drawn mark is *temporarily* held invisible, independently of the user's own settings.
 *
 * ## Why this is a third state
 *
 * The crosshair now has three separate answers to "is it on screen?", and they must not be confused:
 *
 *  1. **is the service running** — the user's on/off switch (`CrosshairOverlayService.isRunning`);
 *  2. **is the mark shown** — the user's own hide/show toggle, persisted as
 *     `CrosshairStyleStore.visible`;
 *  3. **is it suppressed right now** — this object: a session-only hold that the Library applies
 *     while it is open.
 *
 * The Library is full of previews of the very mark being drawn, so the live overlay in the middle of
 * the screen is only in the way while browsing. Suppressing it with the *persisted* toggle would be
 * wrong twice over: leaving the Library would have to guess whether to turn it back on, and a
 * process death inside the Library would leave the user's crosshair switched off for good.
 *
 * Hence: nothing here is persisted. A restart, a service restart, or the Library closing all end up
 * with the crosshair back to whatever the user's own setting says.
 */
@Singleton
class CrosshairVisibility @Inject constructor() {

    private val _suppressed = MutableStateFlow(false)

    /** True while the mark must not be drawn, regardless of the user's visibility preference. */
    val suppressed: StateFlow<Boolean> = _suppressed.asStateFlow()

    fun setSuppressed(suppressed: Boolean) {
        _suppressed.value = suppressed
    }
}
