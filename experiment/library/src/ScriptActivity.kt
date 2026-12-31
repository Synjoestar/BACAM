package id.surya.smartteleprompter.data

import android.app.AlertDialog
import androidx.activity.result.contract.ActivityResultContracts
import id.surya.smartteleprompter.Indigo
import id.surya.smartteleprompter.shape
import id.surya.smartteleprompter.touch
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.content.edit
import id.surya.smartteleprompter.R
import id.surya.smartteleprompter.recording.LiveApplication

class ScriptActivity : ComponentActivity() {
    private val library get() = (application as LiveApplication).library
    private val repo get() = library.repo
    private val main = Handler(Looper.getMainLooper())
    private val autosave = Runnable { remember() }
    private var tag: String? = null
    private var searching = false
    private var closeSearch: (() -> Unit)? = null
    private var knownTags = emptyList<String>()
    private val colors by lazy { tagColors }
    private var busy = false
    private var order = Order.NEWEST
    private lateinit var tags: EditText
    private var cancelImport: (() -> Unit)? = null
    private var pendingRead: Uri? = null
    private var restoring = false
    private var deadline = 0L
    private var confirmation: AlertDialog? = null
    private var request: String? = null
    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) openDocument(uri, restore = false)
    }

    private fun openDocument(uri: Uri, restore: Boolean) {
        if (library.editing != null) return
        pendingRead = uri
        restoring = restore
        // A picker result can arrive before the recreated activity has loaded its list.
        if (busy) return
        if (restore) confirmRestore(uri)
        else {
            readFile({
                Manuscript(documentTitle(uri), importBody(uri)) to (contentResolver.getType(uri) == "application/pdf")
            }) { (text, pdf) ->
                pendingRead = null
                editor(EditorSession(repo.newDraft(), text, true))
                if (pdf) notice("Periksa urutan teks sebelum menyimpan.")
            }
        }
    }

    private fun <T> readFile(read: () -> T, done: (T) -> Unit) {
        busy = true
        if (deadline == 0L) deadline = SystemClock.elapsedRealtime() + 20_000
        val progress = AlertDialog.Builder(this).setMessage("Membaca dokumen…")
            .setNegativeButton("Batal") { dialog, _ -> dialog.cancel() }.create()
        progress.setOnCancelListener { pendingRead = null; deadline = 0 }
        fun error(reason: String) {
            pendingRead = null
            deadline = 0
            AlertDialog.Builder(this).setTitle("Impor gagal").setMessage(reason)
                .setPositiveButton("Tutup", null).show()
        }
        val job = java.util.concurrent.FutureTask<Unit> {
            val result = try {
                Result.success(read())
            } catch (failure: Exception) {
                Result.failure(failure)
            }
            main.post {
                if (!progress.isShowing || isFinishing || isDestroyed) return@post
                busy = false
                deadline = 0
                progress.dismiss()
                result.onSuccess(done).onFailure { error(importMessage(it)) }
            }
        }
        val timeout = Runnable {
            if (progress.isShowing && !isFinishing) {
                progress.dismiss()
                error("Pembacaan melewati 20 detik. Coba berkas lokal yang lebih kecil.")
            }
        }
        progress.setOnDismissListener {
            main.removeCallbacks(timeout)
            job.cancel(true)
            cancelImport = null
            busy = false
        }
        cancelImport = { job.cancel(true); progress.dismiss() }
        progress.show()
        val remaining = deadline - SystemClock.elapsedRealtime()
        if (remaining <= 0) timeout.run()
        else {
            main.postDelayed(timeout, remaining)
            Thread(job, "DocumentImport").start()
        }
    }
    private val backupPicker = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) library.run(this, { backup(uri, repo.backupRows()) }) { result ->
            val failure = result.exceptionOrNull()
            notice(when (failure) {
                null -> "Cadangan tersimpan."
                is BackupLimit -> failure.message.orEmpty()
                is Conflict -> "Naskah berubah saat pencadangan. Coba cadangkan lagi."
                else -> "Cadangan gagal. Periksa ruang penyimpanan dan izin akses berkas."
            })
        }
    }
    private val restorePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) openDocument(uri, restore = true)
    }

    private fun confirmRestore(uri: Uri) {
        readFile({
            try { readBackup(uri) } catch (_: Exception) {
                throw ImportProblem("Cadangan BACAM tidak valid atau gagal dibaca. Pilih berkas JSON dari BACAM.")
            }
        }) { backup ->
            confirmation = AlertDialog.Builder(this).setTitle("Tambahkan ${backup.texts.size} naskah?")
                .setMessage("Naskah yang sama akan muncul dua kali. Warna tag yang sudah ada tetap dipakai.")
                .setNegativeButton("Batal") { _, _ -> pendingRead = null }
                .setOnCancelListener { pendingRead = null }
                .setOnDismissListener { confirmation = null }
                .setPositiveButton("Tambahkan") { _, _ ->
                    pendingRead = null
                    change {
                        library.store.restore(backup.texts)
                        colors.edit {
                            for ((key, name) in backup.colors) {
                                if (!colors.contains(key)) putInt(key, tagPalette[tagColorNames.indexOf(name)])
                            }
                        }
                    }
                }.show()
        }
    }

    private fun notice(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private fun files(hasItems: Boolean) {
        val pdf = android.os.Build.VERSION.SDK_INT >= 35
        val options = mutableListOf(if (pdf) "Impor TXT, DOCX atau PDF teks" else "Impor TXT atau DOCX", "Pulihkan cadangan")
        if (hasItems) options.add("Cadangkan semua naskah")
        AlertDialog.Builder(this).setTitle("Berkas naskah").setItems(options.toTypedArray()) { _, index ->
            when (index) {
                0 -> picker.launch(if (pdf) arrayOf("text/plain", DOCX, "application/pdf") else arrayOf("text/plain", DOCX))
                1 -> restorePicker.launch(arrayOf("application/json", "text/plain"))
                2 -> AlertDialog.Builder(this).setTitle("Simpan salinan tanpa enkripsi?")
                    .setMessage("Pilih folder lokal yang aman untuk menjaga privasi naskah.")
                    .setNegativeButton("Batal", null)
                    .setPositiveButton("Lanjut") { _, _ -> backupPicker.launch("BACAM.json") }.show()
            }
        }.show()
    }
    private var query = ""
    private var listPosition = 0
    private var listOffset = 0
    private var libraryScroll: ListView? = null
    private var bodySearch: BodySearch? = null
        set(value) {
            field?.cancelled = true
            field = value
        }
    private val columns by lazy {
        val config = resources.configuration
        scriptColumns(config.screenWidthDp, config.fontScale)
    }
    private var ticket = 0L
    private lateinit var root: LinearLayout
    private lateinit var titleInput: EditText
    private lateinit var body: EditText
    private lateinit var saveState: TextView
    private lateinit var saveError: TextView
    private lateinit var editorBar: LinearLayout
    private lateinit var retry: Button
    private lateinit var use: Button
    private lateinit var clear: Button
    private val surface = Indigo.surface
    private val white = Indigo.text
    private val muted = Indigo.secondary
    private val accent = Indigo.primary
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun LinearLayout.fill(view: View) = addView(view, LinearLayout.LayoutParams(0, -2, 1f))
    private fun expand(view: View) = root.addView(view, LinearLayout.LayoutParams(-1, 0, 1f))
    private fun label(value: String, size: Float = 15f) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(if (size >= 17f) white else muted)
        if (size >= 22f) setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(4), 0, dp(4))
    }
    private fun action(value: String, click: () -> Unit) =
        Button(this, null, android.R.attr.borderlessButtonStyle).apply {
            text = value
            isAllCaps = false
            setTextColor(accent)
            minHeight = dp(48)
            setOnClickListener { click() }
        }

    private fun Button.primary() = apply {
        background = touch(accent, radius = 32)
        setTextColor(Indigo.background)
    }

    private fun icon(mark: Mark, label: String, click: () -> Unit) = action("", click).apply {
        contentDescription = label
        setPadding(dp(12), 0, dp(12), 0)
        setCompoundDrawablesWithIntrinsicBounds(Glyph(dp(24), mark, white), null, null, null)
        layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
    }

    private fun field(placeholder: String, initial: String, max: Int, single: Boolean) =
        EditText(this).apply {
            hint = placeholder
            background = android.graphics.drawable.StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), shape(Indigo.elevated, accent))
                addState(intArrayOf(), shape(Indigo.elevated, Indigo.outline))
            }
            setPadding(dp(12), dp(10), dp(12), dp(10))
            isSingleLine = single
            imeOptions = imeOptions or EditorInfo.IME_FLAG_NO_FULLSCREEN
            if (!single) setHorizontallyScrolling(wideEditor(initial))
            setText(initial)
            filters = arrayOf(InputFilter { source, start, end, dest, from, to ->
                val available = max - dest.length + (to - from)
                val inserted = source.subSequence(start, end)
                val problem = inputProblem(inserted, available, max)
                if (problem == null) {
                    if (!single && wideEditor(inserted)) setHorizontallyScrolling(true)
                    null
                } else {
                    // Reject the entire paste and preserve any text it would have replaced.
                    notice(problem)
                    dest.subSequence(from, to)
                }
            })
            setTextColor(white)
            setHintTextColor(muted)
            minHeight = dp(48)
            isSaveEnabled = false
        }

    private fun EditText.watch(change: (String) -> Unit) {
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = change(s.toString())
        })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = column().apply {
            fitsSystemWindows = true
            setBackgroundColor(Indigo.background)
        }
        val content = column().apply { setPadding(dp(16), dp(8), dp(16), dp(8)) }
        root.addView(content, -1, -1)
        setContentView(root)
        root = content
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (::saveError.isInitialized) fitEditorWarning()
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = back()
        })
        query = savedInstanceState?.getString("query").orEmpty()
        searching = savedInstanceState?.getBoolean("searching") ?: false
        listPosition = savedInstanceState?.getInt("listPosition") ?: 0
        listOffset = savedInstanceState?.getInt("listOffset") ?: 0
        request = if (savedInstanceState == null) intent.getStringExtra("action") else savedInstanceState.getString("action")
        savedInstanceState?.getString("document")?.let {
            pendingRead = Uri.parse(it)
            restoring = savedInstanceState.getBoolean("restore")
            deadline = savedInstanceState.getLong("deadline")
        }
        tag = savedInstanceState?.getString("tag")
        order = Order.entries.firstOrNull { it.name == savedInstanceState?.getString("order") } ?: Order.NEWEST
        library.editing?.let { session ->
            knownTags = session.knownTags
            if (session.closing) {
                waitForEditor(session)
                return
            }
            editor(session)
            if (savedInstanceState != null) {
                if (savedInstanceState.getBoolean("confirmClose")) back()
                val field = listOf(titleInput, tags, body).getOrNull(savedInstanceState.getInt("field", -1))
                field?.apply {
                    requestFocus()
                    setSelection(savedInstanceState.getInt("start").coerceIn(0, length()),
                        savedInstanceState.getInt("end").coerceIn(0, length()))
                }
            }
        } ?: load(checkDraft = true)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("action", request)
        rememberListPosition()
        outState.putInt("listPosition", listPosition)
        outState.putInt("listOffset", listOffset)
        outState.putString("query", query)
        outState.putBoolean("searching", searching)
        outState.putString("tag", tag)
        outState.putString("order", order.name)
        if (library.editing == null) {
            pendingRead?.let {
                outState.putString("document", it.toString())
                outState.putBoolean("restore", restoring)
                outState.putLong("deadline", deadline)
            }
            return
        }
        outState.putBoolean("confirmClose", confirmation?.isShowing == true)
        val field = currentFocus as? EditText ?: return
        if (!::body.isInitialized) return
        outState.putInt("field", listOf(titleInput, tags, body).indexOf(field))
        outState.putInt("start", field.selectionStart)
        outState.putInt("end", field.selectionEnd)
    }

    private fun back() {
        if (busy) return
        val session = library.editing
        if (session == null && searching && closeSearch != null) closeSearch?.invoke()
        else if (session == null) finish()
        else if (session.dirty) {
            val dialog = AlertDialog.Builder(this).setTitle("Simpan perubahan?")
                .setPositiveButton("Simpan") { _, _ -> save() }
                .setNegativeButton("Buang") { _, _ -> discard() }
                .setNeutralButton("Kembali mengedit", null).show()
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = session.input.canSave && !session.conflict
            confirmation = dialog
        }
        else listAfterEdit()
    }

    private fun discard() = closeEditor(save = false)

    private fun listAfterEdit(saved: Boolean = false) {
        library.editing = null
        if (saved) {
            searching = false
            tag = null
            order = Order.NEWEST
            listPosition = 0
            listOffset = 0
            query = ""
        }
        load()
    }

    private fun load(checkDraft: Boolean = false) {
        busy = true
        bodySearch = null
        libraryScroll = null
        root.removeAllViews()
        root.addView(label("Memuat naskah…"))
        library.run(this, {
            val items = library.store.previews()
            items to if (checkDraft) library.recover() else null
        }) { result ->
            busy = false
            root.removeAllViews()
            result.onSuccess { (items, draft) ->
                showList(items)
                val action = request
                request = null
                val read = pendingRead
                if (draft == null && read != null) {
                    openDocument(read, restoring)
                    return@onSuccess
                }
                pendingRead = null
                if (draft == null) when (action) {
                    "new" -> editor(EditorSession(repo.newDraft(), Manuscript()))
                    "import" -> files(items.isNotEmpty())
                }
                if (draft != null) {
                    confirmation = AlertDialog.Builder(this).setTitle("Pulihkan draf terakhir?")
                        .setMessage("Jika versi asli berubah, draf akan disimpan sebagai salinan.")
                        .setCancelable(false)
                        .setPositiveButton("Pulihkan") { _, _ -> editor(draft) }
                        .setNegativeButton("Buang") { _, _ ->
                            library.editing = draft
                            discard()
                        }.show()
                }
            }.onFailure {
                root.addView(label("Naskah gagal dimuat.", 20f))
                root.addView(action("Coba lagi") { load(checkDraft) })
                root.addView(action("Kembali ke kamera") { finish() })
            }
        }
    }

    private fun openScript(card: ScriptPreview, use: (Script) -> Unit) {
        if (busy) return
        busy = true
        library.run(this, { repo.fullScript(card) }) { result ->
            busy = false
            result.onSuccess(use).onFailure {
                notice(getString(if (it is Conflict) R.string.script_changed else R.string.script_open_error))
                load()
            }
        }
    }

    private inner class ScriptCard : LinearLayout(this@ScriptActivity) {
        private lateinit var script: ScriptPreview
        private val heading = label("", 17f).apply {
            setTextColor(white)
            setLines(2)
            ellipsize = TextUtils.TruncateAt.END
            setTypeface(typeface, Typeface.BOLD)
        }
        private val more = action("⋮") { openScript(script, ::options) }.apply {
            setPadding(0, 0, 0, 0)
            textSize = 24f
        }
        private val preview = label("", 14f).apply {
            setLines(3)
            ellipsize = TextUtils.TruncateAt.END
        }
        private val badges = List(2) {
            label("", 13f).apply {
                setTextColor(white)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
        }
        private val extra = label("", 13f)
        private val date = label("", 12f).apply { fontFeatureSettings = "tnum" }
        private val active = label("✓", 18f).apply {
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 20f)
            setPadding(0, 0, 0, 0)
            contentDescription = "Dipakai"
            setTextColor(accent)
            gravity = Gravity.CENTER
        }

        init {
            orientation = VERTICAL
            setPadding(dp(14), dp(9), dp(4), dp(10))
            addView(row().apply {
                fill(heading)
                addView(more, dp(48), dp(48))
            })
            addView(preview)
            badges.forEach { addView(it) }
            addView(extra)
            addView(row().apply {
                fill(date)
                addView(active, dp(32), dp(32))
            })
            isFocusable = true
            setOnClickListener {
                openScript(script) { item ->
                    if (item.text.body.isBlank()) editor(EditorSession(repo.edit(item), item.text))
                    else change(true) { repo.select(item) }
                }
            }
        }

        fun bind(item: ScriptPreview?) {
            visibility = if (item == null) INVISIBLE else VISIBLE
            if (item == null) return
            script = item
            background = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x22ffffff),
                shape(surface, if (item.selected) accent else Indigo.outline), null)
            isSelected = item.selected
            heading.text = item.text.name
            more.contentDescription = "Pilihan untuk " + item.text.name
            preview.text = item.text.body.ifEmpty { "Draf kosong" }
            val names = item.text.labels()
            badges.forEachIndexed { index, badge ->
                val name = names.getOrNull(index)
                badge.visibility = if (name == null) GONE else VISIBLE
                if (name != null) {
                    badge.text = name
                    markTag(badge, name)
                }
            }
            extra.visibility = if (names.size > 2) VISIBLE else GONE
            if (names.size > 2) {
                val count = names.size - 2
                extra.text = resources.getQuantityString(R.plurals.extra_tag_count, count, count)
                extra.contentDescription = names.drop(2).joinToString(", ")
            }
            active.visibility = if (item.selected) VISIBLE else GONE
            val minutes = (System.currentTimeMillis() - item.updated) / 60000
            date.text = when {
                minutes < 1 -> "Baru saja"
                minutes < 60 -> "$minutes menit lalu"
                minutes < 1440 -> "${minutes / 60} jam lalu"
                else -> "${minutes / 1440} hari lalu"
            }
        }
    }

    private fun rememberListPosition() {
        val rows = libraryScroll ?: return
        val first = rows.getChildAt(0) ?: return
        listPosition = rows.firstVisiblePosition * columns
        listOffset = first.top
    }

    private fun showList(items: List<ScriptPreview>) {
        val listing = column()
        root.addView(listing, -1, -1)
        val rows = ListView(this).apply {
            divider = null
            setItemsCanFocus(true)
            setSelector(android.R.color.transparent)
        }
        val search = field("Cari judul atau isi", query, 32_000, true).apply {
            imeOptions = imeOptions or EditorInfo.IME_ACTION_SEARCH
            setSelection(length())
        }
        val labels = items.flatMap { it.text.labels() }.distinctBy { it.lowercase() }
        knownTags = labels
        if (tag !in labels) tag = null
        val chips = row()
        val remove = action("Hapus tag") {
            val name = tag ?: return@action
            if (busy) return@action
            val count = items.count { it.text.labels().any { label -> label.equals(name, true) } }
            AlertDialog.Builder(this).setTitle("Hapus tag “$name”?")
                .setMessage("Tag akan dilepas dari $count naskah. Isi naskah dan tag lain tetap ada.")
                .setNegativeButton("Batal", null)
                .setPositiveButton("Hapus") { _, _ -> change {
                    library.store.removeTag(name)
                    colors.edit { remove(name.lowercase()) }
                } }.show()
        }
        val message = label("", 20f)
        val empty = column().apply {
            addView(message)
            if (items.isEmpty()) addView(label("Buat naskah atau impor berkas dari perangkat."))
            else addView(action("Reset filter") { tag = null; search.setText("") })
        }
        var found = emptyList<ScriptPreview>()
        val adapter = object : BaseAdapter() {
            override fun getCount() = (found.size + columns - 1) / columns
            override fun getItem(position: Int) = found[position * columns]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val line = convertView as? LinearLayout ?: row().apply {
                    gravity = Gravity.TOP
                    setPadding(0, dp(6), 0, dp(6))
                    repeat(columns) { index ->
                        addView(ScriptCard(), LinearLayout.LayoutParams(0, -2, 1f).apply {
                            if (index > 0) marginStart = dp(12)
                        })
                    }
                }
                repeat(columns) { index ->
                    (line.getChildAt(index) as ScriptCard).bind(found.getOrNull(position * columns + index))
                }
                return line
            }
        }
        rows.emptyView = empty
        rows.adapter = adapter
        var lastKey = ""
        var matches = emptySet<String>()
        val checkBodies = items.any { it.mayBeClipped }
        fun filter(value: String, restore: Boolean = false) {
            query = value
            remove.visibility = if (tag == null) View.GONE else View.VISIBLE
            for (index in 0 until chips.childCount) {
                val chip = chips.getChildAt(index) as Button
                chip.isSelected = chip.tag == tag
                chip.background = android.graphics.drawable.InsetDrawable(
                    if (chip.isSelected) touch(accent, radius = 32) else touch(surface, Indigo.outline, 32),
                    0, dp(5), 0, dp(5))
                chip.setTextColor(if (chip.isSelected) Indigo.background else white)
                chip.setPadding(dp(14), 0, dp(14), 0)
            }
            val key = value.trim()
            bodySearch = null
            fun display(ids: Set<String>) {
                lastKey = key
                matches = ids
                message.text = if (items.isEmpty()) "Belum ada naskah" else "Naskah tidak ditemukan"
                found = visibleScripts(items, key, order, tag, ids)
                adapter.notifyDataSetChanged()
                if (restore && found.isNotEmpty()) {
                    rows.setSelectionFromTop(listPosition.coerceIn(found.indices) / columns, listOffset)
                } else rows.setSelectionFromTop(0, 0)
            }
            if (key.isEmpty() || !checkBodies) return display(emptySet())
            if (key == lastKey) return display(matches)
            message.setText(R.string.script_searching)
            found = emptyList()
            adapter.notifyDataSetChanged()
            val pending = BodySearch(key)
            bodySearch = pending
            search.postDelayed({
                if (!pending.cancelled) library.run(this, { library.store.bodyMatches(pending) }) { result ->
                    if (!pending.cancelled) result.onSuccess(::display).onFailure {
                        message.setText(R.string.script_search_failed)
                    }
                }
            }, 150)
        }
        val title = label("Skrip", 26f)
        val header = row().apply {
            setPadding(0, 0, 0, dp(10))
            val backButton = icon(Mark.BACK, "Kamera") { back() }
            addView(backButton)
            fill(title)
            fill(search)
            fun showSearch(show: Boolean) {
                searching = show
                title.visibility = if (show) View.GONE else View.VISIBLE
                search.visibility = if (show) View.VISIBLE else View.GONE
                backButton.contentDescription = if (show) "Tutup pencarian" else "Kamera"
            }
            showSearch(searching || query.isNotEmpty())
            val keyboard = getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            lateinit var openSearch: Button
            fun updateSearchAction() {
                openSearch.visibility = if (searching || items.isEmpty()) View.GONE else View.VISIBLE
            }
            openSearch = icon(Mark.SEARCH, "Cari skrip") {
                showSearch(true)
                updateSearchAction()
                search.requestFocus()
                search.post { keyboard.showSoftInput(search, 0) }
            }
            addView(openSearch)
            updateSearchAction()
            closeSearch = {
                keyboard.hideSoftInputFromWindow(search.windowToken, 0)
                search.setText("")
                showSearch(false)
                updateSearchAction()
                openSearch.requestFocus()
            }
            lateinit var sort: Button
            sort = icon(Mark.SORT, "Urutkan") {
                PopupMenu(this@ScriptActivity, sort).apply {
                    for (choice in Order.entries) {
                        val option = menu.add(choice.title)
                        option.isCheckable = true
                        option.isChecked = choice == order
                        option.setOnMenuItemClickListener {
                            order = choice
                            sort.contentDescription = "Urutkan. ${choice.title}"
                            filter(query)
                            true
                        }
                    }
                    show()
                }
            }
            sort.contentDescription = "Urutkan. ${order.title}"
            addView(sort)
        }
        listing.addView(header)
        val filters = row()
        if (items.isNotEmpty()) {
            for (name in listOf(null) + labels) {
                chips.addView(action(name ?: "Semua") { tag = name; filter(query) }.apply {
                    this.tag = name
                    layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) }
                    minimumWidth = dp(48)
                })
            }
            listing.addView(filters.apply {
                fill(HorizontalScrollView(this@ScriptActivity).apply {
                    isHorizontalScrollBarEnabled = false
                    addView(chips)
                })
                addView(remove)
            })
        }
        search.watch { filter(it) }
        listing.addView(rows, LinearLayout.LayoutParams(-1, 0, 1f))
        listing.addView(empty, LinearLayout.LayoutParams(-1, 0, 1f))
        libraryScroll = rows
        filter(query, restore = true)
        val actions = row().apply {
            addView(action("Impor") { if (!busy) files(items.isNotEmpty()) }.apply {
                minHeight = dp(48)
                background = touch(Indigo.container, radius = 16)
                setPadding(dp(20), 0, dp(20), 0)
                setTextColor(white)
                contentDescription = "Impor"
            })
            addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            addView(action("Buat naskah") {
                if (!busy) editor(EditorSession(repo.newDraft(), Manuscript()))
            }.primary().apply {
                minHeight = dp(48)
                setPadding(dp(20), 0, dp(20), 0)
                setText(R.string.create_script)
                contentDescription = "Buat naskah"
            })
        }
        listing.addView(View(this).apply { setBackgroundColor(Indigo.container) }, -1, dp(1))
        actions.setPadding(0, dp(8), 0, 0)
        listing.addView(actions)
        listing.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            val compact = search.hasFocus() && bottom - top < dp(260)
            val visibility = if (compact) View.GONE else View.VISIBLE
            filters.visibility = visibility
            actions.visibility = visibility
        }
    }

    private fun options(item: Script) {
        val actions = mutableListOf("Ubah judul dan isi", "Gandakan", "Hapus")
        if (item.text.body.isNotBlank()) actions.add(0, "Pakai naskah")
        AlertDialog.Builder(this).setTitle(item.text.name).setItems(actions.toTypedArray()) { _, index ->
            when (actions[index]) {
                "Pakai naskah" -> change(true) { repo.select(item) }
                "Gandakan" -> change { repo.duplicate(item) }
                "Hapus" -> AlertDialog.Builder(this).setTitle(if (item.selected) "Hapus skrip aktif?" else "Hapus skrip?")
                    .setMessage(if (item.selected) "Teks tetap di studio sampai kamu memilih skrip lain atau aplikasi ditutup. Kartu akan dihapus. Rekaman tetap ada."
                        else "“${item.text.name}” akan dihapus dari perangkat ini. Rekaman tetap ada.")
                    .setNegativeButton("Batal", null)
                    .setPositiveButton("Hapus") { _, _ -> change { repo.delete(item) } }.show()
                else -> editor(EditorSession(repo.edit(item), item.text))
            }
        }.show()
    }

    private fun change(close: Boolean = false, operation: () -> Unit) {
        busy = true
        library.run(this, operation) { result ->
            busy = false
            if (result.isSuccess && close) finish()
            else {
                if (result.isFailure) Toast.makeText(this, "Perubahan gagal. Coba lagi.", Toast.LENGTH_LONG).show()
                query = ""
                load()
            }
        }
    }

    private fun editor(session: EditorSession) {
        bodySearch = null
        closeSearch = null
        rememberListPosition()
        libraryScroll = null
        session.knownTags = knownTags
        library.editing = session
        root.removeAllViews()
        use = action("Simpan") { save() }.apply {
            background = android.graphics.drawable.StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_enabled), touch(accent, radius = 32))
                addState(intArrayOf(), shape(Indigo.container, radius = 32))
            }
        }
        saveState = label("", 13f).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            setPadding(0, 0, 0, dp(4))
        }
        editorBar = row().apply {
            addView(icon(Mark.BACK, "Kembali") { back() })
            fill(column().apply {
                addView(label(if (session.draft.originalId == null) "Buat Skrip" else "Edit Skrip", 18f).apply {
                    setTypeface(typeface, Typeface.BOLD)
                })
                addView(saveState)
            })
            addView(use)
        }
        root.addView(editorBar)
        saveError = label("").apply {
            visibility = View.GONE
            setTextColor(Indigo.error)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE
        }
        retry = action("Coba lagi") {
            if (!session.saveFailed && !session.conflict) {
                status("Menyimpan…")
                remember()
                return@action
            }
            if (session.conflict) {
                if (!session.input.canSave) return@action
                session.draft = repo.newDraft()
                session.conflict = false
            }
            save()
        }.apply { visibility = View.GONE }
        root.addView(row().apply { fill(saveError); addView(retry) })
        val form = column()
        expand(ScrollView(this).apply {
            isFillViewport = true
            addView(form, -1, -2)
        })
        fun caption(name: String, view: EditText) = label(name, 16f).apply {
            view.id = View.generateViewId()
            labelFor = view.id
            setPadding(0, dp(12), 0, dp(8))
        }
        titleInput = field("Judul naskah", session.input.title, MAX_TITLE, true).apply {
            textSize = 16f
            minHeight = dp(56)
        }
        form.addView(caption("Judul", titleInput))
        form.addView(titleInput, -1, -2)
        tags = field("Tag, pisahkan dengan koma", session.input.tags, MAX_TAGS, true)
        form.addView(caption("Tag", tags))
        form.addView(row().apply {
            fill(tags)
            addView(View(this@ScriptActivity), dp(8), 1)
            addView(action("+") { if (!busy) manageTags() }.apply {
                background = touch(Indigo.container, radius = 16)
                textSize = 24f
                contentDescription = "Kelola tag"
                setPadding(0, 0, 0, 0)
            }, dp(48), dp(48))
        }, LinearLayout.LayoutParams(-1, -2))
        body = field("Ketik atau tempel naskah", session.input.body, MAX_BODY, false).apply {
            gravity = Gravity.TOP or Gravity.START
            textSize = 16f
            minLines = 4
            setLineSpacing(0f, 1.2f)
        }
        val stats = label("", 13f).apply { fontFeatureSettings = "tnum" }
        form.addView(caption("Isi skrip", body))
        form.addView(body, LinearLayout.LayoutParams(-1, -2, 1f))
        clear = action("Kosongkan") {
            if (busy) return@action
            val old = session.undo
            if (old == null) {
                session.undo = body.text.toString()
                body.setText("")
            } else body.setText(old)
        }
        clear.setTextColor(Indigo.secondary)
        root.addView(View(this).apply { setBackgroundColor(Indigo.container) }, -1, dp(1))
        root.addView(row().apply { fill(stats); addView(clear) })
        val numbers = java.text.NumberFormat.getIntegerInstance(java.util.Locale.forLanguageTag("id-ID"))
        fun refresh() {
            val value = session.input.body
            val count = Regex("\\S+").findAll(value).count()
            stats.text = getString(R.string.script_counts, numbers.format(count), numbers.format(value.length), numbers.format(MAX_BODY))
            clear.text = if (session.undo == null) "Kosongkan" else "Urungkan"
            clear.isEnabled = value.isNotEmpty() || session.undo != null
            retry.isEnabled = !session.conflict || session.input.canSave
            enableUse(session.input.canSave && !session.conflict)
        }
        fun changed(input: Manuscript) {
            session.change(input)
            ticket++
            refresh()
            main.removeCallbacks(autosave)
            if (!session.conflict) status("Menyimpan…")
            main.postDelayed(autosave, 300)
        }
        tags.watch { changed(session.input.copy(tags = it)) }
        titleInput.watch { changed(session.input.copy(title = it)) }
        body.watch {
            body.setHorizontallyScrolling(wideEditor(it))
            if (it.isNotEmpty()) session.undo = null
            changed(session.input.copy(body = it))
        }
        refresh()
        when {
            session.saveFailed || session.conflict -> showSaveFailure(session.conflict)
            session.dirty -> remember()
            session.input == Manuscript() -> status("Draf baru")
            else -> status("Tersimpan")
        }
    }

    private fun markTag(view: TextView, name: String) {
        val stored = colors.getInt(name.lowercase(), accent)
        val dot = shape(if (stored == tagPalette.first()) accent else stored, radius = 8).apply {
            setSize(dp(10), dp(10))
        }
        view.setCompoundDrawablesWithIntrinsicBounds(dot, null, null, null)
        view.compoundDrawablePadding = dp(6)
    }

    private fun manageTags() {
        fun selected() = Manuscript(tags = tags.text.toString()).labels()
        val list = column().apply { setPadding(dp(20), 0, dp(20), 0) }
        fun refresh() {
            list.removeAllViews()
            val names = (knownTags + selected()).distinctBy { it.lowercase() }
            if (names.isEmpty()) list.addView(label("Belum ada tag."))
            for (name in names) list.addView(CheckBox(this).apply {
                text = name
                minHeight = dp(48)
                isChecked = selected().any { it.equals(name, true) }
                markTag(this, name)
                setOnClickListener {
                    val next = if (isChecked) addTag(tags.text.toString(), name)
                    else Manuscript(tags = tags.text.toString()).withoutTag(name).tags.trim()
                    if (next == null || next.length > MAX_TAGS) {
                        isChecked = !isChecked
                        notice("Panjang tag melebihi batas.")
                    } else tags.setText(next)
                }
            })
        }
        refresh()
        val panel = AlertDialog.Builder(this).setTitle("Kelola tag")
            .setView(ScrollView(this).apply { addView(list) })
            .setNegativeButton("Selesai", null).setPositiveButton("Buat tag", null).show()
        panel.window?.setGravity(Gravity.BOTTOM)
        panel.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val name = field("Nama tag", "", 30, true)
            val box = column().apply { setPadding(dp(20), dp(8), dp(20), 0); addView(name) }
            val swatches = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
            var color = tagPalette.first()
            tagPalette.forEachIndexed { index, value ->
                swatches.addView(RadioButton(this).apply {
                    id = View.generateViewId()
                    buttonTintList = android.content.res.ColorStateList.valueOf(if (index == 0) accent else value)
                    contentDescription = listOf("Slate", "Hijau", "Kuning", "Merah")[index]
                    isChecked = index == 0
                    setOnClickListener { color = value }
                }, dp(48), dp(48))
            }
            box.addView(swatches)
            val dialog = AlertDialog.Builder(this).setTitle("Buat tag").setView(box)
                .setNegativeButton("Batal", null).setPositiveButton("Simpan", null).show()
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val value = name.text.toString().trim()
                val next = addTag(tags.text.toString(), value)
                if (knownTags.any { it.equals(value, true) } || next == null) {
                    name.error = "Gunakan nama baru tanpa koma. Batas seluruh tag 160 karakter."
                } else {
                    colors.edit { putInt(value.lowercase(), color) }
                    tags.setText(next)
                    dialog.dismiss()
                    refresh()
                }
            }
        }
    }

    private fun enableUse(enabled: Boolean) {
        use.isEnabled = enabled
        use.setTextColor(if (enabled) Indigo.background else Indigo.secondary)
    }

    private fun showSaveFailure(conflict: Boolean) {
        retry.text = if (conflict) "Simpan salinan" else "Coba lagi"
        enableUse(false)
        status(if (conflict) "Versi lain sudah tersimpan." else "Naskah belum tersimpan.", true)
        retry.post { if (retry.isShown) retry.requestFocusFromTouch() }
    }

    private fun fitEditorWarning() {
        val compact = root.height in 1 until dp(180) && saveError.visibility == View.VISIBLE
        editorBar.visibility = if (compact) View.GONE else View.VISIBLE
        saveError.textSize = if (compact) 13f else 15f
    }

    private fun status(message: String, failed: Boolean = false) {
        saveState.visibility = if (failed) View.GONE else View.VISIBLE
        saveError.visibility = if (failed) View.VISIBLE else View.GONE
        retry.visibility = saveError.visibility
        fitEditorWarning()
        if (failed) {
            saveError.text = message
            retry.contentDescription = "${retry.text}. $message"
        } else saveState.text = message
    }

    private fun remember() {
        val session = library.editing ?: return
        if (busy || !session.canRemember) return
        val seq = ++ticket
        val snapshot = session.input
        val draft = session.draft
        library.run(this, { library.remember(draft, snapshot) }) { result ->
            if (ticket == seq && library.editing === session && !session.saveFailed) {
                when {
                    result.isFailure -> status("Draf belum tersimpan. Periksa ruang penyimpanan.", true)
                    session.conflict -> status("Versi lain sudah tersimpan.", true)
                    else -> status("Draf tersimpan")
                }
            }
        }
    }

    private fun save() = closeEditor(save = true)

    private fun closeEditor(save: Boolean) {
        val session = library.editing ?: return
        if (busy || session.closing || save && (session.conflict || !session.input.canSave)) return
        main.removeCallbacks(autosave)
        ticket++
        library.closeEditor(session, save)
        waitForEditor(session)
    }

    private val closed: (Throwable?) -> Unit = { error ->
        busy = false
        val session = library.editing
        if (error == null) {
            if (saving) notice("Skrip tersimpan")
            listAfterEdit(saving)
        } else if (session != null) {
            editor(session)
            if (!saving) notice("Draf gagal dihapus.")
        }
    }
    private var saving = false

    private fun waitForEditor(session: EditorSession) {
        busy = true
        saving = session.saving
        session.onClosed = closed
        root.removeAllViews()
        root.addView(label(if (saving) "Menyimpan…" else "Menghapus draf…"))
    }

    override fun onStop() {
        main.removeCallbacks(autosave)
        remember()
        super.onStop()
    }

    override fun onDestroy() {
        bodySearch = null
        library.editing?.let { if (it.onClosed === closed) it.onClosed = null }
        cancelImport?.invoke()
        confirmation?.dismiss()
        main.removeCallbacks(autosave)
        super.onDestroy()
    }
}
