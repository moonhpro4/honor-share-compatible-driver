package app.hscd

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
}
