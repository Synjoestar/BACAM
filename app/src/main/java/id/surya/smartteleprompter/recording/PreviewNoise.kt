package id.surya.smartteleprompter.recording

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.util.Log
import androidx.camera.camera2.interop.cameraCharacteristics
import androidx.camera.camera2.interop.applyCamera2InteropAsync
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import java.util.concurrent.Executor

internal fun previewNoiseMode(front: Boolean, modes: IntArray?): Int? =
    modes?.firstOrNull { front && it == CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY }

// Keep optional vendor processing independent of camera startup and audio capture.
@androidx.annotation.OptIn(androidx.camera.camera2.interop.ExperimentalCamera2Interop::class)
internal fun Camera.tuneFrontPreview(executor: Executor) {
    try {
        val modes = cameraInfo.cameraCharacteristics.get(
            CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES
        )
        val mode = previewNoiseMode(cameraInfo.lensFacing == CameraSelector.LENS_FACING_FRONT, modes) ?: return
        val update = cameraControl.applyCamera2InteropAsync {
            captureRequest[CaptureRequest.NOISE_REDUCTION_MODE] = mode
        }
        update.addListener({
            try {
                update.get()
            } catch (_: java.util.concurrent.CancellationException) {
                // Camera closed while changing the repeating request.
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (_: java.util.concurrent.ExecutionException) {
                Log.w("FrontPreview", "Camera rejected noise reduction")
            }
        }, executor)
    } catch (_: RuntimeException) {
        Log.w("FrontPreview", "Noise reduction unavailable")
    }
}
