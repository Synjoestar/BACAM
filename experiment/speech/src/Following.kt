package id.surya.smartteleprompter.speech

import id.surya.smartteleprompter.matching.ScriptMatcher

internal class Following(script: String, private val take: String, indonesian: Boolean = false) {
    private var matcher = index(script, indonesian)
    private var pendingOffset: Int? = null
    private fun index(script: String, indonesian: Boolean) = lazy(LazyThreadSafetyMode.NONE) {
        ScriptMatcher(script, indonesian = indonesian)
    }
    private var generation = -1L
    private var utterance = -1L
    private var revision = 0L

    // The first hypothesis indexes the text on the speech worker. Timed takes never index it.
    @Synchronized fun seek(offset: Int) {
        pendingOffset = offset
    }

    // Selected for the first time during a timed take, before resuming at the displayed word.
    @Synchronized fun language(script: String, indonesian: Boolean) {
        matcher = index(script, indonesian)
    }

    @Synchronized fun accept(event: SpeechEvent): IntRange? {
        if (event.take != take || event.generation < generation || event.revision <= 0) return null
        if (event.generation == generation && event.utterance < utterance) return null
        if (event.generation != generation || event.utterance != utterance) {
            if (event.generation == generation) matcher.value.discardPartial()
            utterance = event.utterance
            revision = 0
        }
        if (event.revision <= revision) return null
        revision = if (event.final) Long.MAX_VALUE else event.revision
        return update(event.text, event.final, event.generation)
    }

    @Synchronized fun update(text: String, final: Boolean, epoch: Long): IntRange? {
        if (epoch < generation) return null
        if (epoch != generation) {
            generation = epoch
            matcher.value.discardPartial()
        }
        val active = matcher.value
        pendingOffset?.let {
            active.seek(it)
            pendingOffset = null
        }
        return active.follow(text, final)
    }
}

internal fun scrollStep(current: Double, target: Int, lineHeight: Double, seconds: Double): Double {
    val delta = target - current
    if (seconds <= 0) return current
    if (kotlin.math.abs(delta) < 0.5) return target.toDouble()
    val dt = seconds.coerceAtMost(0.05)
    val limit = 4 * lineHeight * dt
    return current + (delta * minOf(1.0, dt * 22)).coerceIn(-limit, limit)
}
