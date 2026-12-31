package id.surya.smartteleprompter.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder

// One producer owns offer/flush/reset. Only the worker advances the read index.
class AudioTap(val rate: Int, val channels: Int, slots: Int = 30) {
    val queue = PcmQueue(rate, channels, slots)
    fun offer(source: ByteBuffer): ByteBuffer {
        queue.copy(source)
        return source
    }
    fun flush() = queue.invalidate()
    fun reset() = queue.invalidate()
}

class PcmQueue(rate: Int, channels: Int, capacity: Int = 30) {
    init {
        require(rate in 8000..96000 && channels in 1..2)
    }
    private val frameBytes = channels * 2
    private val slots = Array(capacity.also { require(it in 1..500) }) {
        ByteBuffer.allocate(rate / 100 * frameBytes).order(ByteOrder.nativeOrder())
    }
    private val timestamps = LongArray(slots.size)
    internal var lastReadNanos = 0L
        private set
    private val epochs = LongArray(slots.size)
    @Volatile private var written = 0L
    @Volatile private var consumed = 0L
    @Volatile var generation = 0L
        private set

    internal val queuedSlots: Long get() = written - consumed

    internal fun invalidate() { generation++ }

    // Consumer only. A paused reader has no use for any published slots.
    internal fun discardQueued() { consumed = written }

    internal fun discardInvalid() {
        val end = written
        while (consumed < end && epochs[(consumed % slots.size).toInt()] != generation) {
            consumed++
        }
    }

    internal enum class CopyResult { COPIED, INVALID, FULL }

    internal fun copy(source: ByteBuffer): CopyResult {
        var offset = source.position()
        val length = source.remaining()
        val capacity = slots.first().capacity()
        if (length % frameBytes != 0 || length > (slots.size - (written - consumed)) * capacity) {
            invalidate()
            return if (length % frameBytes != 0) CopyResult.INVALID else CopyResult.FULL
        }
        val captured = System.nanoTime()
        while (offset < source.limit()) {
            val index = (written % slots.size).toInt()
            val slot = slots[index]
            val size = minOf(capacity, source.limit() - offset)
            slot.clear()
            // Absolute reads preserve the caller's mark, position and limit.
            for (i in 0 until size) slot.put(source.get(offset + i))
            slot.flip()
            timestamps[index] = captured
            epochs[index] = generation
            written++
            offset += size
        }
        return CopyResult.COPIED
    }

    // Borrowed until the callback returns. Recheck generation before publishing results.
    fun read(process: (ByteBuffer, Long) -> Unit): Boolean {
        val end = written
        while (consumed < end) {
            val index = (consumed % slots.size).toInt()
            val epoch = epochs[index]
            try {
                if (epoch == generation) {
                    lastReadNanos = timestamps[index]
                    process(slots[index], epoch)
                    return true
                }
            } finally {
                consumed++
            }
        }
        return false
    }
}
