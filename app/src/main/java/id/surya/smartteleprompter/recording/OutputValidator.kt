package id.surya.smartteleprompter.recording

import java.util.concurrent.FutureTask
import kotlin.math.abs

internal enum class Verdict { Valid, Review, Invalid }
internal enum class ReviewReason { Quiet, Silenced, AudioGap, VideoGap, Timing }
internal enum class FailedTrack { Video, Audio }
internal data class Inspection(
    val verdict: Verdict,
    val reasons: Set<ReviewReason> = emptySet(),
    val failedTrack: FailedTrack? = null
)

internal data class TrackEvidence(
    val durationUs: Long,
    val firstUs: Long,
    val lastUs: Long,
    val peak: Int,
    val interrupted: Boolean = false
)

internal class OutputValidator(private val read: (audio: Boolean) -> TrackEvidence) {
    fun validate(): Verdict = inspect().verdict

    fun inspect(silenced: Boolean = false): Inspection {
        // Each MediaProbe.read owns its extractor and codec. Join before any publication.
        val sound = FutureTask { readTrack(true) }
        Thread(sound, "VerifyAudio").start()
        val picture = readTrack(false)
        val decodedAudio = try {
            sound.get()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return Inspection(Verdict.Invalid)
        }
        // Some devices cannot allocate both decoders at once. Retry only failed reads.
        val video = (picture ?: readTrack(false))?.takeIf { it.validTimes() }
            ?: return Inspection(Verdict.Invalid, failedTrack = FailedTrack.Video)
        val audio = (decodedAudio ?: readTrack(true))?.takeIf { it.validTimes() }
            ?: return Inspection(Verdict.Invalid, failedTrack = FailedTrack.Audio)
        val reasons = mutableSetOf<ReviewReason>()
        if (silenced) reasons += ReviewReason.Silenced
        if (audio.peak < 104) reasons += ReviewReason.Quiet
        if (audio.interrupted || audio.durationUs - audio.lastUs > 100_000) reasons += ReviewReason.AudioGap
        if (video.interrupted || video.durationUs - video.lastUs > 100_000) reasons += ReviewReason.VideoGap
        if (abs(video.durationUs - audio.durationUs) > 100_000 ||
            abs(video.firstUs - audio.firstUs) > 100_000 ||
            abs(video.lastUs - audio.lastUs) > 100_000) reasons += ReviewReason.Timing
        return Inspection(if (reasons.isEmpty()) Verdict.Valid else Verdict.Review, reasons)
    }

    private fun TrackEvidence.validTimes() = durationUs > 0 && firstUs >= 0 && lastUs >= firstUs

    private fun readTrack(audio: Boolean): TrackEvidence? = try {
        read(audio)
    } catch (_: Exception) {
        null
    }
}
