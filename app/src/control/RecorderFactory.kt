package id.surya.smartteleprompter.recording

import androidx.camera.video.Recorder

internal class RecorderSetup(quality: androidx.camera.video.Quality? = null) {
    val recorder: Recorder = Recorder.Builder().apply {
        if (quality != null) setQualitySelector(androidx.camera.video.QualitySelector.from(quality))
    }.build()
    fun beginTake(id: Long) = Unit
    fun beforeStop() = Unit
    fun finishTake() = Unit
}

