package com.example

import android.content.Context
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import com.example.capture.QuickCapture
import com.example.capture.QuickCaptureWidgetProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class QuickCaptureEntryPointsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `widget layout inflates with all three buttons`() {
        val view = QuickCaptureWidgetProvider.buildViews(context).apply(context, FrameLayout(context))
        assertNotNull(view.findViewById(R.id.widget_new_note))
        assertNotNull(view.findViewById(R.id.widget_new_checklist))
        assertNotNull(view.findViewById(R.id.widget_text_from_photo))
    }

    @Test
    fun `quick capture intents open MainActivity with the action`() {
        QuickCapture.ACTIONS.forEach { action ->
            val intent = QuickCapture.intent(context, action)
            assertEquals(action, intent.action)
            assertEquals(MainActivity::class.java.name, intent.component?.className)
        }
    }
}
