package id.surya.smartteleprompter.speech

import id.surya.smartteleprompter.audio.AudioTap
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class SpeechStreamTest {
    private val stream = SpeechStream("42")
    private val tap = AudioTap(16000, 1)
    private fun offer(value: Int) { tap.offer(ByteBuffer.wrap(ByteArray(320) { value.toByte() })) }
    private fun packet(): Packet {
        offer(1)
        return stream.poll(tap, false)!!
    }
    private fun reply(packet: Packet, text: String, final: Boolean = false): SpeechEvent? {
        var event: SpeechEvent? = null
        assertTrue(stream.receive(packet, tap, Hypothesis(text, final), packet.capturedNanos) { event = it })
        return event
    }

    @Test fun coordinatorIdentityRevisionsAndDrain() {
        fun checkReply(input: Packet, expected: SpeechEvent) {
            assertEquals(expected.copy(capturedNanos = input.capturedNanos),
                reply(input, expected.text, expected.final))
        }
        checkReply(packet(), SpeechEvent("42", 0, 0, 1, "hi", false))
        checkReply(packet(), SpeechEvent("42", 0, 0, 2, "hello", true))
        checkReply(packet(), SpeechEvent("42", 0, 1, 1, "you", false))
        checkReply(stream.poll(tap, true)!!, SpeechEvent("42", 0, 1, 2, "there", true))
        assertEquals(listOf("hello", "there"), stream.words)
    }

    @Test fun stopAfterSeekFindsFreshAudioBehindOldSlots() {
        repeat(20) { offer(2) }
        stream.seek()
        offer(3)
        val tail = stream.poll(tap, true)!!
        assertArrayEquals(ByteArray(320) { 3 }, tail.bytes)
        reply(tail, "last")
        assertTrue(stream.poll(tap, true)!!.end)
    }

    @Test fun queuedUiUpdateExpiresEvenWhenTheDecoderRepliedInTime() {
        val input = packet()
        val event = reply(input, "one")!!
        assertTrue(stream.isCurrent(event) { input.capturedNanos + 500_000_000L })
        assertFalse(stream.isCurrent(event) { input.capturedNanos + 500_000_001L })
        assertFalse(stream.isCurrent(event) { input.capturedNanos - 1L })
    }

    @Test fun queuedUiUpdateCannotSurvivePauseAndResume() {
        val event = reply(packet(), "one two")!!
        assertTrue(stream.isCurrent(event))
        stream.pause()
        stream.resume()
        assertFalse(stream.isCurrent(event))
        assertFalse(stream.isCurrent(event.copy(take = "another", generation = 2)))
    }

    @Test fun manualCorrectionRejectsLateAudioAndResumesAtTheChosenWord() {
        val script = "Bright clouds drift. Blue waves break."
        val reader = Following(script, "42")
        val last = reply(packet(), "blue waves break", true)!!
        assertEquals("break", script.substring(reader.accept(last)!!))
        val pending = packet()
        stream.pause()
        reader.seek(0)
        offer(3)
        stream.resume()
        assertFalse(stream.isCurrent(last))
        assertFalse(stream.receive(pending, tap, Hypothesis("break", true), pending.capturedNanos) { fail() })
        val first = packet()
        assertTrue(first.reset)
        assertArrayEquals(ByteArray(320) { 1 }, first.bytes)
        assertEquals("Bright", script.substring(reader.accept(reply(first, "bright", true)!!)!!))
    }

    @Test fun seekDropsPendingStagedAndQueuedAudio() {
        val old = packet()
        offer(2)
        stream.prefetch(tap)
        offer(3)
        stream.seek()
        assertFalse(stream.receive(old, tap, Hypothesis("old", false), old.capturedNanos) { fail() })
        val next = packet()
        assertTrue(next.reset)
        assertArrayEquals(ByteArray(320) { 1 }, next.bytes)
        assertEquals(1L, reply(next, "fresh")!!.generation)
    }

    @Test fun pauseDiscardsAudioEvenWhenResumePrecedesNextPoll() {
        reply(packet(), "old")
        stream.pause()
        offer(2)
        assertNull(stream.poll(tap, false))
        offer(3)
        stream.resume()
        assertTrue(stream.words.isEmpty())
        val next = packet()
        assertTrue(next.reset)
        assertEquals(320, next.bytes.size)
        assertEquals(2L, reply(next, "new")!!.generation)
    }

    @Test fun tempoReleasesSlotsWhileOldVoiceResponseIsStillPending() {
        val old = packet()
        stream.pause()
        val epoch = tap.queue.generation
        repeat(8) {
            repeat(10) { offer(2) }
            stream.prefetch(tap)
        }
        assertEquals(epoch, tap.queue.generation)
        assertEquals(0L, tap.queue.queuedSlots)
        stream.resume()
        offer(3)
        assertFalse(stream.receive(old, tap, null, old.capturedNanos) { fail() })
        val fresh = stream.poll(tap, false)!!
        assertTrue(fresh.reset)
        assertArrayEquals(ByteArray(320) { 3 }, fresh.bytes)
    }

    @Test fun overflowWhileWaitingReclaimsOnlyObsoleteAudio() {
        val old = packet()
        repeat(31) { offer(2) }
        stream.prefetch(tap)
        assertEquals(0L, tap.queue.queuedSlots)
        repeat(10) { offer(3) }
        stream.prefetch(tap)
        assertFalse(stream.receive(old, tap, null, old.capturedNanos) { fail() })
        val fresh = stream.poll(tap, false)!!
        assertTrue(fresh.reset)
        assertArrayEquals(ByteArray(3200) { 3 }, fresh.bytes)
    }

    @Test fun resumeDuringDelayedReplyKeepsTheSameHeadroomAsContinuousVoice() {
        for (resume in listOf(false, true)) {
            val voice = SpeechStream("42")
            val camera = AudioTap(8000, 1)
            camera.offer(ByteBuffer.allocate(1024))
            val old = voice.poll(camera, false)!!
            if (resume) {
                voice.pause()
                camera.offer(ByteBuffer.allocate(160))
                voice.resume()
            }
            val chunks = (1..5).map { n -> ByteArray(1024) { n.toByte() } }
            val occupancy = chunks.map {
                camera.offer(ByteBuffer.wrap(it))
                if (camera.queue.queuedSlots >= 10) voice.prefetch(camera)
                camera.queue.queuedSlots
            }
            assertEquals(listOf(if (resume) 8L else 7L, 4L, 11L, 18L, 25L), occupancy)
            assertEquals(0L, camera.queue.generation)
            assertEquals(!resume, voice.receive(old, camera, null, old.capturedNanos) {
                assertFalse(resume)
            })
            val audio = java.io.ByteArrayOutputStream()
            while (true) {
                val next = voice.poll(camera, false) ?: break
                assertEquals(resume && audio.size() == 0, next.reset)
                audio.write(next.bytes)
                assertTrue(voice.receive(next, camera, null, next.capturedNanos) {})
            }
            assertArrayEquals(chunks.reduce { a, b -> a + b }, audio.toByteArray())
        }
    }

    @Test fun resumedPrefetchCannotCrossTapOrFlushBoundaries() {
        for (replace in listOf(false, true)) {
            val voice = SpeechStream("42")
            val original = AudioTap(16000, 1)
            voice.seek()
            original.offer(ByteBuffer.allocate(3200))
            voice.prefetch(original)
            assertEquals(0L, original.queue.queuedSlots)
            val current = if (replace) AudioTap(16000, 1) else original.apply { flush() }
            current.offer(ByteBuffer.wrap(ByteArray(320) { 7 }))
            val fresh = voice.poll(current, false)!!
            assertTrue(fresh.reset)
            assertArrayEquals(ByteArray(320) { 7 }, fresh.bytes)
        }
    }

    @Test fun slowReplyWithCameraSizedBurstsDoesNotCauseRepeatedOverflow() {
        val camera = AudioTap(8000, 1)
        fun burst(value: Int) = camera.offer(ByteBuffer.wrap(ByteArray(1024) { value.toByte() }))
        burst(0)
        val old = stream.poll(camera, false)!!
        for (n in 1..8) {
            burst(n)
            if (camera.queue.queuedSlots >= 10) stream.prefetch(camera)
        }
        assertEquals(1L, camera.queue.generation)
        assertFalse(stream.receive(old, camera, null, old.capturedNanos) { fail() })
        val recovered = stream.poll(camera, false)!!
        assertTrue(recovered.reset)
        assertArrayEquals(ByteArray(1024) { 7 } + ByteArray(480) { 8 }, recovered.bytes)
        assertTrue(stream.receive(recovered, camera, null, recovered.capturedNanos) {})
        assertArrayEquals(ByteArray(544) { 8 }, stream.poll(camera, false)!!.bytes)
    }

    @Test fun prefetchLeavesFreshAudioBehindAFlushedPrefix() {
        val old = packet()
        repeat(15) { offer(2) }
        tap.flush()
        repeat(10) { offer(3) }
        stream.prefetch(tap)
        assertEquals(10L, tap.queue.queuedSlots)
        assertFalse(stream.receive(old, tap, null, old.capturedNanos) { fail() })
        assertArrayEquals(ByteArray(3200) { 3 }, stream.poll(tap, false)!!.bytes)
    }

    @Test fun delayedFinalKeepsTheNextUtteranceIncludingPrefetchedAudio() {
        val old = packet()
        repeat(10) { offer(2) }
        stream.prefetch(tap)
        offer(3)
        assertTrue(stream.receive(old, tap, Hypothesis("late", true), old.capturedNanos + 501_000_000L) {
            assertNull(it)
        })
        val first = requireNotNull(stream.poll(tap, false))
        assertTrue(first.reset)
        assertArrayEquals(ByteArray(3200) { 2 }, first.bytes)
        assertEquals(1L, reply(first, "next")!!.generation)
        val tail = requireNotNull(stream.poll(tap, true))
        assertFalse(tail.reset)
        assertArrayEquals(ByteArray(320) { 3 }, tail.bytes)
        reply(tail, "next words")
        assertTrue(stream.poll(tap, true)!!.end)
    }

    @Test fun queueLossAndOldEndpointCannotCarryWordsForward() {
        reply(packet(), "previous")
        val lost = packet()
        tap.flush()
        assertFalse(stream.receive(lost, tap, null, lost.capturedNanos) { fail() })
        assertTrue(stream.words.isEmpty())
        assertEquals(1L, reply(packet(), "partial")!!.generation)
        val late = packet()
        assertTrue(stream.receive(late, tap, Hypothesis("late", true), late.capturedNanos + 501_000_000L) {
            assertNull(it)
        })
        assertTrue(stream.words.isEmpty())
        assertTrue(packet().reset)
    }
}
