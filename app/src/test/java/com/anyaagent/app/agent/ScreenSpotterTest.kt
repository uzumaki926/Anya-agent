package com.anyaagent.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenSpotterTest {

    // --------------------------------------------------
    // systemPrompt
    // --------------------------------------------------
    @Test
    fun systemPrompt_returnsNonEmptyHinglish() {
        val prompt = ScreenSpotter.systemPrompt()
        assertTrue(prompt.isNotBlank())
        // Should contain grid reference and JSON format hints
        assertTrue(prompt.contains("cell"))
        assertTrue(prompt.contains("label"))
        assertTrue(prompt.contains("A1"))
        assertTrue(prompt.contains("D6"))
    }

    // --------------------------------------------------
    // userPrompt
    // --------------------------------------------------
    @Test
    fun userPrompt_includesGoalAndHint() {
        val prompt = ScreenSpotter.userPrompt("open the menu", "tap the three dots")
        assertTrue(prompt.contains("GOAL: open the menu"))
        assertTrue(prompt.contains("HINT: tap the three dots"))
    }

    @Test
    fun userPrompt_withoutHint() {
        val prompt = ScreenSpotter.userPrompt("scroll the list")
        assertTrue(prompt.contains("GOAL: scroll the list"))
        assertFalse(prompt.contains("HINT:"))
    }

    // --------------------------------------------------
    // parse
    // --------------------------------------------------
    @Test
    fun parse_plainJson_returnsSpot() {
        val reply = """{"cell":"B3"}"""
        val spot = ScreenSpotter.parse(reply) ?: error("expected a spot")
        assertNotNull(spot)
        assertEquals("B3", spot.cell)
        assertNull(spot.label)
    }

    @Test
    fun parse_labelOnly_returnsSpot() {
        val reply = """{"label":"Submit"}"""
        val spot = ScreenSpotter.parse(reply) ?: error("expected a spot")
        assertNotNull(spot)
        assertNull(spot.cell)
        assertEquals("Submit", spot.label)
    }

    @Test
    fun parse_lowercaseCell_accepted() {
        val reply = """{"cell":"b3"}"""
        val spot = ScreenSpotter.parse(reply) ?: error("expected a spot")
        assertNotNull(spot)
        assertEquals("B3", spot.cell)
    }

    @Test
    fun parse_fencedJson_returnsSpot() {
        val reply = """```json
{"cell":"A1"}
```""".trim()
        val spot = ScreenSpotter.parse(reply) ?: error("expected a spot")
        assertNotNull(spot)
        assertEquals("A1", spot.cell)
    }

    @Test
    fun parse_proseWrappedJson_returnsSpot() {
        val reply = "Please tap the button {\"cell\":\"C5\"} now."
        val spot = ScreenSpotter.parse(reply) ?: error("expected a spot")
        assertNotNull(spot)
        assertEquals("C5", spot.cell)
    }

    @Test
    fun parse_outOfGridCell_rejected() {
        val reply = """{"cell":"E7"}"""
        val spot = ScreenSpotter.parse(reply)
        assertNull(spot)
    }

    @Test
    fun parse_garbage_returnsNull() {
        val reply = "total garbage no json here"
        val spot = ScreenSpotter.parse(reply)
        assertNull(spot)
    }

    @Test
    fun parse_emptyReply_returnsNull() {
        val spot = ScreenSpotter.parse("")
        assertNull(spot)
    }

    @Test
    fun parse_multipleObjects_firstUsed() {
        val reply = """{"cell":"B2"} {"cell":"D4"}"""
        val spot = ScreenSpotter.parse(reply) ?: error("expected a spot")
        assertNotNull(spot)
        assertEquals("B2", spot.cell)
    }

    @Test
    fun parse_missingFields_returnsNull() {
        val reply = """{"other":"value"}"""
        val spot = ScreenSpotter.parse(reply)
        assertNull(spot)
    }

    // --------------------------------------------------
    // shouldSpot
    // --------------------------------------------------
    @Test
    fun shouldSpot_streak0_false() {
        assertFalse(ScreenSpotter.shouldSpot(0, false, true))
    }

    @Test
    fun shouldSpot_streak1_false() {
        assertFalse(ScreenSpotter.shouldSpot(1, false, true))
    }

    @Test
    fun shouldSpot_streak2_true() {
        assertTrue(ScreenSpotter.shouldSpot(2, false, true))
    }

    @Test
    fun shouldSpot_alreadySpotted_false() {
        assertFalse(ScreenSpotter.shouldSpot(2, true, true))
    }

    @Test
    fun shouldSpot_visionOff_false() {
        assertFalse(ScreenSpotter.shouldSpot(2, false, false))
    }

    // --------------------------------------------------
    // Spot data class defaults
    // --------------------------------------------------
    @Test
    fun spot_defaultsNull() {
        val spot = Spot()
        assertNull(spot.cell)
        assertNull(spot.label)
    }

    @Test
    fun spot_withCell() {
        val spot = Spot(cell = "D4")
        assertEquals("D4", spot.cell)
        assertNull(spot.label)
    }

    @Test
    fun spot_withLabel() {
        val spot = Spot(label = "Cancel")
        assertNull(spot.cell)
        assertEquals("Cancel", spot.label)
    }
}