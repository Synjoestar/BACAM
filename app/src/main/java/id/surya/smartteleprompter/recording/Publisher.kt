package id.surya.smartteleprompter.recording

import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream

internal data class Row(val uri: String, val pending: Boolean)
internal data class ExportResult(val saved: Int, val pending: Int)

internal interface Gallery {
    fun find(name: String): Row?
    fun insert(name: String): Row
    fun copy(uri: String, file: File)
    fun matches(uri: String, file: File): Boolean
    fun reveal(uri: String)
}

// Serialized on CameraXEngine.disk. The UUID also covers death between insert and URI persistence.
internal class Publisher(
    private val gallery: Gallery,
    private val available: () -> Long
) {
    fun retryExports(journal: TakeJournal, validate: (File) -> Verdict): ExportResult {
        val files = journal.pendingExports()
        val saved = files.count { validate(it) == Verdict.Valid && publish(it) }
        return ExportResult(saved, files.size - saved)
    }

    fun publish(source: File): Boolean = try {
        val dir = requireNotNull(source.parentFile)
        val name = "Smart-${dir.name}.mp4"
        val destination = File(dir, "destination")
        val existing = gallery.find(name)
        val row = existing ?: run {
            check(!destination.exists())
            check(TakeSpace.canExport(available(), source.length()))
            gallery.insert(name)
        }
        if (destination.exists()) {
            check(destination.readText() == row.uri)
        } else {
            val temp = File(dir, "destination.tmp")
            FileOutputStream(temp).use {
                it.write(row.uri.toByteArray())
                it.fd.sync()
            }
            check(temp.renameTo(destination))
        }
        if (row.pending) {
            // A crash can leave a complete copy pending with no room for another.
            val complete = existing != null && try {
                gallery.matches(row.uri, source)
            } catch (_: FileNotFoundException) {
                false
            }
            if (!complete) {
                check(TakeSpace.canExport(available(), source.length()))
                gallery.copy(row.uri, source)
                check(gallery.matches(row.uri, source))
            }
            gallery.reveal(row.uri)
        }
        check(gallery.find(name) == Row(row.uri, false))
        check(gallery.matches(row.uri, source))
        val done = File(dir, "published")
        check(done.createNewFile() || done.isFile)
        source.delete()
        true
    } catch (e: Exception) {
        false
    }
}
