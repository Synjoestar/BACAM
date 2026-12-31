package id.surya.smartteleprompter.recording

import android.media.AudioFormat.ENCODING_PCM_16BIT
import androidx.camera.video.AudioProcessor
import androidx.camera.video.ExperimentalAudioApi
import androidx.camera.video.PassthroughAudioProcessor
import id.surya.smartteleprompter.audio.AudioTap
import id.surya.smartteleprompter.audio.VoiceActivity
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicReference
import java.util.function.LongSupplier
import id.surya.smartteleprompter.audio.PcmQueue.CopyResult

@ExperimentalAudioApi
internal class PcmProcessor(private val capacity: Int = 30, private val clock: LongSupplier = LongSupplier(System::nanoTime)) : PassthroughAudioProcessor() {
    enum class Analysis { NONE, ACTIVITY, SCRIPT }
    @Volatile var analysis = Analysis.SCRIPT
    @Volatile var activity = VoiceActivity()
        private set
    private class Counts {
        var lastNanos = 0L
        @Volatile var maxGapNanos = 0L
        @Volatile var buffers = 0L
        @Volatile var copied = 0L
        @Volatile var overflow = 0L
        @Volatile var invalid = 0L
        @Volatile var unavailable = 0L
    }

    @Volatile private var counts = Counts()
    val maxCallbackGapMs get() = counts.maxGapNanos / 1_000_000
    // Only an explicit stop may retain the final queue through CameraX teardown.
    @Volatile private var tail: AudioTap? = null
    val analysisTap: AudioTap? get() = tail ?: tap
    fun preserveTail() { tail = tap }

    fun beginTake() {
        activity = VoiceActivity()
        tail = null
        // CameraX can retain the configured processor after the prior consumer dies.
        // Replace its queue off the audio thread without overwriting a concurrent reset.
        val previous = tap
        if (previous != null) {
            input.compareAndSet(previous, AudioTap(previous.rate, previous.channels, capacity))
        }
        counts = Counts()
    }
    val lostInput get() = counts.overflow > 0 || counts.invalid > 0 || counts.unavailable > 0
    fun summary() = with(counts) {
        "buffers=$buffers copiedBytes=$copied overflowBytes=$overflow invalidBytes=$invalid unavailableBytes=$unavailable"
    }
    private val input = AtomicReference<AudioTap?>()
    val tap: AudioTap? get() = input.get()

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat) {
        onReset()
        with(inputAudioFormat) {
            if (encoding == ENCODING_PCM_16BIT && sampleRate in 8000..96000 && channelCount in 1..2) {
                input.set(AudioTap(sampleRate, channelCount, capacity))
            }
        }
    }

    override fun onAudioBuffer(audioBuffer: ByteBuffer) {
        val current = counts
        val bytes = audioBuffer.remaining()
        val now = clock.asLong
        if (current.buffers != 0L) {
            current.maxGapNanos = maxOf(current.maxGapNanos, now - current.lastNanos)
        }
        current.lastNanos = now
        current.buffers++
        try {
            val inputTap = tap
            when (analysis) {
                Analysis.NONE -> return
                Analysis.ACTIVITY -> {
                    if (inputTap != null) activity.observe(audioBuffer, inputTap.rate, inputTap.channels)
                    else current.unavailable += bytes
                    return
                }
                Analysis.SCRIPT -> Unit
            }
            when (inputTap?.queue?.copy(audioBuffer)) {
                CopyResult.COPIED -> current.copied += bytes
                CopyResult.FULL -> current.overflow += bytes
                CopyResult.INVALID -> current.invalid += bytes
                null -> current.unavailable += bytes
            }
        } catch (_: RuntimeException) {
            current.unavailable += bytes
            onReset()
        }
    }

    override fun onFlush() {
        val current = tap
        if (current !== tail) current?.flush()
    }
    override fun onReset() {
        val previous = input.getAndSet(null)
        if (previous !== tail) previous?.reset()
    }
}

