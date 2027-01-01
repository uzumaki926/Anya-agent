package com.anyaagent.app.agent

import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenHealthTest {

    @org.junit.Before
    fun setUp() {
        ScreenHealth.clear()
    }

    @Test
    fun readableNodesAreHealthy() {
        assertEquals(
            ScreenHealth.Kind.OK,
            ScreenHealth.diagnose("com.example.app", nodeCount = 12, now = 1_000L)
        )
    }

    @Test
    fun unknownPackageWithZeroNodesIsSelfDrawn() {
        assertEquals(
            ScreenHealth.Kind.SELF_DRAWN,
            ScreenHealth.diagnose("com.example.game", nodeCount = 0, now = 1_000L)
        )
    }

    @Test
    fun recentReadableThenZeroNodesIsStaleConnection() {
        ScreenHealth.noteReadable("com.example.chat", 1_000L)
        assertEquals(
            ScreenHealth.Kind.STALE_CONNECTION,
            ScreenHealth.diagnose("com.example.chat", nodeCount = 0, now = 1_000L + 60_000L)
        )
    }

    @Test
    fun oldReadableOutsideWindowIsSelfDrawnAgain() {
        ScreenHealth.noteReadable("com.example.chat", 1_000L)
        val later = 1_000L + ScreenHealth.READABLE_WINDOW_MS + 1L
        assertEquals(
            ScreenHealth.Kind.SELF_DRAWN,
            ScreenHealth.diagnose("com.example.chat", nodeCount = 0, now = later)
        )
    }

    @Test
    fun blankPackageIsIgnored() {
        ScreenHealth.noteReadable("", 1_000L)
        assertEquals(
            ScreenHealth.Kind.SELF_DRAWN,
            ScreenHealth.diagnose("", nodeCount = 0, now = 1_100L)
        )
    }
}
