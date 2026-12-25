package uk.co.dnewsholme.rustrecipes

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MainActivityTest {

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("rustrecipes_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("server_url", "https://recipes.example.com")
            .putInt("last_version_code", BuildConfig.VERSION_CODE)
            .commit()
    }

    @Test
    fun mainActivity_handlesDeepLinksShareAndLifecycle() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()

        // Recipe deep-link
        controller.newIntent(
            Intent(Intent.ACTION_VIEW, Uri.parse("rustrecipes://recipe/pasta"))
        )

        // Timer deep-link
        controller.newIntent(
            Intent(Intent.ACTION_VIEW, Uri.parse("rustrecipes://timer?seconds=90&label=Tea"))
        )

        // Auth callback deep-link
        controller.newIntent(
            Intent(Intent.ACTION_VIEW, Uri.parse("rustrecipes://auth/callback?code=abc123"))
        )

        // Share intent (external URL & own-server URL)
        controller.newIntent(
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, "https://blog.example.com/pie")
            }
        )
        controller.newIntent(
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, "https://recipes.example.com/recipe/curry")
            }
        )

        // Volume keys (default off)
        activity.onKeyDown(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP))
        activity.onKeyDown(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_DOWN))

        // Branded error overlay views are inflated and wired
        org.junit.Assert.assertNotNull(activity.findViewById<android.view.View>(R.id.error_overlay_root))
        org.junit.Assert.assertNotNull(activity.findViewById<android.view.View>(R.id.btn_error_retry))
        org.junit.Assert.assertNotNull(activity.findViewById<android.view.View>(R.id.btn_error_open_offline))
        org.junit.Assert.assertNotNull(activity.findViewById<android.view.View>(R.id.btn_error_open_shopping))
        org.junit.Assert.assertNotNull(activity.findViewById<android.view.View>(R.id.btn_error_change_server))
        org.junit.Assert.assertNotNull(activity.findViewById<android.view.View>(R.id.btn_error_app_health))

        controller.pause().stop().destroy()
    }
}
