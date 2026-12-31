package id.surya.smartteleprompter.data

import org.junit.Assert.*
import org.junit.Test

class StudioTest {
    @Test fun gridAdaptsToAvailableReadingWidth() {
        assertEquals(1, scriptColumns(320, 1f))
        assertEquals(2, scriptColumns(360, 1f))
        assertEquals(2, scriptColumns(800, 1f))
        assertEquals(1, scriptColumns(800, 2f))
    }
    private val original = Script("demo", Manuscript("Latihan pertama",
        "Selamat datang di BACAM.\n\nTarik napas, lihat ke arah kamera, lalu mulai bercerita.\n\n" +
            "Geser teks untuk memilih baris. Tekan Putar untuk latihan atau tombol merah untuk merekam.\n\n" +
            "Buka Skrip untuk menulis atau mengimpor teks sendiri."), 1, 0, 0, true)

    @Test fun welcomeUpdateKeepsTheLastParagraphAndDoesNotShiftItTwice() {
        if (!id.surya.smartteleprompter.BuildConfig.TEMPO_ONLY) return
        val reader = ReadingSession()
        reader.load(original, "", "demo:1", original.text.body.indexOf("Buka Skrip"), 0.5f)
        assertTrue(reader.text.contains("Geser teks untuk mengatur posisi baca."))
        assertTrue(reader.text.substring(reader.offset).startsWith("Buka Skrip"))
        val restored = ReadingSession()
        restored.load(original, "", reader.key, reader.offset, reader.fraction)
        assertEquals(reader.offset, restored.offset)
        assertEquals(0.5f, restored.fraction, 0f)
        assertTrue(original.text.body.contains("memilih baris"))
    }

    @Test fun welcomeUpdateLeavesCustomScriptsAlone() {
        for (item in listOf(original.copy(revision = 2),
            original.copy(text = original.text.copy(title = "Versi saya")),
            original.copy(text = original.text.copy(body = original.text.body + "!")),
            original.copy(text = original.text.copy(tags = "Latihan")))) {
            val reader = ReadingSession()
            reader.load(item, "", "", 0)
            assertEquals(item.text.body, reader.text)
        }
    }

    @Test fun replayProgressCanPrecedeTheFirstWholeSecondAfterADelayedFrame() {
        val motion = StudioMotion()
        val end = 1400
        val speed = 100.0
        motion.y = end.toDouble()
        motion.pause()
        motion.y = 0.0
        // The first callback arrives late. One subsequent 300 ms stall is capped at 100 ms.
        motion.advance(200, speed, end)
        for (ms in 500L..1000L step 20) motion.advance(ms, speed, end)
        assertEquals(60.0, motion.y, 0.001)
        assertEquals(14, motion.remainingSeconds(end, speed))
        for (ms in 1020L..2000L step 20) motion.advance(ms, speed, end)
        motion.pause()
        assertEquals(160.0, motion.y, 0.001)
        assertEquals(13, motion.remainingSeconds(end, speed))
    }

    @Test fun readingEstimateFollowsPositionWithoutRunningDuringPause() {
        val motion = StudioMotion()
        motion.y = 99.5
        assertEquals(5, motion.remainingSeconds(500, 100.0))
        motion.advance(100, 100.0, 500)
        motion.advance(200, 100.0, 500)
        assertEquals(4, motion.remainingSeconds(500, 100.0))
        motion.pause()
        motion.advance(10000, 100.0, 500)
        assertEquals(4, motion.remainingSeconds(500, 100.0))
        assertEquals(2, motion.remainingSeconds(500, 200.0))
        motion.y = 501.0
        assertEquals(0, motion.remainingSeconds(500, 100.0))
        motion.y = 0.0
        assertEquals(0, motion.remainingSeconds(500, 0.0))
        assertEquals(5, motion.remainingSeconds(500, 100.0))
    }

    @Test fun speechPracticeAlwaysExplainsTheMicAndIndonesianCaptureGate() {
        val modes = id.surya.smartteleprompter.speech.ReaderMode.entries
        assertEquals(listOf("TEMPO"), modes.filterNot { it.usesPracticeMic }.map { it.name })
        assertEquals(listOf("INDONESIAN"), modes.filterNot { it.supportsRecording }.map { it.name })
        for (mode in modes.filter { it.matchesScript }) {
            assertTrue(mode.description, "mikrofon" in mode.description)
            assertFalse(mode.description, "Latihan memakai tempo otomatis" in mode.description)
        }
        assertTrue("latihan saja" in modes.single { it.name == "INDONESIAN" }.description)
    }

    @Test fun durationTargetsRejectOverflowAndHonorBothSpeedLimits() {
        assertNull(targetSpeed(500, 50, 0))
        assertNull(targetSpeed(500, 50, Int.MAX_VALUE))
        assertNull(targetSpeed(0, 50, 5))
        assertEquals(360, targetSpeed(500, 50, 5))
        assertEquals(24, targetSpeed(500, 50, 75))
        assertEquals(120, targetSpeed(500, 50, 15))
    }

    @Test fun tagChangePreservesFractionalAnchorOnTheSameText() {
        val session = ReadingSession()
        session.load(a, "", "a:2", 8, 0.4f)
        session.load(a.copy(revision = 3, text = a.text.copy(tags = "Pagi")), "", "a:2", 8, 0.4f)
        assertEquals(8, session.offset)
        assertEquals(0.4f, session.fraction, 0.001f)
    }
    private val a = Script("a", Manuscript("Nama", "pagi cerah sekali"), 2, 0, 0, true)

    @Test fun fractionalLineBelongsToOneRevision() {
        val session = ReadingSession()
        session.load(a, "", "a:2", 5, 0.625f)
        assertEquals(0.625f, session.fraction, 0.001f)
        session.load(a, "", "", 0)
        assertEquals(0.625f, session.fraction, 0.001f)
        session.load(a.copy(id = "b"), "", "a:2", 5, 0.625f)
        assertEquals(0f, session.fraction, 0.001f)
        assertEquals(0, session.offset)
        session.load(a, "", "a:2", 999, Float.NaN)
        assertEquals(0f, session.fraction, 0.001f)
    }

    @Test fun practiceDoesNotReplayAudioCollectedDuringModelStartup() {
        val tap = id.surya.smartteleprompter.audio.AudioTap(16000, 1)
        val input = PracticeInput(tap)
        fun send(value: Int) = input.accept(java.nio.ByteBuffer.wrap(ByteArray(320) { value.toByte() }))
        fun drain() = buildList {
            while (tap.queue.read { bytes, _ -> add(bytes.get().toInt()) }) Unit
        }
        send(1)
        repeat(500) { send(2) }
        assertTrue("No practice PCM should be used as a startup probe", drain().isEmpty())
        assertEquals(0L, tap.queue.generation)
        input.ready = true
        send(3)
        send(4)
        assertEquals(listOf(3, 4), drain())
        assertEquals(0L, tap.queue.generation)
    }

    @Test fun aBoundCameraCannotStartUntilPreviewAndRecorderAreReady() {
        for (streaming in listOf(false, true)) for (ready in listOf(false, true)) {
            assertEquals(ready && streaming, canStartTake(ready, streaming, busy = false, topResumed = true))
            assertFalse(canStartTake(ready, streaming, busy = true, topResumed = true))
        }
    }

    @Test fun aResumedButCoveredReaderCannotStartAnotherTake() {
        assertFalse(canStartTake(ready = true, streaming = true, busy = false, topResumed = false))
        assertTrue(canStartTake(ready = true, streaming = true, busy = false, topResumed = true))
    }

    @Test fun voicePracticeCannotOwnMicThroughCountdownOrCameraCapture() {
        val mic = PracticeGate()
        val first = mic.start()!!
        assertNull(mic.start())
        assertTrue(mic.accepts(first))
        mic.stop()
        assertFalse(mic.accepts(first))
        mic.blockForCapture()
        assertNull(mic.start())
        mic.allowPractice()
        val second = mic.start()!!
        assertFalse(mic.accepts(first))
        assertTrue(mic.accepts(second))
        mic.blockForCapture()
        assertFalse(mic.accepts(second))
        assertNull(mic.start())
    }

    @Test fun sessionSurvivesDeletionButNeverRestoresDeletedTextFromDisk() {
        val session = ReadingSession()
        session.load(a, "contoh", "a:2", 5)
        assertEquals(5, session.offset)
        session.load(null, "contoh", "a:2", 5)
        assertEquals(a.text.body, session.text)
        assertEquals("", session.key)
        assertEquals(5, session.offset)
        val cold = ReadingSession()
        cold.load(null, "contoh", "a:2", 5)
        assertEquals("contoh", cold.text)
        assertEquals(0, cold.offset)
        session.load(a.copy(id = "b"), "contoh", "a:2", 5)
        assertEquals(0, session.offset)
    }

    @Test fun editsRestoreOnlyUnambiguousText() {
        val session = ReadingSession()
        session.load(a, "", "a:1", 5)
        assertEquals(0, session.offset)
        session.offset = 5
        session.load(a.copy(revision = 3, text = Manuscript("Nama", "hari ini cerah sekali")), "", "", 0)
        assertEquals(9, session.offset)
    }

    @Test fun frameMotionUsesElapsedTimeAndStopsAtLastLine() {
        val motion = StudioMotion()
        motion.advance(0L, 50.0, 100)
        motion.advance(40L, 50.0, 100)
        assertEquals(2.0, motion.y, 0.001)
        motion.pause()
        motion.advance(10040L, 150.0, 100)
        assertEquals(2.0, motion.y, 0.001)
        motion.advance(10080L, 150.0, 100)
        assertEquals(8.0, motion.y, 0.001)
        repeat(40) { motion.advance(10120L + it * 40, 150.0, 100) }
        assertEquals(100.0, motion.y, 0.001)
    }
}
