package id.surya.smartteleprompter.data

import java.util.UUID

internal const val MAX_TITLE = 100
internal const val MAX_BODY = 100_000
internal const val MAX_TAGS = 160
internal const val MAX_BACKUP_SCRIPTS = 1000

internal fun String.clipped(limit: Int) = take(limit).trimEnd { it.isHighSurrogate() }

internal data class Manuscript(val title: String = "", val body: String = "", val tags: String = "") {
    init { require(title.length <= MAX_TITLE && body.length <= MAX_BODY && tags.length <= MAX_TAGS) }
    val canSave get() = title.isNotBlank() && body.isNotBlank()
    val name get() = title.trim().ifEmpty { body.trim().lineSequence().first().clipped(60) }.ifEmpty { "Tanpa judul" }
}

internal data class Script(
    val id: String, val text: Manuscript, val revision: Long,
    val created: Long, val updated: Long, val selected: Boolean = false
)

internal data class ScriptRevision(val id: String, val revision: Long)

internal data class ScriptPreview(
    val id: String, val text: Manuscript, val revision: Long,
    val created: Long, val updated: Long, val selected: Boolean, val mayBeClipped: Boolean
)

// SQLite trims before taking 250 code points. A trailing space here may be inside the script.
internal fun Script.preview() = ScriptPreview(
    id, text.copy(body = text.body.clipped(250)), revision, created, updated, selected, text.body.length >= 250
)

internal interface ScriptStore {
    fun list(): List<Script>
    fun backupRevisions(): List<ScriptRevision>
    fun byId(id: String): Script?
    fun selected(): Script?
    fun hasScripts(): Boolean
    fun write(script: Script, expected: Long): Boolean
    fun delete(id: String, revision: Long): Boolean
    fun select(id: String, revision: Long): Boolean
}

internal class Conflict : Exception()
internal class BackupLimit(message: String) : IllegalArgumentException(message)

internal class ScriptRepository(
    private val store: ScriptStore,
    private val newId: () -> String = { UUID.randomUUID().toString() }
) {
    fun list() = store.list()
    fun backupRows(): Sequence<Manuscript> {
        val revisions = store.backupRevisions()
        require(revisions.isNotEmpty())
        if (revisions.size > MAX_BACKUP_SCRIPTS) throw BackupLimit("Cadangan gagal. Maksimal 1.000 naskah.")
        return revisions.asSequence().map { (id, revision) -> fullScript(id, revision).text }
    }
    fun startup(sample: String?): Script? {
        store.selected()?.let { return it }
        if (sample == null || store.hasScripts()) return null
        val first = Script(newId(), Manuscript("Latihan pertama", sample), 1,
            System.currentTimeMillis(), System.currentTimeMillis(), selected = true)
        if (!store.write(first, 0)) throw Conflict()
        return first
    }
    fun newDraft() = Draft(null, newId())
    fun edit(script: Script) = Draft(script, script.id)
    fun fullScript(preview: ScriptPreview) = fullScript(preview.id, preview.revision)
    private fun fullScript(id: String, revision: Long): Script =
        store.byId(id)?.takeIf { it.revision == revision } ?: throw Conflict()

    fun recoverPending(id: String?, revision: Long, input: Manuscript): Draft? {
        val row = id?.let(store::byId) ?: return newDraft()
        // Room may have committed just before the process lost its draft cleanup.
        if (row.text == input && (row.revision == revision || row.revision == revision + 1)) return null
        return if (row.revision == revision) edit(row) else newDraft()
    }
    fun duplicate(script: Script): Script {
        val title = ("Salinan " + script.text.name).clipped(MAX_TITLE)
        return newDraft().save(script.text.copy(title = title))
    }

    fun delete(script: Script) {
        if (!store.delete(script.id, script.revision)) throw Conflict()
    }

    fun select(script: Script) {
        require(script.text.body.isNotBlank())
        if (!store.select(script.id, script.revision)) throw Conflict()
    }

    // Confined to the library writer. A failed transaction keeps the old baseline.
    inner class Draft(private var saved: Script?, val id: String) {
        val originalId get() = saved?.id
        val revision get() = saved?.revision ?: 0L
        fun save(input: Manuscript): Script {
            val prior = saved
            if (prior?.text == input) return prior
            val now = System.currentTimeMillis()
            val expected = prior?.revision ?: 0L
            val row = Script(id, input, expected + 1, prior?.created ?: now, now, prior?.selected == true)
            if (!store.write(row, expected)) throw Conflict()
            saved = row
            return row
        }
    }
}
