package app.hscd

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import app.hscd.services.GattServerService
import app.hscd.utils.TAG
import app.hscd.utils.checkBluetoothPermissions

/** Turns HSCD back on after a reboot or an app update, if the user had it on. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) return
        if (!AppSettings(context).enabled || !context.checkBluetoothPermissions()) return
        try {
            context.startForegroundService(GattServerService.getIntent(context))
        } catch (e: Exception) {
            Log.e(TAG, "Could not restart after boot", e)
        }
    }
}
