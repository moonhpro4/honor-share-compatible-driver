package app.hscd

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.content.SharedPreferences
import androidx.core.content.edit

class AppSettings(private val context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("app", Context.MODE_PRIVATE)

    var deviceName: String
        get() = prefs.getString("deviceName", null) ?: defaultDeviceName(context)
        set(value) {
            prefs.edit { putString("deviceName", value) }
        }

    /** Go back to following the phone's own name. */
    fun useDefaultDeviceName() = prefs.edit { remove("deviceName") }

    /** First-run setup has been finished. */
    var setupDone: Boolean
        get() = prefs.getBoolean("setupDone", false)
        set(value) = prefs.edit { putBoolean("setupDone", value) }

    /** The user wants this phone to be visible; survives reboots. */
    var enabled: Boolean
        get() = prefs.getBoolean("enabled", false)
        set(value) = prefs.edit { putBoolean("enabled", value) }

    var verbose: Boolean
        get() = prefs.getBoolean("verbose", false)
        set(value) {
            prefs.edit { putBoolean("verbose", value) }
        }

    /** Honor phones draw their own blue icon for phones that announce an Honor brand number. */
    var honorIcon: Boolean
        get() = prefs.getBoolean("honorIcon", true)
        set(value) = prefs.edit { putBoolean("honorIcon", value) }

    /** Brand number copied from a real Honor phone, or typed in. Null until we know it. */
    var honorBrand: Int?
        get() = prefs.getInt("honorBrand", 0).takeIf { it in 1..254 }
        set(value) = prefs.edit { putInt("honorBrand", value ?: 0) }

    /** Brand icon other HSCD phones show for this one. Null means work it out. */
    var brandCode: Int?
        get() = prefs.getInt("brandCode", -1).takeIf { it >= 0 }
        set(value) = prefs.edit { putInt("brandCode", value ?: -1) }

    var autoAccept: Boolean
        get() = prefs.getBoolean("autoAccept", false)
        set(value) {
            prefs.edit { putBoolean("autoAccept", value) }
        }

    companion object {
        fun defaultDeviceName(context: Context): String =
            Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
                ?.takeIf { it.isNotBlank() }
                ?: Build.MODEL?.takeIf { it.isNotBlank() }
                ?: context.getString(R.string.device_name_default_value)
    }
}
