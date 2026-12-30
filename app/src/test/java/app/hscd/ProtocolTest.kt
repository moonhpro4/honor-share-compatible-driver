package app.hscd

import app.hscd.utils.Brands
import app.hscd.utils.LinkFile
import app.hscd.utils.DeviceUtils
import kotlinx.serialization.json.Json
import java.net.InetAddress
import app.hscd.utils.jsonPart
import app.hscd.utils.WireJson
import app.hscd.utils.JsonWithUnknownKeys
import app.hscd.utils.GroupAddress
import app.hscd.models.P2pInfo
import app.hscd.models.DeviceInfo
import app.hscd.utils.PendingWrite
import app.hscd.utils.SendPhase
import app.hscd.utils.SendTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolTest {
    @Test
    fun longWriteIsReassembled() {
        val w = PendingWrite()
        assertTrue(w.put(0, "hello ".toByteArray()))
        assertTrue(w.put(6, "world".toByteArray()))
        assertEquals("hello world", w.bytes().decodeToString())
    }

    @Test
    fun hostileWritesAreRefused() {
        val w = PendingWrite(limit = 8)
        assertFalse(w.put(-1, ByteArray(1)))
        assertFalse(w.put(5, ByteArray(1)))
        assertFalse(w.put(0, ByteArray(9)))
        assertFalse(w.put(Int.MAX_VALUE, ByteArray(9)))
        assertEquals(0, w.bytes().size)
    }

    @Test
    fun wifiDetailsSurviveEncryption() {
        val cipher = BleSecurity.deriveSessionKey(BleSecurity.getEncodedPublicKey())
        assertEquals("DIRECT-ab", cipher.decrypt(cipher.encrypt("DIRECT-ab")))
    }

    @Test
    fun finishedSendIsNotReopenedByLateProgress() {
        SendTracker.begin(1, "Honor")
        SendTracker.sending(1, 5, 10)
        SendTracker.sending(2, 9, 10)
        assertEquals(5L, SendTracker.state.value!!.sent)
        SendTracker.done(1)
        SendTracker.sending(1, 6, 10)
        SendTracker.failed(1, "late")
        assertEquals(SendPhase.DONE, SendTracker.state.value!!.phase)
        assertEquals(10L, SendTracker.state.value!!.sent)
    }

    @Test
    fun requestsWithMissingFieldsAreAccepted() {
        val raw = "\u0000\u0001{\"ssid\":\"DIRECT-ab\",\"psk\":\"12345678\",\"port\":\"8443\",\"new\":1}"
        val info: P2pInfo = JsonWithUnknownKeys.decodeFromString(jsonPart(raw.toByteArray()))
        assertEquals(8443, info.port)
        val status: DeviceInfo = JsonWithUnknownKeys.decodeFromString("{\"state\":0}")
        assertEquals(null, status.key)
    }

    @Test
    fun ourStatusAlwaysCarriesEveryField() {
        assertEquals(
            "{\"state\":0,\"key\":\"k\",\"mac\":\"\",\"catShare\":7}",
            WireJson.encodeToString(DeviceInfo(key = "k", catShare = 7))
        )
    }

    @Test
    fun groupAddressComesFromLinkLocal() {
        fun mac(ip: String) = GroupAddress.fromLinkLocal(InetAddress.getByName(ip))
        assertEquals("36:03:c8:3e:4d:2f", mac("fe80::3403:c8ff:fe3e:4d2f"))
        assertEquals(null, mac("fe80::1234:5678:9abc:def0"))
        assertEquals(null, mac("192.168.49.1"))
    }

    @Test
    fun offerCarriesFrequencyOnlyWhenKnown() {
        val info = P2pInfo(id = "2920", ssid = "s", psk = "p", mac = "m", port = 1, freq = 5180)
        assertEquals(
            "{\"id\":\"2920\",\"ssid\":\"s\",\"psk\":\"p\",\"mac\":\"m\",\"port\":1,\"freq\":5180}",
            Json.encodeToString(info)
        )
        assertEquals(false, "freq" in Json.encodeToString(info.copy(freq = null)))
    }

    @Test
    fun brandNumberIsAnnounced() {
        assertEquals("00000151-0000-1000-8000-00805f9b34fb", DeviceUtils.brandUuid(81).toString())
        assertEquals("000001ff-0000-1000-8000-00805f9b34fb", DeviceUtils.brandUuid(null).toString())
        assertEquals("ZTE", DeviceUtils.deviceNameById(81))
        assertEquals(115, DeviceUtils.honorBrandOf("HONOR X9d", 115))
        assertEquals(null, DeviceUtils.honorBrandOf("Redmi 14C", 115))
        assertEquals(null, DeviceUtils.honorBrandOf("Honor X9d", 31))
        assertEquals(null, DeviceUtils.honorBrandOf("Honor X9d", 255))
    }

    @Test
    fun linksBecomeTappableFiles() {
        val link = LinkFile.from("https://youtu.be/abc?a=1&b=2", "Cats: a <film>", "Open")!!
        assertEquals("Cats  a  film.html", link.name)
        assertEquals(true, "href=\"https://youtu.be/abc?a=1&amp;b=2\"" in link.content)
        assertEquals(false, "<film>" in link.content)
        assertEquals("Link.html", LinkFile.from("https://youtu.be/abc", null, "Open")!!.name)
        assertEquals(null, LinkFile.from("just words", null, "Open"))
        assertEquals(null, LinkFile.from("javascript:alert(1)", null, "Open"))
    }

    @Test
    fun brandCodesAreUniqueAndFitInAByte() {
        val codes = Brands.all.map { it.code }
        assertEquals(codes.size, codes.toSet().size)
        assertEquals(true, codes.all { it in 1..255 && it != Brands.PLAIN_HSCD })
    }

    @Test
    fun phonesAreRecognised() {
        fun d(brand: String, maker: String, model: String) = Brands.detect(brand, maker, model)?.name
        assertEquals("Redmi", d("Redmi", "Xiaomi", "2409BRN2CA"))
        assertEquals("RedMagic", d("nubia", "nubia", "REDMAGIC 9 Pro"))
        assertEquals("ROG", d("asus", "asus", "ASUS_AI2401_A"))
        assertEquals("LG", d("lge", "LGE", "LM-G850"))
        assertEquals("Nokia", d("Nokia", "HMD Global", "Nokia G21"))
        assertEquals("Motorola", d("motorola", "motorola", "moto g84"))
        assertEquals(null, d("google", "Google", "Pixel 8"))
        assertEquals(true, Brands.detect("htc", "HTC", "U12+")!!.hidden)
        assertEquals(false, Brands.detect("TCL", "TCL", "T671H")!!.hidden)
    }

    @Test
    fun nearbyPhonesGetTheRightIcon() {
        assertEquals("Redmi", Brands.ofNearby("Redmi 14C", "Xiaomi"))
        assertEquals("ZTE", Brands.ofNearby("Redmi 14C", "ZTE"))
        assertEquals("Doogee", Brands.ofNearby("DOOGEE V30", null))
        assertEquals("Honor", Brands.ofNearby("Honor X9d", null))
        // Discontinued brands and strangers stay a plug.
        assertEquals(null, Brands.ofNearby("LG Velvet", null))
        assertEquals(null, Brands.ofNearby("Prognosis", null))
    }
}
