package com.catsmoker.app.screens.editgamefiles.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigEditorSpecTest {

    @Test
    fun acceptsOnlyAbsoluteHttpUrls() {
        assertTrue("https://example.com/doc".isAbsoluteHttpUrl())
        assertTrue("http://example.com/doc".isAbsoluteHttpUrl())
        assertTrue(" HTTPS://example.com/doc ".isAbsoluteHttpUrl())
        assertFalse("docs/catalogues/game.md".isAbsoluteHttpUrl())
        assertFalse("testdata/preferences-sample.xml".isAbsoluteHttpUrl())
        assertFalse("javascript:alert(1)".isAbsoluteHttpUrl())
        assertFalse("file:///sdcard/x".isAbsoluteHttpUrl())
        assertFalse("https://".isAbsoluteHttpUrl())
        assertFalse("https://example.com/a b".isAbsoluteHttpUrl())
        assertFalse("".isAbsoluteHttpUrl())
    }

    @Test
    fun feralSpecHonoursBlankAndAbsoluteEvidence() {
        val file = feralConfigFile("Scope" to integerFields("FramerateLimit"))
        val blank = feralEditorSpec(GameType.GRID_LEGENDS, "com.feral", file, "")
        val absolute = feralEditorSpec(GameType.GRID_LEGENDS, "com.feral", file, "https://example.com/evidence")
        val relative = feralEditorSpec(GameType.GRID_LEGENDS, "com.feral", file, "docs/catalogues/x.md")

        assertEquals("", blank.evidenceUrl)
        assertEquals("https://example.com/evidence", absolute.evidenceUrl)
        assertTrue(relative.evidenceUrl.startsWith("https://github.com/andrewr8712/legend-tuner/blob/"))
        assertFalse(relative.evidenceUrl.contains("testdata/preferences-sample.xml"))
    }
}
