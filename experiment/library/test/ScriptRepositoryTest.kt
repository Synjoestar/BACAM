package id.surya.smartteleprompter.data

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class ScriptRepositoryTest {
    private val rows = linkedMapOf<String, Script>()
    private var full = false
    private val store = object : ScriptStore {
        override fun list() = rows.values.toList()
        override fun backupRevisions() = rows.values.map { ScriptRevision(it.id, it.revision) }
        override fun byId(id: String) = rows[id]
        override fun selected() = rows.values.firstOrNull { it.selected }
        override fun hasScripts() = rows.isNotEmpty()
        override fun write(script: Script, expected: Long): Boolean {
            if (full) throw IOException("full")
            if ((rows[script.id]?.revision ?: 0) != expected) return false
            rows[script.id] = script
            return true
        }
        override fun delete(id: String, revision: Long) =
            rows[id]?.revision == revision && rows.remove(id) != null
        override fun select(id: String, revision: Long) = rows[id]?.revision == revision
    }
    private val repo = ScriptRepository(store)
    @Test fun backupRejectsAnEditBetweenEnumerationAndReadingTheBody() {
        val first = repo.newDraft().save(text)
        val second = repo.newDraft().save(text.copy(body = "Sebelum"))
        val export = repo.backupRows().iterator()
        assertEquals(first.text, export.next())
        val edited = repo.edit(second).save(second.text.copy(body = "Sesudah"))
        assertThrows(Conflict::class.java) { export.next() }
        assertEquals(listOf(first.text, edited.text), repo.backupRows().toList())
    }

    @Test fun backupChecksCountBeforeReadingAndFetchesFullRowsInOrder() {
        val first = repo.newDraft().save(text.copy(body = "🌊".repeat(MAX_BODY / 2)))
        val last = repo.newDraft().save(text.copy(tags = "Pagi, Sore"))
        val reads = mutableListOf<String>()
        var ids = emptyList<String>()
        val source = ScriptRepository(object : ScriptStore by store {
            override fun list(): List<Script> = error("Full library requested")
            override fun backupRevisions() = ids.map { ScriptRevision(it, rows[it]?.revision ?: 1L) }
            override fun byId(id: String): Script? {
                reads.add(id)
                return rows[id]
            }
        })
        assertThrows(IllegalArgumentException::class.java) { source.backupRows().toList() }
        ids = List(1001) { first.id }
        assertThrows(BackupLimit::class.java) { source.backupRows().toList() }
        assertTrue(reads.isEmpty())
        ids = listOf(last.id, first.id)
        val iterator = source.backupRows().iterator()
        assertEquals(last.text, iterator.next())
        assertEquals(listOf(last.id), reads)
        assertEquals(first.text, iterator.next())
        assertFalse(iterator.hasNext())
        ids = listOf(first.id, "missing")
        assertThrows(Conflict::class.java) { source.backupRows().toList() }
        ids = List(1000) { last.id }
        assertEquals(1000, source.backupRows().count())
    }
    @Test fun cardActionsRequireTheOriginalRevisionAndAllOfItsText() {
        val body = "a".repeat(249) + "🌊" + "y".repeat(MAX_BODY - 251)
        val source = repo.newDraft().save(text.copy(body = body))
        val card = source.preview()
        assertEquals("a".repeat(249), card.text.body)
        val original = repo.fullScript(card)
        val copy = repo.duplicate(original)
        assertEquals(body, copy.text.body)
        val updated = repo.edit(original).save(original.text.copy(title = "Baru"))
        assertEquals(body, updated.text.body)
        assertThrows(Conflict::class.java) { repo.fullScript(card) }
        repo.delete(updated)
        assertThrows(Conflict::class.java) { repo.fullScript(updated.preview()) }
    }
    @Test fun draftRecoveryReadsOnlyItsOwnFullBody() {
        val source = repo.newDraft().save(text.copy(body = "A".repeat(MAX_BODY)))
        val reader = ScriptRepository(object : ScriptStore by store {
            override fun list(): List<Script> = error("Read unrelated scripts to recover one draft")
        })
        assertNull(reader.recoverPending(source.id, 0, source.text))
        val shortened = text.copy(body = "A".repeat(250))
        val draft = reader.recoverPending(source.id, source.revision, shortened)!!
        assertEquals(source.id, draft.originalId)
        assertEquals(source.text, rows[source.id]?.text)
    }
    @Test fun readingNeverLoadsTheWholeLibraryEvenOnFirstLaunch() {
        val reader = ScriptRepository(object : ScriptStore by store {
            override fun list(): List<Script> = error("Fetched every body to resume one script")
        })
        assertNull(reader.startup(null))
        val active = reader.startup("Contoh")!!
        repeat(200) { repo.newDraft().save(text) }
        assertEquals(active, reader.startup(null))
        assertEquals(active, reader.startup("Contoh kedua"))
        repo.delete(active)
        assertNull(reader.startup("Koleksi lama"))
        assertEquals(200, rows.size)
    }

    @Test fun longDraftRecoversAndSavesAllTenThousandWords() {
        val input = Manuscript("Panjang", "Indonesia ".repeat(10_000))
        val recovered = repo.recoverPending(null, 0, input)!!
        recovered.save(input)
        assertEquals(input, ScriptRepository(store).list().single().text)
    }

    @Test fun generatedNamesNeverSplitAnEmoji() {
        assertEquals("x".repeat(59), Manuscript(body = "x".repeat(59) + "🌊").name)
        val source = repo.newDraft().save(Manuscript("x".repeat(91) + "🌊", "Isi"))
        assertEquals("Salinan " + "x".repeat(91), repo.duplicate(source).text.name)
    }

    @Test fun unobservedSaveFailureSurvivesUntilRetryOrEdit() {
        val session = EditorSession(repo.newDraft(), text, dirty = true)
        assertTrue(session.beginClose())
        session.endClose(IOException("full"))
        assertTrue(session.saveFailed)
        assertTrue(session.canRemember)
        session.change(text.copy(body = "Corrected"))
        assertFalse(session.saveFailed)
        assertTrue(session.beginClose(save = false))
        session.endClose(IOException("full"))
        assertFalse(session.saveFailed)
        assertTrue(session.dirty)
    }

    @Test fun interruptedCleanupCannotDuplicateJustCommittedText() {
        val fresh = repo.newDraft()
        val id = fresh.id
        val first = fresh.save(text)
        assertNull(repo.recoverPending(id, 0, text))
        val updated = text.copy(body = "Versi berikut")
        repo.edit(first).save(updated)
        assertNull(repo.recoverPending(id, 1, updated))
        val different = repo.recoverPending(id, 1, text)!!
        assertNull(different.originalId)
        assertNotEquals(id, different.save(text).id)
        assertNotNull(repo.recoverPending(null, 0, updated))
        assertEquals(2, rows.size)
    }

    @Test fun onlyOneFinishSurvivesRecreationAndFailedWritesKeepInput() {
        val session = EditorSession(repo.newDraft(), text, dirty = true)
        assertTrue(session.beginClose())
        assertFalse(session.canRemember)
        assertFalse(session.beginClose())
        var old = false
        var current = false
        session.onClosed = { old = true }
        session.onClosed = { current = true }
        session.endClose(IOException("full"))
        assertFalse(old)
        assertTrue(current)
        assertNull(session.onClosed)
        assertTrue(session.canRemember)
        assertEquals(text, session.input)
        assertTrue(session.beginClose())
        session.endClose(null)
        assertFalse(session.dirty)
        assertFalse(session.canRemember)
    }
    @Test fun seedOnlyOnFirstEmptyLibrary() {
        val example = repo.startup("Selamat pagi")!!
        assertTrue(example.selected)
        assertEquals(example, repo.startup("Contoh lain"))
        assertEquals(1, rows.size)
        repo.delete(example)
        assertNull(repo.startup(null))
        assertTrue(rows.isEmpty())
        repo.newDraft().save(text)
        assertNull(repo.startup("Jangan mengganti koleksi lama"))
        assertEquals(1, rows.size)
    }
    @Test fun draftRequiresBothFieldsAndRestoresAsCopyAfterConflictingEdit() {
        assertFalse(Manuscript(" ", "body").canSave)
        assertFalse(Manuscript("Title", "\n").canSave)
        assertTrue(text.canSave)
        val saved = repo.newDraft().save(text)
        val updated = repo.edit(saved).save(text.copy(title = "Another"))
        val recovered = repo.recoverPending(saved.id, saved.revision, text)!!
        val copy = recovered.save(text)
        assertNotEquals(saved.id, copy.id)
        assertEquals(updated, rows[saved.id])
        val matching = repo.recoverPending(updated.id, updated.revision, text)!!
        assertEquals(saved.id, matching.save(text).id)
    }
    private val text = Manuscript("First", "  Hello 🌊\nSecond line  ")

    @Test fun relaunchPreservesExactTextAndDuplicateIsIndependent() {
        val saved = repo.newDraft().save(text)
        assertEquals(text, ScriptRepository(store).list().single().text)
        val copy = repo.duplicate(saved)
        assertNotEquals(saved.id, copy.id)
        assertEquals(saved.text.body, copy.text.body)
        repo.delete(copy)
        assertEquals(saved, repo.list().single())
    }

    @Test fun staleWriterAndStaleDeleteCannotReplaceTheLatestRevision() {
        val original = repo.newDraft().save(text)
        val changed = repo.edit(original).save(text.copy(title = "Changed"))
        assertThrows(Conflict::class.java) { repo.edit(original).save(text.copy(body = "Old")) }
        assertThrows(Conflict::class.java) { repo.delete(original) }
        assertThrows(Conflict::class.java) { repo.select(original) }
        assertEquals(changed, repo.list().single())
    }

    @Test fun idCollisionDoesNotOverwriteAndDeletedRowsStayDeleted() {
        val fixed = ScriptRepository(store) { "same" }
        val saved = fixed.newDraft().save(text)
        assertThrows(Conflict::class.java) { fixed.newDraft().save(text.copy(body = "Other")) }
        fixed.delete(saved)
        assertThrows(Conflict::class.java) { fixed.edit(saved).save(text.copy(body = "Late")) }
        assertTrue(rows.isEmpty())
    }

    @Test fun failedSaveDoesNotAdvanceRevisionAndRetrySavesNewestText() {
        val draft = repo.newDraft()
        val first = draft.save(text)
        full = true
        assertThrows(IOException::class.java) { draft.save(text.copy(body = "Pending")) }
        assertEquals(first, rows[first.id])
        full = false
        val latest = draft.save(text.copy(body = "Newest"))
        assertEquals(2L, latest.revision)
        assertEquals(latest, draft.save(latest.text))
        assertEquals("Newest", repo.list().single().text.body)
    }

    @Test fun blankDraftCannotBeSelectedAndOversizedInputIsRejected() {
        val blank = repo.newDraft().save(Manuscript("", "  "))
        assertThrows(IllegalArgumentException::class.java) { repo.select(blank) }
        assertThrows(IllegalArgumentException::class.java) { repo.newDraft().save(text.copy(body = "a".repeat(MAX_BODY + 1))) }
    }
}
