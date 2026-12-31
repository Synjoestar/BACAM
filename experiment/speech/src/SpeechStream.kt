package id.surya.smartteleprompter.speech

import id.surya.smartteleprompter.audio.AudioTap

internal data class Hypothesis(val text: String, val final: Boolean)

// One instance per take. Serialize anchor changes with dispatch and publication,
// never with microphone input, IPC waits or native decoding.
internal class SpeechStream(private val take: String) {
    private val history = SpeechReplay(take)
    private val delivery = PcmDelivery()
    @Volatile var paused = false
        private set
    private var active = false
    private var pending: Packet? = null
    val words: List<String> get() = synchronized(this) { history.words }

    @Synchronized fun isCurrent(event: SpeechEvent, now: () -> Long = System::nanoTime) =
        !paused && event.take == take && event.generation == history.generation &&
            freshAudio(event.capturedNanos, now())

    private fun reset() {
        pending = null
        active = false
        delivery.restart(System.nanoTime())
    }

    @Synchronized fun pause() {
        if (paused) return
        paused = true
        history.pause()
        reset()
    }

    @Synchronized fun resume() {
        if (!paused) return
        paused = false
        history.resume()
        reset()
    }

    @Synchronized fun seek() {
        history.seek()
        reset()
    }

    @Synchronized fun poll(tap: AudioTap, ending: Boolean): Packet? {
        if (paused) {
            tap.queue.discardQueued()
            return null
        }
        val packet = delivery.poll(tap, ending) ?: return null
        if (packet.reset && active) history.seek()
        active = true
        pending = packet
        return packet
    }

    @Synchronized fun prefetch(tap: AudioTap) {
        if (paused) {
            tap.queue.discardQueued()
            return
        }
        tap.queue.discardInvalid()
        delivery.prefetch(tap)
    }

    @Synchronized fun receive(
        packet: Packet, tap: AudioTap?, result: Hypothesis?, now: Long,
        publish: (SpeechEvent?) -> Unit
    ): Boolean {
        if (packet !== pending) return false
        pending = null
        if (!delivery.ack(packet.id, tap)) {
            history.seek()
            active = false
            return false
        }
        if (packet.end) check(result?.final == true)
        val event = when {
            result == null -> null
            packet.fresh(now) -> history.update(result, packet.capturedNanos)
            else -> {
                if (result.final) {
                    history.seek()
                    active = false
                    delivery.resetDecoder()
                }
                null
            }
        }
        publish(event)
        return true
    }
}
