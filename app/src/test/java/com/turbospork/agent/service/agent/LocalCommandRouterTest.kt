package com.turbospork.agent.service.agent

import com.turbospork.agent.data.security.PrivacySanitizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalCommandRouterTest {

    @Test
    fun parsesChainedScrollAndFollowUpCommands() {
        val chained = LocalCommandRouter.parseChained("scroll down then scroll down")
        assertEquals(2, chained.size)
        assertTrue(chained.all { it is LocalFastAction.Scroll && it.direction == "DOWN" })

        val followUp = LocalCommandRouter.parseSingle("thoda aur", lastAction = LocalFastAction.Scroll("DOWN"))
        assertTrue(followUp is LocalFastAction.Scroll && followUp.direction == "DOWN")

        val noCtxFollowUp = LocalCommandRouter.parseSingle("thoda aur", lastAction = null)
        assertNull(noCtxFollowUp)
    }

    @Test
    fun parsesNumberedTapOrdinalsAndSettingsSections() {
        val tap = LocalCommandRouter.parseSingle("tap 7")
        assertEquals(LocalFastAction.TapNodeIndex(7), tap)

        val ord = LocalCommandRouter.parseSingle("doosra wala")
        assertEquals(LocalFastAction.TapOrdinal(1), ord)

        val settings = LocalCommandRouter.parseSingle("display settings")
        assertEquals(LocalFastAction.OpenSettings("display"), settings)
    }

    @Test
    fun distinguishesPureOpenFromMultiStepCommands() {
        val pure = LocalCommandRouter.parseSingle("open VidMate")
        assertEquals(LocalFastAction.OpenAppByName("VidMate"), pure)

        val hindiPure = LocalCommandRouter.parseSingle("YouTube kholo")
        assertEquals(LocalFastAction.OpenAppByName("YouTube"), hindiPure)

        // Multi-step must return null so LLM handles search/play
        assertNull(LocalCommandRouter.parseSingle("VidMate par differential equation search karo"))
        assertNull(LocalCommandRouter.parseSingle("open YouTube and play Arijit Singh"))
    }

    @Test
    fun resolvesOrdinalNodeSkippingTopBarAndFormatsContextTtl() {
        val nodes = listOf(
            PrivacySanitizer.SanitizedUiNode(0, "ImageButton", "search", null, "Search", null, 900, 80, 96, 96, true, false, false, false),
            PrivacySanitizer.SanitizedUiNode(1, "ViewGroup", "row1", "Video One", null, null, 20, 420, 900, 220, true, false, false, false),
            PrivacySanitizer.SanitizedUiNode(2, "ViewGroup", "row2", "Video Two", null, null, 20, 680, 900, 220, true, false, false, false)
        )
        val picked = LocalCommandRouter.pickOrdinalNode(nodes, ordinalIndex = 1, screenHeight = 2000)
        assertNotNull(picked)
        assertEquals("Video Two", picked?.text)

        val now = 1_000_000L
        val turns = listOf(
            TurnMemory("old task", "SCROLL", "com.example.old", now - 90_000L),
            TurnMemory("vidmate search", "TAP_NODE", "com.nemo.vidmate", now - 15_000L)
        )
        val ctx = LocalCommandRouter.formatRecentContextHint(turns, nowMs = now)
        assertNotNull(ctx)
        assertTrue(ctx!!.contains("vidmate search"))
        assertTrue(!ctx.contains("old task"))
    }
}
