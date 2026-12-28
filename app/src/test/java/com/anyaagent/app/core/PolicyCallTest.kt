package com.anyaagent.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyCallTest {

    @Test
    fun classifiesCallLabels() {
        assertEquals(Policy.Kind.CALL, Policy.kindOf("Call"))
        assertEquals(Policy.Kind.CALL, Policy.kindOf("Call Riya"))
        assertEquals(Policy.Kind.CALL, Policy.kindOf("Dial"))
        assertEquals(Policy.Kind.CALL, Policy.kindOf("Phone call"))
        assertEquals(Policy.Kind.CALL, Policy.kindOf("कॉल करो"))
    }

    @Test
    fun callRequestJustifiesCallOnly() {
        assertTrue(Policy.askedFor("Riya ko call karo", Policy.Kind.CALL))
        assertTrue(Policy.askedFor("dial the number", Policy.Kind.CALL))
        assertTrue(Policy.askedFor("फोन करो", Policy.Kind.CALL))
        assertFalse(Policy.askedFor("open WhatsApp", Policy.Kind.CALL))
        assertFalse(Policy.askedFor("calligraphy likho", Policy.Kind.CALL))
        assertFalse(Policy.askedFor("Riya ko call karo", Policy.Kind.PAY))
    }

    @Test
    fun wordBoundariesAvoidAccidentalMatches() {
        assertEquals(null, Policy.kindOf("Callback settings"))
        assertEquals(null, Policy.kindOf("Recall"))
        assertEquals(null, Policy.kindOf("Sender"))
        assertEquals(Policy.Kind.SEND, Policy.kindOf("Send"))
    }
}
