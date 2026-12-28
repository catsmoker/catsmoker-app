package com.catsmoker.app.platform.io

import java.io.ByteArrayInputStream
import java.io.StringReader
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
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

    @Test
    fun drainBoundedTextKeepsLimitAndConsumesToEof() {
        val reader = StringReader("x".repeat(5000))
        assertEquals("x".repeat(32), reader.drainBoundedText(32))
        assertEquals(-1, reader.read())
    }

    @Test
    fun drainBoundedBytesKeepsLimitAndConsumesToEof() {
        val stream = ByteArrayInputStream(ByteArray(100) { it.toByte() })
        val kept = stream.drainBoundedBytes(4)
        assertArrayEquals(byteArrayOf(0, 1, 2, 3), kept)
        assertEquals(-1, stream.read())
    }

    @Test
    fun drainBoundedLinesDeliversEveryLineButCapsReturnedText() {
        val lines = mutableListOf<String>()
        val returned = StringReader("aaaa\nbbbb\ncccc\n").drainBoundedLines(5) { lines += it }
        assertEquals(listOf("aaaa", "bbbb", "cccc"), lines)
        assertTrue(returned.length <= 5)
        assertEquals("aaaa", returned)
    }
}
