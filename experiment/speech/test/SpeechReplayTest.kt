package id.surya.smartteleprompter.speech

import org.junit.Assert.*
import org.junit.Test

class SpeechReplayTest {
    private val replay = SpeechReplay("take", 3)
    private val first = SpeechEvent("take", 0, 0, 1, "one too", false)

    @Test fun revisionsReplaceAndFinalSeals() {
        assertTrue(replay.accept(first))
        assertTrue(replay.accept(first.copy(revision = 3, text = "one two")))
        assertFalse(replay.accept(first.copy(revision = 2, final = true)))
        assertEquals(listOf("one", "two"), replay.words)
        assertTrue(replay.accept(first.copy(revision = 4, text = "one two three", final = true)))
        assertFalse(replay.accept(first.copy(revision = 5)))
        assertTrue(replay.accept(first.copy(utterance = 1, text = "four")))
        assertEquals(listOf("two", "three", "four"), replay.words)
        assertTrue(replay.accept(first.copy(utterance = 1, revision = 2, text = "", final = true)))
        assertEquals(listOf("one", "two", "three"), replay.words)
    }

    @Test fun pauseAndSeekInvalidateInFlightEvents() {
        assertFalse(replay.accept(first.copy(take = "other")))
        assertFalse(replay.accept(first.copy(utterance = 1)))
        assertTrue(replay.accept(first))
        replay.pause()
        assertTrue(replay.words.isEmpty())
        assertFalse(replay.accept(first.copy(generation = replay.generation)))
        replay.resume()
        assertFalse(replay.accept(first.copy(revision = 2)))
        val resumed = first.copy(generation = replay.generation)
        assertTrue(replay.accept(resumed))
        replay.seek()
        assertFalse(replay.accept(resumed.copy(revision = 2)))
        assertTrue(replay.words.isEmpty())
        assertTrue(replay.accept(first.copy(generation = replay.generation)))
    }
}
