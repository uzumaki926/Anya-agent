package com.anyaagent.app.core

/**
 * Remembers that a result list is on screen (a YouTube search, a Google search) and which
 * row was tapped last, so "iske neeche wala video lagao" can pick the next one.
 */
object LastResult {

    @Volatile
    private var listOnScreen: Boolean = false

    @Volatile
    private var lastIndex: Int = -1

    fun markList(query: String) {
        listOnScreen = true
        lastIndex = -1
    }

    fun hasList(): Boolean = listOnScreen

    /** The row tapped last (0-based), or -1 when none yet. */
    fun lastTapped(): Int = lastIndex

    /** Index the next "neeche wala / agla" should use. */
    fun nextIndex(): Int = lastIndex + 1

    fun tapped(index: Int) {
        lastIndex = index
    }

    fun clear() {
        listOnScreen = false
        lastIndex = -1
    }
}
