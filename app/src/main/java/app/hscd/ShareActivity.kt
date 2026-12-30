package app.hscd

import java.util.concurrent.ConcurrentHashMap
import android.os.SystemClock
import kotlinx.coroutines.delay
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.res.pluralStringResource
import app.hscd.ui.DevicePicker
import app.hscd.services.GattServerService
import app.hscd.utils.LinkFile
import app.hscd.utils.Diag
import app.hscd.utils.SendTracker
import app.hscd.utils.SendPhase
import app.hscd.ui.SendingScreen
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.collectAsState
import android.app.Activity
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Intent
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.ParcelUuid
import android.provider.MediaStore
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.hscd.models.DiscoveredDevice
import app.hscd.models.FileInfo
import app.hscd.models.TaskInfo
import app.hscd.services.P2pSenderService
import app.hscd.ui.theme.HscdTheme
import app.hscd.utils.BleUtils
import app.hscd.utils.Brands
import app.hscd.utils.DeviceUtils
import app.hscd.utils.NotificationUtils
import app.hscd.utils.TAG
import java.nio.ByteBuffer
import kotlin.random.Random

class ShareActivity : ComponentActivity() {
    private lateinit var bluetoothManager: BluetoothManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        bluetoothManager = getSystemService(BluetoothManager::class.java)
        val adapter = bluetoothManager.adapter
        if (adapter == null || !adapter.isEnabled) {
            NotificationUtils.showBluetoothToast(this)
            finish()
            return
        }

        val wifiManager = getSystemService(WifiManager::class.java)
        if (!wifiManager.isWifiEnabled) {
            NotificationUtils.showWifiToast(this)
            finish()
            return
        }

        val fileInfos = try {
            if (intent.action == Intent.ACTION_SEND) {
                @Suppress("DEPRECATION") val uri = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                if (uri != null) {
                    listOf(uri).mapNotNull { extractFileInfo(it) }
                } else {
                    // Other brands receive this as a small text file, so describe it as one.
                    val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
                    val title = intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT)
                        ?: intent.getCharSequenceExtra(Intent.EXTRA_TITLE)
                    val link = LinkFile.from(text, title?.toString(), getString(R.string.link_open))
                    val content = link?.content ?: text
                    if (text.isEmpty()) emptyList() else listOf(
                        FileInfo(
                            Uri.EMPTY, link?.name ?: "sharedText.txt",
                            if (link != null) "text/html" else "text/plain",
                            content.toByteArray().size.toLong(), text, content
                        )
                    )
                }
            } else {
                @Suppress("DEPRECATION") val uris = intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                uris?.mapNotNull { extractFileInfo(it) } ?: emptyList()
            }
        } catch (e: Throwable) {
            Log.e("ShareActivity", "Failed to extract file info", e)
            Toast.makeText(this, R.string.no_file_shared, Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        if (fileInfos.isEmpty()) {
            Toast.makeText(this, R.string.no_file_shared, Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        Log.i(TAG, "Shared ${fileInfos.size} files")

        enableEdgeToEdge()
        setContent {
            HscdTheme {
                ShareActivityContent(fileInfos)
            }
        }
    }

    private fun extractFileInfo(uri: Uri): FileInfo? {
        val cr = contentResolver
        val proj = arrayOf(
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.SIZE
        )
        return cr.query(uri, proj, null, null)?.use {
            if (it.moveToFirst()) {
                val mimeIndex = it.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
                FileInfo(
                    uri,
                    it.getString(it.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)),
                    if (mimeIndex < 0) {
                        "application/octet-stream"
                    } else {
                        it.getString(mimeIndex)
                    },
                    it.getLong(it.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)),
                    null
                )
            } else {
                null
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareActivityContent(files: List<FileInfo>) {
    val context = LocalContext.current
    var sendingTask by rememberSaveable { mutableStateOf<Int?>(null) }
    val sendState by SendTracker.state.collectAsState()
    val current = sendState
    if (current != null && current.taskId == sendingTask) {
        SendingScreen(
            state = current,
            onCancel = { P2pSenderService.requestCancel(context, current.taskId) },
            onClose = {
                if (current.phase == SendPhase.FAILED) {
                    sendingTask = null
                } else {
                    (context as? Activity)?.finish()
                }
            }
        )
        return
    }

    val discoveredDevices = deviceScanner()

    Scaffold(
        topBar = {
            TopAppBar(title = { Text(text = stringResource(R.string.choose_recipient)) })
        }
    ) { innerPadding ->
        Column(Modifier.padding(innerPadding)) {
            Text(
                if (discoveredDevices.isEmpty()) {
                    stringResource(R.string.scanning_desc)
                } else {
                    pluralStringResource(R.plurals.items_selected, files.size, files.size)
                },
                modifier = Modifier.padding(horizontal = 16.dp)
            )
            DevicePicker(discoveredDevices, onPick = {
                val task = TaskInfo(id = Random.nextInt(), device = it, files = files)
                if (P2pSenderService.startTaskChecked(context, task)) {
                    sendingTask = task.id
                }
            }, modifier = Modifier.weight(1f))
        }
    }
}

/** Phones announce themselves several times a second, so this long means gone. */
private const val OUT_OF_REACH_MS = 8000L

@SuppressLint("MissingPermission")
@Composable
fun deviceScanner(): List<DiscoveredDevice> {
    val context = LocalContext.current
    var discoveredDevices by remember { mutableStateOf(emptyList<DiscoveredDevice>()) }
    val lastSeen = remember { ConcurrentHashMap<String, Long>() }

    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            val limit = SystemClock.elapsedRealtime() - OUT_OF_REACH_MS
            discoveredDevices = discoveredDevices.filter { (lastSeen[it.id] ?: 0) > limit }
        }
    }

    LifecycleResumeEffect(context) {
        val manager = context.getSystemService(BluetoothManager::class.java)
        val adapter = manager.adapter
        val devicesLock = Object()

        val seenBrands = mutableSetOf<Int?>()
        val callback = object : ScanCallback() {
            override fun onScanFailed(errorCode: Int) {
                Diag.log("scan failed: $errorCode")
            }

            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val record = result.scanRecord ?: return
                var supports5Ghz = false
                var deviceName: String? = null
                var brandId: Byte? = null
                var senderId: String? = null
                var hscdCode: Int? = null

                for ((uuid, data) in record.serviceData.entries) {
                    when (data.size) {
                        6 -> {
                            // UUID contains brand and 5GHz flag
                            val buf = ByteBuffer.allocate(16)
                            buf.putLong(uuid.uuid.mostSignificantBits)
                            buf.putLong(uuid.uuid.leastSignificantBits)
                            val arr = buf.array()
                            supports5Ghz = arr[2].toInt() == 1
                            brandId = arr[3]
                            hscdCode = BleUtils.hscdBrandCode(data)
                        }

                        27 -> {
                            // Data contains device name and ID
                            val nameBuf = mutableListOf<Byte>()
                            for (i in 10..25) {
                                if (data[i].toInt() != 0) {
                                    nameBuf.add(data[i])
                                } else {
                                    break
                                }
                            }

                            val senderIdRaw = (data[8].toInt() and 0xff shl 8) or (data[9].toInt() and 0xff)
                            senderId = String.format("%04x", senderIdRaw)

                            if (nameBuf.isEmpty()) return
                            var name = nameBuf.toByteArray().decodeToString()
                            if (name.last() == '\t') {
                                name = name.removeSuffix("\t") + "..."
                            }
                            deviceName = name
                        }
                    }
                }

                if (deviceName == null || senderId == null) {
                    return
                }

                val settings = AppSettings(MyApplication.getInstance())
                val id = brandId?.toInt()?.and(0xff)
                if (seenBrands.add(id)) {
                    val frames = record.serviceData.entries.joinToString { (uuid, data) ->
                        "${uuid.toString().substring(4, 8)}:${data.size}"
                    }
                    Diag.log("scan: found a phone with brand number $id, frames $frames")
                }
                if (id != null && hscdCode == null && settings.honorBrand == null) {
                    DeviceUtils.honorBrandOf(deviceName, id)?.let {
                        Diag.log("scan: copied Honor brand number $it")
                        settings.honorBrand = it
                        if (settings.enabled) GattServerService.refresh(MyApplication.getInstance())
                    }
                }
                val brand = when {
                    hscdCode == Brands.PLAIN_HSCD -> "HSCD"
                    hscdCode != null -> Brands.byCode(hscdCode)?.name
                    id != null && id == settings.honorBrand -> "Honor"
                    else -> Brands.ofNearby(deviceName, id?.let { DeviceUtils.deviceNameById(it.toByte()) })
                }
                lastSeen[senderId] = SystemClock.elapsedRealtime()

                val newDevice = DiscoveredDevice(
                    result.device, senderId, deviceName, brand, supports5Ghz, hscdCode != null
                )
                var replaced = false
                synchronized(devicesLock) {
                    val newList = discoveredDevices.map {
                        if (it.id == senderId) {
                            replaced = true
                            newDevice
                        } else {
                            it
                        }
                    }.toMutableList()
                    if (!replaced) {
                        newList.add(newDevice)
                    }
                    discoveredDevices = newList
                }
            }
        }

        var startedScanner: BluetoothLeScanner? = null

        if (adapter != null) {
            val scanner = adapter.bluetoothLeScanner
            val filters = listOf(
                ScanFilter.Builder().setServiceUuid(ParcelUuid(BleUtils.ADV_SERVICE_UUID)).build(),
                ScanFilter.Builder().setServiceUuid(ParcelUuid(BleUtils.ADV_SERVICE_UUID_ALT)).build()
            )
            val settings =
                ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()

            try {
                scanner.startScan(filters, settings, callback)
                startedScanner = scanner
                Log.d(TAG, "Started scanning")
            } catch (e: SecurityException) {
                Log.e(TAG, "Failed to start scan", e)
            }
        }

        onPauseOrDispose {
            try {
                startedScanner?.stopScan(callback)
                Log.d(TAG, "Stopped scanning")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to stop scan", e)
            }
        }
    }

    return discoveredDevices
}