package app.hscd.utils

import java.util.Random
import java.util.UUID

object DeviceUtils {
    private const val NO_BRAND = 0xff

    /** The number to copy if this looks like a real Honor phone, going by its name. */
    fun honorBrandOf(name: String, id: Int): Int? =
        id.takeIf { it in 1..254 && deviceNameById(it.toByte()) == null && name.contains("honor", true) }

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

            // Seen on an Honor X9d, which drew a ZTE icon for 81.
            in 80..89 -> "ZTE"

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