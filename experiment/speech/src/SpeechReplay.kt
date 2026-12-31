package id.surya.smartteleprompter.speech

internal data class SpeechEvent(
    val take: String,
    val generation: Long,
    val utterance: Long,
    val revision: Long,
    val text: String,
    val final: Boolean,
    val capturedNanos: Long = 0L
)

// Confine playback and anchor changes to the same consumer.
internal class SpeechReplay(private val take: String, private val limit: Int = 12) {
    init { require(limit > 0) }
    var generation = 0L
        private set
    private var paused = false
    private var utterance = 0L
    private var revision = 0L
    private var committed = emptyList<String>()
    var words = emptyList<String>()
        private set

    fun update(result: Hypothesis, capturedNanos: Long): SpeechEvent {
        val event = SpeechEvent(take, generation, utterance, revision + 1, result.text, result.final, capturedNanos)
        check(accept(event))
        return event
    }

    fun accept(event: SpeechEvent): Boolean {
        if (paused || event.take != take || event.generation != generation ||
            event.utterance != utterance || event.revision <= revision) return false
        val replacement = event.text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        words = (committed + replacement).takeLast(limit)
        revision = event.revision
        if (event.final) {
            committed = words
            utterance++
            revision = 0
        }
        return true
    }

    fun seek() {
        generation++
        utterance = 0
        revision = 0
        committed = emptyList()
        words = emptyList()
    }

    fun pause() {
        paused = true
        seek()
    }

    fun resume() {
        if (paused) generation++
        paused = false
    }
}
