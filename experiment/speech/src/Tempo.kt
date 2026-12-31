package id.surya.smartteleprompter.speech

import id.surya.smartteleprompter.matching.tokenize

internal class Tempo(text: String, private val wpm: Int) {
    private val ranges = tokenize(text).map { it.range }
    val wordCount get() = ranges.size
    private var anchor = 0
    private var startMs: Long? = null
    private var pausedAt: Long? = null
    var finished = false
        private set

    init { require(wpm > 0) }

    fun start(now: Long, offset: Int = 0) {
        anchor = ranges.indexOfFirst { it.last >= offset }.let { if (it < 0) ranges.size else it }
        startMs = now
        pausedAt = null
        finished = anchor == ranges.size
    }

    fun pause(now: Long) {
        if (pausedAt == null) pausedAt = now
    }

    fun seekPaused(now: Long, offset: Int) {
        start(now, offset)
        pause(now)
    }

    fun resume(now: Long) {
        val stopped = pausedAt ?: return
        startMs = startMs?.plus((now - stopped).coerceAtLeast(0))
        pausedAt = null
    }

    fun at(now: Long): IntRange? {
        val start = startMs ?: return null
        if (anchor >= ranges.size) return null
        val elapsed = ((pausedAt ?: now) - start).coerceAtLeast(0)
        val index = anchor + elapsed * wpm / 60000
        finished = index >= ranges.lastIndex
        return ranges[minOf(index, ranges.lastIndex.toLong()).toInt()]
    }
}
