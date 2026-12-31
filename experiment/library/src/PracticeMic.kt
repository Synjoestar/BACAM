package id.surya.smartteleprompter.data

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import id.surya.smartteleprompter.audio.VoiceActivity
import id.surya.smartteleprompter.audio.AudioTap
import id.surya.smartteleprompter.recording.LiveApplication
import id.surya.smartteleprompter.speech.*
import java.nio.ByteBuffer
import java.util.concurrent.Executors

internal class PracticeMic(private val host: ReaderActivity) {
    private companion object {
        // Serialize release across activity recreation and before CameraX takes ownership.
        val worker = Executors.newSingleThreadExecutor()
        const val RATE = 16000
    }
    private val gate = PracticeGate()
    private var voice = VoiceActivity()
    val elapsed get() = voice.elapsedMs
    val speaking get() = voice.speaking

    private val app get() = host.application as LiveApplication
    private var client: SpeechClient? = null
    private var input: PracticeInput? = null
    val ready get() = input?.ready == true

    fun start(options: ReaderOptions, offset: Int, failed: () -> Unit): Boolean {
        if (id.surya.smartteleprompter.BuildConfig.TEMPO_ONLY) return false
        val token = gate.start() ?: return false
        val detector = VoiceActivity().apply { sensitivity = options.sensitivity }
        val session = if (options.mode.matchesScript) PracticeInput(AudioTap(RATE, 1, 500)) else null
        input = session
        voice = detector
        val startInput = { listen(token, detector, session, failed) }
        if (session != null) {
            val id = "practice-" + System.nanoTime()
            val source = object : AudioSource {
                override val stream = SpeechStream(id)
                val reader = app.beginReading(id, stream, detector)
                override fun current() = session.tap
                override fun accepted(hypothesis: SpeechEvent?, end: Boolean) {
                    if (!gate.accepts(token)) return
                    if (hypothesis != null) app.advance(reader, hypothesis)
                }
            }
            source.reader.seek(offset)
            client = SpeechClient(app, source, options.mode == ReaderMode.INDONESIAN, startInput).also { it.start() }
        } else startInput()
        return true
    }

    private fun listen(token: Any, detector: VoiceActivity, session: PracticeInput?, failed: () -> Unit) {
        worker.execute {
            if (!gate.accepts(token)) return@execute
            try {
                check(host.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
                val channel = AudioFormat.CHANNEL_IN_MONO
                val encoding = AudioFormat.ENCODING_PCM_16BIT
                val minimum = AudioRecord.getMinBufferSize(RATE, channel, encoding)
                check(minimum > 0)
                val mic = AudioRecord(MediaRecorder.AudioSource.MIC, RATE, channel, encoding, maxOf(minimum, 3200))
                try {
                    if (!gate.accepts(token)) return@execute
                    check(mic.state == AudioRecord.STATE_INITIALIZED)
                    val block = ByteBuffer.allocateDirect(640)
                    mic.startRecording()
                    check(mic.recordingState == AudioRecord.RECORDSTATE_RECORDING)
                    session?.ready = true
                    while (gate.accepts(token)) {
                        block.clear()
                        val count = mic.read(block, block.capacity(), AudioRecord.READ_BLOCKING)
                        check(count > 0)
                        block.limit(count)
                        detector.observe(block, RATE, 1)
                        session?.accept(block)
                    }
                } finally {
                    mic.release()
                }
            } catch (_: Exception) {
                host.mainExecutor.execute {
                    if (gate.accepts(token)) {
                        gate.stop()
                        failed()
                    }
                }
            }
        }
    }

    fun stop() {
        gate.stop()
        client?.let {
            it.stop()
            client = null
            input = null
            app.endStudioTake()
        }
    }
    fun allowPractice() = gate.allowPractice()

    fun releaseForCapture(ready: () -> Unit) {
        gate.blockForCapture()
        worker.execute { host.mainExecutor.execute(ready) }
    }
}
