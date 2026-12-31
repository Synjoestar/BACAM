package id.surya.smartteleprompter.recording

import androidx.camera.video.ExperimentalAudioApi
import androidx.camera.video.Recorder

// Deliberately leave the consumer stalled for the recording comparison.
@androidx.annotation.OptIn(ExperimentalAudioApi::class)
internal class RecorderSetup(quality: androidx.camera.video.Quality? = null) {
    private val processor = PcmProcessor()
    val recorder: Recorder = Recorder.Builder().apply {
        if (quality != null) setQualitySelector(androidx.camera.video.QualitySelector.from(quality))
    }.setAudioProcessors(listOf(processor)).build()
    fun beginTake(id: Long) = processor.beginTake()
    fun beforeStop() = Unit
    fun finishTake() { android.util.Log.i("PcmStats", processor.summary()) }
}
