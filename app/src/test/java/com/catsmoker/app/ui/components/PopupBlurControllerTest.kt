package com.catsmoker.app.ui.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reference counting for popup backdrop blur when pop-ups stack or close in any order. */
class PopupBlurControllerTest {

    @Test
    fun `blur stays active until every registered popup releases its token`() {
        val controller = PopupBlurController()
        val first = Any()
        val second = Any()

        assertFalse(controller.hasActiveBlur)

        controller.acquire(first, drawScrim = false)
        assertTrue(controller.hasActiveBlur)
        assertFalse(controller.hasActiveScrim)

        controller.acquire(second, drawScrim = true)
        assertTrue(controller.hasActiveBlur)
        assertTrue(controller.hasActiveScrim)

        controller.release(first)
        assertTrue(controller.hasActiveBlur)
        assertTrue(controller.hasActiveScrim)

        controller.release(second)
        assertFalse(controller.hasActiveBlur)
        assertFalse(controller.hasActiveScrim)
    }

    @Test
    fun `releasing an unknown or already released token is harmless`() {
        val controller = PopupBlurController()
        val token = Any()

        controller.release(token)
        assertFalse(controller.hasActiveBlur)

        controller.acquire(token, drawScrim = true)
        controller.release(token)
        controller.release(token)
        assertFalse(controller.hasActiveBlur)
        assertFalse(controller.hasActiveScrim)
    }

    @Test
    fun `re-acquiring the same token does not double count`() {
        val controller = PopupBlurController()
        val token = Any()

        controller.acquire(token, drawScrim = true)
        controller.acquire(token, drawScrim = true)
        controller.release(token)

        assertFalse(controller.hasActiveBlur)
        assertFalse(controller.hasActiveScrim)
    }
}
