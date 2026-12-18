package com.catsmoker.app.screens.gaming.crosshair

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Where the user dragged the floating toolbox.
 *
 * Deliberately a *different* store from [CrosshairPositionStore]: the toolbox is a control that sits
 * out of the way, the crosshair is the thing being aimed with, and sharing one offset would tie two
 * unrelated positions together — dragging the toolbox out of the way would move the mark, and
 * re-centring the mark would teleport the toolbox.
 *
 * Stored as absolute pixels from the display's top-left corner, matching the `TOP or START` gravity
 * of the toolbox window. Unlike the crosshair's offset-from-centre, an absolute value is right here
 * because the toolbox is not anchored to anything the user reasons about: it is wherever they left
 * it, subject to [ToolboxPlacement] folding it back inside the display when the panel changes size.
 *
 * Absent keys mean "never moved", which the service resolves to its own default corner — so a fresh
 * install and a cleared position behave identically without a stored sentinel.
 */
@Singleton
class CrosshairToolboxPositionStore @Inject constructor(
    @ApplicationContext context: Context
) {

    private val prefs = context.getSharedPreferences("AppPrefs", Context.MODE_PRIVATE)

    /** False until the user has dragged the toolbox at least once. */
    val hasPosition: Boolean get() = prefs.contains(KEY_X) && prefs.contains(KEY_Y)

    val x: Int get() = prefs.getInt(KEY_X, 0)

    val y: Int get() = prefs.getInt(KEY_Y, 0)

    fun save(x: Int, y: Int) {
        prefs.edit {
            putInt(KEY_X, x)
            putInt(KEY_Y, y)
        }
    }

    fun clear() {
        prefs.edit {
            remove(KEY_X)
            remove(KEY_Y)
        }
    }

    private companion object {
        const val KEY_X = "crosshair_toolbox_x"
        const val KEY_Y = "crosshair_toolbox_y"
    }
}
