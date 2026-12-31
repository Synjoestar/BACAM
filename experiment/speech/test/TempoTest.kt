package id.surya.smartteleprompter.speech

import org.junit.Assert.*
import org.junit.Test

class TempoTest {
    private val text = "one two three four five"
    private val clock = Tempo(text, 120)
    private fun word(ms: Long) = clock.at(ms)?.let(text::substring)

    @Test fun advancesByElapsedTimeWithoutSpeechAndStopsAtLastWord() {
        assertNull(word(8000))
        clock.start(8000)
        assertEquals("one", word(8499))
        assertEquals("two", word(8500))
        assertEquals("four", word(9625))
        assertEquals("five", word(30000))
        assertTrue(clock.finished)
    }

    @Test fun pauseDoesNotSkipAheadAndNewAnchorResetsClock() {
        clock.start(1000)
        clock.pause(1750)
        assertEquals("two", word(20000))
        clock.resume(21000)
        assertEquals("two", word(21249))
        assertEquals("three", word(21250))
        clock.start(30000, 14)
        assertEquals("four", word(30000))
        assertEquals("five", word(30500))
    }

    @Test fun punctuationOnlyAndRepeatedPauseAreSafe() {
        val empty = Tempo("...", 120)
        empty.start(100)
        assertNull(empty.at(300))
        clock.start(0)
        clock.pause(200)
        clock.pause(2000)
        clock.resume(4000)
        clock.resume(4200)
        assertEquals("two", word(4300))
    }
}
