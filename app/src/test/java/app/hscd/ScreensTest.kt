package app.hscd

import app.hscd.utils.Brands
import app.hscd.ui.BrandCard
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.Surface
import android.bluetooth.BluetoothManager
import app.hscd.ui.DevicePicker
import app.hscd.models.DiscoveredDevice
import app.hscd.utils.SendTracker
import app.hscd.utils.BleUtils
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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
            app.getSystemService(android.content.ClipboardManager::class.java)
                .setPrimaryClip(android.content.ClipData.newPlainText("", "https://youtu.be/abc"))
            compose.onNodeWithText(app.getString(R.string.send_copied)).performClick()
            val sent = org.robolectric.Shadows.shadowOf(app).nextStartedActivity
            assertEquals("https://youtu.be/abc", sent.getStringExtra(android.content.Intent.EXTRA_TEXT))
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

    @Test
    fun clawdBringsTheFileBackWhenDeclined() {
        SendTracker.begin(7, "Honor phone")
        SendTracker.waiting(7)
        SendTracker.declined(7)
        SendTracker.failed(7, "later error")
        val state = SendTracker.state.value!!
        assertTrue(state.declined && state.phase == SendPhase.FAILED && state.error == null)

        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(SettingsActivity::class.java).use { s ->
            s.onActivity { it.setContent { HscdTheme { SendingScreen(state, {}, {}) } } }
            for (i in 1..3) {
                compose.mainClock.advanceTimeBy(if (i == 1) 3150 else 700)
                s.onActivity { shoot(it, "declined$i") }
            }
            compose.mainClock.advanceTimeBy(3000)
            s.onActivity { shoot(it, "declined4") }
            compose.onNodeWithText(app.getString(R.string.sending_declined, "Honor phone")).assertExists()
            compose.onNodeWithText(app.getString(R.string.share_report)).assertDoesNotExist()
        }
    }

    @Test
    fun phonesPopInAndOut() {
        val adapter = app.getSystemService(BluetoothManager::class.java).adapter
        fun phone(n: Int, name: String, brand: String?) =
            DiscoveredDevice(adapter.getRemoteDevice("00:11:22:33:44:0$n"), "$n", name, brand, true)
        val all = listOf(
            phone(1, "Honor X9d", "Honor"), phone(2, "Redmi 14C", "HSCD"),
            phone(3, "Blade", "ZTE"), phone(4, "Something", null), phone(5, "Galaxy", "Samsung").copy(isHscd = true), phone(6, "RM 9", "RedMagic"), phone(7, "Old one", "Sony Ericsson")
        )
        val near = mutableStateOf(all)
        val picked = mutableListOf<String>()
        ActivityScenario.launch(SettingsActivity::class.java).use { s ->
            s.onActivity {
                it.setContent { HscdTheme { Surface { DevicePicker(near.value, { d -> picked += d.name }) } } }
            }
            compose.waitForIdle()
            s.onActivity { shoot(it, "picker") }
            // The one without a brand code, and the label under the Samsung one.
            assertEquals(2, compose.onAllNodesWithText("HSCD").fetchSemanticsNodes().size)
            compose.onNodeWithText("Redmi 14C").performClick()
            assertEquals(listOf("Redmi 14C"), picked)
            near.value = all.drop(1)
            compose.mainClock.advanceTimeBy(1000)
            compose.waitForIdle()
            compose.onNodeWithText("Honor X9d").assertDoesNotExist()
            compose.onNodeWithText("Blade").assertExists()
        }
    }

    @Test
    fun hiddenBrandIsSwitchedOnByTheCheck() {
        val code = mutableStateOf<Int?>(null)
        ActivityScenario.launch(SettingsActivity::class.java).use { s ->
            s.onActivity {
                it.setContent {
                    HscdTheme { Surface { BrandCard(code.value, Brands.byName("HTC")) { c -> code.value = c } } }
                }
            }
            compose.onNodeWithText(app.getString(R.string.brand_plug)).assertExists()
            compose.onNodeWithText(app.getString(R.string.brand_check)).performClick()
            compose.onNodeWithText("HTC").assertExists()
            s.onActivity { shoot(it, "brand") }
        }
        val settings = AppSettings(app)
        settings.brandCode = code.value
        BleUtils.init(app)
        val frame = BleUtils.brandFrame(Brands.ownCode(settings))
        assertEquals(6, frame.size)
        assertEquals("HTC", Brands.byCode(BleUtils.hscdBrandCode(frame))?.name)
        assertEquals(null, BleUtils.hscdBrandCode(ByteArray(6)))
    }
}
