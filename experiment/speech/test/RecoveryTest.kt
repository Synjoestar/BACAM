package id.surya.smartteleprompter.speech

import org.junit.Assert.*
import org.junit.Test

class RecoveryTest {
    private val opening = "Bright lanterns guide sailors home."
    private val middle = "We wait for the changing tide. ".repeat(7)
    private val closing = "Coastal gardens shelter nesting birds nearby."
    private val script = "$opening $middle$closing"
    private val reader = Following(script, "take")
    private val phrase = "coastal gardens shelter"

    private fun event(text: String, revision: Long, final: Boolean = false) =
        SpeechEvent("take", 0, 0, revision, text, final)

    private fun range(word: String, text: String = script): IntRange {
        val start = text.lastIndexOf(word)
        require(start >= 0)
        return start until start + word.length
    }

    @Test fun skippingSeveralSentencesNeedsTwoGrowingMatchesThenFollowsLocally() {
        assertEquals(range("home"), reader.update(opening, true, 0))
        assertNull(reader.update(phrase, false, 0))
        assertEquals(range("shelter"), reader.update("$phrase nesting", false, 0))
        assertEquals(range("nesting"), reader.update("$phrase nesting birds", false, 0))
        assertEquals(range("nearby"), reader.update(closing, true, 0))
    }

    @Test fun restartingAfterTheLastWordNeedsFreshEvidence() {
        reader.seek(script.indexOf("Coastal"))
        assertEquals(range("nearby"), reader.update(closing, true, 0))
        assertNull(reader.update("bright lanterns guide", false, 0))
        assertEquals(range("sailors"), reader.update("bright lanterns guide sailors", true, 0))
        assertEquals(range("home"), reader.update("home", true, 0))
    }

    @Test fun rereadingEarlierWordsInAShortScriptCanMoveBack() {
        val text = "$opening $closing"
        val short = Following(text, "short")
        assertNotNull(short.update("coastal gardens shelter nesting", true, 0))
        assertNull(short.update("bright lanterns guide", false, 0))
        assertEquals(range("sailors", text), short.update("bright lanterns guide sailors", true, 0))
    }

    @Test fun oneFinalDuplicateWeakWordsAndDisconnectedMatchesHold() {
        assertNull(reader.update(closing, true, 0))
        assertNull(reader.update(phrase, false, 0))
        assertNull(reader.update("coastal um gardens shelter", true, 0))
        assertNull(reader.update(phrase, false, 0))
        assertNull(reader.update("nesting birds nearby", true, 0))
        val weak = Following(middle + "We are in the garden.", "weak")
        assertNull(weak.update("we are in", false, 0))
        assertNull(weak.update("we are in the garden", true, 0))
    }

    @Test fun repeatedPhrasesHoldUntilADistinctContinuationIsConfirmed() {
        val text = middle + "Coastal gardens shelter nesting turtles." + middle + closing
        val repeated = Following(text, "repeat")
        assertNull(repeated.update(phrase, false, 0))
        assertNull(repeated.update("$phrase nesting", false, 0))
        assertNull(repeated.update("$phrase nesting birds", false, 0))
        assertEquals(range("nearby", text), repeated.update(closing, true, 0))
    }

    @Test fun manualSeekDiscontinuityAndUnrelatedSpeechCancelPendingRecovery() {
        assertNull(reader.update(phrase, false, 0))
        reader.seek(0)
        assertNull(reader.update("$phrase nesting", true, 0))
        assertNull(reader.update(phrase, false, 0))
        assertNull(reader.update("$phrase nesting", true, 1))
        assertNull(reader.update(phrase, false, 1))
        assertNull(reader.update("turn off my phone", false, 1))
        assertNull(reader.update("$phrase nesting", true, 1))
    }

    @Test fun replayCannotConfirmWithAnOldRevisionOrAnotherUtterance() {
        assertNull(reader.accept(event(phrase, 3)))
        assertNull(reader.accept(event("$phrase nesting", 2)))
        assertNull(reader.accept(event("$phrase nesting", 1).copy(utterance = 1)))
        assertEquals(range("birds"), reader.accept(event("$phrase nesting birds", 2, true).copy(utterance = 1)))
    }

    @Test fun shorteningThenRestoringTheSameUtteranceIsNotARestart() {
        val text = "Bright lanterns guide sailors home across rough seas tonight."
        val local = Following(text, "take")
        assertNull(local.accept(event("bright lanterns guide sailors home across rough", 1)))
        assertEquals(range("rough", text),
            local.accept(event("bright lanterns guide sailors home across rough seas", 2)))
        assertNull(local.accept(event("bright lanterns guide", 3)))
        assertNull(local.accept(event("bright lanterns guide sailors", 4)))
        assertEquals(range("tonight", text), local.accept(event(text, 5, true)))
        assertNull(local.accept(event("bright lanterns guide", 6)))
        assertNull(local.accept(event("bright lanterns guide sailors", 7)))
    }

    @Test fun genuinelyRepeatedWordsInOneGrowingUtteranceCanRestart() {
        val text = "Bright lanterns guide sailors home across rough seas tonight."
        val local = Following(text, "take")
        val start = "bright lanterns guide sailors home across rough"
        assertNull(local.accept(event(start, 1)))
        assertEquals(range("rough", text), local.accept(event("$start seas", 2)))
        assertNull(local.accept(event("$start seas bright lanterns guide sailors", 3)))
        assertEquals(range("home", text),
            local.accept(event("$start seas bright lanterns guide sailors home", 4, true)))
    }

    @Test fun spokenYearCountsAsOneScriptWordAndKeepsUnicodeOffsets() {
        val text = middle + "\uD83C\uDF0A Coastal gardens expanded in 2026."
        val year = Following(text, "take")
        assertNull(year.update("coastal gardens expanded", false, 0))
        assertEquals(range("2026", text), year.update("coastal gardens expanded in twenty twenty six", true, 0))
        val weak = Following(middle + "In 2026 we are here.", "take")
        assertNull(weak.update("in twenty twenty six", false, 0))
        assertNull(weak.update("in twenty twenty six we are here", true, 0))
    }

    @Test fun longScriptHoldsRepeatedPassagesAndFindsUniqueClosingWords() {
        val text = "We wait for the changing tide. ".repeat(1299) + closing
        val long = Following(text, "take")
        assertNull(long.update("wait for the changing", false, 0))
        assertNull(long.update("wait for the changing tide", true, 0))
        assertNull(long.update(phrase, false, 0))
        assertEquals(range("nearby", text), long.update(closing, true, 0))
    }

    @Test fun differentlyWrittenButIdenticallySpokenYearsAreAmbiguous() {
        val text = middle + "Storms flooded towns in 2026 today. " + middle +
            "Storms flooded towns in twenty twenty six today."
        val ambiguous = Following(text, "take")
        val heard = "storms flooded towns in twenty twenty six"
        assertNull(ambiguous.update(heard, false, 0))
        assertNull(ambiguous.update("$heard today", true, 0))
    }
}
