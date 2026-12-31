package id.surya.smartteleprompter.data

import id.surya.smartteleprompter.BuildConfig
import id.surya.smartteleprompter.audio.AudioTap
import java.nio.ByteBuffer
import kotlin.math.roundToInt

internal fun scriptColumns(widthDp: Int, scale: Float) =
    if (scale < 2f && widthDp >= 44 + 2 * 150 * scale.coerceAtLeast(1f)) 2 else 1

internal fun targetSpeed(distance: Int, lineHeight: Int, seconds: Int): Int? {
    if (lineHeight <= 0 || seconds <= 0) return null
    return (distance * 180.0 / (seconds * lineHeight.toDouble())).roundToInt().takeIf { it in 24..360 }
}

private const val OLD_INSTRUCTION = "memilih baris"
private const val ORIGINAL_WELCOME = "Selamat datang di BACAM.\n\nTarik napas, lihat ke arah kamera, lalu mulai bercerita.\n\n" +
    "Geser teks untuk $OLD_INSTRUCTION. Tekan Putar untuk latihan atau tombol merah untuk merekam.\n\n" +
    "Buka Skrip untuk menulis atau mengimpor teks sendiri."
internal val welcomeText = if (BuildConfig.TEMPO_ONLY)
    ORIGINAL_WELCOME.replace(OLD_INSTRUCTION, "mengatur posisi baca") else ORIGINAL_WELCOME

internal class ReadingSession {
    var text = ""
        private set
    var key = ""
        private set
    var offset = 0
    var fraction = 0f

    fun load(item: Script?, sample: String, savedKey: String, savedOffset: Int, savedFraction: Float = 0f) {
        if (item == null || item.text.body.isBlank()) {
            // An unselected copy lives only for this process, including across rotation.
            key = ""
            if (text.isEmpty()) text = sample
            return
        }
        val stored = "${item.id}:${item.revision}"
        val starter = BuildConfig.TEMPO_ONLY && item.revision == 1L &&
            item.text == Manuscript("Latihan pertama", ORIGINAL_WELCOME)
        val revision = if (starter) "$stored:welcome31" else stored
        if (revision == key) return
        val next = if (starter) welcomeText else item.text.body
        // Translate code 30 bookmarks once, without rewriting the saved script.
        val legacy = starter && savedKey == stored
        val shift = if (legacy && savedOffset >= ORIGINAL_WELCOME.indexOf(OLD_INSTRUCTION) + OLD_INSTRUCTION.length)
            next.length - ORIGINAL_WELCOME.length else 0
        val phrase = text.drop(offset).take(48)
        fraction = when {
            key.substringBefore(':') == item.id && text == next -> fraction
            (revision == savedKey || legacy) && savedFraction in 0f..1f -> savedFraction
            else -> 0f
        }
        offset = when {
            key.substringBefore(':') == item.id && text == next -> offset
            key.substringBefore(':') == item.id && phrase.isNotBlank() -> {
                val index = next.indexOf(phrase)
                if (index >= 0 && index == next.lastIndexOf(phrase)) index else 0
            }
            revision == savedKey || legacy -> (savedOffset.coerceIn(0, next.lastIndex) + shift).coerceAtMost(next.lastIndex)
            else -> 0
        }
        key = revision
        text = next
    }
}

// Only the UI thread creates sessions. Workers discard stale reads and errors.
internal class PracticeGate {
    @Volatile private var active: Any? = null
    private var blocked = false
    fun start(): Any? {
        if (blocked || active != null) return null
        return Any().also { active = it }
    }
    fun accepts(token: Any) = active === token
    fun stop() { active = null }
    fun blockForCapture() { blocked = true; stop() }
    fun allowPractice() { blocked = false }
}

internal class PracticeInput(val tap: AudioTap) {
    @Volatile var ready = false

    fun accept(block: ByteBuffer) {
        if (ready) tap.offer(block)
    }
}

internal fun canStartTake(ready: Boolean, streaming: Boolean, busy: Boolean, topResumed: Boolean) =
    topResumed && ready && streaming && !busy

internal class StudioMotion {
    var y = 0.0
    private var last: Long? = null

    fun pause() { last = null }

    fun remainingSeconds(end: Int, pixelsPerSecond: Double): Int =
        if (pixelsPerSecond > 0) kotlin.math.ceil((end - y).coerceAtLeast(0.0) / pixelsPerSecond).toInt()
        else 0

    fun advance(now: Long, pixelsPerSecond: Double, end: Int) {
        val elapsed = (now - (last ?: now)).coerceIn(0L, 100L)
        last = now
        y = (y + pixelsPerSecond * elapsed / 1000).coerceIn(0.0, end.toDouble())
    }
}
