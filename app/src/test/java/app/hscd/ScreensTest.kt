package app.hscd

import app.hscd.utils.BleUtils
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.hscd.ui.SendingScreen
import app.hscd.ui.theme.HscdTheme
import app.hscd.utils.SendPhase
import app.hscd.utils.SendState
import androidx.activity.compose.setContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Opens the real screens, so a crash on launch fails the build. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h800dp-xhdpi")
class ScreensTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    private fun shoot(activity: ComponentActivity, name: String) {
        val view = activity.window.decorView
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        val out = File("build/screens").apply { mkdirs() }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun setupWithCustomNameThenHome() {
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            compose.waitForIdle()
            s.onActivity { shoot(it, "setup") }
            compose.onNodeWithText(app.getString(R.string.setup_custom)).performClick()
            compose.onNodeWithText(app.getString(R.string.device_name)).performTextInput("Test phone")
            compose.onNodeWithText(app.getString(R.string.setup_enable)).performClick()
            compose.onNodeWithText(app.getString(R.string.discoverable)).assertExists()
            s.onActivity { shoot(it, "home") }
        }
        val settings = AppSettings(app)
        assertEquals("Test phone", settings.deviceName)
        assertTrue(settings.setupDone && settings.enabled)
    }

    @Test
    fun settingsOpens() {
        ActivityScenario.launch(SettingsActivity::class.java).use { s ->
            compose.onNodeWithText(app.getString(R.string.use_default_name)).assertExists()
            s.onActivity { shoot(it, "settings") }
        }
    }

    @Test
    fun clawdDrivesOffWhileSending() {
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(SettingsActivity::class.java).use { s ->
            s.onActivity {
                it.setContent {
                    HscdTheme {
                        SendingScreen(
                            SendState(1, "Honor phone", SendPhase.SENDING, 40_000_000, 90_000_000), {}, {}
                        )
                    }
                }
            }
            compose.mainClock.advanceTimeBy(3200)
            s.onActivity { shoot(it, "sending") }
            compose.onNodeWithText(app.getString(R.string.sending_to, "Honor phone")).assertExists()
        }
    }

    @Test
    fun senderIdSurvivesRestart() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        BleUtils.init(context)
        val first = BleUtils.getSenderId()
        BleUtils.init(context)
        org.junit.Assert.assertEquals(first, BleUtils.getSenderId())
    }
}
