package uk.co.dnewsholme.rustrecipes

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CookVoiceControllerTest {

    @Test
    fun controller_handlesLifecycleWithoutCrashing() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val states = mutableListOf<Pair<Boolean, String?>>()
        val controller = CookVoiceController(
            context = context,
            onCommand = { _, _ -> },
            onListeningChanged = { listening, err -> states.add(listening to err) }
        )
        // Robolectric has no system speech recognizer by default
        assertFalse(controller.isAvailable())
        assertFalse(controller.startListening())
        controller.stopListening()
        controller.speak("Stir gently")
        controller.stopSpeaking()
        controller.destroy()
    }
}
