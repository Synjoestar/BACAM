package id.surya.smartteleprompter.speech

import id.surya.smartteleprompter.matching.tokenize
import org.junit.Assert.*
import org.junit.Test

class ReaderLinesTest {
    @Test fun tempoKeepsOrdinaryParagraphsAndTheirOffsets() {
        val body = "Baca dengan tenang. ".repeat(5000)
        val prompt = TempoText(body)
        assertSame(body, prompt.display)
        assertEquals(body.length, prompt.sourceOffset(body.length))
        assertEquals(50001, prompt.displayOffset(50001))
    }

    @Test fun tempoBoundsLongRunsAndRestoresEveryOriginalOffset() {
        val body = "A".repeat(99998) + "🌊"
        val prompt = TempoText(body)
        assertTrue(prompt.display.lines().all { it.length in 1..1024 })
        assertEquals(body, prompt.display.replace("\n", ""))
        for (offset in 0..body.length) {
            val position = prompt.displayOffset(offset)
            assertEquals(offset, prompt.sourceOffset(position))
            if (offset < body.length) assertEquals(body[offset], prompt.display[position])
        }
    }

    @Test fun tempoBreaksPreserveClustersAndExistingWhitespace() {
        val clusters = "🌊e\u0301".repeat(600)
        val body = "Pembuka\n\na$clusters\tabc$clusters akhir"
        val prompt = TempoText(body)
        assertTrue(prompt.display.lines().size > 4)
        assertTrue(prompt.display.startsWith("Pembuka\n\n"))
        assertFalse(prompt.display.contains("e\n"))
        assertFalse(prompt.display.contains("\uD83C\n"))
        assertEquals(body.indexOf("akhir"), prompt.sourceOffset(prompt.display.indexOf("akhir")))
        assertSame(body, prompt.source)
    }

    @Test fun studioCanReachWrappedWordEndAndIgnoresBlankLines() {
        val text = "Nusantara!\n  \n"
        val ends = listOf(6, 11, 14)
        val ranges = studioLineRanges(text, ends.size) { ends[it] }
        val map = ReaderLines(ranges) { if (it < 6) 0 else 410 }
        assertEquals(2, map.size)
        assertEquals(410, map.lastTop)
        assertEquals("ara!", text.substring(map[1]!!.word))
    }

    private val script = "🌊 Blue sea\n\nSilver moon\nWarm sand"
    private val words = tokenize(script).map { it.range }
    private val lines = ReaderLines(words) { offset ->
        when {
            offset < script.indexOf("Silver") -> 0
            offset < script.indexOf("Warm") -> 140
            else -> 215
        }
    }

    @Test fun snapsToNearestReadableLineAndClampsAtBothEnds() {
        assertEquals(3, lines.size)
        assertEquals(words[0], lines.nearest(-400)?.word)
        assertEquals(words[0], lines.nearest(69)?.word)
        assertEquals(words[2], lines.nearest(71)?.word)
        assertEquals(words[4], lines.nearest(2000)?.word)
        assertNull(ReaderLines(emptyList()) { 0 }.nearest(100))
    }

    @Test fun steppingUsesTheCurrentLineEvenWhenTheSecondWordIsHighlighted() {
        assertEquals(1, lines.indexOf(words[3].first))
        assertEquals(words[0], lines[0]?.word)
        assertEquals(words[4], lines[2]?.word)
        assertNull(lines[-1])
        assertNull(lines[3])
    }

    @Test fun resizeMapsTheSameUtf16WordToItsNewLine() {
        val selected = words[3]
        val narrow = ReaderLines(words) { offset -> words.indexOfFirst { it.first == offset } * 55 }
        assertEquals(140, lines[lines.indexOf(selected.first)]?.top)
        assertEquals(165, narrow[narrow.indexOf(selected.first)]?.top)
        assertEquals("moon", script.substring(selected))
    }

    @Test fun horizontalMotionAndTouchJitterDoNotStartADrag() {
        assertFalse(verticalDrag(0f, 12f, 12))
        assertFalse(verticalDrag(30f, -21f, 12))
        assertTrue(verticalDrag(4f, -13f, 12))
        assertTrue(verticalDrag(2f, 23f, 12))
    }

    @Test fun timedCorrectionAfterEndWaitsForExplicitResume() {
        val timer = Tempo(script, 120)
        timer.start(0)
        timer.at(10000)
        assertTrue(timer.finished)
        timer.seekPaused(11000, words[2].first)
        assertFalse(timer.finished)
        assertEquals(words[2], timer.at(30000))
        timer.resume(30000)
        assertEquals(words[2], timer.at(30499))
        assertEquals(words[3], timer.at(30500))
    }
}
