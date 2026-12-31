package id.surya.smartteleprompter.recording

import id.surya.smartteleprompter.session.Result

internal fun recordingMessage(result: Result, inspection: Inspection, lowSpace: Boolean, folder: String = "Smart Teleprompter"): String {
    val stopped = if (lowSpace) "Ruang menipis. Rekaman berhenti. " else ""
    return when (result) {
        Result.Completed -> stopped + "Video tersimpan di Movies/$folder."
        Result.Cancelled -> "Rekaman dibatalkan"
        Result.Failed -> when (inspection.verdict) {
            Verdict.Review -> stopped + reviewMessage(inspection.reasons)
            Verdict.Valid -> stopped + "Video masih di aplikasi. Penyimpanan ke galeri belum terkonfirmasi."
            Verdict.Invalid -> if (lowSpace) "Ruang penyimpanan kurang. Kosongkan ruang lalu coba lagi."
                else when (inspection.failedTrack) {
                    FailedTrack.Video -> "Gambar gagal diverifikasi."
                    FailedTrack.Audio -> "Suara gagal diverifikasi."
                    null -> "Rekaman gagal diverifikasi"
                }
        }
    }
}

private fun reviewMessage(reasons: Set<ReviewReason>): String = buildString {
    if (ReviewReason.Silenced in reasons) append("Mikrofon sempat dibisukan. ")
    else if (ReviewReason.Quiet in reasons) append("Suara terlalu pelan. ")
    val videoGap = ReviewReason.VideoGap in reasons
    val audioGap = ReviewReason.AudioGap in reasons
    when {
        videoGap && audioGap -> append("Ada jeda pada gambar dan suara. ")
        videoGap -> append("Ada jeda pada gambar. ")
        audioGap -> append("Ada jeda pada suara. ")
    }
    if (ReviewReason.Timing in reasons) append("Waktu audio dan video berbeda. ")
    append("File tetap di aplikasi.")
}
