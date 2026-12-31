package id.surya.smartteleprompter.speech

import android.util.Log
import id.surya.smartteleprompter.audio.AudioTap
import java.io.File
import java.nio.ByteBuffer

class ProbeApplication : ReaderApplication() {
    override val demo = true
    override var script = "After early nightfall, the yellow lamps would light up here and there " +
        "the squalid quarter of the brothels."
    private var client: SpeechClient? = null

    override fun replayClip() {
        client?.stop()
        val clip = File(filesDir, "fixture.pcm")
        val indonesian = File(filesDir, "id-probe").isDirectory
        val source = when {
            indonesian -> PacedSource(File(filesDir, "id-fixture.pcm"), true,
                reference = File(filesDir, "id-reference.txt").readText())
            File(filesDir, "drain-probe").exists() -> StalledSource()
            File(filesDir, "cold-probe").exists() -> PacedSource(clip, false)
            File(filesDir, "lead-probe").exists() -> PacedSource(clip, true, 16000)
            File(filesDir, "warm-probe").exists() -> PacedSource(clip, true)
            else -> FixtureSource(this, clip)
        }
        client = SpeechClient(this, source, indonesian).also {
            it.start()
            if (source is StalledSource) {
                val start = System.nanoTime()
                it.awaitDrain {
                    Log.i("SpeechProbe", "drainWaitMs=${(System.nanoTime() - start) / 1_000_000}")
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (getProcessName() == packageName) {
            replayClip()
        }
    }
}

// Request drain before the bind callback, then withhold the end signal.
private class StalledSource : AudioSource {
    override val stream = SpeechStream("stalled")
    private var started = false
    override fun current(): AudioTap? {
        if (!started) Log.i("SpeechProbe", "consumer started")
        started = true
        return null
    }
    override fun accepted(hypothesis: SpeechEvent?, end: Boolean) = error("Unexpected reply")
}

// Independent producer so service startup cannot pause the simulated microphone.
private class PacedSource(
    file: File, warm: Boolean, leadBytes: Int = 0, private val reference: String? = null
) : AudioSource {
    override val stream = SpeechStream("paced")
    private val following = reference?.let { Following(it, "paced", indonesian = true) }
    private var advances = 0
    private var liveOffset = 0
    private var offset = 0
    @Volatile private var startedNanos = 0L
    private var firstMoveMs = -1L
    private var maxLagMs = 0L
    private val tap = AudioTap(16000, 1, 500)
    private val ready = java.util.concurrent.CountDownLatch(1)
    @Volatile private var done = false
    override fun current() = tap
    override fun ending() = done

    init {
        Thread {
            val audio = ByteArray(leadBytes) + file.readBytes()
            if (warm) {
                tap.offer(ByteBuffer.allocate(320))
                if (!ready.await(15, java.util.concurrent.TimeUnit.SECONDS)) return@Thread
                tap.flush() // Exclude the handshake silence from the comparison.
            }
            val start = System.nanoTime()
            startedNanos = start
            // 10 ms per 320 bytes of 16 kHz mono PCM16.
            for (offset in audio.indices step 320) {
                val due = start + offset / 320 * 10_000_000L
                while (System.nanoTime() < due) java.util.concurrent.locks.LockSupport.parkNanos(due - System.nanoTime())
                tap.offer(ByteBuffer.wrap(audio, offset, minOf(320, audio.size - offset)))
            }
            done = true
        }.start()
    }

    override fun accepted(hypothesis: SpeechEvent?, end: Boolean) {
        ready.countDown()
        if (following != null && hypothesis != null) {
            val match = following.accept(hypothesis)
            if (match != null) {
                val now = System.nanoTime()
                maxLagMs = maxOf(maxLagMs, (now - hypothesis.capturedNanos) / 1_000_000)
                val current = match.last + 1
                if (!end) {
                    if (current > offset) advances++
                    if (firstMoveMs < 0) firstMoveMs = (now - startedNanos) / 1_000_000
                    liveOffset = current
                }
                offset = current
            }
        }
        if (!end) return
        if (reference != null) {
            Log.i("SpeechProbe", "advances=$advances live=$liveOffset last=$offset length=${reference.length} " +
                "fresh=${hypothesis != null} resets=${tap.queue.generation} " +
                "firstMoveMs=$firstMoveMs maxLagMs=$maxLagMs")
            return
        }
        if (hypothesis == null) {
            Log.i("SpeechProbe", "stale drain resets=${tap.queue.generation}")
            return
        }
        val words = hypothesis.text.trim().uppercase().split(Regex("\\s+"))
        val opening = listOf("AFTER", "EARLY", "NIGHTFALL")
        val prefix = opening.zip(words).takeWhile { it.first == it.second }.size
        val positions = opening.map { words.indexOf(it) }
        Log.i("SpeechProbe", "openingWords=$prefix positions=$positions count=${words.size} resets=${tap.queue.generation}")
    }
}

private class FixtureSource(private val app: ProbeApplication, file: File) : AudioSource {
    private val reader = app.beginReading("fixture")
    private val tap = AudioTap(16000, 1)
    private val audio by lazy {
        require(file.length() == 212000L)
        file.readBytes()
    }
    private var frame = -1
    private var naturalResult: List<String>? = null
    private var replay = false
    private var partials = 0
    override val stream = SpeechStream("fixture")
    override fun ending() = replay && frame == 265
    private var recovered = false
    override fun current() = tap

    override fun prepare() {
        if (ending()) return
        check(frame < 385)
        if (frame == -1) {
            tap.offer(ByteBuffer.allocate(800))
        } else {
            check(recovered)
            Thread.sleep(25)
            tap.offer(if (frame < 265) ByteBuffer.wrap(audio, frame * 800, 800)
                else ByteBuffer.allocate(800))
        }
    }

    override fun sent() {
        if (frame != -1) return
        // Force overflow with a reply outstanding, then discard all stale slots.
        tap.offer(ByteBuffer.allocate(9600))
        tap.offer(ByteBuffer.allocate(320))
        check(!tap.queue.read { _, _ -> error("Stale audio") })
    }

    override fun rejected() {
        check(frame == -1)
        recovered = true
        frame = 0
        Log.i("SpeechProbe", "overflow discarded")
    }

    override fun accepted(hypothesis: SpeechEvent?, end: Boolean) {
        check(recovered)
        if (!end) frame++
        if (hypothesis == null) {
            check(!end)
            return
        }
        if (!replay) app.advance(reader, hypothesis)
        check(hypothesis.take == "fixture" && hypothesis.utterance == 0L)
        check(hypothesis.generation == if (replay) 2L else 1L)
        if (!hypothesis.final) {
            if (hypothesis.text.isNotBlank()) partials++
            return
        }
        check(end == replay && partials > 0)
        val endpoint = hypothesis.text
        val expected = ("AFTER EARLY NIGHTFALL THE YELLOW LAMPS WOULD LIGHT UP " +
            "HERE AND THERE THE SQUALID QUARTER OF THE BROTHELS").split(" ")
        val actual = endpoint.trim().uppercase().split(Regex("\\s+"))
        check(stream.words.map { it.uppercase() } == actual.takeLast(12))
        var next = 0
        var matches = 0
        for (word in actual) {
            val index = expected.subList(next, expected.size).indexOf(word)
            if (index >= 0) {
                matches++
                next += index + 1
            }
        }
        Log.i("SpeechProbe", "end=$end frames=$frame partials=$partials ordered=$matches count=${actual.size}")
        if (end) {
            // Compare to this model's own silence endpoint, including the last word.
            check(actual == naturalResult)
            Log.i("SpeechProbe", "drain matched endpoint")
            check(matches >= 15 && actual.size in 15..21)
            Log.i("SpeechProbe", "fixture passed")
        } else {
            naturalResult = actual
            tap.flush()
            frame = 0
            partials = 0
            replay = true
        }
    }
}
