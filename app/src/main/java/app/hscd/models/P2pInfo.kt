package app.hscd.models

import android.os.Parcelable
import kotlinx.parcelize.Parcelize
import kotlinx.serialization.Serializable

/** Wi-Fi details the sender writes over Bluetooth. Brands leave out different fields. */
@Serializable
@Parcelize
data class P2pInfo(
    val id: String? = null,
    val ssid: String,
    val psk: String,
    val mac: String = "",
    val port: Int,
    /** Channel the group is on, in MHz. Some phones only look there. */
    val freq: Int? = null,
    val key: String? = null,
    val catShare: Int? = null,
) : Parcelable
