package app.hscd.tv

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.hscd.AppSettings
import app.hscd.R
import app.hscd.services.GattServerService
import app.hscd.services.P2pReceiverService
import app.hscd.ui.theme.HscdTheme
import app.hscd.utils.Diag
import app.hscd.utils.checkBluetoothPermissions
import app.hscd.utils.checkP2pPermissions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class TvActivity : ComponentActivity() {
    private lateinit var network: TvNetwork
    private lateinit var files: TvFiles
    private lateinit var server: TvServer
    private var state by mutableStateOf(TvState())
    private var afterPermission: (() -> Unit)? = null

    private val permissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            val next = afterPermission
            afterPermission = null
            if (it.values.all { ok -> ok }) next?.invoke()
            else Toast.makeText(this, R.string.permission_needed, Toast.LENGTH_LONG).show()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A sleeping TV would drop the transfer.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        network = TvNetwork(applicationContext)
        files = TvFiles(applicationContext)
        server = TvServer(files, AppSettings(this).deviceName)
        lifecycleScope.launch(Dispatchers.IO) {
            val ok = runCatching { server.start() }.onFailure { Diag.log("tv: no server", it) }.isSuccess
            withContext(Dispatchers.Main) {
                state = state.copy(page = if (ok) "${server.port}/${server.code}" else null, serverFailed = !ok)
            }
        }
        takeShared(intent)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { server.incoming.collect { state = state.copy(incoming = it) } }
                launch { P2pReceiverService.asking.collect { state = state.copy(asking = it) } }
                launch { server.received.collect { loadFiles() } }
                launch {
                    while (true) {
                        val address = withContext(Dispatchers.IO) { network.homeAddress() }
                        state = state.copy(address = address, honor = honorState(), hasWifi = network.hasWifi)
                        delay(2000)
                    }
                }
                launch {
                    // Honor Share transfers don't go through our server.
                    while (true) {
                        delay(5000)
                        loadFiles()
                    }
                }
            }
        }

        setContent {
            HscdTheme(darkTheme = true) {
                TvScreen(
                    state,
                    onOwnWifi = ::toggleOwnWifi,
                    onHonor = ::toggleHonor,
                    onOpenOther = ::openElsewhere,
                    onDelete = { f ->
                        lifecycleScope.launch {
                            withContext(Dispatchers.IO) { runCatching { files.delete(f) } }
                            loadFiles()
                        }
                    },
                    onAnswer = { a, yes -> P2pReceiverService.answer(this, a.taskId, yes) }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeShared(intent)
    }

    override fun onResume() {
        super.onResume()
        if (AppSettings(this).enabled && honorState() != Honor.NO_BLUETOOTH && checkBluetoothPermissions()) {
            startService(GattServerService.getIntent(this))
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (state.ownWifi != null) network.stopOwnWifi()
        Thread { server.stop() }.start()
    }

    private suspend fun loadFiles() {
        val list = withContext(Dispatchers.IO) { runCatching { files.list() }.getOrDefault(emptyList()) }
        state = state.copy(files = list)
    }

    /** Something shared from another app on the TV: put it on the page for phones to download. */
    private fun takeShared(intent: Intent) {
        val uris = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            )

            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(
                intent, Intent.EXTRA_STREAM, Uri::class.java
            ).orEmpty()

            else -> return
        }
        // Only files handed over by an app, never paths into our own storage.
        val offers = uris.filter { it.scheme == "content" && it.authority?.startsWith(packageName) != true }
            .map(files::offer)
        server.offers.value = offers
        state = state.copy(offered = offers.size)
    }

    private fun honorState(): Honor {
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)) {
            return Honor.NO_BLUETOOTH
        }
        return when {
            !adapter.isEnabled || adapter.bluetoothLeAdvertiser == null -> Honor.UNSUPPORTED
            AppSettings(this).enabled && checkBluetoothPermissions() -> Honor.ON
            else -> Honor.OFF
        }
    }

    private fun toggleHonor() {
        if (state.honor == Honor.ON) {
            GattServerService.stop(this)
            state = state.copy(honor = Honor.OFF)
            return
        }
        val needed = if (Build.VERSION.SDK_INT >= 31) {
            listOf(
                Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT
            )
        } else emptyList()
        withPermissions(checkBluetoothPermissions() && checkP2pPermissions(), needed) {
            GattServerService.start(this)
            state = state.copy(honor = honorState())
        }
    }

    private fun toggleOwnWifi() {
        if (state.ownWifi != null) {
            network.stopOwnWifi()
            state = state.copy(ownWifi = null)
            return
        }
        if (state.makingWifi) return
        if (!network.wifiOn) {
            Toast.makeText(this, R.string.tv_wifi_off, Toast.LENGTH_LONG).show()
            return
        }
        withPermissions(checkP2pPermissions(), emptyList()) {
            state = state.copy(makingWifi = true)
            lifecycleScope.launch {
                val own = network.startOwnWifi()
                state = state.copy(makingWifi = false, ownWifi = own)
                if (own == null) {
                    Toast.makeText(this@TvActivity, R.string.tv_wifi_failed, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun withPermissions(granted: Boolean, extra: List<String>, action: () -> Unit) {
        if (granted) return action()
        afterPermission = action
        val wifi = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.NEARBY_WIFI_DEVICES
        else Manifest.permission.ACCESS_FINE_LOCATION
        permissions.launch((extra + wifi).toTypedArray())
    }

    private fun openElsewhere(f: TvFile) {
        try {
            startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(f.uri, f.type)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
        } catch (e: RuntimeException) {
            Toast.makeText(this, R.string.tv_no_app, Toast.LENGTH_LONG).show()
        }
    }
}
