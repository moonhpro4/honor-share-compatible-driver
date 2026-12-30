package app.hscd.utils

import java.util.Random
import java.util.UUID

object DeviceUtils {
    val HONOR_IDS = 80..89
    const val DEFAULT_HONOR_ID = 81
    private const val NO_BRAND = 0xff

    /** 16-bit id announced over Bluetooth: 5 GHz support, then the brand number. */
    fun brandUuid(honorId: Int?): UUID =
        UUID.fromString("000001%02x-0000-1000-8000-00805f9b34fb".format(honorId ?: NO_BRAND))

    private val alphabet =
        "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz".toCharArray()

    fun deviceNameById(id: Byte): String? {
        return when (id) {
            in 10..19 -> {
                if (id.toInt() == 11) {
                    "realme"
                } else {
                    "OPPO"
                }
            }

            in 20..29 -> {
                "vivo"
            }

            in 30..39 -> {
                "Xiaomi"
            }

            in 41..45 -> {
                "OnePlus"
            }

            in 50..59 -> {
                "Meizu"
            }

            in 70..75 -> {
                "Samsung"
            }

            in 60..69 -> "ZTE"
            in 80..89 -> "Honor"
            in 90..99 -> "ASUS"

            in 100..109 -> {
                "Lenovo"
            }

            else -> null
        }
    }

    fun getRandomChars(len: Int): String {
        val sb = StringBuilder()
        val rand = Random()
        repeat(len) {
            sb.append(alphabet[rand.nextInt(alphabet.size)])
        }
        return sb.toString()
    }
}