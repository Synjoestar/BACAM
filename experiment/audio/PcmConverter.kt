package id.surya.smartteleprompter.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

// Worker only. Create a new stream after a discontinuity.
class PcmConverter(private val rate: Int, private val channels: Int, private val emit: (Float) -> Unit) {
    init { require(rate in 8000..96000 && channels in 1..2) }
    private val history = FloatArray(128)
    private var frames = 0L
    private var next = 0L
    private var finished = false

    // Blackman-windowed sinc, normalized for unity DC gain at each fractional delay.
    // Build each phase once, only when this input rate actually needs it.
    private val filters = arrayOfNulls<FloatArray>(320)
    internal val filterCount get() = filters.count { it != null }

    private fun makeFilter(phase: Int): FloatArray {
        val cutoff = 0.45 * min(1.0, 16000.0 / rate)
        val taps = DoubleArray(128) { i ->
            val x = i - 63 - phase / 320.0
            val window = 0.42 + 0.5*cos(PI*x/64) + 0.08*cos(PI*x/32)
            window * if (x == 0.0) 2*cutoff else sin(2*PI*cutoff*x)/(PI*x)
        }
        val gain = taps.sum()
        return FloatArray(128) { (taps[it] / gain).toFloat() }
    }

    fun accept(input: ByteBuffer) {
        check(!finished)
        require(input.remaining() % (2 * channels) == 0)
        input.order(ByteOrder.nativeOrder())
        while (input.hasRemaining()) {
            var sum = 0
            repeat(channels) { sum += input.short.toInt() }
            history[(frames % 128).toInt()] = sum / (32768f * channels)
            frames++
            drain(frames - 64)
        }
    }

    fun finish() {
        finished = true
        drain(frames)
    }

    // Integer time in 1/16000 input frames prevents cumulative rounding drift.
    private fun drain(limit: Long) {
        while (next < limit * 16000) {
            val start = next / 16000 - 63
            val phase = ((next % 16000) / 50).toInt()
            val filter = filters[phase] ?: makeFilter(phase).also { filters[phase] = it }
            var sample = 0f
            for (i in filter.indices) {
                val frame = start + i
                if (frame >= 0 && frame < frames) {
                    sample += history[(frame % 128).toInt()] * filter[i]
                }
            }
            next += rate
            emit(sample.coerceIn(-1f, 1f))
        }
    }
}
