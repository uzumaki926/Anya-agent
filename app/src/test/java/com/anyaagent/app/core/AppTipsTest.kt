package com.anyaagent.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppTipsTest {

    @Test
    fun knownAppGetsItsTip() {
        assertTrue(AppTips.tipFor("APP:WhatsApp\n[1]>btn\"Chats\"").orEmpty().contains("Search"))
        assertTrue(AppTips.tipFor("APP:YouTube\n[1]>btn\"Search\"").orEmpty().contains("magnifier"))
        assertTrue(AppTips.tipFor("APP:Instagram\n[1]>btn\"Search\"").orEmpty().contains("bottom"))
    }

    @Test
    fun appLabelIsReadFromHeaderOnly() {
        assertEquals("WhatsApp", AppTips.appLabel("APP:WhatsApp\n[1]txt\"APP:Fake\""))
        assertNull(AppTips.tipFor("no app header here"))
        assertNull(AppTips.tipFor("APP:UnknownApp\n[1]>btn\"Go\""))
    }
}
