package id.surya.smartteleprompter.matching

import org.junit.Assert.*
import org.junit.Test

class ScriptMatcherTest {
    private val script = "Today we study water. Today we study energy. In 2026, we\u2019ll present our results."
    private val matcher = ScriptMatcher(script)

    @Test fun indonesianHesitationKeepsTheScriptAndItsOffsetsIntact() {
        val text = "Kapal kecil tiba di pelabuhan."
        val local = ScriptMatcher(text, indonesian = true)
        assertNull(local.follow("kapal", false))
        assertEquals("kecil", local.follow("kapal eh kecil", false)?.let(text::substring))
        assertEquals("tiba", local.follow("kapal eh kecil emm tiba", false)?.let(text::substring))
        assertNull(local.follow("eee eh", true))
    }

    @Test fun aNoisyIndonesianEndingCanConfirmThePriorPhraseButCannotMoveToTheNoise() {
        val text = "Kapal kecil tiba di pelabuhan."
        val local = ScriptMatcher(text, indonesian = true)
        assertNull(local.follow("kapal kecil tiba", false))
        assertEquals("tiba", local.follow("kapal kecil tiba rusak", true)?.let(text::substring))
        assertNull(local.follow("kapal kecil tiba rusak", true))
        assertNull(ScriptMatcher(text, indonesian = true).follow("kecil tiba rusak", true))
        assertNull(ScriptMatcher("$text $text", indonesian = true).follow("kapal kecil tiba rusak", true))
    }

    @Test fun aSharedPhraseBetweenUnrelatedWordsCannotStartIndonesianTracking() {
        val text = "Paman sedang mencari jalan pulang."
        val local = ScriptMatcher(text, indonesian = true)
        assertNull(local.follow("nelayan sedang mencari", false))
        assertNull(local.follow("nelayan sedang mencari jalan", false))
        assertNull(local.follow("nelayan sedang mencari jalan keluar", true))
    }

    @Test fun aSharedPhraseCanStartTrackingOnceTheNextWordMatches() {
        val text = "Paman sedang mencari jalan pulang."
        val local = ScriptMatcher(text, indonesian = true)
        assertNull(local.follow("nelayan sedang mencari jalan", false))
        assertEquals("jalan", local.follow("nelayan sedang mencari jalan pulang", false)?.let(text::substring))
    }

    @Test fun anIndonesianParagraphJumpNeedsNewEvidenceEvenInsideTheLocalWindow() {
        val text = "Kapal kecil tiba di pelabuhan.\n\nPedagang membawa hasil bumi."
        assertNull(ScriptMatcher(text, indonesian = true).follow("pedagang membawa hasil", true))
        val local = ScriptMatcher(text, indonesian = true)
        assertNull(local.follow("pedagang membawa hasil", false))
        assertEquals("bumi", local.follow("pedagang membawa hasil bumi", true)?.let(text::substring))
    }

    @Test fun spokenYearCannotHideASkippedParagraphButManualSeekCanMoveThere() {
        val text = "Pembuka\n\nTahun 2026"
        val spoken = "tahun dua ribu dua puluh enam"
        val local = ScriptMatcher(text, indonesian = true)
        assertNull(local.follow(spoken, true))
        local.seek(text.indexOf("Tahun"))
        assertEquals("2026", local.follow(spoken, true)?.let(text::substring))
    }

    @Test fun misplacedIndonesianWordBoundariesKeepTheLastCertainOffset() {
        val text = "Kemarin kami berjalan melewati jembatan gantung."
        val local = ScriptMatcher(text, indonesian = true)
        assertNull(local.follow("salah baca berjalan mele wati jem batan", false))
        assertEquals("jembatan", local.follow("salah baca berjalan mele wati jem batan ganggu", false)
            ?.let(text::substring))
        val joined = ScriptMatcher(text, indonesian = true)
        assertEquals("gantung", joined.follow("melewati jembatang antung", true)?.let(text::substring))
        assertNull(ScriptMatcher(text).follow("melewati jembatang antung", true))
    }

    @Test fun similarIndonesianSoundsNeedAnExactEndAndGrowingLocalEvidence() {
        val text = "Pagi itu pelajar berkumpul membawa bekal sebelum berangkat."
        val local = ScriptMatcher(text, indonesian = true)
        val sounds = "belajar perkumpul mempawa bekal"
        assertNull(local.follow(sounds, false))
        assertEquals("bekal", local.follow("$sounds lalu", false)?.let(text::substring))
        assertNull(ScriptMatcher(text, indonesian = true).follow(sounds, true))
        assertNull(ScriptMatcher(text, indonesian = true).follow("belajar perkumpul mempawa pekal", true))
    }

    @Test fun noisyIndonesianPartialsCannotChooseBetweenRepeatedPhrasesOrJumpParagraphs() {
        val phrase = "Petugas menyusun laporan keuangan."
        val sounds = "petu gas menyusun laporan"
        for (script in listOf("$phrase $phrase", "Pembuka singkat.\n\n$phrase", "tunggu ".repeat(10) + phrase)) {
            val local = ScriptMatcher(script, indonesian = true)
            assertNull(local.follow(sounds, false))
            assertNull(local.follow("$sounds lain", true))
        }
    }

    @Test fun growingSpeechTracksTheCurrentLineEvenWithRepeatedOpenings() {
        assertNull(matcher.follow("today", false))
        assertEquals(6..7, matcher.follow("today we", false))
        assertEquals(9..13, matcher.follow("today we study", false))
        assertEquals(15..19, matcher.follow("today we study water", false))
        assertNull(matcher.follow("today we study water", false))
        assertEquals(22..26, matcher.follow("today we study water today", false))
    }

    @Test fun changedOrOffScriptWordsDoNotTriggerFastProgress() {
        assertNull(matcher.follow("today", false))
        assertNull(matcher.follow("random we", false))
        assertNull(matcher.follow("random we study", false))
        val weak = ScriptMatcher("We are here.")
        assertNull(weak.follow("we", false))
        assertNull(weak.follow("we are", false))
    }

    @Test fun ambiguousPrefixAndOffScriptSpeechHold() {
        assertNull(matcher.follow("today we", true))
        assertNull(matcher.follow("let me check the camera", true))
        assertNull(matcher.follow("", true))
        assertNull(matcher.follow("the", true))
    }

    @Test fun changingPartialsConfirmWithoutSilentRewind() {
        assertNull(matcher.follow("today we study water", false))
        assertNull(matcher.follow("today we study water", false))
        assertEquals("water", script.substring(matcher.follow("we study water", false)!!))
        assertNull(matcher.follow("today we", true))
        assertEquals("energy", script.substring(matcher.follow("today we study energy", true)!!))
        assertNull(matcher.follow("today we study water", true))
    }

    @Test fun yearAndContractionEachHaveOneDisplayRange() {
        assertEquals("2026", script.substring(matcher.follow("in twenty twenty six", true)!!))
        assertEquals("we\u2019ll", script.substring(matcher.follow("we will", true)!!))
        assertEquals("results", script.substring(matcher.follow("present our results", true)!!))
        assertNull(matcher.follow("results", true))
    }

    @Test fun unicodeAndDirectionsPreserveOriginalOffsets() {
        val text = "\uD83D\uDC4B [pause here]\nDr. Li has 21 books."
        val words = tokenize(text, skipDirections = true)
        assertEquals(listOf("Dr", "Li", "has", "21", "books"), words.map { text.substring(it.range) })
        assertTrue("doctor" in words.first().forms)
        assertTrue("twenty one" in words[3].forms)
        assertEquals("pause", tokenize(text).first().forms.first())
    }

    @Test fun fillerAndSkippedArticleKeepTheContentWordsAligned() {
        val text = "We protect the ocean today."
        val local = ScriptMatcher(text)
        assertEquals("ocean", text.substring(local.follow("protect um ocean", true)!!))
        assertEquals("today", text.substring(local.follow("today", true)!!))
    }

    @Test fun weakAndUnrelatedEvidenceCannotAdvance() {
        assertNull(ScriptMatcher("We are here").follow("we are", true))
        assertNull(ScriptMatcher("We protect oceans").follow("a completely different sentence protect oceans", true))
        assertNull(ScriptMatcher("We protect oceans").follow("protect oceans", false))
    }

    @Test fun repeatedPartialWithOnlyFillerIsNotConfirmation() {
        assertNull(matcher.follow("study water", false))
        assertNull(matcher.follow("um study water", false))
    }

    @Test fun uniqueNextFinalAndManualSeek() {
        val single = ScriptMatcher("Water moves quickly.")
        assertNull(single.follow("water", false))
        assertEquals(0..4, single.follow("water", true))
        assertNull(single.follow("quickly", true))
        single.seek(12)
        assertEquals(12..18, single.follow("quickly", true))
    }
}
