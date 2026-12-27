package com.anyaagent.app

import android.app.Application
import android.view.View
import android.view.ViewGroup
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** Startup smoke test: Application + MainActivity must come up and compose without throwing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 34])
class AppStartTest {

    private fun countViews(v: View?): Int {
        if (v == null) return 0
        var n = 1
        if (v is ViewGroup) for (i in 0 until v.childCount) n += countViews(v.getChildAt(i))
        return n
    }

    @Test
    fun applicationStarts() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        assertNotNull(app)
    }

    @Test
    fun mainActivityStartsAndComposes() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        assertNotNull(activity)
        // Let the Compose frame run: a composition crash shows up here.
        ShadowLooper.idleMainLooper()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        val root = activity.window.decorView
        val views = countViews(root)
        assertTrue("view tree was not built ($views views)", views > 1)
    }
}
