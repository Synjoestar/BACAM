package id.surya.smartteleprompter.recording

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class PublisherTest {
    @get:Rule val temp = TemporaryFolder()
    private val source by lazy { temp.newFile("source.mp4").apply { writeText("video") } }
    private var row: Row? = null
    private var copies = 0
    private var bytes = ""
    private var readable = true
    private val gallery = object : Gallery {
        override fun find(name: String) = row
        override fun insert(name: String) = Row("uri", true).also {
            check(row == null)
            row = it
        }
        override fun copy(uri: String, file: File) {
            copies++
            bytes = file.readText().take(if (copies == 1) 2 else 5)
            if (copies == 1) throw IOException()
        }
        override fun matches(uri: String, file: File): Boolean {
            if (bytes.isEmpty()) throw java.io.FileNotFoundException()
            return readable && bytes == file.readText()
        }
        override fun reveal(uri: String) {
            row = Row(uri, false)
            readable = false
        }
    }

    @Test fun reserveRoomForBothCopiesAndFinalization() {
        val mib = 1024L * 1024
        assertFalse(TakeSpace.canRecord(95 * mib, 0))
        assertTrue(TakeSpace.canRecord(96 * mib, 0))
        assertFalse(TakeSpace.canRecord(128 * mib, 64 * mib))
        assertTrue(TakeSpace.canRecord(160 * mib, 64 * mib))
        assertFalse(TakeSpace.canRecord(0, 0))
    }

    @Test fun lowSpaceKeepsNewAndPendingExportsIntact() {
        val publisher = Publisher(gallery) { 64L * 1024 * 1024 }
        assertFalse(publisher.publish(source))
        assertNull(row)
        row = Row("uri", true)
        assertFalse(publisher.publish(source))
        assertEquals(0, copies)
        assertEquals("video", source.readText())
    }

    @Test fun restartDuringCopyAndAfterReveal() {
        assertFalse(Publisher(gallery) { Long.MAX_VALUE }.publish(source))
        assertTrue(row!!.pending)
        assertFalse(Publisher(gallery) { Long.MAX_VALUE }.publish(source))
        assertFalse(row!!.pending)
        assertTrue(source.exists())
        readable = true
        assertTrue(Publisher(gallery) { 0L }.publish(source))
        assertEquals(2, copies)
        assertFalse(source.exists())
    }

    @Test fun restartAfterInsertBeforeAnyBytesWereWritten() {
        row = Row("uri", true)
        assertFalse(Publisher(gallery) { Long.MAX_VALUE }.publish(source))
        assertEquals(1, copies)
        assertTrue(source.exists())
        assertTrue(row!!.pending)
    }

    @Test fun fullPendingCopySurvivesLowSpaceAndDoesNotNeedAThirdCopy() {
        row = Row("uri", true)
        bytes = source.readText()
        val publisher = Publisher(gallery) { 64L * 1024 * 1024 }
        // The fake gallery becomes unreadable immediately after reveal.
        assertFalse(publisher.publish(source))
        assertFalse(row!!.pending)
        assertTrue(source.exists())
        readable = true
        assertTrue(publisher.publish(source))
        assertEquals(0, copies)
        assertFalse(source.exists())
    }

    @Test fun neverReplaceAMissingOrChangedDestination() {
        val publisher = Publisher(gallery) { Long.MAX_VALUE }
        assertFalse(publisher.publish(source))
        row = null
        assertFalse(publisher.publish(source))
        assertNull(row)
        row = Row("other", true)
        assertFalse(publisher.publish(source))
        assertEquals(1, copies)
        assertTrue(source.exists())
    }

    @Test fun retryRechecksEveryPendingTakeAndLeavesWarningsPrivate() {
        val journal = TakeJournal(temp.newFolder("takes"))
        val files = Verdict.entries.associateWith {
            journal.begin().apply {
                writeText("video")
                journal.markCaptured(this)
                resolveSibling("export").createNewFile()
            }
        }
        val valid = files.getValue(Verdict.Valid)
        val publisher = Publisher(gallery) { Long.MAX_VALUE }
        row = Row("uri", false)
        bytes = "video"
        val result = publisher.retryExports(journal) { file -> files.entries.single { it.value == file }.key }
        assertEquals(1, result.saved)
        assertEquals(2, result.pending)
        assertFalse(valid.exists())
        assertEquals(files.values.toSet() - valid, journal.pendingExports().toSet())
    }

    @Test fun neverOverwriteVisibleMismatch() {
        row = Row("other", false)
        assertFalse(Publisher(gallery) { Long.MAX_VALUE }.publish(source))
        assertEquals(0, copies)
        assertTrue(source.exists())
    }
}
