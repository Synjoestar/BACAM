package id.surya.smartteleprompter.recording

import id.surya.smartteleprompter.session.Result
import org.junit.Assert.assertEquals
import org.junit.Test

class RecordingMessageTest {
    @Test fun completedTakeShowsTheFolder() {
        assertEquals("Video tersimpan di Movies/BACAM.",
            recordingMessage(Result.Completed, Inspection(Verdict.Valid), false, "BACAM"))
        assertEquals("Video tersimpan di Movies/Smart Teleprompter.",
            recordingMessage(Result.Completed, Inspection(Verdict.Valid), false))
    }

    @Test fun identifiesWhichTrackNeedsReview() {
        fun message(audio: Boolean, video: Boolean): String {
            val inspection = OutputValidator { sound ->
                TrackEvidence(2_000_000, 0, 1_970_000, 1024, if (sound) audio else video)
            }.inspect()
            assertEquals(Verdict.Review, inspection.verdict)
            return recordingMessage(Result.Failed, inspection, false)
        }
        assertEquals("Ada jeda pada suara. File tetap di aplikasi.", message(true, false))
        assertEquals("Ada jeda pada gambar. File tetap di aplikasi.", message(false, true))
        assertEquals("Ada jeda pada gambar dan suara. File tetap di aplikasi.", message(true, true))
    }

    @Test fun lowSpaceAndQuietAudioAreBothReported() {
        val review = Inspection(Verdict.Review, setOf(ReviewReason.Quiet))
        assertEquals("Ruang menipis. Rekaman berhenti. Suara terlalu pelan. File tetap di aplikasi.",
            recordingMessage(Result.Failed, review, true))
        assertEquals("Suara terlalu pelan. File tetap di aplikasi.",
            recordingMessage(Result.Failed, review, false))
    }

    @Test fun deferredExportIncludesStopReason() {
        assertEquals("Ruang menipis. Rekaman berhenti. Video masih di aplikasi. Penyimpanan ke galeri belum terkonfirmasi.",
            recordingMessage(Result.Failed, Inspection(Verdict.Valid), true))
    }

    @Test fun identifiesFailedTrackWithoutLeakingDecoderDetails() {
        for (audio in listOf(false, true)) {
            for (throws in listOf(false, true)) {
                val inspection = OutputValidator { sound ->
                    if (sound != audio) TrackEvidence(100, 0, 90, 200)
                    else if (throws) error("private path")
                    else TrackEvidence(0, 0, 0, 0)
                }.inspect()
                assertEquals(Verdict.Invalid, inspection.verdict)
                val track = if (audio) "Suara" else "Gambar"
                assertEquals("$track gagal diverifikasi.", recordingMessage(Result.Failed, inspection, false))
            }
        }
    }

    @Test fun rejectedStartDoesNotClaimRecording() {
        assertEquals("Ruang penyimpanan kurang. Kosongkan ruang lalu coba lagi.",
            recordingMessage(Result.Failed, Inspection(Verdict.Invalid), true))
    }
}
