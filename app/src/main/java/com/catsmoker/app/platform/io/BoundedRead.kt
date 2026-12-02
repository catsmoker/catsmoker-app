package com.catsmoker.app.platform.io

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

internal class InputTooLargeException : IOException()

/** Read at most one byte beyond the cap, including streams with no size metadata. */
internal fun InputStream.readBoundedBytes(limit: Int): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var remaining = limit
    while (remaining > 0) {
        val count = read(buffer, 0, minOf(remaining, buffer.size))
        if (count < 0) return output.toByteArray()
        output.write(buffer, 0, count)
        remaining -= count
    }
    if (read() != -1) throw InputTooLargeException()
    return output.toByteArray()
}
