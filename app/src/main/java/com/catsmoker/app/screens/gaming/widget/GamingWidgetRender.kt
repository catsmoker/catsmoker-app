package com.catsmoker.app.screens.gaming.widget

import androidx.annotation.StringRes
import com.catsmoker.app.R
import com.catsmoker.app.screens.gaming.mode.GamingModeState

/** The state the one button is in, from the engine's own state machine. */
enum class GamingWidgetStatus { ACTIVE, IDLE, WORKING, INTERRUPTED, NEEDS_ACCESS }

/**
 * Everything the single Boost button is, decided from facts only.
 *
 * Split out of [GamingWidgetRenderer] so the mapping from a live [GamingModeState] plus the two
 * gates (privilege, terms) to the widget's state, its accessible label and what a tap does is a
 * pure function a unit test can pin without a device, a launcher or an Android context. The look
 * for each [GamingWidgetStatus] lives with the drawing code ([GamingWidgetCanvas]), so the table
 * here stays a decision table and the canvas stays a painter.
 *
 * @param status which of the five faces the widget shows. The canvas owns the shape, colour,
 *   bloom and caption of each one.
 * @param statusLabel string resource naming the state; it is the widget's content description, so
 *   TalkBack reads a localised sentence rather than the panel's English silkscreen word.
 * @param showEmblem false only while a sweep runs: the face empties so the spinner arc is the one
 *   thing in the middle and nothing can overlap it.
 * @param showSpinner true while a sweep is running: the renderer reveals the rotating arc.
 * @param powerEnabled false while a toggle is already running, so a tap cannot queue a second one.
 * @param powerStarts true when a tap starts a session; false when the same tap is a revert
 *   (an active session, or an interrupted one the record still holds).
 * @param openAppOnTap true when the tap cannot act and must open the app instead — the user needs
 *   to grant root/Shizuku or accept the terms, and a widget cannot show that dialog.
 */
data class GamingWidgetModel(
    val status: GamingWidgetStatus,
    @StringRes val statusLabel: Int,
    val showEmblem: Boolean,
    val showSpinner: Boolean,
    val powerEnabled: Boolean,
    val powerStarts: Boolean,
    val openAppOnTap: Boolean
)

/**
 * The widget's only decision table.
 *
 * Order matters and is the honest one: a missing agreement or a missing privilege outranks the
 * engine state, because with either missing the tap cannot do anything whatever the session says —
 * the widget then shows the muted padlock face and opens the app instead of failing silently.
 */
object GamingWidgetRender {

    fun resolve(
        state: GamingModeState,
        hasPrivilege: Boolean,
        termsAccepted: Boolean
    ): GamingWidgetModel {
        if (!termsAccepted || !hasPrivilege) {
            return GamingWidgetModel(
                status = GamingWidgetStatus.NEEDS_ACCESS,
                statusLabel = R.string.widget_gaming_status_needs_access,
                showEmblem = true,
                showSpinner = false,
                // The button stays tappable: it is the way into the app that grants the access.
                powerEnabled = true,
                powerStarts = true,
                openAppOnTap = true
            )
        }
        return when (state) {
            is GamingModeState.Active -> GamingWidgetModel(
                status = GamingWidgetStatus.ACTIVE,
                statusLabel = R.string.widget_gaming_status_active,
                showEmblem = true,
                showSpinner = false,
                powerEnabled = true,
                powerStarts = false,
                openAppOnTap = false
            )

            is GamingModeState.Enabling,
            is GamingModeState.Disabling,
            is GamingModeState.Checking -> GamingWidgetModel(
                status = GamingWidgetStatus.WORKING,
                statusLabel = R.string.widget_gaming_status_working,
                // No emblem while the sweep runs: the arc spinner is the only thing in the middle,
                // so it can never sit on top of the bolt or a word again.
                showEmblem = false,
                showSpinner = true,
                // A second tap while a sweep is running would be refused by the engine anyway.
                powerEnabled = false,
                powerStarts = false,
                openAppOnTap = false
            )

            is GamingModeState.Interrupted -> GamingWidgetModel(
                status = GamingWidgetStatus.INTERRUPTED,
                statusLabel = R.string.widget_gaming_status_interrupted,
                showEmblem = true,
                showSpinner = false,
                powerEnabled = true,
                // The same button reverts an interrupted session; it never opens a second one.
                powerStarts = false,
                openAppOnTap = false
            )

            // Idle, and the engine's own refusals: both offer the same tap (start a session). The
            // refusal text stays in the app — a widget has one panel and it must not lie about it.
            else -> GamingWidgetModel(
                status = GamingWidgetStatus.IDLE,
                statusLabel = R.string.widget_gaming_status_idle,
                showEmblem = true,
                showSpinner = false,
                powerEnabled = true,
                powerStarts = true,
                openAppOnTap = false
            )
        }
    }
}
