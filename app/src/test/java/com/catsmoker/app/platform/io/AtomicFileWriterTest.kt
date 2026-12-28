package com.catsmoker.app.platform.io

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AtomicFileWriterTest {

    @Test
    fun overwritesExistingFileAtomicallyWithoutLeavingStagingTemps() {
        val dir = Files.createTempDirectory("atomic-writer-").toFile()
        try {
            val target = File(dir, "config.json")
            target.writeText("old")
            assertTrue(AtomicFileWriter.write(target, "new-content".toByteArray()))
            assertEquals("new-content", target.readText())
            assertEquals(listOf("config.json"), dir.list()?.toList())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun writesNewFileIntoExistingDirectory() {
        val dir = Files.createTempDirectory("atomic-writer-new-").toFile()
        try {
            val target = File(dir, "nested/config.ini")
            assertTrue(AtomicFileWriter.write(target, byteArrayOf(1, 2, 3, 4)))
            assertTrue(target.isFile)
            assertTrue(target.readBytes().contentEquals(byteArrayOf(1, 2, 3, 4)))
            assertFalse(dir.listFiles().orEmpty().any { it.name.startsWith(".catsmoker-stage-") })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun md5HexMatchesStandardDigestForHighBytes() {
        assertEquals("ff4068e5fb45f28e025e7c1004b3e65a", AtomicFileWriter.md5Hex(byteArrayOf(0, -1, 127)))
    }

    @Test
    fun shellCommandQuotesInputsWithSpacesAndApostrophes() {
        val command = AtomicFileWriter.shellCommand("-", "/data/a b's.ini", "abc123")
        assertTrue(command.startsWith("sh -c "))
        assertTrue(command.contains("/data/a b'\\''s.ini"))
        assertTrue(command.contains("'abc123'"))
    }
}
