package id.surya.smartteleprompter.speech

import id.surya.smartteleprompter.audio.AudioTap

internal fun freshAudio(capturedNanos: Long, now: Long) = now - capturedNanos in 0L..500_000_000L

internal data class Packet(
    val id: Int, val rate: Int, val channels: Int, val reset: Boolean, val bytes: ByteArray,
    val capturedNanos: Long = 0L, val end: Boolean = false
) {
    fun fresh(now: Long) = freshAudio(capturedNanos, now)
}

// Single consumer thread. Acknowledgments gate IPC, never the producer.
internal class PcmDelivery {
    private var lastTap: AudioTap? = null
    private var generation = -1L
    private var outstanding = false
    private var sequence = 0
    private val staging = ByteArray(10 * 960 * 2 * 2)

    private var ended = false
    private var capturedNanos = 0L
    private var stagedSize = 0
    private var stagedTap: AudioTap? = null
    private var cutoff: Long? = null

    // After an acknowledged endpoint, pending bytes belong to the next utterance.
    fun resetDecoder() {
        lastTap = null
    }

    fun restart(now: Long) {
        cutoff = now
        stagedSize = 0
        stagedTap = null
        lastTap = null
        outstanding = false
        ended = false
    }

    // Reuse the existing staging array while the copied IPC payload is in flight.
    // Never cross a tap or generation boundary with a staged packet.
    fun prefetch(tap: AudioTap) {
        if (stagedSize != 0) return
        // A restart cancels the logical request before its IPC reply arrives.
        // Stage only post-cutoff audio without acknowledging the old request.
        if (lastTap == null && cutoff != null) {
            readSlots(tap)
            return
        }
        if (!outstanding || lastTap !== tap) return
        if (generation != tap.queue.generation) return
        readSlots(tap, generation)
    }

    private fun readSlots(tap: AudioTap, requiredEpoch: Long? = null) {
        var size = 0
        var epoch = -1L
        var copied = 0
        while (copied < 10) {
            if (!tap.queue.read { source, current ->
                val boundary = cutoff
                if (boundary != null && tap.queue.lastReadNanos - boundary <= 0L) return@read
                if (current != epoch) {
                    epoch = current
                    size = 0
                }
                val length = source.remaining()
                source.get(staging, size, length)
                size += length
                copied++
            }) break
        }
        if (size == 0 || epoch != tap.queue.generation) return
        if (requiredEpoch != null && epoch != requiredEpoch) return
        capturedNanos = tap.queue.lastReadNanos
        stagedSize = size
        stagedTap = tap
        stagedEpoch = epoch
    }

    private var stagedEpoch = -1L

    fun poll(tap: AudioTap, ending: Boolean = false): Packet? {
        if (outstanding || ended) return null
        if (stagedTap !== tap || stagedEpoch != tap.queue.generation) stagedSize = 0
        if (stagedSize == 0) readSlots(tap)
        if (stagedSize == 0) {
            if (!ending || lastTap !== tap || generation != tap.queue.generation) return null
            ended = true
            outstanding = true
            return Packet(++sequence, tap.rate, tap.channels, false, ByteArray(0), capturedNanos, end = true)
        }
        val size = stagedSize
        stagedSize = 0
        val reset = lastTap !== tap || generation != stagedEpoch
        generation = stagedEpoch
        lastTap = tap
        outstanding = true
        return Packet(++sequence, tap.rate, tap.channels, reset, staging.copyOf(size), capturedNanos)
    }

    fun ack(id: Int, current: AudioTap?): Boolean {
        if (!outstanding || id != sequence) return false
        outstanding = false
        return current != null && lastTap === current && generation == current.queue.generation
    }
}
