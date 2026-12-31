package id.surya.smartteleprompter.speech

import id.surya.smartteleprompter.audio.PcmConverter
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal class SherpaEngine(
    private val directory: File, private val indonesian: Boolean, openAsset: (String) -> InputStream
) {
    private fun path(name: String) = File(directory, name).absolutePath

    private val recognizer: OnlineRecognizer
    private var stream: com.k2fsa.sherpa.onnx.OnlineStream? = null
    private var converter: PcmConverter? = null
    private val samples = FloatArray(1600)
    private var partial = ""
    private var count = 0

    init {
        val files = if (indonesian) indonesianZipformer else englishZipformer
        ModelManager(files).installMissing(directory, openAsset)
        val model = OnlineModelConfig(
            transducer = OnlineTransducerModelConfig(
                encoder = path(files.single { it.name.startsWith("encoder-") }.name),
                decoder = path(files.single { it.name.startsWith("decoder-") }.name),
                joiner = path(files.single { it.name.startsWith("joiner-") }.name)
            ),
            tokens = path("tokens.txt"),
            numThreads = 1
        )
        recognizer = OnlineRecognizer(null, OnlineRecognizerConfig(
            modelConfig = model, enableEndpoint = true, decodingMethod = "modified_beam_search",
            maxActivePaths = 8
        ))
    }

    // Exercise conversion and native decoding on the service thread before capture.
    // Never reuse synthetic history or return a result from this stream.
    fun warmUp() {
        val silence = ByteArray(1600)
        try {
            repeat(8) { accept(Packet(0, 8000, 1, it == 0, silence)) }
        } finally {
            stream?.release()
            stream = null
            converter = null
            count = 0
        }
    }

    private fun text(active: com.k2fsa.sherpa.onnx.OnlineStream, final: Boolean): String {
        val raw = recognizer.getResult(active).text
        return if (indonesian) indonesianWords(raw, final) else raw
    }

    fun accept(packet: Packet): Hypothesis? {
        require(packet.rate in 8000..96000 && packet.channels in 1..2)
        if (packet.end) {
            require(packet.bytes.isEmpty() && !packet.reset)
            val active = checkNotNull(stream)
            count = 0
            converter?.finish()
            if (count > 0) active.acceptWaveform(samples.copyOf(count), 16000)
            // Supply right context without waiting for a silence endpoint.
            active.acceptWaveform(FloatArray(8000), 16000)
            active.inputFinished()
            while (recognizer.isReady(active)) recognizer.decode(active)
            val text = text(active, true)
            active.release()
            stream = null
            converter = null
            return Hypothesis(text, true)
        }
        require(packet.bytes.size in 1..(packet.rate / 100 * 20 * packet.channels))
        require(packet.bytes.size % (2 * packet.channels) == 0)
        if (packet.reset) {
            stream?.release()
            partial = ""
            // Left context for speech beginning at sample zero. Only the recognizer sees this.
            stream = recognizer.createStream().also { it.acceptWaveform(FloatArray(8000), 16000) }
            converter = if (packet.rate == 16000 && packet.channels == 1) null
                else PcmConverter(packet.rate, packet.channels) { samples[count++] = it }
        }
        val active = checkNotNull(stream)
        val input = ByteBuffer.wrap(packet.bytes).order(ByteOrder.nativeOrder())
        count = 0
        val resampler = converter
        if (resampler != null) resampler.accept(input)
        else while (input.hasRemaining()) samples[count++] = input.short / 32768f
        if (count == 0) return null
        active.acceptWaveform(samples.copyOf(count), 16000)
        if (!recognizer.isReady(active)) return null
        do { recognizer.decode(active) } while (recognizer.isReady(active))
        val endpoint = recognizer.isEndpoint(active)
        val text = text(active, endpoint)
        if (endpoint) {
            recognizer.reset(active)
            partial = ""
            return Hypothesis(text, true)
        }
        if (text == partial) return null
        partial = text
        return Hypothesis(text, false)
    }

    fun release() {
        stream?.release()
        recognizer.release()
    }
}
