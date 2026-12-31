package id.surya.smartteleprompter.audio

import java.nio.ByteBuffer

// Single PCM producer. The reader samples the accumulated active time, never raw audio.
internal class VoiceActivity {
    @Volatile var sensitivity = 2
    @Volatile var elapsedMs = 0L
        private set
    @Volatile var speaking = false
        private set
    private var samples = 0
    private var sum = 0L
    private var energy = 0L
    private var crossings = 0
    private var previous = 0
    private var attack = 0
    private var release = 0

    fun observe(data: ByteBuffer, rate: Int, channels: Int) {
        val stride = channels * 2
        if (data.remaining() % stride != 0) return
        var index = data.position()
        while (index < data.limit()) {
            // PCM16 little endian. Absolute reads leave the recording buffer untouched.
            val sample = (data.get(index).toInt() and 255) or (data.get(index + 1).toInt() shl 8)
            index += stride
            if ((sample xor previous) < 0) crossings++
            previous = sample
            sum += sample
            energy += sample * sample
            if (++samples >= rate / 100) frame()
        }
    }

    private fun frame() {
        val threshold = when (sensitivity) { 1 -> 900; 3 -> 160; else -> 400 }
        val power = (energy - sum * sum / samples) / samples
        // Reject DC, low rumble, broad hiss and isolated impacts.
        val voiced = power >= threshold * threshold && crossings in 2..55
        samples = 0
        energy = 0
        sum = 0
        crossings = 0
        if (voiced) {
            attack = minOf(6, attack + 1)
            if (attack == 6 || release > 0) release = 18
        } else {
            attack = 0
            if (release > 0) release--
        }
        speaking = release > 0
        if (speaking) elapsedMs += 10
    }
}
