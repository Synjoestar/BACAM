package id.surya.smartteleprompter.data

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import java.util.concurrent.Executors

internal class EditorSession(
    var draft: ScriptRepository.Draft,
    input: Manuscript,
    dirty: Boolean = false
) {
    var input = input
        private set
    var dirty = dirty
        private set
    var saveFailed = false
        private set
    var undo: String? = null
    var conflict = false
    var knownTags = emptyList<String>()
    var closing = false
        private set
    var saving = false
        private set
    var onClosed: ((Throwable?) -> Unit)? = null
    val canRemember get() = dirty && !closing

    fun change(value: Manuscript) {
        input = value
        dirty = true
        saveFailed = false
    }

    fun beginClose(save: Boolean = true): Boolean {
        if (closing) return false
        closing = true
        saving = save
        return true
    }

    fun endClose(error: Throwable?) {
        closing = false
        dirty = error != null
        saveFailed = saving && error != null
        if (error is Conflict) conflict = true
        val notify = onClosed
        onClosed = null
        notify?.invoke(error)
    }
}

internal class ScriptLibrary(context: Context) {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    val store = RoomScriptStore(context)
    val repo = ScriptRepository(store)
    val reading = ReadingSession()
    var editing: EditorSession? = null
    private val draftFile = context.getSharedPreferences("private_editor", Context.MODE_PRIVATE)

    fun remember(draft: ScriptRepository.Draft, input: Manuscript) {
        check(draftFile.edit().putString("id", draft.id).putLong("revision", draft.revision)
            .putString("title", input.title).putString("body", input.body).putString("tags", input.tags).commit())
    }

    fun forget() { check(draftFile.edit().clear().commit()) }

    fun recover(): EditorSession? {
        if (!draftFile.contains("body")) return null
        val input = Manuscript(draftFile.getString("title", "").orEmpty(), draftFile.getString("body", "").orEmpty(),
            draftFile.getString("tags", "").orEmpty())
        val draft = repo.recoverPending(draftFile.getString("id", null), draftFile.getLong("revision", 0), input)
        if (draft == null) {
            forget()
            return null
        }
        return EditorSession(draft, input, true)
    }

    fun closeEditor(session: EditorSession, save: Boolean) {
        if (editing !== session || !session.beginClose(save)) return
        val snapshot = session.input
        submit({
            if (save) {
                remember(session.draft, snapshot)
                session.draft.save(snapshot)
            }
            forget()
        }) { result ->
            if (result.isSuccess && editing === session) editing = null
            session.endClose(result.exceptionOrNull())
        }
    }

    fun <T> run(owner: ComponentActivity, job: () -> T, done: (Result<T>) -> Unit) {
        submit(job) { if (!owner.isFinishing && !owner.isDestroyed) done(it) }
    }

    private fun <T> submit(job: () -> T, done: (Result<T>) -> Unit) {
        worker.execute {
            val result = try { Result.success(job()) } catch (error: Exception) { Result.failure(error) }
            main.post { done(result) }
        }
    }

    fun bind(activity: ComponentActivity, command: Button, use: (String?) -> Unit) {
        fun refresh() {
            command.isEnabled = false
            run(activity, { repo.startup(null) }) { result ->
                command.isEnabled = true
                result.onSuccess { use(it?.text?.body?.takeIf(String::isNotBlank)) }
                    .onFailure { Toast.makeText(activity, "Naskah gagal dimuat. Buka Naskah untuk mencoba lagi.", Toast.LENGTH_LONG).show() }
            }
        }
        val launch = activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }
        command.setOnClickListener { launch.launch(Intent(activity, ScriptActivity::class.java)) }
        refresh()
    }
}
