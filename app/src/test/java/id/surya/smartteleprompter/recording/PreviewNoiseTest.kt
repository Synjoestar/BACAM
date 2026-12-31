package id.surya.smartteleprompter.recording

import android.hardware.camera2.CaptureRequest
import org.junit.Assert.*
import org.junit.Test

class PreviewNoiseTest {
    private val fast = CaptureRequest.NOISE_REDUCTION_MODE_FAST
    private val high = CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY

    @Test fun frontPreviewUsesHighQualityOnlyWhenAdvertised() {
        assertEquals(high, previewNoiseMode(true, intArrayOf(fast, high)))
        assertNull(previewNoiseMode(true, intArrayOf(fast)))
        assertNull(previewNoiseMode(true, null))
        assertNull(previewNoiseMode(false, intArrayOf(fast, high)))
    }
}
