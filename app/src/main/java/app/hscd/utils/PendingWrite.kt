package app.hscd.utils

import kotlin.math.max

/** Reassembles a long Bluetooth write that arrives in several prepared chunks. */
class PendingWrite(private val limit: Int = 4096) {
    private var buffer = ByteArray(0)

    /** Returns false, leaving the buffer untouched, if the chunk leaves a gap or is too big. */
    fun put(offset: Int, chunk: ByteArray): Boolean {
        if (offset < 0 || offset > buffer.size || chunk.size > limit - offset) return false
        buffer = buffer.copyOf(max(buffer.size, offset + chunk.size))
        chunk.copyInto(buffer, offset)
        return true
    }

    fun bytes(): ByteArray = buffer
}
