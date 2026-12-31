package id.surya.smartteleprompter.recording

import android.media.AudioFormat.*
import androidx.camera.video.AudioProcessor.AudioFormat
import androidx.camera.video.ExperimentalAudioApi
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

@ExperimentalAudioApi
class ProcessorTest {
    @Test fun callbackSpacingIncludesTempoAndResetsForNextTake() {
        var now = 0L
        val processor = PcmProcessor { now }
        processor.configure(AudioFormat(8000, 1, ENCODING_PCM_16BIT))
        processor.analysis = PcmProcessor.Analysis.NONE
        processor.beginTake()
        for (ms in listOf(0L, 64L, 284L, 348L)) {
            now = ms * 1_000_000
            processor.queueInput(ByteBuffer.allocate(1024))
            processor.getOutput()
        }
        assertEquals(220L, processor.maxCallbackGapMs)
        processor.beginTake()
        now += 5_000_000_000L
        processor.queueInput(ByteBuffer.allocate(1024))
        assertEquals(0L, processor.maxCallbackGapMs)
    }

    @Test fun readerClockUsesOnlySustainedAudioAndResetsAtTakeStart() {
        val processor = PcmProcessor()
        processor.configure(AudioFormat(8000, 1, ENCODING_PCM_16BIT))
        processor.beginTake()
        processor.analysis = PcmProcessor.Analysis.ACTIVITY
        repeat(100) {
            val pcm = ByteArray(160) { i -> if (i % 2 == 0) 0 else if (i % 32 < 16) 5 else -5 }
            processor.queueInput(ByteBuffer.wrap(pcm))
            val copy = ByteArray(pcm.size)
            processor.getOutput().get(copy)
            assertArrayEquals(pcm, copy)
        }
        assertTrue(processor.activity.elapsedMs in 900L..1000L)
        assertEquals(0L, processor.tap!!.queue.queuedSlots)
        assertTrue(processor.summary().contains("copiedBytes=0 overflowBytes=0"))
        processor.beginTake()
        assertEquals(0L, processor.activity.elapsedMs)
    }

    @Test fun fixedPacePassesThroughWithoutAnalysisAndMatchingCanStartLater() {
        val processor = PcmProcessor()
        processor.configure(AudioFormat(8000, 1, ENCODING_PCM_16BIT))
        processor.beginTake()
        processor.analysis = PcmProcessor.Analysis.NONE
        repeat(40) {
            val pcm = ByteBuffer.wrap(ByteArray(160) { if (it % 32 < 16) 5 else -5 })
            processor.queueInput(pcm)
            assertSame(pcm, processor.getOutput())
        }
        assertEquals(0L, processor.activity.elapsedMs)
        assertEquals(0L, processor.tap!!.queue.queuedSlots)
        processor.analysis = PcmProcessor.Analysis.SCRIPT
        processor.queueInput(ByteBuffer.wrap(ByteArray(160) { 9 }))
        processor.getOutput()
        assertEquals(1L, processor.tap!!.queue.queuedSlots)
        assertTrue(processor.tap!!.queue.read { data, _ -> assertEquals(9, data.get().toInt()) })
    }

    @Test fun explicitStopKeepsTailAcrossCameraTeardownOnlyForThisTake() {
        val processor = PcmProcessor()
        processor.configure(AudioFormat(8000, 1, ENCODING_PCM_16BIT))
        processor.beginTake()
        val active = processor.tap!!
        processor.preserveTail()
        processor.queueInput(ByteBuffer.allocate(160))
        processor.getOutput()
        processor.flush()
        processor.reset()
        assertSame(active, processor.analysisTap)
        assertTrue(active.queue.read { bytes, _ -> assertEquals(160, bytes.remaining()) })
        processor.beginTake()
        assertNull(processor.analysisTap)
    }

    @Test fun nextTakeDoesNotInheritUnconsumedAudio() {
        val processor = PcmProcessor()
        processor.configure(AudioFormat(8000, 1, ENCODING_PCM_16BIT))
        processor.beginTake()
        processor.queueInput(ByteBuffer.allocate(4800))
        processor.getOutput()
        val previous = processor.tap
        processor.beginTake()
        assertNotSame(previous, processor.tap)
        assertFalse(processor.tap!!.queue.read { _, _ -> fail() })
    }

    @Test fun countsSurviveResetButNeverCarryIntoNextTake() {
        val processor = PcmProcessor()
        processor.beginTake()
        processor.configure(AudioFormat(8000, 1, ENCODING_PCM_16BIT))
        processor.queueInput(ByteBuffer.allocate(4800))
        processor.getOutput()
        processor.queueInput(ByteBuffer.allocate(160))
        processor.getOutput()
        processor.flush()
        processor.queueInput(ByteBuffer.allocate(1))
        processor.reset()
        assertEquals("buffers=3 copiedBytes=4800 overflowBytes=160 invalidBytes=1 unavailableBytes=0", processor.summary())
        processor.beginTake()
        processor.configure(AudioFormat(44100, 1, ENCODING_PCM_FLOAT))
        processor.queueInput(ByteBuffer.allocate(16))
        assertEquals("buffers=1 copiedBytes=0 overflowBytes=0 invalidBytes=0 unavailableBytes=16", processor.summary())
    }

    @Test fun forwardsOriginalAndInvalidatesCopies() {
        val processor = PcmProcessor()
        val format = AudioFormat(48000, 2, ENCODING_PCM_16BIT)
        assertSame(format, processor.configure(format))
        val input = ByteBuffer.wrap(byteArrayOf(0,1,2,3,4)).apply { position(1) }
        processor.queueInput(input)
        assertSame(input, processor.getOutput())
        assertEquals(1, input.position())
        val queue = processor.tap!!.queue
        assertTrue(queue.read { data, _ -> assertEquals(input, data) })
        processor.queueInput(input)
        processor.flush()
        assertFalse(queue.read { _, _ -> fail() })
        processor.reset()
        assertNull(processor.tap)
    }

    @Test fun unsupportedFormatStillRecords() {
        val processor = PcmProcessor()
        processor.configure(AudioFormat(44100, 1, ENCODING_PCM_FLOAT))
        assertNull(processor.tap)
        val input = ByteBuffer.allocate(16)
        processor.queueInput(input)
        assertSame(input, processor.getOutput())
    }
}


