package id.surya.smartteleprompter.data

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.view.*
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import id.surya.smartteleprompter.*
import id.surya.smartteleprompter.recording.LiveApplication
import id.surya.smartteleprompter.speech.*
import kotlin.math.roundToInt

class ReaderActivity : ComponentActivity() {
    private val app get() = application as LiveApplication
    private val reading get() = app.library.reading
    private val prefs by lazy { getSharedPreferences("studio", MODE_PRIVATE) }
    private lateinit var prompt: PromptText
    private lateinit var shade: View
    private lateinit var guide: TextView
    private lateinit var play: Button
    private lateinit var duration: Button
    private lateinit var speed: Button
    private lateinit var slider: SeekBar
    private lateinit var steps: LinearLayout
    private lateinit var dock: LinearLayout
    private lateinit var safe: LinearLayout
    private lateinit var loading: ProgressBar
    private lateinit var top: LinearLayout
    private lateinit var mode: Button
    private lateinit var tempo: Button
    private lateinit var capture: StudioCapture
    private lateinit var empty: ScrollView
    private val practice = PracticeMic(this)
    private var resumePractice = false
    private var voiceLabel = ""
    private val practicePermission = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            resumePractice = true
            if (hasWindowFocus()) startGrantedPractice()
        } else {
            Toast.makeText(this, "Mikrofon belum diizinkan. Gunakan Tempo otomatis atau aktifkan izin di setelan HP.", Toast.LENGTH_LONG).show()
        }
    }

    private fun startGrantedPractice() {
        if (!resumePractice) return
        resumePractice = false
        if (!playing && !capture.locked && options.mode.usesPracticeMic) toggle()
    }
    private var options = ReaderOptions()
    internal val delay get() = options.countdown
    private var playing = false
    private var ended = false
    private var taking = false
    private var generation = 0
    private var player: VideoView? = null
    private val motion = StudioMotion()
    private val frames by lazy { Choreographer.getInstance() }
    private val frame = Choreographer.FrameCallback { time -> advanceTempo(time / 1_000_000) }
    private var end = 0
    private val rate get() = prompt.lineHeight * options.wpm / 180.0
    private val following get() = options.mode.matchesScript

    internal fun control(name: String, color: Int = Indigo.surface, run: () -> Unit) =
        Button(this, null, android.R.attr.borderlessButtonStyle).apply {
            isAllCaps = false
            text = name
            setTextColor(if (color == Indigo.primary) Indigo.background else Indigo.text)
            background = RippleDrawable(ColorStateList.valueOf(0x55ffffff), shape(color, radius = 28), null)
            minWidth = dp(48)
            minimumWidth = dp(48)
            minHeight = dp(48)
            setPadding(dp(10), 0, dp(10), 0)
            setOnClickListener { run() }
        }

    private fun row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun LinearLayout.fill(view: View) = addView(view, LinearLayout.LayoutParams(0,-2,1f))

    private fun advanceTempo(now: Long) {
        if (!playing) return
        motion.advance(now, rate, end)
        moveTo(motion.y)
        if (ended) pause() else frames.postFrameCallback(frame)
    }

    private fun moveTo(position: Double) {
        motion.y = position.coerceIn(0.0, end.toDouble())
        reading.offset = prompt.studioPosition(motion.y.toInt())
        reading.fraction = prompt.studioFraction(motion.y.toInt())
        prompt.translationY = (motion.y.toInt() - motion.y).toFloat()
        updateRemaining()
        val finished = motion.y >= end
        if (ended != finished) {
            ended = finished
            updatePlay()
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!playing) return
            if (following) {
                val label = when {
                    !taking && !practice.ready -> "Menyiapkan…"
                    app.searching -> "Cari posisi"
                    app.matched -> "Mengikuti"
                    else -> "Siap bicara"
                }
                if (voiceLabel != label) {
                    voiceLabel = label
                    duration.text = label
                    duration.contentDescription = label
                }
                if (app.matchingFailed) {
                    pause()
                    Toast.makeText(this@ReaderActivity, "Pencocokan berhenti. Pilih Tempo otomatis.", Toast.LENGTH_LONG).show()
                    return
                }
                app.takeMatchedWord()?.let { word ->
                    if (word.first != reading.offset) {
                        reading.offset = word.first
                        reading.fraction = 0f
                        motion.y = prompt.studioAnchor(word.first).toDouble()
                    }
                }
            } else {
                val now = when {
                    options.mode != ReaderMode.VOICE -> SystemClock.uptimeMillis()
                    taking -> app.voicedTime
                    else -> {
                        val label = if (practice.speaking) "Suara terdeteksi" else "Mendengarkan"
                        if (label != voiceLabel) {
                            voiceLabel = label
                            duration.text = if (shortMetrics) {
                                if (practice.speaking) "Bersuara" else "Menyimak"
                            } else label
                            duration.contentDescription = label
                        }
                        practice.elapsed
                    }
                }
                motion.advance(now, rate, end)
                reading.offset = prompt.studioPosition(motion.y.toInt())
                reading.fraction = prompt.studioFraction(motion.y.toInt())
                updateRemaining()
            }
            if (motion.y >= end && (!following || app.matched)) {
                ended = true
                pause()
            } else prompt.postOnAnimation(this)
        }
    }

    private fun updatePlay() {
        val voice = !playing && !ended && !taking && options.mode.usesPracticeMic
        if (voice) {
            play.text = ""
            play.setPadding(dp(12),0,dp(12),0)
            play.setCompoundDrawablesWithIntrinsicBounds(StudioIcon(dp(24), ReaderMode.VOICE, Indigo.background), null, null, null)
        } else {
            play.setCompoundDrawables(null, null, null, null)
            play.setPadding(0, 0, 0, 0)
            if (BuildConfig.TEMPO_ONLY && !ended) {
                play.text = ""
                play.setPadding(dp(13), 0, dp(13), 0)
                play.setCompoundDrawablesWithIntrinsicBounds(
                    Glyph(dp(22), if (playing) Mark.PAUSE else Mark.PLAY, Indigo.background), null, null, null)
            } else play.text = when { playing -> "Ⅱ"; ended -> "↺"; else -> "▶" }
        }
        play.contentDescription = when { playing -> "Jeda"; ended -> "Baca ulang"; voice -> "Mulai mendengarkan"; else -> "Putar" }
        prompt.keepScreenOn = playing
    }

    private fun pause() {
        practice.stop()
        if (voiceLabel.isNotEmpty()) {
            voiceLabel = ""
            updateMetrics()
        }
        playing = false
        motion.pause()
        if (BuildConfig.TEMPO_ONLY) {
            frames.removeFrameCallback(frame)
            prompt.stopGlide()
        }
        prompt.removeCallbacks(tick)
        if (taking && following) app.followStudio(null)
        updatePlay()
    }

    private fun seek(position: Int) {
        reading.offset = position
        reading.fraction = 0f
        motion.y = prompt.studioAnchor(position).toDouble()
        updateRemaining()
        ended = options.mode == ReaderMode.TEMPO && end > 0 && motion.y >= end
        updatePlay()
    }

    private fun toggle() {
        if (!play.isEnabled) return
        if (playing) return pause()
        if (!taking && options.mode.usesPracticeMic) {
            if (capture.locked) return
            if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                practicePermission.launch(android.Manifest.permission.RECORD_AUDIO)
                return
            }
            val started = practice.start(options, if (ended) 0 else reading.offset) {
                pause()
                Toast.makeText(this, "Mikrofon tidak tersedia. Pilih Tempo otomatis.", Toast.LENGTH_LONG).show()
            }
            if (!started) return
        }
        if (ended) seek(0)
        playing = true
        if (taking && following) app.followStudio(reading.offset)
        updatePlay()
        if (BuildConfig.TEMPO_ONLY) {
            prompt.stopGlide()
            frames.postFrameCallback(frame)
        } else tick.run()
    }

    private val shortMetrics get() = BuildConfig.TEMPO_ONLY || resources.configuration.fontScale >= 1.3f

    private var displayedSeconds = -1
    private fun updateRemaining() {
        if (following || voiceLabel.isNotEmpty()) return
        val seconds = motion.remainingSeconds(end, rate)
        if (seconds == displayedSeconds) return
        displayedSeconds = seconds
        val time = "%02d:%02d".format(seconds / 60, seconds % 60)
        duration.text = if (shortMetrics) time else "Durasi: $time"
        duration.contentDescription = "Durasi $time"
    }

    private fun updateMetrics() {
        displayedSeconds = -1
        if (voiceLabel.isEmpty() && following) {
            duration.text = if (options.mode == ReaderMode.INDONESIAN) "Indonesia" else "Inggris"
            duration.contentDescription = options.mode.title
        } else updateRemaining()
        val value = "%.1f×".format(java.util.Locale.forLanguageTag("id"), options.wpm / 120.0)
        speed.text = when {
            following -> if (shortMetrics) "Naskah" else "Ikuti naskah"
            shortMetrics -> value
            else -> "Kecepatan: $value"
        }
        speed.contentDescription = if (following) "Ikuti naskah" else "Kecepatan $value. Kembali ke kecepatan normal"
        slider.visibility = if (following) View.GONE else View.VISIBLE
        steps.visibility = if (following) View.VISIBLE else View.GONE
        slider.progress = (options.wpm / 12.0).roundToInt() - 2
        slider.contentDescription = "Kecepatan $value"
    }

    private fun reflow() {
        if (prompt.layout == null) return
        val lines = prompt.readableLines()
        end = lines?.lastTop ?: 0
        play.isEnabled = reading.text.isNotBlank()
        slider.isEnabled = !following
        speed.isEnabled = !following
        duration.isEnabled = end > 0 && !following
        motion.y = prompt.studioAnchor(reading.offset, reading.fraction).toDouble().coerceAtMost(end.toDouble())
        if (!playing && options.mode == ReaderMode.TEMPO && end > 0) {
            ended = motion.y >= end
            updatePlay()
        }
        guide.translationY = (prompt.studioInset + prompt.paddingTop + prompt.lineHeight / 2 - dp(12)).toFloat()
        updateMetrics()
    }

    private fun applySettings(value: ReaderOptions, save: Boolean) {
        val resume = playing && (taking || value.mode == options.mode)
        pause()
        options = value
        updatePlay()
        if (save) app.saveOptions(value)
        app.configureStudio(reading.text, options)
        prompt.appearance(value, true, tempoOnly = BuildConfig.TEMPO_ONLY)
        val base = value.background
        shade.setBackgroundColor(Color.argb(value.shadeAlpha, Color.red(base), Color.green(base), Color.blue(base)))
        guide.setTextColor(value.marker)
        if (BuildConfig.TEMPO_ONLY) guide.background = android.graphics.drawable.InsetDrawable(
            Glyph(dp(12), Mark.GUIDE, Indigo.primary), dp(10), dp(6), 0, dp(6))
        if (!BuildConfig.TEMPO_ONLY) updateModeButtons()
        prompt.post { reflow() }
        if (resume) toggle()
    }

    private fun updateModeButtons() {
        mode.contentDescription = "Mode baca. ${options.mode.title}"
        tempo.isSelected = options.mode == ReaderMode.TEMPO
        mode.isSelected = !tempo.isSelected
        for (button in listOf(tempo, mode)) {
            button.background = RippleDrawable(ColorStateList.valueOf(0x44ffffff),
                shape(if (button.isSelected) Indigo.selected else Color.TRANSPARENT, radius = 24), null)
        }
        val mic = options.mode.takeUnless { tempo.isSelected } ?: ReaderMode.VOICE
        mode.setCompoundDrawablesWithIntrinsicBounds(StudioIcon(dp(22), mic,
            if (mode.isSelected) Indigo.primary else Indigo.secondary), null, null, null)
    }

    private fun changeSpeed(rate: Int) {
        if (rate !in 24..360 || rate == options.wpm) return
        options = options.copy(wpm = rate)
        app.saveOptions(options)
        updateMetrics()
    }

    internal fun showCountdown(show: Boolean) {
        safe.descendantFocusability = if (show) ViewGroup.FOCUS_BLOCK_DESCENDANTS else ViewGroup.FOCUS_BEFORE_DESCENDANTS
        safe.importantForAccessibility = if (show) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        capture.countdown.visibility = if (show) View.VISIBLE else View.GONE
        if (show) capture.countdown.requestFocusFromTouch()
    }

    private fun showControls(show: Boolean) {
        val state = if (show) View.VISIBLE else View.GONE
        top.visibility = state
        dock.visibility = state
        if (!BuildConfig.TEMPO_ONLY) {
            val params = prompt.layoutParams as FrameLayout.LayoutParams
            params.bottomMargin = if (show) dock.paddingBottom else 0
            prompt.layoutParams = params
        }
        prompt.isClickable = !capture.locked && reading.text.isNotEmpty()
        val label = when {
            !prompt.isClickable -> null
            show -> "Sembunyikan kontrol"
            else -> "Tampilkan kontrol"
        }
        ViewCompat.replaceAccessibilityAction(prompt, AccessibilityActionCompat.ACTION_CLICK, label, null)
    }

    internal fun lockNavigation(locked: Boolean) {
        empty.visibility = if (reading.text.isEmpty() && !locked) View.VISIBLE else View.GONE
        if (!locked) practice.allowPractice()
        showControls(true)
        for (i in 0 until top.childCount) {
            top.getChildAt(i).visibility = if (locked) View.INVISIBLE else View.VISIBLE
        }
        if (locked && taking && !BuildConfig.TEMPO_ONLY) (mode.parent as View).visibility = View.VISIBLE
    }

    internal fun allowRecording(proceed: () -> Unit): Boolean {
        if (options.mode.supportsRecording) return true
        pause()
        AlertDialog.Builder(this).setTitle("Pilih mode untuk merekam")
            .setMessage("Pencocokan kata bahasa Indonesia masih untuk latihan. Ikuti suara menggerakkan teks saat ada suara, termasuk suara sekitar.")
            .setNegativeButton("Batal", null)
            .setNeutralButton("Ikuti suara") { _, _ ->
                applySettings(options.copy(mode = ReaderMode.VOICE), true)
                proceed()
            }
            .setPositiveButton("Tempo otomatis") { _, _ ->
                applySettings(options.copy(mode = ReaderMode.TEMPO), true)
                proceed()
            }.show()
        return false
    }

    internal fun releasePractice(ready: () -> Unit) {
        if (playing && options.mode.usesPracticeMic) pause()
        practice.releaseForCapture(ready)
    }

    internal fun takeStarted() {
        taking = true
        lockNavigation(true)
        motion.pause()
        if (options.mode.matchesScript) app.followStudio(if (playing) reading.offset else null)
        modeDuringTake()
    }

    internal fun takeEnded() {
        // Detach the reader before pause so the recorder can drain its last packets.
        app.endStudioTake()
        if (taking && options.mode != ReaderMode.TEMPO) pause()
        taking = false
        motion.pause()
        modeDuringTake()
    }

    private fun modeDuringTake() {
        slider.isEnabled = !following
        speed.isEnabled = !following
        duration.isEnabled = !following && end > 0
        updatePlay()
    }
    private fun videos() {
        pause()
        app.library.run(this, {
            val root = noBackupFilesDir.resolve("takes")
            val pending = id.surya.smartteleprompter.recording.TakeJournal(root).pendingExports()
            val videos = root.listFiles().orEmpty().mapNotNull { dir ->
                val source = dir.resolve("source.mp4")
                val published = dir.resolve("published")
                val uri = when {
                    published.isFile && dir.resolve("destination").isFile ->
                        android.net.Uri.parse(dir.resolve("destination").readText()).takeIf { it.authority == "media" }
                    source.isFile && source.length() > 0 -> android.net.Uri.fromFile(source)
                    else -> null
                } ?: return@mapNotNull null
                val date = android.text.format.DateFormat.format("d MMM, HH:mm:ss", dir.lastModified())
                val label = when {
                    published.isFile -> "Galeri"
                    source in pending -> "Belum tersimpan di galeri"
                    else -> "Perlu diperiksa"
                } + if (dir.resolve("interrupted").isFile) " · Terputus" else ""
                Triple(dir.lastModified(), "$date · $label", uri)
            }.sortedByDescending { it.first }
            videos to pending.isNotEmpty()
        }) { result ->
            val items = result.getOrNull()?.first
            if (items.isNullOrEmpty()) {
                val message = if (items == null) "Rekaman gagal dimuat." else "Belum ada rekaman."
                Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
                return@run
            }
            val dialogBuilder = AlertDialog.Builder(this).setTitle("Rekaman").setNegativeButton("Tutup", null)
            if (result.getOrThrow().second) {
                dialogBuilder.setNeutralButton("Coba simpan lagi") { _, _ -> capture.retryExports() }
            }
            dialogBuilder.setItems(items.map { it.second }.toTypedArray()) { _, index ->
                val video = VideoView(this)
                val dialog = AlertDialog.Builder(this).setView(video).setNegativeButton("Tutup", null).show()
                player = video
                dialog.setOnDismissListener { video.stopPlayback(); player = null }
                video.setMediaController(MediaController(this))
                video.setOnErrorListener { _, _, _ ->
                    dialog.dismiss()
                    Toast.makeText(this, "Video tidak ditemukan atau gagal diputar.", Toast.LENGTH_LONG).show()
                    true
                }
                video.setVideoURI(items[index].third)
                video.start()
            }.show()
        }
    }

    private fun target() {
        pause()
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = "Detik"
        }
        val dialog = AlertDialog.Builder(this).setTitle("Durasi seluruh naskah (detik)")
            .setView(input).setNegativeButton("Batal", null).setPositiveButton("Terapkan", null).show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val seconds = input.text.toString().toIntOrNull() ?: 0
            val rate = targetSpeed(end, prompt.lineHeight, seconds)
            if (rate == null) input.error = "Pilih durasi yang sesuai untuk kecepatan 0,2× sampai 3,0×."
            else {
                changeSpeed(rate)
                dialog.dismiss()
            }
        }
    }


    private fun menu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add("Dari awal").setOnMenuItemClickListener { pause(); seek(0); true }
            menu.add(if (capture.enabled) "Baca saja" else "Aktifkan kamera")
                .setOnMenuItemClickListener { capture.toggleCamera(); true }
            if (capture.available) menu.add("Kualitas dan cermin video")
                .setOnMenuItemClickListener { capture.videoOptions(); true }
            if (BuildConfig.TEMPO_ONLY) menu.add("Pulihkan rekaman")
                .setOnMenuItemClickListener { pause(); capture.recover(); true }
            if (!BuildConfig.TEMPO_ONLY) menu.add("Rekaman").setOnMenuItemClickListener { videos(); true }
            if (!BuildConfig.TEMPO_ONLY) menu.add("Bantuan").setOnMenuItemClickListener {
                AlertDialog.Builder(this@ReaderActivity).setTitle("Latihan dan rekaman")
                    .setMessage("Geser untuk memilih baris. Ketuk teks untuk menyembunyikan kontrol. Tombol merah merekam video dan suara.\n\nPilih Ikuti suara, lalu ketuk mikrofon bawah untuk latihan tanpa menyimpan audio. Tekan Jeda untuk berhenti mendengarkan.\n\nUntuk latihan sesuai naskah, pilih bahasa dan ketuk mikrofon bawah. Tunggu sampai siap, lalu baca. Jika teks tertinggal, geser ke baris yang sesuai dan mulai lagi. Saat merekam, pencocokan kata hanya tersedia untuk bahasa Inggris.")
                    .setPositiveButton("Tutup", null).show()
                true
            }
            show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        capture = StudioCapture(this)
        val root = FrameLayout(this).apply { setBackgroundColor(Indigo.ink) }
        root.addView(capture.preview, -1, -1)
        shade = View(this)
        root.addView(shade, -1, -1)
        loading = ProgressBar(this).apply { contentDescription = "Memuat studio" }
        root.addView(loading, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER))
        safe = LinearLayout(this).apply {
            visibility = View.INVISIBLE
            fitsSystemWindows = true
            orientation = LinearLayout.VERTICAL
        }
        val personal = BuildConfig.TEMPO_ONLY
        val upper = if (personal) root.scrim(true) else null
        val lower = if (personal) root.scrim(false) else null
        root.addView(safe, -1, -1)
        val compact = resources.configuration.run {
            if (personal) orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE else screenHeightDp < 480
        }
        val gap = dp(if (compact && !personal) 8 else 16)
        fun toolbarSurface(circle: Boolean) = android.graphics.drawable.InsetDrawable(
            shape(Indigo.overlay, Indigo.outline, radius = 22), if (circle) dp(3) else 0, dp(3), if (circle) dp(3) else 0, dp(3))
        val tools = row().apply {
            background = if (personal) toolbarSurface(true) else shape(Indigo.overlay, radius = 28)
            if (personal) setPadding(0, 0, 0, 0)
            tempo = control("☰", Color.TRANSPARENT) {
                if (BuildConfig.TEMPO_ONLY) menu(tempo)
                else if (options.mode != ReaderMode.TEMPO) {
                    applySettings(options.copy(mode = ReaderMode.TEMPO), true)
                    modeDuringTake()
                } else mode.performClick()
            }.apply {
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 21f)
                contentDescription = if (BuildConfig.TEMPO_ONLY) "Menu" else "Tempo otomatis"
                if (personal) {
                    text = ""
                    setPadding(dp(12), 0, dp(12), 0)
                    setCompoundDrawablesWithIntrinsicBounds(Glyph(dp(24), Mark.MENU, Indigo.primary), null, null, null)
                }
            }
            addView(tempo, dp(48), dp(48))
            if (!BuildConfig.TEMPO_ONLY) {
                mode = control("", Color.TRANSPARENT) {
                    chooseMode(this@ReaderActivity, options.mode, if (taking) app.takeLanguage else null, taking) {
                        if (taking && (!it.supportsRecording || !it.availableFor(app.takeLanguage))) return@chooseMode
                        applySettings(options.copy(mode = it), true)
                        modeDuringTake()
                    }
                }.apply { setPadding(dp(12), 0, dp(12), 0) }
                addView(mode, dp(48), dp(48))
            }
        }
        top = row().apply {
            setPadding(0, if (compact) 0 else dp(8), 0, if (compact && !personal) 0 else dp(28))
            addView(tools)
            if (!BuildConfig.TEMPO_ONLY) {
                lateinit var more: Button
                more = control("⋮", Indigo.overlay) { menu(more) }.apply {
                    contentDescription = "Menu"
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 24f)
                }
                addView(more, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(4) })
            }
            addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            addView(control("Skrip", Indigo.overlay) { startActivity(Intent(context, ScriptActivity::class.java)) }
                .apply {
                    val narrow = resources.configuration.run { screenWidthDp < 350 || fontScale > 1.2f }
                    if (narrow) text = ""
                    contentDescription = "Skrip"
                    if (personal) background = RippleDrawable(ColorStateList.valueOf(0x33ffffff), toolbarSurface(narrow), null)
                    setPadding(dp(12),0,dp(12),0)
                    compoundDrawablePadding = dp(5)
                    setCompoundDrawablesWithIntrinsicBounds(Glyph(dp(20), Mark.SCRIPT, Indigo.text),null,null,null)
                }, -2, dp(48))
            addView(ImageButton(this@ReaderActivity).apply {
                contentDescription = getString(R.string.about_bacam)
                background = RippleDrawable(ColorStateList.valueOf(0x33ffffff), toolbarSurface(true), null)
                setPadding(0, 0, 0, 0)
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(Glyph(dp(24), Mark.INFO, Indigo.primary))
                setOnClickListener { pause(); showAbout() }
            }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(8) })
        }
        fun bar(view: View, bottom: Int = 0) = safe.addView(view, LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(gap, 0, gap, bottom)
        })
        if (!BuildConfig.TEMPO_ONLY) bar(top)
        prompt = PromptText(this).apply {
            studio = true
            if (personal) typeface = android.graphics.Typeface.create(resources.getFont(R.font.inter), 500, false)
            letterSpacing = 0f
            freeze(true)
            manualEnabled = true
            onDragStart = { pause() }
            onSelect = { seek(it.first) }
            onReflow = { reflow() }
            if (BuildConfig.TEMPO_ONLY) {
                onScrub = { moveTo(it.toDouble()) }
                // A focused, clickable TextView otherwise treats Space as a tap.
                setOnKeyListener { _, key, event ->
                    if (key != KeyEvent.KEYCODE_SPACE) return@setOnKeyListener false
                    if (event.action == KeyEvent.ACTION_DOWN) this@ReaderActivity.onKeyDown(key, event)
                    true
                }
            }
            setPadding(dp(24), dp(4), dp(16), dp(4))
            setOnClickListener {
                if (!capture.locked) showControls(!dock.isShown)
            }
        }
        guide = TextView(this).apply {
            text = if (personal) "" else "▶"
            gravity = Gravity.CENTER
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 15f)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val scriptWindow = if (personal) ScriptWindow(this) else null
        val canvas = FrameLayout(this).apply {
            if (scriptWindow == null) addView(prompt, -1, -1) else {
                scriptWindow.addView(prompt, -1, -1)
                addView(scriptWindow, -1, -1)
            }
            addView(guide, dp(if (personal) 22 else 20), dp(24))
            val actions = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                addView(control("Pilih skrip") { startActivity(Intent(context, ScriptActivity::class.java)) }, -2, -2)
                addView(row().apply {
                    addView(control("Buat naskah", Indigo.primary) { openLibrary("new") })
                    addView(View(context), dp(8), 1)
                    addView(control("Impor") { openLibrary("import") })
                }, LinearLayout.LayoutParams(-2,-2).apply { topMargin = dp(12) })
            }
            empty = ScrollView(context).apply {
                visibility = View.GONE
                isFillViewport = true
                addView(actions, -1, -2)
            }
        }
        safe.addView(canvas, LinearLayout.LayoutParams(-1, 0, 1f))
        dock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(gap, 0, gap, if (personal) dp(if (compact) 8 else 16) else if (compact) dp(4) else dp(12))
            addView(if (personal) capture.status else capture.controls, -1, -2)
        }
        // Only script text can flow behind the camera controls.
        canvas.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.BOTTOM
            addView(empty, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(dock, -1, -2)
        }, -1, -1)
        if (BuildConfig.TEMPO_ONLY) {
            // Keep the reading guide fixed as the text passes behind the toolbar.
            canvas.addView(top, FrameLayout.LayoutParams(-1, -2).apply {
                setMargins(gap - dp(3), 0, gap - dp(3), 0)
            })
            top.addOnLayoutChangeListener { _, _, y, _, bottom, _, _, _, _ ->
                val height = bottom - y
                if (height > 0 && prompt.studioInset != height) {
                    prompt.studioInset = height
                    prompt.isVerticalFadingEdgeEnabled = false
                    empty.setPadding(0, height, 0, 0)
                    reflow()
                }
            }
        }
        if (scriptWindow != null && upper != null && lower != null) {
            root.viewTreeObserver.addOnGlobalLayoutListener {
                val visible = top.isShown && dock.isShown
                val start = if (visible) top.bottom - top.paddingBottom else 0
                val end = if (visible) dock.top - dp(10) else canvas.height
                scriptWindow.bounds(start, end)
                fun place(view: View, height: Int) {
                    view.visibility = if (visible) View.VISIBLE else View.GONE
                    if (visible && view.layoutParams.height != height) {
                        view.layoutParams = view.layoutParams.apply { this.height = height }
                    }
                }
                place(upper, safe.paddingTop + start + dp(44))
                place(lower, safe.paddingBottom + canvas.height - end + dp(56))
            }
        }
        val panel = LinearLayout(this).apply {
            orientation = if (compact) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            background = if (personal) shape(Indigo.overlay, Indigo.outline, radius = 24) else shape(0xe8000000.toInt(), Indigo.outline, radius = 22)
            val vertical = dp(if (compact) 4 else 8)
            setPadding(dp(12), vertical, dp(12), vertical)
        }
        duration = control("Durasi", Color.TRANSPARENT) { target() }.apply {
            textSize = 12f
            minWidth = dp(48)
        }
        speed = control("Kecepatan", Color.TRANSPARENT) { changeSpeed(120) }.apply {
            textSize = 12f
            minWidth = dp(48)
        }
        for (metric in listOf(duration, speed)) {
            if (personal) {
                metric.fontFeatureSettings = "tnum"
                metric.textSize = 14f
                metric.isSingleLine = true
                val padding = dp(if (resources.configuration.fontScale > 1.3f) 2 else 8)
                metric.setPadding(padding, 0, padding, 0)
                if (compact && metric === duration && resources.configuration.fontScale <= 1.3f) {
                    metric.compoundDrawablePadding = dp(6)
                    metric.setCompoundDrawablesWithIntrinsicBounds(Glyph(dp(16), Mark.CLOCK, Indigo.secondary), null, null, null)
                }
                continue
            }
            val pill = shape(Indigo.ink, Indigo.secondary, 18)
            val inset = if (shortMetrics) dp(3) else dp(9)
            metric.background = RippleDrawable(ColorStateList.valueOf(0x55e2e8f0),
                android.graphics.drawable.InsetDrawable(pill, 0, inset, 0, inset), null)
            metric.setPadding(dp(10), 0, dp(10), 0)
        }
        val metrics = row().apply {
            if (personal) return@apply
            if (compact || (!personal && shortMetrics)) {
                fill(duration)
                addView(View(context), dp(8), 1)
                addView(speed, LinearLayout.LayoutParams(0,-2,1.3f))
            } else {
                addView(duration)
                addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
                addView(speed)
            }
        }
        play = control("▶", Indigo.primary) { toggle() }.apply {
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 20f)
            isEnabled = false
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        slider = SeekBar(this).apply {
            readerTrack(slim = personal)
            if (personal) setPadding(dp(12), 0, dp(12), 0)
            if (personal) contentDescription = "Tempo"
            max = 28
            minimumHeight = dp(48)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, user: Boolean) {
                    if (user) changeSpeed(24 + value * 12)
                }
                override fun onStartTrackingTouch(bar: SeekBar) {}
                override fun onStopTrackingTouch(bar: SeekBar) {}
            })
        }
        val settings = control("⚙", Color.TRANSPARENT) {
            pause()
            adjustReader(this@ReaderActivity, options, { applySettings(it, false) },
                if (capture.available) capture::videoOptions else null,
                tempoOnly = BuildConfig.TEMPO_ONLY) { applySettings(it, true) }
        }.apply {
            contentDescription = "Atur teks"
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 23f)
        }
        val transport = row().apply {
            if (!personal) addView(settings)
            addView(slider, LinearLayout.LayoutParams(0, dp(48), 1f))
            steps = row().apply {
                visibility = View.GONE
                for (step in listOf(-1, 1)) {
                    fill(control(if (step < 0) "↑" else "↓", Color.TRANSPARENT) {
                        pause()
                        prompt.step(step)
                    }.apply {
                        contentDescription = if (step < 0) "Baris sebelumnya" else "Baris berikutnya"
                        setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 22f)
                    })
                }
            }
            fill(steps)
            if (!personal) addView(play, dp(48), dp(48))
        }
        if (personal) {
            settings.text = ""
            settings.background = touch(Indigo.container, Indigo.outline, 24)
            settings.setPadding(dp(12), 0, dp(12), 0)
            settings.setCompoundDrawablesWithIntrinsicBounds(Glyph(dp(24), Mark.SETTINGS, Indigo.primary), null, null, null)
            val playback = if (compact) panel else row()
            if (compact) playback.addView(capture.flip, dp(48), dp(48))
            playback.addView(play, LinearLayout.LayoutParams(dp(48), dp(48)).apply {
                if (compact) marginStart = dp(8)
            })
            playback.addView(speed)
            playback.fill(transport)
            playback.addView(duration)
            val buttons = if (compact) panel else row()
            if (!compact) {
                panel.addView(playback, -1, -2)
                panel.addView(buttons, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
                buttons.addView(capture.flip, dp(48), dp(48))
                buttons.addView(Space(this), LinearLayout.LayoutParams(0, 1, 1f))
            }
            val size = dp(if (compact) 48 else 60)
            buttons.addView(capture.action, size, size)
            if (!compact) buttons.addView(Space(this), LinearLayout.LayoutParams(0, 1, 1f))
            else buttons.addView(Space(this), dp(8), 1)
            buttons.addView(settings, dp(48), dp(48))
        } else if (compact) {
            panel.fill(metrics)
            panel.fill(transport)
        } else {
            panel.addView(metrics)
            panel.addView(transport)
        }
        dock.addView(panel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(if (personal) 12 else 4) })
        root.addView(capture.countdown, -1, -1)
        setContentView(root)
        updatePlay()
    }

    private fun openLibrary(action: String) {
        if (!capture.locked) startActivity(Intent(this, ScriptActivity::class.java).putExtra("action", action))
    }

    override fun onResume() {
        super.onResume()
        val ticket = ++generation
        app.loadOptions { saved ->
            if (ticket != generation) return@loadOptions
            app.library.run(this, {
                val first = !prefs.getBoolean("initialized", false)
                val selected = app.library.repo.startup(if (first) app.welcome else null)
                if (first) prefs.edit().putBoolean("initialized", true).apply()
                selected
            }) { result ->
                if (ticket != generation) return@run
                if (result.isFailure) {
                    Toast.makeText(this, "Skrip gagal dimuat. Buka Skrip untuk mencoba lagi.", Toast.LENGTH_LONG).show()
                } else {
                    val old = reading.key
                    val item = result.getOrNull()
                    reading.load(item, "", prefs.getString("revision", "").orEmpty(),
                        prefs.getInt("offset", 0), prefs.getFloat("fraction", 0f))
                    if (reading.key != old) ended = false
                }
                if (BuildConfig.TEMPO_ONLY) prompt.showTempo(reading.text)
                else prompt.show(reading.text, null)
                guide.visibility = if (reading.text.isEmpty()) View.GONE else View.VISIBLE
                lockNavigation(capture.locked)
                applySettings(saved, false)
                capture.resume()
                loading.visibility = View.GONE
                safe.visibility = View.VISIBLE
                startGrantedPractice()
            }
        }
    }

    private var volumeHeld = false
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (!play.isEnabled || capture.countdown.visibility == View.VISIBLE) return super.onKeyDown(keyCode, event)
        when (keyCode) {
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> if (event.repeatCount == 0) toggle()
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                pause()
                prompt.step(if (keyCode == KeyEvent.KEYCODE_DPAD_UP) -1 else 1)
            }
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN -> {
                if (!options.volume) return super.onKeyDown(keyCode, event)
                volumeHeld = event.repeatCount > 0
                if (volumeHeld && !following) changeSpeed((options.wpm +
                    if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) 12 else -12).coerceIn(24,360))
            }
            else -> return super.onKeyDown(keyCode, event)
        }
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (options.volume && keyCode in listOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN)) {
            if (!volumeHeld && !event.isCanceled && capture.countdown.visibility != View.VISIBLE) toggle()
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
        super.onTopResumedActivityChanged(isTopResumedActivity)
        if (!BuildConfig.TEMPO_ONLY) return
        // Another activity can take the camera long before onPause.
        if (!isTopResumedActivity && capture.locked) pause()
        capture.topResumedChanged(isTopResumedActivity)
    }

    override fun onPause() {
        resumePractice = false
        player?.pause()
        generation++
        pause()
        capture.pause()
        if (reading.text.isNotEmpty()) prefs.edit().putString("revision", reading.key)
            .putFloat("fraction", if (reading.key.isEmpty()) 0f else reading.fraction)
            .putInt("offset", if (reading.key.isEmpty()) 0 else reading.offset).apply()
        super.onPause()
    }

    override fun onDestroy() {
        capture.destroy()
        super.onDestroy()
    }
}
