package app.hscd.models

import kotlinx.serialization.Serializable

@Serializable
data class DeviceInfo(
    val state: Int = 0,
    val key: String? = null,
    val mac: String = "",
    val catShare: Int? = null,
)
