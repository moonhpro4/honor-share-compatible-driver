package app.hscd.utils

import android.os.Build
import app.hscd.AppSettings

/**
 * A phone brand. HSCD phones tell each other [code], so codes must never change meaning.
 * Brands that no longer make phones are [hidden]: they show as a plug until switched on in Settings.
 */
class Brand(
    val code: Int, val name: String, val color: Long, keywords: String = "",
    val hidden: Boolean = false, val family: String = name
) {
    val keywords = (listOf(name) + keywords.split(',')).filter { it.isNotBlank() }.map { it.lowercase() }
}

object Brands {
    /** No brand: shown as a plug. */
    const val NONE = 0

    /** What HSCD 1.4 sends, before there were codes ('D' of "HSCD"). */
    const val PLAIN_HSCD = 68

    // More specific names come first: "Redmi" before "Xiaomi".
    val all: List<Brand> = listOf(
        Brand(1, "Samsung", 0xFF1F3BB3, "galaxy"),
        Brand(3, "Redmi", 0xFFC8102E, family = "Xiaomi"),
        Brand(4, "Poco", 0xFF8A6A00, "pocophone", family = "Xiaomi"),
        Brand(2, "Xiaomi", 0xFFD85A00),
        Brand(5, "Honor", 0xFF2F6FED),
        Brand(7, "realme", 0xFF8A6A00, family = "OPPO"),
        Brand(6, "OPPO", 0xFF0A7F45),
        Brand(9, "iQOO", 0xFF3A3F4B, family = "vivo"),
        Brand(8, "vivo", 0xFF3F5BD9),
        Brand(10, "OnePlus", 0xFFD3002A),
        Brand(12, "Motorola", 0xFF35519C, "moto", family = "Lenovo"),
        Brand(11, "Lenovo", 0xFFCB2A20),
        Brand(15, "RedMagic", 0xFFB3121D, "red magic", family = "ZTE"),
        Brand(14, "nubia", 0xFFB5402A, family = "ZTE"),
        Brand(13, "ZTE", 0xFF1B8BCB),
        Brand(16, "TCL", 0xFFC21B2B),
        Brand(18, "Oscal", 0xFF2E7D5B),
        Brand(17, "Blackview", 0xFF2B2F38),
        Brand(19, "Doogee", 0xFFA35B00),
        Brand(20, "Ulefone", 0xFFB23A00),
        Brand(21, "Oukitel", 0xFF9A5200),
        Brand(22, "ROG", 0xFFB0102A, "asus"),
        Brand(23, "Huawei", 0xFFB5122B),
        Brand(24, "Meizu", 0xFF0077B8),
    ) + listOf(
        "LG" to "lge,lg electronics", "BlackBerry" to "rim", "LeEco" to "letv,lemobile", "Dell" to "",
        "Kodak" to "", "Amazon" to "", "HTC" to "", "Nokia" to "hmd global,hmd", "Wileyfox" to "",
        "Lumigon" to "", "Essential" to "essential products", "Nextbit" to "", "Saygus" to "",
        "Turing" to "turing robotic industries", "Gionee" to "", "Coolpad" to "yulong", "Meitu" to "",
        "Smartisan" to "", "ZUK" to "", "360 Mobile" to "360,qiku", "IUNI" to "", "Bluboo" to "",
        "Elephone" to "", "Vernee" to "", "Leagoo" to "", "Homtom" to "", "BQ" to "", "Wiko" to "",
        "Archos" to "", "Yota" to "yota devices,yotaphone", "Vertu" to "", "Razer" to "",
        "RED" to "red digital cinema", "HP" to "hewlett-packard", "Acer" to "", "NEC" to "",
        "Panasonic" to "", "Casio" to "nec casio", "Garmin-Asus" to "garmin", "Gigabyte" to "",
        "Sony Ericsson" to "", "Micromax" to "", "Intex" to "", "Karbonn" to "", "Celkon" to "",
        "Xolo" to "", "YU" to "yureka", "i-mobile" to "", "Cherry Mobile" to "cherry", "Cloudfone" to "",
    ).mapIndexed { i, (name, words) -> Brand(100 + i, name, 0xFF4B5563, words, hidden = true) }

    fun byCode(code: Int?): Brand? = all.firstOrNull { it.code == code }
    fun byName(name: String?): Brand? = all.firstOrNull { it.name == name }

    /** The brand of a phone from what Android says about it. Whole names only: "LG" is not "Algo". */
    fun detect(brand: String, manufacturer: String, model: String): Brand? {
        for (field in listOf(brand, manufacturer)) {
            val f = field.trim().lowercase()
            // Sub-brands often sell under the parent's name, so the model may say more.
            val found = all.firstOrNull { f in it.keywords } ?: continue
            return all.firstOrNull { it.family == found.family && !it.hidden && it.says(model) } ?: found
        }
        return null
    }

    fun detectThisPhone(): Brand? = detect(Build.BRAND, Build.MANUFACTURER, Build.MODEL)

    /** What this phone tells other HSCD phones. Hidden brands have to be switched on first. */
    fun ownCode(settings: AppSettings): Int =
        settings.brandCode ?: detectThisPhone()?.takeIf { !it.hidden }?.code ?: NONE

    /**
     * The brand to draw for a phone found nearby, or null for a plug.
     * @param family brand from the number that phone makers send, which covers several sub-brands
     */
    fun ofNearby(name: String, family: String?): String? {
        val named = all.firstOrNull { !it.hidden && it.says(name) }
        return when {
            family == null -> named?.name
            named != null && named.family == byName(family)?.family -> named.name
            else -> family
        }
    }

    private fun Brand.says(text: String) =
        keywords.any { Regex("(?<![\\p{L}\\d])${Regex.escape(it)}(?!\\p{L})", RegexOption.IGNORE_CASE).containsMatchIn(text) }
}
