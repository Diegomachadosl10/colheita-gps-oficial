package com.colheitagps.app

import android.app.Application
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SignatureIntroActivityTest {
    private fun activity() = Robolectric.buildActivity(SignatureIntroActivity::class.java).setup().get()

    private fun findSkip(root: View): View? {
        if (root.contentDescription == "Pular assinatura DM Agro") return root
        if (root is ViewGroup)
            for (i in 0 until root.childCount) findSkip(root.getChildAt(i))?.let { return it }
        return null
    }

    private fun checkLogin(activity: SignatureIntroActivity) {
        val intent = shadowOf(activity).nextStartedActivity
        assertNotNull(intent)
        assertEquals(LoginActivity::class.java.name, intent.component?.className)
        assertTrue(activity.isFinishing)
        assertNull(shadowOf(activity).nextStartedActivity)
    }

    @Test fun skipOpensOnlyTheExistingLogin() {
        val activity = activity()
        val skip = findSkip(activity.window.decorView)
        assertNotNull(skip)
        skip!!.performClick()
        checkLogin(activity)
    }

    @Test fun timeoutPreventsBlockingIfDecoderDoesNotComplete() {
        val activity = activity()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(5500))
        checkLogin(activity)
    }

    @Test fun backFromTheAnimationSkipsToExistingEntry() {
        val activity = activity()
        activity.onBackPressed()
        checkLogin(activity)
    }
}
