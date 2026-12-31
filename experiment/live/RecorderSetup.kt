package id.surya.smartteleprompter.recording

import id.surya.smartteleprompter.speech.ReaderApplication
import id.surya.smartteleprompter.BuildConfig
import id.surya.smartteleprompter.speech.ReaderOptions
import id.surya.smartteleprompter.speech.ReaderMode
import java.lang.ref.WeakReference
import id.surya.smartteleprompter.speech.Following
import android.os.SystemClock
import android.util.Log
import androidx.camera.video.ExperimentalAudioApi
import androidx.camera.video.Recorder
import id.surya.smartteleprompter.speech.AudioSource
import id.surya.smartteleprompter.speech.SpeechEvent
import id.surya.smartteleprompter.speech.SpeechStream
import id.surya.smartteleprompter.speech.SpeechClient
import android.widget.Button
import androidx.activity.ComponentActivity
import id.surya.smartteleprompter.data.ScriptLibrary
import id.surya.smartteleprompter.data.SettingsRepository
import id.surya.smartteleprompter.data.readerStore
import android.widget.Toast
import kotlinx.coroutines.*
import java.io.IOException

class LiveApplication : ReaderApplication() {
    override val demo = false
    val welcome = id.surya.smartteleprompter.data.welcomeText
    init { script = welcome }
    internal var setup = WeakReference<RecorderSetup>(null)

    internal override fun modeChanged(mode: ReaderMode) {
        setup.get()?.select(mode)
    }

    internal val library by lazy { ScriptLibrary(this) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val settings by lazy {
        SettingsRepository(readerStore(scope + Dispatchers.IO) {
            noBackupFilesDir.resolve("reader.preferences_pb")
        }, tempoOnly = BuildConfig.TEMPO_ONLY)
    }

    internal override fun loadOptions(apply: (ReaderOptions) -> Unit) {
        scope.launch {
            try {
                apply(settings.load())
            } catch (_: IOException) {
                Toast.makeText(this@LiveApplication, "Pengaturan teks gagal dimuat.", Toast.LENGTH_SHORT).show()
                apply(ReaderOptions())
            }
        }
    }

    internal override fun saveOptions(options: ReaderOptions) {
        scope.launch {
            try {
                settings.save(options)
            } catch (_: IOException) {
                Toast.makeText(this@LiveApplication, "Pengaturan teks belum tersimpan.", Toast.LENGTH_SHORT).show()
            }
        }
    }
    internal override fun bindLibrary(activity: ComponentActivity, command: Button, use: (String?) -> Unit) {
        library.bind(activity, command, use)
    }
    companion object {
        lateinit var instance: LiveApplication
            private set
    }
    override fun onCreate() {
        super.onCreate()
        instance = this
    }
}

@androidx.annotation.OptIn(ExperimentalAudioApi::class)
internal class RecorderSetup(quality: androidx.camera.video.Quality? = null) {
    private val processor = PcmProcessor(capacity = 500)
    val recorder: Recorder = Recorder.Builder().apply {
        if (quality != null) setQualitySelector(androidx.camera.video.QualitySelector.from(quality))
    }.setAudioProcessors(listOf(processor)).build()
    private var source = CameraSource(processor)
    private val app = LiveApplication.instance
    private var client: SpeechClient? = null

    init {
        app.setup = WeakReference(this)
        select(app.readerMode)
    }

    // Only one language can consume this take's analysis queue.
    fun select(mode: ReaderMode) {
        if (source.startedTake && !mode.availableFor(app.takeLanguage)) return
        if (BuildConfig.TEMPO_ONLY || !mode.supportsRecording) {
            processor.analysis = PcmProcessor.Analysis.NONE
            client?.stop()
            client = null
            return
        }
        processor.analysis = when (mode) {
            ReaderMode.VOICE -> PcmProcessor.Analysis.ACTIVITY
            ReaderMode.TEMPO -> PcmProcessor.Analysis.NONE
            ReaderMode.SCRIPT, ReaderMode.INDONESIAN -> PcmProcessor.Analysis.SCRIPT
        }
        if (source.ending()) return
        val indonesian = mode == ReaderMode.INDONESIAN
        if (!source.startedTake && client?.indonesian != indonesian) {
            client?.stop()
            client = null
        }
        if (!mode.matchesScript) {
            // A running stream pauses in the reader. Keep its sole consumer until drain.
            if (!source.startedTake) {
                client?.stop()
                client = null
            }
        } else if (client?.closed != false) {
            if (source.startedTake) source.sent()
            client = SpeechClient(app, source, indonesian).also { it.start(preload = !source.startedTake) }
        }
    }

    fun beginTake(id: Long) {
        if (source.ending()) client?.stop()
        // A failed CameraX preparation can leave a client without a Finalize event.
        if (source.startedTake) {
            client?.stop()
            client = null
            source = CameraSource(processor)
        }
        select(app.readerMode)
        processor.beginTake()
        source.begin(id)
        client?.activate()
    }

    fun beforeStop() = processor.preserveTail()

    fun finishTake() {
        Log.i("PcmStats", "${processor.summary()} maxCallbackGapMs=${processor.maxCallbackGapMs}")
        if (processor.lostInput) {
            Toast.makeText(app, "Sebagian suara tidak dianalisis. Periksa posisi teks dan hasil rekaman.", Toast.LENGTH_LONG).show()
        }
        source.finish()
        fun reset() {
            source = CameraSource(processor)
            client = null
            select(app.readerMode)
        }
        client?.awaitDrain(::reset) ?: reset()
    }
}

@androidx.annotation.OptIn(ExperimentalAudioApi::class)
private class CameraSource(private val processor: PcmProcessor) : AudioSource {
    private var started = SystemClock.elapsedRealtime()
    private var lastInput = started
    private var accepted = 0
    private var rejected = 0
    override lateinit var stream: SpeechStream
        private set

    val startedTake get() = ::stream.isInitialized

    private lateinit var reader: Following
    fun begin(id: Long) {
        stream = SpeechStream(id.toString())
        reader = LiveApplication.instance.beginReading(id.toString(), stream, processor.activity)
        started = SystemClock.elapsedRealtime()
        lastInput = started
        accepted = 0
        rejected = 0
    }

    @Volatile private var finished = false
    fun finish() {
        finished = true
    }
    override fun ending() = finished
    override fun current() = processor.analysisTap

    override fun prepare() {
        val now = SystemClock.elapsedRealtime()
        if (stream.paused) lastInput = now
        check(now - lastInput < 15000)
    }

    override fun sent() {
        lastInput = SystemClock.elapsedRealtime()
    }

    private fun measureReply() {
        val now = SystemClock.elapsedRealtime()
        val elapsed = now - lastInput
        if (elapsed >= 100 || (accepted + rejected) % 50 == 0) {
            Log.i("SpeechProbe", "atMs=${now - started} replyMs=$elapsed slots=${current()?.queue?.queuedSlots} accepted=$accepted rejected=$rejected ${processor.summary()}")
        }
    }

    override fun rejected() {
        measureReply()
        rejected++
    }

    override fun accepted(hypothesis: SpeechEvent?, end: Boolean) {
        if (hypothesis != null) LiveApplication.instance.advance(reader, hypothesis)
        if (end) {
            Log.i("SpeechProbe", "live end fresh=${hypothesis != null}")
            return
        }
        measureReply()
        accepted++
        if (accepted == 1 || accepted % 100 == 0) {
            Log.i("SpeechProbe", "live accepted=$accepted rejected=$rejected")
            if (accepted == 1) {
                Log.i("SpeechProbe", "startupMs=${SystemClock.elapsedRealtime() - started} ${processor.summary()} rate=${processor.tap?.rate}")
            }
        }
    }
}
