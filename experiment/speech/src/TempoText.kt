package id.surya.smartteleprompter.speech

import java.text.BreakIterator
import java.util.Locale

private const val LONG_RUN = 1024
private const val CHUNK_SIZE = 480

// Android can spend seconds wrapping a single 100k-character word. Only the
// reader gets extra paragraph breaks. Saved positions stay in source UTF-16.
internal class TempoText(val source: String) {
    private val cuts = mutableListOf<Int>()
    private val newlines = mutableListOf<Int>()
    val display = if (source.length <= LONG_RUN) source else wrapLongRuns()

    private fun wrapLongRuns(): String {
        val boundaries by lazy {
            BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(source) }
        }
        val result = StringBuilder()
        var copied = 0
        var start = 0
        for (end in 0..source.length) {
            if (end < source.length) {
                val c = source[end]
                if (c > ' ' && (c < '\u0080' || !c.isWhitespace())) continue
            }
            if (end - start > LONG_RUN) {
                while (end - start > CHUNK_SIZE) {
                    val cut = boundaries.following(start + CHUNK_SIZE - 1)
                    if (cut == BreakIterator.DONE || cut >= end) break
                    result.append(source, copied, cut)
                    cuts.add(cut)
                    newlines.add(result.length)
                    result.append('\n')
                    copied = cut
                    start = cut
                }
            }
            start = end + 1
        }
        return if (copied == 0) source else result.append(source, copied, source.length).toString()
    }

    fun displayOffset(offset: Int) = offset + cuts.before(offset + 1)
    fun sourceOffset(offset: Int) = offset - newlines.before(offset)

    private fun List<Int>.before(offset: Int): Int {
        val index = binarySearch(offset)
        return if (index >= 0) index else -index - 1
    }
}
