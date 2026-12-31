package id.surya.smartteleprompter.recording

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class TakeJournalTest {
    @get:Rule val temp = TemporaryFolder()
    private fun reopen() = TakeJournal(File(temp.root, "takes"))

    @Test fun acknowledgementOnlyCoversTheReviewedSource() {
        val journal = reopen()
        journal.begin()
        val old = journal.begin().apply { writeText("partial") }
        val fresh = journal.begin().apply { writeText("other") }
        journal.acknowledge(old)
        assertEquals(listOf(fresh), reopen().needsReview())
        assertTrue(old in reopen().interrupted())
        assertEquals("partial", old.readText())
        assertTrue(reopen().pendingExports().isEmpty())
        journal.markVerifiedExport(fresh)
        assertTrue(reopen().needsReview().isEmpty())
        assertEquals(listOf(fresh), reopen().pendingExports())
    }

    @Test fun crashBeforeAndAfterFirstBytes() {
        val take = reopen().begin()
        assertFalse(take.exists())
        assertEquals(listOf(take), reopen().interrupted())
        take.writeText("partial")
        assertEquals(listOf(take), reopen().interrupted())
        assertEquals("partial", take.readText())
    }

    @Test fun completedCaptureSurvivesRestartAndDuplicateFinalize() {
        val journal = reopen()
        val take = journal.begin()
        take.writeText("media")
        journal.markCaptured(take)
        reopen().markCaptured(take)
        val next = reopen().begin()
        assertNotEquals(take, next)
        assertEquals(listOf(next), reopen().interrupted())
        assertEquals(listOf(take), reopen().captured())
        assertEquals("media", take.readText())
    }

    @Test fun emptyFileCannotAdvance() {
        val take = reopen().begin()
        take.createNewFile()
        assertThrows(IOException::class.java) { reopen().markCaptured(take) }
        assertEquals(listOf(take), reopen().interrupted())
    }

    @Test fun interruptedMarkerSurvivesReopeningWithoutMakingMediaExportable() {
        val take = reopen().begin().apply { writeText("partial") }
        reopen().markInterrupted(take)
        assertTrue(take.resolveSibling("interrupted").isFile)
        assertEquals(listOf(take), reopen().interrupted())
        assertTrue(reopen().pendingExports().isEmpty())
    }

    @Test fun oneVerifiedIntentIsEnoughAfterRestartButOldCapturesStayPrivate() {
        val media = List(3) { reopen().begin().apply { writeText("complete") } }
        reopen().markCaptured(media[0])
        reopen().markVerifiedExport(media[1])
        media[2].resolveSibling("verified-export").createNewFile()
        media[2].resolveSibling("published").createNewFile()
        assertEquals(listOf(media[1]), reopen().pendingExports())
        assertTrue(reopen().interrupted().isEmpty())
    }

    @Test fun pendingExportsRequireConsentCaptureAndPrivateSource() {
        val journal = reopen()
        val media = List(5) { journal.begin().apply { writeText("media") } }
        media.drop(1).forEach(journal::markCaptured)
        media.filterIndexed { i, _ -> i != 1 }.forEach { it.resolveSibling("export").createNewFile() }
        media[2].resolveSibling("published").createNewFile()
        media[3].writeText("")
        assertEquals(listOf(media[4]), reopen().pendingExports())
    }

    @Test fun blockedStorageFailsBeforeCapture() {
        File(temp.root, "takes").writeText("occupied")
        assertThrows(IOException::class.java) { reopen().begin() }
    }
}
