package com.catsmoker.app.screens.spoofing.components

import java.io.InputStream

internal object SpoofProfileImportReader {
    const val MAX_BYTES = 200_000

    fun readText(stream: InputStream, maxBytes: Int = MAX_BYTES): String? {
        val bytes = ByteArray(maxBytes)
        var size = 0
        while (size < bytes.size) {
            val count = stream.read(bytes, size, bytes.size - size)
            if (count == -1) break
            if (count == 0) return null
            size += count
        }
        if (size == bytes.size && stream.read() != -1) return null
        return String(bytes, 0, size, Charsets.UTF_8).takeUnless(String::isBlank)
    }
}
