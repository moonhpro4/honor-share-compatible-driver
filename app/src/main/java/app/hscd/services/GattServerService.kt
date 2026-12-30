package app.hscd.services


import android.annotation.SuppressLint
import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertisingSet
import android.bluetooth.le.AdvertisingSetCallback
import android.bluetooth.le.AdvertisingSetParameters
import android.bluetooth.le.BluetoothLeAdvertiser
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.ParcelUuid
import android.util.Log
import androidx.core.app.NotificationCompat
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import app.hscd.AppSettings
import app.hscd.BleSecurity
import app.hscd.BuildConfig
import app.hscd.R
import app.hscd.models.DeviceInfo
import app.hscd.models.P2pInfo
import app.hscd.utils.BleUtils
import app.hscd.utils.PendingWrite
import app.hscd.utils.getReceiverFlags
import app.hscd.utils.JsonWithUnknownKeys
import app.hscd.utils.NotificationUtils
import app.hscd.utils.ServiceState
import app.hscd.utils.ShizukuUtils
import app.hscd.utils.TAG
import app.hscd.utils.checkBluetoothPermissions
import app.hscd.utils.registerInternalBroadcastReceiver
import java.util.Arrays
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min

class GattServerService : Service() {
    private lateinit var btManager: BluetoothManager
    private var btAdvertiser: BluetoothLeAdvertiser? = null

    private var advertisingSet: AdvertisingSet? = null

    private val localDeviceInfoLock = Object()
    private var localDeviceInfo = DeviceInfo(
        0, BleSecurity.getEncodedPublicKey(), "02:00:00:00:00:00", BleUtils.CATSHARE_COMPAT_VERSION
    )
    private var localDeviceStatusBytes = Json.encodeToString(localDeviceInfo).toByteArray()

    private val internalReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ServiceState.ACTION_QUERY_RECEIVER_STATE -> {
                    context.sendBroadcast(ServiceState.getUpdateIntent(true))
                }

                ServiceState.ACTION_STOP_SERVICE -> {
                    Log.i(GattServerService.TAG, "Received ACTION_STOP_SERVICE")
                    AppSettings(context).enabled = false
                    stopSelf()
                }
            }
        }
    }
    private var internalReceiverRegistered = false

    /** Turning Bluetooth off kills the advertisement, so bring it back when Bluetooth returns. */
    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                BluetoothAdapter.STATE_ON -> startAdv()
                BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> stopAdv()
            }
        }
    }
    private var bluetoothReceiverRegistered = false

    private val advSetCallback = object : AdvertisingSetCallback() {
        override fun onAdvertisingSetStarted(
            advertisingSet: AdvertisingSet?, txPower: Int, status: Int
        ) {
            if (status == ADVERTISE_SUCCESS) {
                this@GattServerService.advertisingSet = advertisingSet
            } else {
                Log.e(TAG, "Advertising failed: $status")
            }
        }
    }

    private var gattServer: BluetoothGattServer? = null

    @SuppressLint("MissingPermission")
    private val gattServerCallback = object : BluetoothGattServerCallback() {
        private val pendingWrites = ConcurrentHashMap<String, PendingWrite>()

        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                pendingWrites.remove(device.address)
            }
        }

        override fun onCharacteristicReadRequest(
            device: BluetoothDevice,
            requestId: Int,
            offset: Int,
            characteristic: BluetoothGattCharacteristic
        ) {
            if (characteristic.uuid != BleUtils.CHAR_STATUS_UUID) {
                gattServer?.sendResponse(device, requestId, 257, 0, null)
                return
            }

            val data = synchronized(localDeviceInfoLock) {
                if (offset < localDeviceStatusBytes.size) {
                    localDeviceStatusBytes.copyOfRange(offset, localDeviceStatusBytes.size)
                } else {
                    null
                }
            }

            gattServer?.sendResponse(device, requestId, 0, 0, data)
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray
        ) {
            if (characteristic.uuid != BleUtils.CHAR_P2P_UUID) {
                if (responseNeeded) {
                    gattServer?.sendResponse(device, requestId, 257, 0, null)
                }
                return
            }

            // Anyone nearby can write here, so never trust the offset or length.
            if (preparedWrite) {
                val ok = pendingWrites.getOrPut(device.address) { PendingWrite() }
                    .put(offset, value)
                if (responseNeeded) {
                    val status = if (ok) {
                        BluetoothGatt.GATT_SUCCESS
                    } else {
                        BluetoothGatt.GATT_INVALID_OFFSET
                    }
                    gattServer?.sendResponse(device, requestId, status, offset, value)
                }
                return
            }

            if (responseNeeded) {
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
            }
            handleP2pInfo(value)
        }

        override fun onExecuteWrite(device: BluetoothDevice, requestId: Int, execute: Boolean) {
            val pending = pendingWrites.remove(device.address)
            gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
            if (execute && pending != null) {
                handleP2pInfo(pending.bytes())
            }
        }
    }

    private fun handleP2pInfo(data: ByteArray) {
        try {
            var p2pInfo: P2pInfo = JsonWithUnknownKeys.decodeFromString(data.decodeToString())
            val ecKey = p2pInfo.key
            if (ecKey != null) {
                val cipher = BleSecurity.deriveSessionKey(ecKey)
                p2pInfo = P2pInfo(
                    id = BleUtils.getSenderId(),
                    ssid = cipher.decrypt(p2pInfo.ssid),
                    psk = cipher.decrypt(p2pInfo.psk),
                    mac = cipher.decrypt(p2pInfo.mac),
                    port = p2pInfo.port,
                    key = null,
                    catShare = BleUtils.CATSHARE_COMPAT_VERSION,
                )
            }
            startService(P2pReceiverService.getIntent(this, p2pInfo))
        } catch (e: Exception) {
            Log.e(TAG, "Ignoring malformed share request", e)
        }
    }

    override fun onCreate() {
        super.onCreate()

        if (!checkBluetoothPermissions()) {
            stopSelf()
            return
        }

        btManager = getSystemService(BluetoothManager::class.java)

        try {
            startForeground(
                NotificationUtils.GATT_SERVER_FG_ID,
                createNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            )
        } catch (e: Exception) {
            if (Build.VERSION.SDK_INT >= 31 && e is ForegroundServiceStartNotAllowedException) {
                Log.e(TAG, "Service startup not allowed", e)
            } else {
                Log.e(TAG, "Service startup failed", e)
            }
            stopSelf()
            return
        }

        ShizukuUtils.getMacAddress(this, "p2p0") {
            if (it != null) {
                updateMacAddress(it)
            }
        }

        registerReceiver(
            bluetoothReceiver,
            IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            getReceiverFlags()
        )
        bluetoothReceiverRegistered = true
        startAdv()

        registerInternalBroadcastReceiver(internalReceiver, IntentFilter().apply {
            addAction(ServiceState.ACTION_QUERY_RECEIVER_STATE)
            addAction(ServiceState.ACTION_STOP_SERVICE)
        })
        internalReceiverRegistered = true
        sendBroadcast(ServiceState.getUpdateIntent(true))
    }

    private fun createNotification(): Notification {
        val pi = PendingIntent.getBroadcast(
            this,
            0,
            ServiceState.getStopIntent(),
            PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, NotificationUtils.RECEIVER_FG_CHAN_ID)
            .setSmallIcon(R.drawable.ic_bluetooth_searching)
            .setContentTitle(getString(R.string.noti_receiver_title))
            .setContentText(getString(R.string.discoverable_desc))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(R.drawable.ic_close, getString(R.string.stop), pi)
            .build()
    }

    override fun onBind(intent: Intent): IBinder? {
        return null
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // The name may have changed since we started advertising.
        if (intent?.getBooleanExtra(EXTRA_REFRESH, false) == true) {
            stopAdv()
            startAdv()
        }
        return START_STICKY
    }

    fun startAdv() {
        if (gattServer != null) return
        val adapter = btManager.adapter
        if (adapter == null || !adapter.isEnabled) {
            Log.i(TAG, "Bluetooth is off, waiting for it")
            NotificationUtils.showBluetoothToast(this)
            return
        }
        val advertiser = adapter.bluetoothLeAdvertiser ?: return
        btAdvertiser = advertiser

        val advData = AdvertiseData.Builder().apply {
            addServiceUuid(ParcelUuid(BleUtils.ADV_SERVICE_UUID))
            addServiceData(
                ParcelUuid.fromString(
                    String.format(
                        "000001ff-0000-1000-8000-00805f9b34fb",
                        java.lang.Byte.valueOf(0),
                        java.lang.Byte.valueOf(0),
                    )
                ), Arrays.copyOfRange(BleUtils.RANDOM_DATA, 0, 6)
            )
        }.build()
        val scanRespData = AdvertiseData.Builder().apply {
            val data = ByteArray(27)
            System.arraycopy(ByteArray(8), 0, data, 0, 8)
            System.arraycopy(BleUtils.RANDOM_DATA, 0, data, 8, 2)

            val name = AppSettings(this@GattServerService).deviceName
            var nameBytes = name.toByteArray(Charsets.UTF_8)
            if (nameBytes.size > 15) {
                var str = String(nameBytes.copyOf(15), Charsets.UTF_8)
                var length = str.length - 1

                // Scan backwards for char boundary
                while (length >= 0 && !name.startsWith(str)) {
                    str = str.substring(0, length)
                    length -= 1
                }

                nameBytes = (str + "\t").toByteArray(Charsets.UTF_8)
            }
            System.arraycopy(nameBytes, 0, data, 10, min(nameBytes.size, 16))

            data[26] = 1

            addServiceData(ParcelUuid.fromString("0000ffff-0000-1000-8000-00805f9b34fb"), data)
        }.build()

        val params = AdvertisingSetParameters.Builder().apply {
            setLegacyMode(true)
            setConnectable(true)
            setScannable(true)
            setInterval(160)
            setTxPowerLevel(1)
        }.build()

        try {
            advertiser.startAdvertisingSet(
                params, advData, scanRespData, null, null, 0, 0, advSetCallback
            )

            gattServer = btManager.openGattServer(this, gattServerCallback)?.apply {
                addService(buildGattService())
            }
        } catch (e: SecurityException) {
            Log.e(TAG, "Got SecurityException when trying to advertise", e)
            stopSelf()
        }
    }

    private fun buildGattService(): BluetoothGattService {
        val svc = BluetoothGattService(
            BleUtils.SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY
        )
        svc.addCharacteristic(
            BluetoothGattCharacteristic(BleUtils.CHAR_STATUS_UUID, 10, 17)
        )
        svc.addCharacteristic(
            BluetoothGattCharacteristic(BleUtils.CHAR_P2P_UUID, 10, 17)
        )
        return svc
    }

    @SuppressLint("MissingPermission")
    override fun onDestroy() {
        super.onDestroy()
        if (internalReceiverRegistered) {
            unregisterReceiver(internalReceiver)
        }
        if (bluetoothReceiverRegistered) {
            unregisterReceiver(bluetoothReceiver)
        }
        sendBroadcast(ServiceState.getUpdateIntent(false))
        stopAdv()
    }

    @SuppressLint("MissingPermission")
    private fun stopAdv() {
        try {
            btAdvertiser?.stopAdvertisingSet(advSetCallback)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to stop advertising", e)
        }
        advertisingSet = null


        try {
            gattServer?.close()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to stop GATT server", e)
        }
        gattServer = null
    }

    private fun updateMacAddress(mac: String) {
        Log.i(TAG, "Updating local MAC address to $mac")
        synchronized(localDeviceInfoLock) {
            localDeviceInfo = DeviceInfo(
                state = localDeviceInfo.state,
                mac = mac,
                key = localDeviceInfo.key,
                catShare = BleUtils.CATSHARE_COMPAT_VERSION,
            )
            localDeviceStatusBytes = Json.encodeToString(localDeviceInfo).toByteArray()
        }
    }

    companion object {
        private const val EXTRA_REFRESH = "refresh"

        fun getIntent(context: Context): Intent {
            return Intent(context, GattServerService::class.java)
        }

        /** Start advertising again so a changed device name takes effect. */
        fun refresh(context: Context) {
            context.startService(getIntent(context).putExtra(EXTRA_REFRESH, true))
        }

        fun start(context: Context) {
            AppSettings(context).enabled = true
            context.startService(getIntent(context))
        }

        fun stop(context: Context) {
            AppSettings(context).enabled = false
            context.stopService(getIntent(context))
        }
    }
}