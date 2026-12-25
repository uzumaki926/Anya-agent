package com.anyaagent.app.core

/** Guard flag: true while a call is being announced, so voice is not treated as background noise. */
object CallGuard {
    @Volatile var active: Boolean = false
}
