package com.catsmoker.app.platform.io

import java.io.ByteArrayInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BoundedReadTest {

    @Test
    fun readsExactlyUpToLimit() {
        val payload = ByteArray(1024) { it.toByte() }
        assertArrayEquals(payload, ByteArrayInputStream(payload).readBoundedBytes(1024))
        assertArrayEquals(payload, ByteArrayInputStream(payload).readBoundedBytes(2048))
    }

    @Test
    fun emptyStreamReturnsEmptyArray() {
        assertArrayEquals(ByteArray(0), ByteArrayInputStream(ByteArray(0)).readBoundedBytes(16))
    }

    @Test
    fun oneBytePastLimitThrows() {
        val payload = ByteArray(17) { it.toByte() }
        assertThrows(InputTooLargeException::class.java) {
            ByteArrayInputStream(payload).readBoundedBytes(16)
        }
    }
}
