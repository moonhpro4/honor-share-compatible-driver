package app.hscd.utils

import android.content.Context
import androidx.core.content.edit
import java.util.Random
import java.util.UUID


object BleUtils {
    /** CatShare 1.6. Lets CatShare peers use its text-sharing extension with us. */
    const val CATSHARE_COMPAT_VERSION = 7

    val ADV_SERVICE_UUID = UUID.fromString("00003331-0000-1000-8000-008123456789")
    val ADV_SERVICE_UUID_ALT = UUID.fromString("00003331-0000-1000-8000-00805f9b34fb")
    val SERVICE_UUID = UUID.fromString("00009955-0000-1000-8000-00805f9b34fb")
    val CHAR_STATUS_UUID = UUID.fromString("00009954-0000-1000-8000-00805f9b34fb")
    val CHAR_P2P_UUID = UUID.fromString("00009953-0000-1000-8000-00805f9b34fb")

    /**
     * Two bytes that identify this phone. Kept forever, because some phones ignore the first offer
     * from an id they have never seen.
     */
    lateinit var SENDER_ID: ByteArray
        private set

    fun init(context: Context) {
        val prefs = context.getSharedPreferences("app", Context.MODE_PRIVATE)
        var id = prefs.getInt("senderId", 0)
        if (id !in 1..0xffff) {
            id = Random().nextInt(0xffff) + 1
            prefs.edit { putInt("senderId", id) }
        }
        SENDER_ID = byteArrayOf((id shr 8).toByte(), id.toByte())
    }

    private val HSCD_MARK = "HSC".toByteArray()

    /** Our id, then a mark and our brand code in bytes other brands leave unused. */
    fun brandFrame(brandCode: Int): ByteArray = SENDER_ID + HSCD_MARK + brandCode.toByte()

    /** The brand code of another HSCD phone, or null if it isn't one. */
    fun hscdBrandCode(frame: ByteArray): Int? =
        if (frame.size == 6 && frame.copyOfRange(2, 5).contentEquals(HSCD_MARK)) {
            frame[5].toInt() and 0xff
        } else null

    fun getSenderId(): String {
        val senderIdRaw = (SENDER_ID[0].toInt() and 0xff shl 8) or (SENDER_ID[1].toInt() and 0xff)
        return String.format("%04x", senderIdRaw)
    }
}