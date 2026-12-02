package com.catsmoker.app.screens.editgamefiles.games.wutheringwaves

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

internal const val MAX_WUWA_LOG_BYTES = 8 * 1024 * 1024

internal class WuwaLogTooLargeException : IOException()

/** Read one extra byte to distinguish exact-limit logs from incomplete encrypted payloads. */
internal fun readWuwaLog(input: InputStream, maxBytes: Int = MAX_WUWA_LOG_BYTES): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val remaining = maxBytes - output.size()
        val count = input.read(buffer, 0, minOf(buffer.size, remaining + 1))
        if (count < 0) return output.toByteArray()
        if (count > remaining) throw WuwaLogTooLargeException()
        output.write(buffer, 0, count)
    }
}
