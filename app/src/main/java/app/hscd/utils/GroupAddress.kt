package app.hscd.utils

import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface

/**
 * Finds the Wi-Fi address of the group this phone has just created. The receiving phone uses it to
 * pick the right network. Android does not hand it to apps, but the group's own IPv6 link-local
 * address is normally built from it (RFC 4291, appendix A).
 */
object GroupAddress {
    /** Android's stand-in for "any address": the receiver then goes by the network name alone. */
    const val ANY = "02:00:00:00:00:00"

    fun of(interfaceName: String?): String? = try {
        interfaceName?.let { NetworkInterface.getByName(it) }
            ?.inetAddresses?.asSequence()?.firstNotNullOfOrNull { fromLinkLocal(it) }
    } catch (e: Exception) {
        Diag.log("could not read group interface", e)
        null
    }

    fun fromLinkLocal(address: InetAddress): String? {
        if (address !is Inet6Address || !address.isLinkLocalAddress) return null
        val b = address.address
        if (b[11] != 0xff.toByte() || b[12] != 0xfe.toByte()) return null
        val mac = byteArrayOf((b[8].toInt() xor 2).toByte(), b[9], b[10], b[13], b[14], b[15])
        return mac.joinToString(":") { "%02x".format(it) }
    }
}
