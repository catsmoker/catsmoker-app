package com.catsmoker.app.features.spoofdevice.root

import org.junit.Assert.assertEquals
import org.junit.Test

class NativeSpoofChannelTest {

    @Test
    fun renderPropsRejectsNewlinesEqualsAndEmptyValues() {
        val rendered = NativeSpoofChannel.renderProps(
            linkedMapOf(
                "ro.product.model" to "GM45K",
                "bad\nkey" to "x",
                "ro.product.brand" to "Goo=gle",
                "ro.product.name" to "line\nbreak",
                "ro.product.device" to "cr\rlf",
                "ro.product.board" to "",
                "ro.product.manufacturer" to "Google"
            )
        )
        assertEquals("ro.product.model=GM45K\nro.product.manufacturer=Google", rendered)
    }
}
