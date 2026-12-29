package com.anyaagent.app.core

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class ReminderStoreTest {

    @Test
    fun parsesRelativeMinutesAndHours() {
        val now = 1_700_000_000_000L
        val m15 = ReminderStore.parseTime("remind me in 15 minutes to drink water", now)
        assertNotNull(m15)
        assertTrue(m15!! - now == 15 * 60_000L)

        val h2 = ReminderStore.parseTime("2 ghante baad yaad dilana", now)
        assertNotNull(h2)
        assertTrue(h2!! - now == 2 * 3_600_000L)
    }

    @Test
    fun parsesClockTimeAndTomorrow() {
        val cal = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 27, 10, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val now = cal.timeInMillis
        val sameDay = ReminderStore.parseTime("remind me at 5:30 pm", now)
        assertNotNull(sameDay)
        val sameCal = Calendar.getInstance().apply { timeInMillis = sameDay!! }
        assertTrue(sameCal.get(Calendar.HOUR_OF_DAY) == 17)
        assertTrue(sameCal.get(Calendar.MINUTE) == 30)
        assertTrue(sameCal.get(Calendar.DAY_OF_MONTH) == 27)

        val tmr = ReminderStore.parseTime("kal subah 8 baje meeting yaad dilana", now)
        assertNotNull(tmr)
        val tmrCal = Calendar.getInstance().apply { timeInMillis = tmr!! }
        assertTrue(tmrCal.get(Calendar.HOUR_OF_DAY) == 8)
        assertTrue(tmrCal.get(Calendar.DAY_OF_MONTH) == 28)
    }

    @Test
    fun invalidTimeReturnsNull() {
        assertNull(ReminderStore.parseTime("remind me sometime"))
    }
}
