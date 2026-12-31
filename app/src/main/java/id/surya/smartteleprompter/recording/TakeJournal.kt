package id.surya.smartteleprompter.recording

import java.io.File
import java.io.IOException
import java.util.UUID

// v1: atomic directory creation reserves a take. A marker only records clean
// finalization and sample presence. Decoding and publication are separate steps.
class TakeJournal(private val root: File) {
    fun begin(): File {
        val directory = File(root, UUID.randomUUID().toString())
        if (!directory.mkdirs()) throw IOException("Cannot reserve recording")
        return File(directory, "source.mp4")
    }

    private fun directoryOf(source: File): File {
        val directory = requireNotNull(source.parentFile)
        require(directory.parentFile == root && isTake(directory) && source.name == "source.mp4")
        return directory
    }

    fun markInterrupted(source: File) {
        File(directoryOf(source), "interrupted").createNewFile()
    }

    fun markCaptured(source: File) = mark(source, "captured")

    // One atomic marker records both validation and export intent for new takes.
    fun markVerifiedExport(source: File) = mark(source, "verified-export")

    private fun mark(source: File, name: String) {
        val directory = directoryOf(source)
        if (!source.isFile || source.length() == 0L) throw IOException("Empty recording")
        val marker = File(directory, name)
        if (!marker.createNewFile() && !marker.isFile) throw IOException("Invalid capture marker")
    }

    fun interrupted() = sources(false)
    fun needsReview() = interrupted().filter {
        it.isFile && it.length() > 0 && !it.resolveSibling("reviewed").isFile
    }

    fun acknowledge(source: File) {
        require(source in interrupted())
        mark(source, "reviewed")
    }
    fun captured() = sources(true)
    fun pendingExports() = captured().filter {
        it.resolveSibling("verified-export").isFile || it.resolveSibling("export").isFile
    }

    private fun sources(captured: Boolean): List<File> {
        if (!root.exists()) return emptyList()
        val entries = root.listFiles() ?: throw IOException("Cannot read recording journal")
        return entries.filter(::isTake).filterNot { File(it, "published").isFile }.map { File(it, "source.mp4") }.filter {
            val complete = it.isFile && it.length() > 0 &&
                (it.resolveSibling("verified-export").isFile || it.resolveSibling("captured").isFile)
            complete == captured
        }
    }

    private fun isTake(directory: File) = directory.isDirectory &&
        runCatching { UUID.fromString(directory.name).toString() == directory.name }.getOrDefault(false)
}
