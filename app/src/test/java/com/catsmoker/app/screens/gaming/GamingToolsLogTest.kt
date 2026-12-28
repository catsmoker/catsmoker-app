package com.catsmoker.app.screens.gaming

import org.junit.Assert.assertEquals
import org.junit.Test

class GamingToolsLogTest {

    @Test
    fun resLogKeepsOnlyTheNewestFiftyEntries() {
        val entries = (1..80).map { "line-$it" }
        val log = entries.fold(emptyList<String>()) { current, entry ->
            appendResLog(current, entry)
        }
        assertEquals(MAX_RES_LOG_ENTRIES, log.size)
        assertEquals("line-31", log.first())
        assertEquals("line-80", log.last())
    }
}
