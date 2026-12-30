package app.hscd.tv

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pManager
import android.os.Looper
import app.hscd.utils.Diag
import app.hscd.utils.createGroupSuspend
import app.hscd.utils.removeGroupSuspend
import app.hscd.utils.requestGroupInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address

data class OwnWifi(val name: String, val password: String, val address: String)

class TvNetwork(private val context: Context) {
    private val p2p = context.getSystemService(WifiP2pManager::class.java)
    private val channel by lazy { p2p?.initialize(context, Looper.getMainLooper(), null) }

    val hasWifi get() = context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI)
    val wifiOn get() = context.getSystemService(WifiManager::class.java)?.isWifiEnabled == true

    /** The TV's address on the home network, by Wi-Fi or cable. */
    @Suppress("DEPRECATION")
    fun homeAddress(): String? {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
        return cm.allNetworks.firstNotNullOfOrNull { n ->
            val caps = cm.getNetworkCapabilities(n) ?: return@firstNotNullOfOrNull null
            val local = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            if (!local || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                return@firstNotNullOfOrNull null
            }
            cm.getLinkProperties(n)?.linkAddresses?.map { it.address }
                ?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress && !it.isLinkLocalAddress }
                ?.hostAddress
        }
    }

    /** Wi-Fi made by the TV itself. Phones join it like any other network. Null if it can't. */
    @SuppressLint("MissingPermission")
    suspend fun startOwnWifi(): OwnWifi? {
        val manager = p2p ?: return null
        val ch = channel ?: return null
        val name = "DIRECT-TV-HSCD-" + TvServer.newCode().take(3)
        val password = TvServer.newCode() + TvServer.newCode().take(4)
        return try {
            withTimeoutOrNull(20_000) {
                if (manager.requestGroupInfo(ch) != null) {
                    manager.removeGroupSuspend(ch)
                    delay(500)
                }
                // Every phone can join 2.4 GHz.
                manager.createGroupSuspend(
                    ch, WifiP2pConfig.Builder().setNetworkName(name).setPassphrase(password)
                        .setGroupOperatingBand(WifiP2pConfig.GROUP_OWNER_BAND_2GHZ).build()
                )
                var address: String? = null
                while (address == null) {
                    delay(300)
                    val info = CompletableDeferred<String?>()
                    manager.requestConnectionInfo(ch) {
                        info.complete(it?.takeIf { i -> i.groupFormed && i.isGroupOwner }?.groupOwnerAddress?.hostAddress)
                    }
                    address = info.await()
                }
                OwnWifi(name, password, address)
            }.also {
                Diag.log("tv: own Wi-Fi ready=${it != null}")
                if (it == null) stopOwnWifi()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diag.log("tv: could not make Wi-Fi", e)
            null
        }
    }

    fun stopOwnWifi() {
        channel?.let { p2p?.removeGroup(it, null) }
    }
}
