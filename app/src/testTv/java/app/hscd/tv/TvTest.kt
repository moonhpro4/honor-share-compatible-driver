package app.hscd.tv

import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import app.hscd.ui.theme.HscdTheme
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w960dp-h540dp-land-television-xhdpi-notouch")
class TvTest {
    @Before
    fun useRemoteInsteadOfTouch() =
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)

    @get:Rule
    val compose = createEmptyComposeRule()

    private class MemoryStore : TvStore {
        val kept = mutableMapOf<String, ByteArray>()
        @Volatile var discarded = 0
        override fun create(name: String) = object : TvStore.Entry {
            override val out = ByteArrayOutputStream()
            override fun finish() { kept[name] = out.toByteArray() }
            override fun discard() { discarded++ }
        }
    }

    private fun put(url: String, body: ByteArray): Int =
        (URL(url).openConnection() as HttpURLConnection).run {
            requestMethod = "PUT"
            doOutput = true
            setFixedLengthStreamingMode(body.size)
            outputStream.use { it.write(body) }
            responseCode
        }

    private fun shoot(activity: ComponentActivity, name: String) {
        val view = activity.window.decorView
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        File("build/screens").apply { mkdirs() }.resolve("$name.png").outputStream()
            .use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun filesArriveOverRealHttp() {
        val store = MemoryStore()
        val server = TvServer(store, "Living <room>")
        server.start(0)
        try {
            val base = "http://127.0.0.1:${server.port}/${server.code}"
            val page = URL(base).readText()
            assertTrue(page.contains("Living &lt;room&gt;"))
            File("build/screens").apply { mkdirs() }.resolve("page.html").writeText(page)

            val big = ByteArray(9_000_000) { (it % 251).toByte() }
            assertEquals(200, put("$base/send?name=..%2F..%2Fmy%20film.mp4", big))
            assertArrayEquals(big, store.kept["my film.mp4"])
            assertEquals(1, server.received.value)

            // Without the code from the TV's screen nothing gets in.
            assertEquals(404, put("http://127.0.0.1:${server.port}/wrong1/send?name=a", ByteArray(3)))
            assertEquals(1, store.kept.size)

            // A phone that leaves halfway doesn't leave a broken file behind.
            Socket("127.0.0.1", server.port).use {
                it.getOutputStream().write(
                    "PUT /${server.code}/send?name=half HTTP/1.1\r\nHost: tv\r\nContent-Length: 5000\r\n\r\nabc".toByteArray()
                )
                it.getOutputStream().flush()
                Thread.sleep(500)
            }
            for (i in 1..50) if (store.discarded == 0) Thread.sleep(100)
            assertEquals(1, store.discarded)
            assertFalse("half" in store.kept)

            server.offers.value = listOf(Offer("photo.jpg") { "hello".byteInputStream() })
            assertTrue(URL(base).readText().contains("photo.jpg"))
            assertEquals("hello", URL("$base/get/0").readText())
        } finally {
            server.stop()
        }
    }

    @Test
    fun codesCanBeScanned() {
        val text = wifiQr(OwnWifi("DIRECT-TV-HSCD-abc", "abcdefghjk", "192.168.49.1"))
        val m = qrMatrix(text)
        val k = 8
        val w = m.width * k
        val px = IntArray(w * w) { if (m[(it % w) / k, it / w / k]) 0xff000000.toInt() else -1 }
        val read = QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(w, w, px))))
        assertEquals("WIFI:T:WPA;S:DIRECT-TV-HSCD-abc;P:abcdefghjk;;", read.text)
    }

    @Test
    fun startsWithoutBluetooth() {
        ActivityScenario.launch(TvActivity::class.java).use {
            compose.waitForIdle()
            compose.onNodeWithText("Files on this TV").assertExists()
            it.onActivity { a -> shoot(a, "tv-start") }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun remoteReachesEverything() {
        val files = listOf("Holiday.mp4", "Photo of the beach.jpg", "Notes.pdf").mapIndexed { i, n ->
            TvFile(Uri.parse("content://x/$i"), n, TvFiles.typeOf(n), 1_500_000L * (i + 1))
        }.map { if (it.name == "Notes.pdf") it.copy(type = "application/pdf") else it }
        var wifi = 0
        val opened = mutableListOf<String>()
        val deleted = mutableListOf<String>()
        val state = mutableStateOf(
            TvState(
                page = "8765/k7m2pq", address = "192.168.1.23", files = files.reversed(),
                incoming = Incoming("Big film.mkv", 42)
            )
        )
        ActivityScenario.launch(ComponentActivity::class.java).use { s ->
            s.onActivity {
                it.setContent {
                    HscdTheme(true) {
                        TvScreen(state.value, onOwnWifi = { wifi++ }, onOpenOther = { f -> opened += f.name },
                            onDelete = { f -> deleted += f.name })
                    }
                }
            }
            fun press(key: Key) {
                compose.onAllNodes(isFocused()).onLast().performKeyInput { pressKey(key) }
                compose.waitForIdle()
            }
            compose.waitForIdle()
            s.onActivity { shoot(it, "tv-home") }
            press(Key.DirectionCenter)
            assertEquals(1, wifi)
            press(Key.DirectionRight)
            for (i in 1..4) press(Key.DirectionUp)
            press(Key.DirectionCenter)
            assertEquals(listOf("Notes.pdf"), opened)
            press(Key.DirectionRight)
            press(Key.DirectionCenter)
            compose.onNodeWithText("Delete Notes.pdf?").assertExists()
            // The safe answer comes first.
            press(Key.DirectionCenter)
            assertEquals(emptyList<String>(), deleted)

            state.value = state.value.copy(
                ownWifi = OwnWifi("DIRECT-TV-HSCD-k7m", "abcdefghjk", "192.168.49.1"), incoming = null
            )
            compose.waitForIdle()
            s.onActivity { shoot(it, "tv-own-wifi") }
            state.value = TvState(page = "8765/k7m2pq")
            compose.waitForIdle()
            compose.onAllNodesWithText("isn't on a network", substring = true).onFirst().assertExists()
        }
    }
}
