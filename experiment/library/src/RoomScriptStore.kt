package id.surya.smartteleprompter.data

import android.content.Context
import androidx.room.Room

internal class RoomScriptStore(context: Context) : ScriptStore {
    private val database by lazy {
        Room.databaseBuilder(context.applicationContext, ScriptDatabase::class.java, "library.db")
            .addMigrations(object : androidx.room.migration.Migration(1, 2) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE scripts ADD COLUMN tags TEXT NOT NULL DEFAULT ''")
                }
            }).build()
    }
    private val dao by lazy { database.scripts() }

    private fun ScriptDatabase.Row.toScript() =
        Script(id, Manuscript(title, body, tags), revision, created, updated, selected)

    override fun list() = dao.list().map { it.toScript() }
    override fun backupRevisions() = dao.backupRevisions(MAX_BACKUP_SCRIPTS + 1)
    override fun byId(id: String) = dao.byId(id)?.toScript()

    private val spaces by lazy { (Char.MIN_VALUE..Char.MAX_VALUE).filter(Char::isWhitespace).joinToString("") }

    fun previews() = dao.previews(spaces).map { it.toScript().preview() }

    fun bodyMatches(search: BodySearch) = dao.bodies(search.asciiKey).use { cursor ->
        search.find { if (cursor.moveToNext()) cursor.getString(0) to cursor.getString(1) else null }
    }

    override fun selected() = dao.selected()?.toScript()
    override fun hasScripts() = dao.hasScripts()

    override fun write(script: Script, expected: Long): Boolean {
        if (expected > 0) return dao.edit(script.id, expected, script.text.title, script.text.body, script.text.tags, script.updated) == 1
        return dao.insert(ScriptDatabase.Row().apply {
            id = script.id
            title = script.text.title
            body = script.text.body
            tags = script.text.tags
            revision = script.revision
            selected = script.selected
            created = script.created
            updated = script.updated
        }) != -1L
    }

    fun removeTag(name: String) {
        database.runInTransaction {
            val now = System.currentTimeMillis()
            for (row in dao.tagged()) {
                val tags = Manuscript(tags = row.tags).withoutTag(name).tags
                if (tags != row.tags && dao.editTags(row.id, row.revision, tags, now) != 1) throw Conflict()
            }
        }
    }

    fun restore(texts: List<Manuscript>) {
        val now = System.currentTimeMillis()
        dao.restore(texts.map { text ->
            ScriptDatabase.Row().apply {
                id = java.util.UUID.randomUUID().toString()
                title = text.title
                tags = text.tags
                body = text.body
                revision = 1
                created = now
                updated = now
            }
        })
    }

    override fun delete(id: String, revision: Long) = dao.delete(id, revision) == 1
    override fun select(id: String, revision: Long) = dao.select(id, revision) > 0
}
