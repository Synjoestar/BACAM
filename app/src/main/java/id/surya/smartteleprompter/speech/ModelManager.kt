package id.surya.smartteleprompter.speech

import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

internal data class ModelFile(val name: String, val bytes: Int, val sha256: String)

// Local pins from docs/AUDIO_PIPELINE.md. Native compatibility requires a separate check.
internal val englishZipformer = listOf(
    ModelFile("encoder-epoch-99-avg-1.int8.onnx", 32_809_961,
        "ed7e1e12bc624276f2e9e7c721a251485e260532d0593954632b166e1f22fde1"),
    ModelFile("decoder-epoch-99-avg-1.onnx", 2_092_272,
        "45a7f940ecfb53d89fa270ad11b88b961e53a317203eb24b1c8e95ed208b0f30"),
    ModelFile("joiner-epoch-99-avg-1.int8.onnx", 259_572,
        "e085d73b593cf9b0707f370dbd656d58327d3fe36d80d849202ef81df02cb01e"),
    ModelFile("tokens.txt", 5_048,
        "49e3c2646595fd907228b3c6787069658f67b17377c60aeb8619c4551b2316fb")
)

internal sealed interface ModelCheck {
    data object Verified : ModelCheck
    data class Missing(val name: String) : ModelCheck
    data class Damaged(val name: String) : ModelCheck
    data class Unreadable(val name: String) : ModelCheck
}

internal class ModelManager(private val files: List<ModelFile> = englishZipformer) {
    init {
        require(files.isNotEmpty())
    }

    fun installMissing(directory: java.io.File, open: (String) -> InputStream) {
        for (file in files) {
            val target = directory.resolve(file.name)
            val verifier = ModelManager(listOf(file))
            if (target.exists()) {
                check(verifier.verify { target.inputStream() } == ModelCheck.Verified)
                continue
            }
            val temp = java.io.File.createTempFile("model", ".part", directory)
            try {
                open(file.name).use { input -> temp.outputStream().use { input.copyTo(it) } }
                check(verifier.verify { temp.inputStream() } == ModelCheck.Verified)
                check(temp.renameTo(target))
            } finally {
                temp.delete()
            }
        }
    }

    // Run on the speech worker, never the camera callback or the UI thread.
    fun verify(open: (String) -> InputStream): ModelCheck {
        val buffer = ByteArray(64 * 1024)
        for (file in files) {
            try {
                val matches = open(file.name).use { input ->
                    val hash = MessageDigest.getInstance("SHA-256")
                    var remaining = file.bytes
                    while (remaining > 0) {
                        val count = input.read(buffer, 0, minOf(remaining, buffer.size))
                        if (count <= 0) return@use false
                        hash.update(buffer, 0, count)
                        remaining -= count
                    }
                    input.read() == -1 && hash.digest().joinToString("") { "%02x".format(it) } == file.sha256
                }
                if (!matches) return ModelCheck.Damaged(file.name)
            } catch (_: FileNotFoundException) {
                return ModelCheck.Missing(file.name)
            } catch (_: IOException) {
                return ModelCheck.Unreadable(file.name)
            } catch (_: SecurityException) {
                return ModelCheck.Unreadable(file.name)
            }
        }
        return ModelCheck.Verified
    }
}
