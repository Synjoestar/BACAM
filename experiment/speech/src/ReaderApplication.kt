package id.surya.smartteleprompter.speech

import id.surya.smartteleprompter.Indigo

import java.lang.ref.WeakReference
import id.surya.smartteleprompter.audio.VoiceActivity
import id.surya.smartteleprompter.R
import android.app.Application
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import id.surya.smartteleprompter.ReaderHost

abstract class ReaderApplication : Application(), ReaderHost {
    abstract val demo: Boolean
    open var script = "Today we study water. Today we study energy. In 2026, we'll present our results."
    open fun replayClip() {}
    internal open fun bindLibrary(activity: ComponentActivity, command: Button, use: (String?) -> Unit) {}
    private val sample by lazy { script }
    private val main = Handler(Looper.getMainLooper())
    private var current: Following? = null
    private var position: IntRange? = null
    private var display = WeakReference<PromptText>(null)

    private var options = ReaderOptions()
    internal val readerMode get() = options.mode
    internal open fun modeChanged(mode: ReaderMode) {}
    private val timed get() = !readerMode.matchesScript
    internal var takeLanguage: ReaderMode? = null
        private set
    private var gate: VoiceActivity? = null
    internal open fun loadOptions(apply: (ReaderOptions) -> Unit) {}
    internal open fun saveOptions(options: ReaderOptions) {}
    private var voiceUnavailable = false
    private var stateLabel = WeakReference<TextView>(null)
    private var active: SpeechStream? = null
    internal val voicedTime get() = gate?.elapsedMs ?: 0L
    private var pendingMatch: SpeechEvent? = null

    // A frame can run late even after the main thread accepted a fresh match.
    internal fun takeMatchedWord(): IntRange? {
        val event = pendingMatch ?: return null
        pendingMatch = null
        return position?.takeIf { active?.isCurrent(event) == true }
    }
    internal val matchingFailed get() = voiceUnavailable
    internal val matched get() = position != null
    internal var searching = false
        private set

    internal fun configureStudio(text: String, value: ReaderOptions) {
        script = text
        val changed = options.mode != value.mode
        options = value
        gate?.sensitivity = value.sensitivity
        if (changed) notifyMode()
    }

    private fun notifyMode() {
        if (active != null && readerMode.matchesScript && takeLanguage == null) {
            takeLanguage = readerMode
            current?.language(script, readerMode == ReaderMode.INDONESIAN)
        }
        modeChanged(readerMode)
    }

    internal fun followStudio(offset: Int?) {
        active?.pause()
        pendingMatch = null
        searching = false
        position = null
        if (offset != null) {
            current?.seek(offset)
            active?.resume()
        }
    }

    internal fun endStudioTake() {
        takeLanguage = null
        pendingMatch = null
        current = null
        active = null
        position = null
        gate = null
    }
    internal fun beginReading(take: String, stream: SpeechStream? = null, activity: VoiceActivity? = null): Following {
        takeLanguage = readerMode.takeIf { it.matchesScript }
        gate = activity
        activity?.sensitivity = options.sensitivity
        if (timed) stream?.pause()
        active = stream
        voiceUnavailable = false
        val reader = Following(script, take, readerMode == ReaderMode.INDONESIAN)
        current = reader
        pendingMatch = null
        searching = false
        position = null
        display.get()?.freeze(false)
        display.get()?.show(script, null)
        return reader
    }

    internal fun unavailable() {
        if (!demo) {
            val stream = active ?: return
            voiceUnavailable = true
            if (timed || stream.paused) return
            stateLabel.get()?.setText(R.string.reader_unavailable)
        }
        val message = if (demo) "Contoh suara tidak tersedia." else "Teks berhenti mengikuti suara."
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    internal fun advance(reader: Following, event: SpeechEvent) {
        val range = reader.accept(event)
        main.post {
            if (current === reader && active?.isCurrent(event) != false) {
                if (event.text.isNotBlank()) searching = range == null
                if (range == null) {
                    if (!demo && event.text.isNotBlank()) stateLabel.get()?.setText(R.string.reader_matching)
                    return@post
                }
                if (!demo) stateLabel.get()?.setText(R.string.reader_following)
                position = range
                pendingMatch = event
                display.get()?.show(script, range)
            }
        }
    }

    override fun attachReader(activity: ComponentActivity, stage: FrameLayout): (Boolean) -> Unit {
        var modeChosen = false
        val prompt = PromptText(activity)
        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
        }
        val command = Button(activity, null, android.R.attr.borderlessButtonStyle).apply {
            isAllCaps = false
            text = if (demo) "Ulangi simulasi" else "Naskah"
            setTextColor(Indigo.primary)
            if (demo) setOnClickListener { replayClip() }
        }
        if (!demo) {
            val original = sample
            bindLibrary(activity, command) { body ->
                if (active == null) {
                    script = body ?: original
                    current = null
                    position = null
                    prompt.show(script, null)
                }
            }
        }
        val label = TextView(activity).apply {
            setBackgroundColor(Indigo.overlay)
            textSize = 14f
            setTextColor(Color.WHITE)
            val inset = (16 * resources.displayMetrics.density).toInt()
            setPadding(inset, 0, inset, 0)
            visibility = if (demo) View.GONE else View.VISIBLE
        }
        fun now() = if (options.mode == ReaderMode.VOICE) gate?.elapsedMs ?: 0L else SystemClock.uptimeMillis()
        val adjust = Button(activity, null, android.R.attr.borderlessButtonStyle).apply { setText(R.string.reader_adjust) }
        var clock: Tempo? = null
        var paused = false
        var running = false
        val tick = object : Runnable {
            override fun run() {
                val timer = clock ?: return
                if (paused || !running || !timed) return
                val range = timer.at(now())
                if (range != null && range != position) {
                    position = range
                    prompt.show(script, range)
                }
                if (timer.finished) label.setText(R.string.reader_end)
                else {
                    val map = prompt.readableLines()
                    val state = when {
                        options.mode == ReaderMode.TEMPO -> "Tempo ${options.wpm}"
                        gate?.speaking == true -> "Suara terdeteksi"
                        else -> "Menunggu suara"
                    }
                    val status = if (map == null || range == null) state else
                        "$state · Baris ${map.indexOf(range.first) + 1} dari ${map.size}"
                    if (label.text != status) label.text = status
                    prompt.postDelayed(this, 60)
                }
            }
        }
        val pause = Button(activity, null, android.R.attr.borderlessButtonStyle)
        val mode = Button(activity, null, android.R.attr.borderlessButtonStyle)
        fun lineButton(symbol: String, description: Int, step: Int) =
            Button(activity, null, android.R.attr.borderlessButtonStyle).apply {
                text = symbol
                textSize = 22f
                contentDescription = activity.getString(description)
                setOnClickListener { prompt.step(step) }
            }
        val previous = lineButton("↑", R.string.reader_previous, -1)
        val next = lineButton("↓", R.string.reader_next, 1)
        fun controls() {
            val lines = if (paused) prompt.readableLines() else null
            val index = lines?.indexOf(position?.first ?: 0) ?: 0
            val count = lines?.size ?: 0
            mode.visibility = if (demo || paused) View.GONE else View.VISIBLE
            previous.visibility = if (count > 1) View.VISIBLE else View.GONE
            next.visibility = previous.visibility
            previous.isEnabled = index > 0
            next.isEnabled = index < count - 1
            previous.alpha = if (previous.isEnabled) 1f else 0.4f
            next.alpha = if (next.isEnabled) 1f else 0.4f
            mode.text = options.mode.title
            adjust.visibility = if (demo || running) View.GONE else View.VISIBLE
            pause.text = if (paused) "Lanjutkan teks" else "Jeda teks"
            label.text = when {
                paused && count > 0 -> activity.getString(R.string.reader_line, index + 1, count)
                paused -> "Teks dijeda"
                options.mode == ReaderMode.VOICE -> "Gulir saat bicara · ${options.wpm} kata/menit"
                options.mode == ReaderMode.TEMPO -> "Tempo ${options.wpm} kata/menit"
                running && voiceUnavailable -> activity.getString(R.string.reader_unavailable)
                running -> activity.getString(R.string.reader_voice_drag)
                else -> options.mode.title
            }
        }
        fun startTempo() {
            active?.pause()
            prompt.removeCallbacks(tick)
            clock = Tempo(script, options.wpm).also { it.start(now(), position?.first ?: 0) }
            tick.run()
        }
        fun applyOptions(value: ReaderOptions) {
            val previous = readerMode
            options = value
            if (previous != readerMode) notifyMode()
            prompt.appearance(value, false)
            controls()
        }
        adjust.setOnClickListener {
            adjustReader(activity, options) { value ->
                if (running) return@adjustReader
                modeChosen = true
                applyOptions(value)
                saveOptions(value)
            }
        }
        mode.setOnClickListener {
            chooseMode(activity, options.mode, if (running) takeLanguage else null) { selected ->
                modeChosen = true
                applyOptions(options.copy(mode = selected))
                saveOptions(options)
                if (running) {
                    if (timed) startTempo() else {
                        prompt.removeCallbacks(tick)
                        clock = null
                        current?.seek(position?.first ?: 0)
                        active?.resume()
                    }
                }
            }
        }
        fun setPaused(value: Boolean) {
            if (!running || paused == value) return
            paused = value
            mode.isEnabled = !paused
            prompt.freeze(paused)
            if (paused) active?.pause()
            controls()
            if (timed) {
                if (paused) {
                    prompt.removeCallbacks(tick)
                    clock?.pause(now())
                } else {
                    clock?.resume(now())
                    tick.run()
                }
            } else if (!paused) active?.resume()
        }
        pause.setOnClickListener { setPaused(!paused) }
        prompt.onDragStart = { setPaused(true) }
        prompt.onSelect = { word ->
            if (running && paused) {
                position = word
                current?.seek(word.first)
                clock?.seekPaused(now(), word.first)
                prompt.show(script, word)
                controls()
            }
        }
        prompt.onReflow = { if (paused) controls() }
        val actions = LinearLayout(activity).apply {
            setBackgroundColor(Indigo.overlay)
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            for (button in listOf(mode, previous, next, pause, adjust, command)) {
                button.isAllCaps = false
                button.minWidth = 0
                button.minimumHeight = (48 * resources.displayMetrics.density).toInt()
                button.setPadding(12, 0, 12, 0)
                button.setTextColor(Indigo.primary)
                val width = if (button == previous || button == next)
                    (52 * resources.displayMetrics.density).toInt() else -2
                if (width > 0 || demo) addView(button, width, -2)
                else addView(button, LinearLayout.LayoutParams(0, -2, if (button === mode) 1.45f else 1f))
            }
        }
        pause.visibility = View.GONE
        controls()
        if (!demo) prompt.appearance(options, false)
        if (!demo && !modeChosen) loadOptions { saved ->
            // A late read must never switch a running take or override a tap.
            if (!modeChosen && active == null && !activity.isDestroyed && !activity.isFinishing) {
                applyOptions(saved)
            }
        }
        panel.addView(prompt, -1, -2)
        panel.addView(label, -1, -2)
        panel.addView(actions, -1, -2)
        stage.addView(panel, -1, -2)
        prompt.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                display = WeakReference(prompt)
                stateLabel = WeakReference(label)
                prompt.show(script, position)
            }
            override fun onViewDetachedFromWindow(v: View) {
                prompt.removeCallbacks(tick)
                if (display.get() === prompt) {
                    display.clear()
                    stateLabel.clear()
                }
            }
        })
        return { recording ->
            val started = recording && active != null && !demo
            if (started != running) {
                running = started
                prompt.manualEnabled = running
                paused = false
                prompt.freeze(false)
                controls()
                if (running && timed) startTempo()
                if (!running) {
                    prompt.removeCallbacks(tick)
                    clock = null
                    active = null
                    gate = null
                    current = null
                    position = null
                    prompt.show(script, null)
                }
            }
            pause.visibility = if (running) View.VISIBLE else View.GONE
            adjust.isEnabled = !recording
            mode.isEnabled = !paused && (!recording || running)
            command.visibility = if (recording) View.GONE else View.VISIBLE
            panel.visibility = if (demo && recording) View.GONE else View.VISIBLE
        }
    }
}
