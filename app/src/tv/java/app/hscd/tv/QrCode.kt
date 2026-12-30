package app.hscd.tv

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import kotlin.math.floor

fun qrMatrix(text: String): BitMatrix =
    QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 3))

/** Joins a Wi-Fi network when scanned. Our names and passwords need no escaping. */
fun wifiQr(w: OwnWifi) = "WIFI:T:WPA;S:${w.name};P:${w.password};;"

@Composable
fun QrCode(text: String, modifier: Modifier) {
    val m = remember(text) { qrMatrix(text) }
    Canvas(modifier.semantics { contentDescription = text }) {
        // Whole pixels keep the edges sharp for cameras.
        val u = floor(size.minDimension / m.width)
        val start = floor((size.minDimension - u * m.width) / 2)
        drawRect(Color.White)
        for (y in 0 until m.height) for (x in 0 until m.width) {
            if (m[x, y]) drawRect(Color.Black, Offset(start + x * u, start + y * u), Size(u, u))
        }
    }
}
