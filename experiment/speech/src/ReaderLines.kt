package id.surya.smartteleprompter.speech

import kotlin.math.abs

internal fun verticalDrag(dx: Float, dy: Float, slop: Int) =
    abs(dy) > slop && abs(dy) > abs(dx)

internal fun studioLineRanges(text: CharSequence, count: Int, endOf: (Int) -> Int) = buildList {
    var start = 0
    repeat(count) { line ->
        val end = endOf(line)
        var last = end - 1
        while (last >= start && text[last].isWhitespace()) last--
        if (last >= start) add(start..last)
        start = end
    }
}

internal class ReaderLines(words: List<IntRange>, topOf: (Int) -> Int) {
    data class Line(val word: IntRange, val top: Int)

    private val lines = buildList<Line> {
        for (word in words) {
            val top = topOf(word.first)
            if (lastOrNull()?.top != top) add(Line(word, top))
        }
    }

    val size get() = lines.size
    val lastTop get() = lines.lastOrNull()?.top ?: 0
    operator fun get(index: Int) = lines.getOrNull(index)
    fun nearest(y: Int) = lines.minByOrNull { abs(it.top - y) }
    fun indexOf(offset: Int): Int {
        val i = lines.binarySearchBy(offset) { it.word.first }
        return if (i >= 0) i else (-i - 2).coerceAtLeast(0)
    }
}
