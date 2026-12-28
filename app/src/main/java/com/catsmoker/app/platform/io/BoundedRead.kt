package com.catsmoker.app.platform.io

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.Reader

/** Upper bound for a user/SAF/game file read into memory (16 MiB). */
internal const val MAX_USER_FILE_BYTES = 16 * 1024 * 1024

/** Upper bound for captured process/command output kept as text (256 KiB). */
internal const val MAX_COMMAND_OUTPUT_CHARS = 256 * 1024

/** Upper bound for captured process/command output kept as bytes (256 KiB). */
internal const val MAX_COMMAND_OUTPUT_BYTES = 256 * 1024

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

/**
 * Drains [this] to EOF while keeping at most [limit] bytes, so a chatty pipe is never left
 * unread and blocked by a full kernel buffer after the cap is reached.
 */
internal fun InputStream.drainBoundedBytes(limit: Int): ByteArray {
    val output = ByteArrayOutputStream(minOf(limit, 8192))
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val count = read(buffer)
        if (count < 0) break
        val room = limit - output.size()
        if (room > 0) output.write(buffer, 0, minOf(count, room))
    }
    return output.toByteArray()
}

/**
 * Drains [this] to EOF while keeping at most [limit] characters. The full stream is consumed
 * even after the cap, so a child process writing to a pipe cannot deadlock on a full buffer.
 */
internal fun Reader.drainBoundedText(limit: Int = MAX_COMMAND_OUTPUT_CHARS): String {
    val output = StringBuilder(minOf(limit, 8192))
    val buffer = CharArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val count = read(buffer)
        if (count < 0) break
        val room = limit - output.length
        if (room > 0) output.append(buffer, 0, minOf(count, room))
    }
    return output.toString()
}

/**
 * Drains lines to EOF, invoking [onLine] for every line while keeping at most [limit] characters
 * in the returned text. A single line longer than the remaining budget is still consumed to its
 * newline and delivered capped, so neither the input pipe nor memory grows without bound.
 */
internal fun Reader.drainBoundedLines(
    limit: Int = MAX_COMMAND_OUTPUT_CHARS,
    onLine: (String) -> Unit
): String {
    val output = StringBuilder(minOf(limit, 8192))
    val line = StringBuilder()
    val buffer = CharArray(DEFAULT_BUFFER_SIZE)
    var lineOverflow = false
    fun flushLine() {
        val text = line.toString()
        onLine(text)
        if (output.length < limit) {
            val room = limit - output.length
            val take = minOf(text.length, room)
            output.append(text, 0, take)
            if (take == text.length && output.length < limit) output.append('\n')
        }
        line.setLength(0)
        lineOverflow = false
    }
    while (true) {
        val count = read(buffer)
        if (count < 0) break
        for (i in 0 until count) {
            val ch = buffer[i]
            if (ch == '\n') {
                flushLine()
            } else if (!lineOverflow) {
                if (line.length < limit) {
                    line.append(ch)
                } else {
                    lineOverflow = true
                }
            }
        }
    }
    if (line.isNotEmpty() || lineOverflow) flushLine()
    return output.toString().trimEnd('\n')
}
