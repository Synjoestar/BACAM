package id.surya.smartteleprompter.speech

import android.app.AlertDialog
import id.surya.smartteleprompter.R
import id.surya.smartteleprompter.Indigo
import id.surya.smartteleprompter.shape
import id.surya.smartteleprompter.dp
import android.content.Context
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import android.view.Gravity
import android.view.MotionEvent
import android.content.res.ColorStateList
import android.graphics.drawable.*
import com.google.android.material.materialswitch.MaterialSwitch

internal fun AlertDialog.styleActions(tonal: Boolean = false) {
    getButton(AlertDialog.BUTTON_NEGATIVE).apply {
        isAllCaps = false
        setTextColor(Indigo.text)
    }
    getButton(AlertDialog.BUTTON_POSITIVE).apply {
        isAllCaps = false
        setTextColor(if (tonal) Indigo.text else Indigo.background)
        background = RippleDrawable(ColorStateList.valueOf(0x33ffffff),
            InsetDrawable(context.shape(if (tonal) Indigo.container else Indigo.primary, radius = 24),
                0, context.dp(3), 0, context.dp(3)), null)
        setPadding(context.dp(18), 0, context.dp(18), 0)
    }
}

private fun Context.swatch(color: Int): Drawable {
    fun circle(fill: Int, border: Int?, size: Int) = shape(fill, border, size / 2)
    fun layers(active: Boolean) = LayerDrawable(arrayOf(
        circle(0, if (active) Indigo.primary else null, 42),
        circle(color, Indigo.outline, 34)
    )).apply {
        paddingMode = LayerDrawable.PADDING_MODE_STACK
        for (i in 0..1) {
            val side = dp(if (i == 0) 42 else 34)
            setLayerSize(i, side, side)
            setLayerGravity(i, Gravity.CENTER)
        }
    }
    return StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_checked), layers(true))
        addState(intArrayOf(), layers(false))
    }
}

internal fun SeekBar.readerTrack(slim: Boolean = false) {
    val accent = Indigo.primary
    val track = Indigo.outline
    val filled = ClipDrawable(context.shape(accent, radius = 6), Gravity.START, ClipDrawable.HORIZONTAL)
    progressDrawable = LayerDrawable(arrayOf(context.shape(track, radius = 6), filled)).apply {
        setId(0, android.R.id.background)
        setId(1, android.R.id.progress)
        repeat(2) {
            setLayerHeight(it, context.dp(if (slim) 5 else 12))
            setLayerGravity(it, Gravity.CENTER_VERTICAL or Gravity.FILL_HORIZONTAL)
        }
    }
    thumb = if (slim) context.shape(accent, radius = 9).apply { setSize(context.dp(18), context.dp(18)) }
        else context.shape(accent, radius = 3).apply { setSize(context.dp(5), context.dp(32)) }
    thumbOffset = context.dp(if (slim) 9 else 2)
    minimumHeight = context.dp(48)
}

internal fun chooseMode(context: Context, current: ReaderMode, language: ReaderMode?, recording: Boolean = false, select: (ReaderMode) -> Unit) {
    val modes = listOf(ReaderMode.TEMPO, ReaderMode.VOICE, ReaderMode.INDONESIAN, ReaderMode.SCRIPT)
    val builder = AlertDialog.Builder(context).setTitle("Mode baca")
    val group = android.widget.RadioGroup(builder.context)
    val dialog = builder.setView(ScrollView(builder.context).apply { addView(group) })
        .setNegativeButton("Batal", null).create()
    val pad = (16 * context.resources.displayMetrics.density).toInt()
    for (mode in modes) {
        val available = mode.availableFor(language) && (!recording || mode.supportsRecording)
        val detail = when {
            !mode.supportsRecording && recording -> "Tersedia saat latihan."
            available -> mode.description
            else -> "Ganti bahasa setelah rekaman selesai."
        }
        val button = android.widget.RadioButton(builder.context).apply {
            id = View.generateViewId()
            text = mode.title
            minimumHeight = pad * 3
            textSize = 17f
            isChecked = mode == current
            isEnabled = available
            setOnClickListener {
                dialog.dismiss()
                if (mode != current) select(mode)
            }
        }
        group.addView(button, -1, -2)
        group.addView(TextView(builder.context).apply {
            text = detail
            setPadding(pad * 2, 0, pad, pad)
            button.contentDescription = mode.title + ". " + detail
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            if (available) setOnClickListener { button.performClick() }
        })
    }
    group.setPadding(pad, pad, pad, 0)
    dialog.show()
}

// The custom header inherits the framework AlertDialog button theme.
@android.annotation.SuppressLint("AppCompatCustomView")
internal fun adjustReader(
    context: Context,
    initial: ReaderOptions,
    render: ((ReaderOptions) -> Unit)? = null,
    video: (() -> Unit)? = null,
    tempoOnly: Boolean = false,
    save: (ReaderOptions) -> Unit
) {
    val builder = AlertDialog.Builder(context)
    if (render == null) builder.setTitle("Atur teks")
    val pad = context.dp(if (render == null) 20 else 16)
    val list = LinearLayout(builder.context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(pad, if (render == null) pad else 0, pad, 0)
    }
    var options = initial
    val preview = TextView(builder.context).apply {
        setText(R.string.reader_preview)
        textSize = initial.size.toFloat()
        setPadding(0, 0, 0, pad)
    }
    if (render == null) list.addView(preview)
    fun slider(name: String, limit: Int, start: Int, change: (Int) -> String): SeekBar {
        val label = TextView(builder.context).apply {
            text = name
            textSize = 15f
            setTextColor(Indigo.text)
            setPadding(0, context.dp(4), 0, context.dp(4))
        }
        val reading = TextView(builder.context).apply {
            textSize = 14f
            gravity = android.view.Gravity.CENTER
            minimumWidth = context.dp(60)
            setPadding(context.dp(8), context.dp(4), context.dp(8), context.dp(4))
            background = context.shape(Indigo.container, radius = 14)
            fontFeatureSettings = "tnum"
            setTextColor(Indigo.text)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val bar = SeekBar(builder.context).apply {
            if (render != null) readerTrack(slim = tempoOnly)
            max = limit
            progress = start
            minimumHeight = (48 * resources.displayMetrics.density).toInt()
            fun update(value: Int) {
                reading.text = change(value)
                contentDescription = context.getString(R.string.reader_value, name, reading.text)
                if (render == null) label.text = contentDescription
            }
            update(start)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, user: Boolean) {
                    update(value)
                    if (user) render?.invoke(options)
                }
                override fun onStartTrackingTouch(bar: SeekBar) {}
                override fun onStopTrackingTouch(bar: SeekBar) {}
            })
        }
        val inline = tempoOnly && context.resources.configuration.run { screenWidthDp >= 360 && fontScale <= 1.1f }
        if (!inline) list.addView(label)
        if (render == null) list.addView(bar, -1, bar.minimumHeight)
        else {
            list.addView(LinearLayout(builder.context).apply {
                if (inline) addView(label, context.dp(136), -2)
                gravity = android.view.Gravity.CENTER_VERTICAL
                addView(bar, LinearLayout.LayoutParams(0, bar.minimumHeight, 1f))
                addView(reading)
            }, -1, -2)
            list.addView(View(builder.context).apply { setBackgroundColor(Indigo.container) }, -1, 1)
        }
        return bar
    }
    val font = slider("Ukuran teks", 80, initial.size - 16) {
        options = options.copy(size = it + 16)
        preview.textSize = options.size.toFloat()
        "${options.size} sp"
    }
    if (render == null) slider("Kecepatan", 28, initial.wpm / 12 - 2) {
        options = options.copy(wpm = 24 + 12 * it)
        "${options.wpm} kata/menit"
    }
    val spacing = slider("Tinggi baris", 10, initial.spacing - 10) {
        options = options.copy(spacing = it + 10)
        preview.setLineSpacing(0f, options.spacing / 10f)
        (options.spacing / 10f).toString().replace('.', ',') + "×"
    }
    val transparency = slider("Transparansi latar", 100, 100 - initial.opacity) {
        options = options.copy(opacity = 100 - it)
        "$it%"
    }
    if (render != null) {
        list.addView(android.widget.Button(builder.context, null, android.R.attr.borderlessButtonStyle).apply {
            setText(R.string.reader_defaults)
            fontFeatureSettings = "tnum"
            setTextColor(Indigo.text)
            background = RippleDrawable(ColorStateList.valueOf(0x33ffffff),
                InsetDrawable(context.shape(Indigo.container, radius = 20), 0, context.dp(5), 0, context.dp(5)), null)
            setPadding(context.dp(14), 0, context.dp(14), 0)
            isAllCaps = false
            minHeight = context.dp(48)
            setOnClickListener {
                font.progress = 40 - 16
                spacing.progress = 0
                transparency.progress = 50
                render(options)
            }
        }, -2, -2)
        if (!tempoOnly) list.addView(TextView(builder.context).apply { setText(R.string.reader_line_backing) })
    }
    fun choices(title: String, names: List<String>, selected: Int, applyValue: (Int) -> Unit) {
        list.addView(TextView(builder.context).apply {
            text = title
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, context.dp(14), 0, context.dp(8))
        })
        val horizontal = context.resources.configuration.run { screenWidthDp >= 340 && fontScale <= 1.2f }
        val group = android.widget.RadioGroup(builder.context).apply {
            orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            if (render != null) {
                background = context.shape(Indigo.elevated, Indigo.outline, 14)
                clipToOutline = true
                val edge = context.dp(1)
                setPadding(edge, edge, edge, edge)
                dividerDrawable = context.shape(Indigo.divider).apply { setSize(edge, edge) }
                showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
                dividerPadding = context.dp(10)
            }
        }
        names.forEachIndexed { index, name ->
            group.addView(android.widget.RadioButton(builder.context).apply {
                id = View.generateViewId()
                text = if (horizontal && title.startsWith("Hitung")) name.replace(" detik", " dtk") else name
                contentDescription = name
                if (horizontal || render != null) {
                    textSize = 14f
                    setPadding(0, 0, 0, 0)
                    if (horizontal) layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                    if (render != null) {
                        buttonDrawable = null
                        gravity = Gravity.CENTER
                        val fill = android.graphics.drawable.StateListDrawable().apply {
                            addState(intArrayOf(android.R.attr.state_checked), Indigo.primary.toDrawable())
                            addState(intArrayOf(), 0.toDrawable())
                        }
                        background = android.graphics.drawable.RippleDrawable(
                            ColorStateList.valueOf(0x33e2e8f0), fill, Indigo.ink.toDrawable())
                        setTextColor(ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                            intArrayOf(Indigo.background, Indigo.secondary)))
                    }
                }
                minimumHeight = (48 * resources.displayMetrics.density).toInt()
                isChecked = index == selected
                setOnClickListener { applyValue(index); render?.invoke(options) }
            })
        }
        list.addView(group)
    }

    val warning = TextView(builder.context).apply {
        setText(R.string.reader_contrast)
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    lateinit var dialog: AlertDialog
    fun showColors() {
        warning.visibility = if (options.lowContrast) View.VISIBLE else View.GONE
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).apply {
            isEnabled = !options.lowContrast
            alpha = if (isEnabled) 1f else 0.5f
        }
        preview.setTextColor(options.foreground)
        preview.setBackgroundColor(options.background)
    }
    fun swatches(title: String, names: List<String>, colors: List<Int>, selected: Int, choose: (Int) -> Unit): android.widget.RadioGroup {
        val label = TextView(builder.context).apply { textSize = 16f }
        list.addView(label)
        val group = android.widget.RadioGroup(builder.context).apply { orientation = LinearLayout.HORIZONTAL }
        colors.forEachIndexed { index, color ->
            group.addView(android.widget.RadioButton(builder.context).apply {
                id = View.generateViewId()
                contentDescription = "$title ${names[index]}"
                buttonDrawable = null
                background = context.swatch(color)
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, 0)
                text = "✓"
                textSize = 18f
                setTextColor(ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(if (color == Indigo.ink || color == Indigo.surface) Indigo.paper else Indigo.ink, 0)))
                isChecked = index == selected
                setOnCheckedChangeListener { _, checked ->
                    if (checked) {
                        label.text = context.getString(R.string.reader_value, title, names[index])
                        choose(index)
                        showColors()
                        render?.invoke(options)
                    }
                }
            }, LinearLayout.LayoutParams(0, context.dp(48), 1f))
        }
        label.text = context.getString(R.string.reader_value, title, names[selected])
        list.addView(group)
        return group
    }
    val switches = android.view.ContextThemeWrapper(context, com.google.android.material.R.style.Theme_Material3_Dark)
    fun toggle(title: String, checked: Boolean, change: (Boolean) -> Unit) {
        list.addView(MaterialSwitch(switches).apply {
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            trackTintList = ColorStateList(states, intArrayOf(Indigo.primary, Indigo.container))
            thumbTintList = ColorStateList(states, intArrayOf(Indigo.background, Indigo.secondary))
            switchPadding = context.dp(12)
            setTextColor(Indigo.text)
            textSize = 16f
            text = title
            isChecked = checked
            minimumHeight = context.dp(48)
            setOnCheckedChangeListener { _, value -> change(value); render?.invoke(options) }
        }, -1, -2)
    }
    choices("Perataan", listOf("Kiri", "Tengah", "Kanan"), initial.align) { options = options.copy(align = it) }
    toggle("Cerminkan teks", initial.mirror) { options = options.copy(mirror = it) }
    toggle("Redupkan teks", initial.dim) { options = options.copy(dim = it) }
    val times = listOf(0, 3, 5, 10)
    choices("Hitung mundur rekaman", listOf("Mati", "3 detik", "5 detik", "10 detik"), times.indexOf(initial.countdown)) {
        options = options.copy(countdown = times[it])
    }
    if (video != null) list.addView(LinearLayout(builder.context).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = RippleDrawable(ColorStateList.valueOf(0x33ffffff), context.shape(Indigo.elevated), null)
        setPadding(context.dp(14), context.dp(12), context.dp(14), context.dp(12))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply { setText(R.string.reader_video_title); textSize = 16f; setTextColor(Indigo.text) })
            addView(TextView(context).apply { setText(R.string.reader_video_detail); setTextColor(Indigo.secondary) })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(TextView(context).apply {
            text = "›"
            textSize = 24f
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
        isFocusable = true
        setOnClickListener { video() }
    }, -1, -2)
    toggle("Tombol volume untuk gulir dan tempo", initial.volume) { options = options.copy(volume = it) }
    list.addView(TextView(builder.context).apply {
        text = "Tekan untuk mulai atau jeda. Tahan untuk mengubah tempo."
        setPadding(0, 0, 0, context.dp(16))
    })
    val ink = swatches("Warna teks", listOf("Putih", "Kuning", "Hitam"), textColors, initial.colors.first) {
        options = options.copy(palette = readerColors.indexOf(it to options.colors.second))
    }
    val paper = swatches("Warna latar", listOf("Hitam", "Putih", "Biru gelap"), backgroundColors, initial.colors.second) {
        options = options.copy(palette = readerColors.indexOf(options.colors.first to it))
    }
    list.addView(warning)
    list.addView(android.widget.Button(builder.context, null, android.R.attr.borderlessButtonStyle).apply {
        setText(R.string.reader_reset_colors)
        setTextColor(Indigo.secondary)
        background = RippleDrawable(ColorStateList.valueOf(0x33ffffff),
            context.shape(Indigo.container), null)
        setPadding(context.dp(16), 0, context.dp(16), 0)
        isAllCaps = false
        minHeight = context.dp(48)
        setOnClickListener {
            ink.check(ink.getChildAt(0).id)
            paper.check(paper.getChildAt(0).id)
        }
    })
    if (!tempoOnly) {
        slider("Sensitivitas suara", 2, initial.sensitivity - 1) {
            options = options.copy(sensitivity = it + 1)
            listOf("Rendah", "Sedang", "Tinggi")[it]
        }
        list.addView(TextView(builder.context).apply {
            setText(R.string.reader_help)
        })
    }
    var committed = false
    val content = LinearLayout(builder.context).apply { orientation = LinearLayout.VERTICAL }
    if (render != null) {
        val config = context.resources.configuration
        val normal = if (config.screenHeightDp < 480 || config.fontScale >= 1.4f) 0.90f else 0.60f
        val full = 0.96f
        val windowHeight = context.resources.displayMetrics.heightPixels
        var expanded = false
        fun resize(large: Boolean, header: View) {
            expanded = large
            header.contentDescription = if (large) "Pengaturan. Perkecil panel" else "Pengaturan. Perbesar panel"
            val desired = (windowHeight * if (large) full else normal).toInt()
            val root = (context as? android.app.Activity)?.window?.decorView
            val bars = root?.let { ViewCompat.getRootWindowInsets(it) }
                ?.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val height = if (root != null && bars != null && root.height > 0) {
                minOf(desired, root.height - bars.top - bars.bottom - context.dp(8))
            } else desired
            dialog.window?.setLayout(-1, height)
        }
        val header = object : android.widget.Button(builder.context, null, android.R.attr.borderlessButtonStyle) {
            private var startY = 0f
            override fun performClick() = super.performClick()
            override fun onTouchEvent(event: MotionEvent): Boolean {
                if (event.actionMasked == MotionEvent.ACTION_DOWN) startY = event.rawY
                if (event.actionMasked == MotionEvent.ACTION_UP && kotlin.math.abs(event.rawY - startY) > context.dp(28)) {
                    isPressed = false
                    resize(event.rawY < startY, this)
                    return true
                }
                return super.onTouchEvent(event)
            }
        }.apply {
            setText(R.string.reader_sheet)
            isAllCaps = false
            textSize = 22f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = android.view.Gravity.CENTER_VERTICAL or android.view.Gravity.START
            setPadding(pad, context.dp(14), pad, context.dp(6))
            setCompoundDrawablesWithIntrinsicBounds(null, context.shape(Indigo.secondary, radius = 3).apply {
                setSize(context.dp(34), context.dp(4))
            }, null, null)
            compoundDrawablePadding = context.dp(12)
            minimumHeight = context.dp(68)
        }
        header.setOnClickListener { resize(!expanded, header) }
        content.addView(header, -1, -2)
        content.addView(View(context).apply { setBackgroundColor(Indigo.container) }, -1, context.dp(1))
        content.post {
            resize(false, header)
            dialog.setOnKeyListener { _, code, event ->
                if (code != android.view.KeyEvent.KEYCODE_BACK || !expanded) false else {
                    if (event.action == android.view.KeyEvent.ACTION_UP && !event.isCanceled) resize(false, header)
                    true
                }
            }
        }
    }
    content.addView(ScrollView(builder.context).apply { addView(list) }, LinearLayout.LayoutParams(-1, 0, 1f))
    if (render != null) content.addView(View(context).apply { setBackgroundColor(Indigo.container) }, -1, context.dp(1))
    dialog = builder.setView(content)
        .setNegativeButton("Batal", null)
        .setPositiveButton("Simpan") { _, _ -> committed = true; save(options) }
        .show()
    if (render != null) dialog.styleActions()
    showColors()
    if (render != null) {
        dialog.setOnDismissListener { if (!committed) render(initial) }
        dialog.window?.apply {
            setGravity(android.view.Gravity.BOTTOM)
            val radius = context.dp(28).toFloat()
            setBackgroundDrawable(context.shape(Indigo.surface).apply {
                cornerRadii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
            })
            setDimAmount(if (tempoOnly) 0f else 0.22f)
        }
    }
}
