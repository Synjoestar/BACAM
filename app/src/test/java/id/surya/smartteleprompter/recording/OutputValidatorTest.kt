package id.surya.smartteleprompter.recording

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class OutputValidatorTest {
    private val good = TrackEvidence(2_000_000, 0, 1_970_000, 1024)
    private fun check(expected: Verdict, audio: TrackEvidence = good, video: TrackEvidence = good) {
        assertEquals(expected, OutputValidator { if (it) audio else video }.validate())
    }

    @Test fun bothDecodersRunTogetherAndBothWarningsSurvive() {
        val ready = CountDownLatch(2)
        val inspection = OutputValidator { audio ->
            ready.countDown()
            check(ready.await(2, TimeUnit.SECONDS))
            if (audio) good.copy(peak = 0) else good.copy(interrupted = true)
        }.inspect()
        assertEquals(Inspection(Verdict.Review, setOf(ReviewReason.Quiet, ReviewReason.VideoGap)), inspection)
    }

    @Test fun busyDecoderGetsOneSerialRetryBeforeRejection() {
        var attempts = 0
        val result = OutputValidator { audio ->
            if (audio && ++attempts == 1) error("temporarily unavailable")
            good
        }.inspect()
        assertEquals(Verdict.Valid, result.verdict)
        assertEquals(2, attempts)
    }

    @Test fun invalidTimestampsCannotBeReplacedByRetry() {
        var attempts = 0
        val result = OutputValidator { audio ->
            if (!audio && ++attempts == 1) good.copy(firstUs = -1) else good
        }.inspect()
        assertEquals(FailedTrack.Video, result.failedTrack)
        assertEquals(1, attempts)
    }

    @Test fun healthy() = check(Verdict.Valid)
    @Test fun matchingTrackDurationsCannotHideATruncatedTail() {
        val partial = good.copy(lastUs = 200_000)
        val result = OutputValidator { partial }.inspect()
        assertEquals(Verdict.Review, result.verdict)
        assertEquals(setOf(ReviewReason.AudioGap, ReviewReason.VideoGap), result.reasons)
        val boundary = good.copy(lastUs = 1_900_000)
        check(Verdict.Valid, boundary, boundary)
    }
    @Test fun identifiesReviewReasons() {
        fun reason(audio: TrackEvidence = good, video: TrackEvidence = good, muted: Boolean = false) =
            OutputValidator { if (it) audio else video }.inspect(muted)

        assertEquals(setOf(ReviewReason.Quiet), reason(good.copy(peak = 103)).reasons)
        assertEquals(setOf(ReviewReason.Silenced), reason(muted = true).reasons)
        assertEquals(Verdict.Review, reason(muted = true).verdict)
        assertEquals(setOf(ReviewReason.Timing), reason(good.copy(firstUs = 100_001)).reasons)
        assertEquals(Verdict.Valid, reason(good.copy(firstUs = 100_000, peak = 104)).verdict)
        assertEquals(setOf(ReviewReason.Quiet, ReviewReason.VideoGap),
            reason(good.copy(peak = 0), good.copy(interrupted = true)).reasons)
        assertEquals(Verdict.Invalid, reason(good.copy(durationUs = 0), muted = true).verdict)
    }
    @Test fun emptyVideo() = check(Verdict.Invalid, video = good.copy(lastUs = -1))
    @Test fun missingDuration() = check(Verdict.Invalid, good.copy(durationUs = 0))
    @Test fun silent() = check(Verdict.Review, good.copy(peak = 0))
    @Test fun quiet() = check(Verdict.Review, good.copy(peak = 20))
    @Test fun shortAudio() = check(Verdict.Review, good.copy(durationUs = 900_000, lastUs = 880_000))
    @Test fun gap() = check(Verdict.Review, good.copy(interrupted = true))
    @Test fun failedDecode() {
        assertEquals(Verdict.Invalid, OutputValidator { error("codec failed") }.validate())
    }
}
