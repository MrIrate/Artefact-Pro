package com.chethan616.clearpdf.ui.viewer

import android.app.Activity
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ReaderBrightnessTest {
    @Test fun leavingTheReaderRestoresThePreviousWindowBrightness() {
        val window = Robolectric.buildActivity(Activity::class.java).setup().get().window
        for (previous in listOf(-1f, 0.25f)) {
            window.attributes = window.attributes.apply { screenBrightness = previous }
            val restore = overrideReaderBrightness(window, 0.75f)
            assertEquals(0.75f, window.attributes.screenBrightness, 0f)
            restore()
            assertEquals(previous, window.attributes.screenBrightness, 0f)
        }
    }
}
