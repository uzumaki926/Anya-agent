package com.turbospork.agent.service.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskSessionTest {

    @Test
    fun normalizesVidMateAndCommonAsrTypos() {
        val raw = "vid mate par diffrential equation tutorial serch karo"
        val norm = IntentNormalizer.normalizeTranscript(raw)
        assertEquals("VidMate par differential equation tutorial search karo", norm)
    }

    @Test
    fun normalizesIntegrationAndEquationSpellings() {
        val norm = IntentNormalizer.normalizeTranscript("you tube par intigration equasion lecture plai karo")
        assertEquals("YouTube par integration equation lecture play karo", norm)
    }

    @Test
    fun detectsPostOpenAndPlayIntentAndInfersSubgoals() {
        val goal = "VidMate par differential equation search karke play karo"
        assertTrue(IntentNormalizer.requiresPostOpenAction(goal))
        assertTrue(IntentNormalizer.inferPlayIntent(goal))

        val subgoals = IntentNormalizer.inferSubgoals(goal)
        assertTrue(subgoals.contains("Open target app"))
        assertTrue(subgoals.contains("Type query & submit search"))
        assertTrue(subgoals.contains("Open matching result"))

        assertFalse(IntentNormalizer.requiresPostOpenAction("Settings"))
    }

    @Test
    fun formatsOverlayTaskPillWithMicLockState() {
        val session = TaskSession(
            goal = "vid mate open",
            normalizedGoal = "VidMate search differential equation",
            stepCount = 3,
            maxSteps = 12,
            lastPackage = "com.nemo.vidmate",
            openedTargetApp = true
        )
        val pill = session.formatPillText(MicState.EXECUTING_TASK)
        assertTrue(pill.startsWith("Goal: "))
        assertTrue(pill.contains("Step 3/12"))
        assertTrue(pill.contains("Mic: Locked (Acting)"))
    }

    @Test
    fun compactAppKeyStripsSpacesAndPunctuation() {
        assertEquals("vidmate", IntentNormalizer.compactAppKey("Vid Mate"))
        assertEquals("vidmatehdvideo", IntentNormalizer.compactAppKey("VidMate - HD Video"))
    }

    @Test
    fun normalizesDevanagariAppsAndPicksBestSttAlternative() {
        assertEquals(
            "VidMate par differential equation search karo",
            IntentNormalizer.normalizeTranscript("विडमेट par diffrential equation serch karo")
        )
        assertEquals("JioCinema", IntentNormalizer.normalizeTranscript("जियोसिनेमा"))

        val (best, alts) = IntentNormalizer.pickBestTranscript(
            alternatives = listOf("with mate open", "vid mate open", "mid mate open"),
            matchesKnownApp = { it.contains("VidMate") }
        )
        assertEquals("VidMate open", best)
        assertEquals(2, alts.size)
    }
}
