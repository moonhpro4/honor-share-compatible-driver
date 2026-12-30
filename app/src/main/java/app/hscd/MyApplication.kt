package app.hscd

import app.hscd.utils.BleUtils
import app.hscd.utils.Diag
import android.app.Application
import android.util.Log
import app.hscd.utils.NotificationUtils
import app.hscd.utils.ShareShortcut
import app.hscd.utils.TAG
import java.util.concurrent.atomic.AtomicBoolean

class MyApplication : Application() {
    private val isBusy = AtomicBoolean()

    override fun onCreate() {
        super.onCreate()

        instance = this

        Diag.init(this)
        BleUtils.init(this)
        NotificationUtils.createChannels(this)
        if (BuildConfig.FLAVOR != "tv") ShareShortcut.publish(this)
    }

    fun setBusy() = if (isBusy.compareAndSet(false, true)) {
        Log.i(TAG, "Setting busy flag")
        true
    } else {
        false
    }

    fun clearBusy() {
        Log.i(TAG, "Clearing busy flag")
        isBusy.set(false)
    }

    fun getBusy() = isBusy.get()

    companion object {
        private var instance: MyApplication? = null

        fun getInstance() = instance!!
    }
}