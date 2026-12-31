package id.surya.smartteleprompter.speech

import id.surya.smartteleprompter.Indigo

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.text.Spannable
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.OverScroller
import android.widget.TextView
import id.surya.smartteleprompter.matching.tokenize

// The reader uses a platform theme and depends on framework TextView layout metrics.
@android.annotation.SuppressLint("AppCompatCustomView")
internal class PromptText(context: Context) : TextView(context) {
    private var accent = ForegroundColorSpan(Indigo.primary)
    private var anchor = 0
    private var offset = 0.0
    private var lastFrame = 0L
    private val tick = Runnable { advance() }
    private val config = ViewConfiguration.get(context)
    private val slop = config.scaledTouchSlop
    private var velocity: VelocityTracker? = null
    private var glide: OverScroller? = null
    private var stoppedGlide = false
    private var lines: ReaderLines? = null
    private var downX = 0f
    private var downY = 0f
    private var startY = 0
    private var tracking = false
    private var dragging = false
    var manualEnabled = false
        set(value) {
            field = value
            if (!value) cancelDrag()
        }
    var onDragStart: () -> Unit = {}
    var onScrub: ((Int) -> Unit)? = null
    var studioInset = 0
        set(value) {
            field = value
            isVerticalFadingEdgeEnabled = value > 0
            setFadingEdgeLength(value)
        }
    var onSelect: (IntRange) -> Unit = {}
    var onReflow: () -> Unit = {}

    init {
        val compact = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        textSize = if (compact) 21f else 26f
        setLines(if (compact) 2 else 3)
        setTextColor(Color.WHITE)
        setLineSpacing(0f, 1.12f)
        val pad = (16 * resources.displayMetrics.density).toInt()
        setPadding(pad, pad / 2, pad, pad / 2)
        gravity = Gravity.TOP or Gravity.START
    }

    fun resize(sp: Int, fullscreen: Boolean = false) {
        val compact = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        textSize = sp.toFloat()
        if (fullscreen) { minLines = 1; maxLines = Int.MAX_VALUE } else setLines(if (compact || sp > 32) 2 else 3)
        lines = null
        schedule()
    }

    private var marker = Indigo.primary
    private var backing: BackgroundColorSpan? = null
    var studio = false
    fun appearance(value: ReaderOptions, fullscreen: Boolean, tempoOnly: Boolean = false) {
        resize(value.size, fullscreen)
        if (studio) {
            includeFontPadding = false
            // Studio spacing is expressed in ems, independent of the font's leading.
            setLineHeight((textSize * value.spacing / 10f).toInt())
        } else setLineSpacing(0f, value.spacing / 10f)
        gravity = Gravity.TOP or listOf(Gravity.START, Gravity.CENTER_HORIZONTAL, Gravity.END)[value.align]
        scaleX = if (value.mirror) -1f else 1f
        val foreground = value.foreground
        val background = value.background
        setTextColor(Color.argb(value.textAlpha, Color.red(foreground), Color.green(foreground), Color.blue(foreground)))
        if (tempoOnly) {
            val shadow = if (foreground == Indigo.ink) Indigo.paper else Indigo.ink
            val density = resources.displayMetrics.density
            setShadowLayer(3f * density, 0f, density, (shadow and 0xffffff) or 0xaa000000.toInt())
        } else if (studio) (text as? Spannable)?.let { script ->
            backing?.let { script.removeSpan(it) }
            backing = null
            val alpha = value.lineAlpha
            if (alpha > 0 && script.isNotEmpty()) {
                val color = Color.argb(alpha, Color.red(background), Color.green(background), Color.blue(background))
                val span = BackgroundColorSpan(color)
                script.setSpan(span, 0, script.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                backing = span
            }
        }
        marker = value.marker
        (text as? Spannable)?.removeSpan(accent)
        accent = ForegroundColorSpan(marker)
        val alpha = if (studio) 0 else if (fullscreen) 255 else value.shadeAlpha
        setBackgroundColor(Color.argb(alpha, Color.red(background), Color.green(background), Color.blue(background)))
    }

    // Tempo starts with negative scrollY. Keep the fade fixed above the guide.
    override fun getTopFadingEdgeStrength() = if (studioInset > 0) 1f else super.getTopFadingEdgeStrength()
    override fun getBottomFadingEdgeStrength() = if (studioInset > 0) 0f else super.getBottomFadingEdgeStrength()

    private val cue = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(canvas: Canvas) {
        val measured = layout
        if (!studio && measured != null && text.isNotEmpty()) {
            val line = measured.getLineForOffset(anchor)
            val top = paddingTop + measured.getLineTop(line).toFloat()
            val bottom = paddingTop + measured.getLineBottom(line).toFloat()
            cue.color = Indigo.cue
            canvas.drawRect(0f, top, width.toFloat(), bottom, cue)
            cue.color = marker
            canvas.drawRect(0f, top, paddingLeft * 0.25f, bottom, cue)
        }
        super.onDraw(canvas)
    }

    private var tempoText: TempoText? = null

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        // Synthetic breaks would push the last characters past Android's text limit.
        tempoText?.let { if (it.display !== it.source) info.text = it.source }
    }

    fun showTempo(script: String) {
        if (tempoText?.source == script) return
        val value = TempoText(script)
        tempoText = value
        show(value.display, null)
    }

    fun show(script: String, range: IntRange?) {
        if (range == null || text !is Spannable || text.length != script.length) {
            lines = null
            setText(script, BufferType.SPANNABLE)
        }
        val words = text as Spannable
        words.removeSpan(accent)
        if (range != null) words.setSpan(accent, range.first, range.last + 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        anchor = range?.first ?: 0
        invalidate()
        if (range == null) {
            offset = 0.0
            scrollTo(0, 0)
        }
        schedule()
    }

    fun readableLines(): ReaderLines? {
        lines?.let { return it }
        val measured = layout ?: return null
        val ranges = if (studio) studioLineRanges(text, measured.lineCount, measured::getLineEnd)
            else tokenize(text.toString()).map { it.range }
        return ReaderLines(ranges) {
            measured.getLineTop(measured.getLineForOffset(it))
        }.also { lines = it }
    }

    private fun select(line: ReaderLines.Line) {
        val map = tempoText
        val word = line.word
        onSelect(if (map == null) word else map.sourceOffset(word.first)..map.sourceOffset(word.last))
        align()
    }

    fun step(delta: Int) {
        if (!manualEnabled || !frozen || dragging) return
        val map = readableLines() ?: return
        map[map.indexOf(anchor) + delta]?.let(::select)
    }

    fun snapToWord() = align()

    // TextView normally scrolls a non-editable view back to its start after layout.
    override fun onPreDraw(): Boolean {
        val y = scrollY
        val result = super.onPreDraw()
        if (studio && y != scrollY) scrollTo(0, y)
        return result
    }

    fun studioPosition(y: Int): Int {
        val measured = layout ?: return tempoText?.sourceOffset(anchor) ?: anchor
        anchor = measured.getLineStart(measured.getLineForVertical(y))
        scrollTo(0, y - studioInset)
        return tempoText?.sourceOffset(anchor) ?: anchor
    }

    fun studioFraction(y: Int): Float {
        val measured = layout ?: return 0f
        val line = measured.getLineForVertical(y)
        val start = measured.getLineTop(line)
        return ((y - start).toFloat() / (measured.getLineBottom(line) - start).coerceAtLeast(1)).coerceIn(0f, 1f)
    }

    fun studioAnchor(character: Int, fraction: Float = 0f): Int {
        anchor = (tempoText?.displayOffset(character) ?: character).coerceIn(0, text.length)
        val measured = layout ?: return scrollY + studioInset
        val line = measured.getLineForOffset(anchor)
        val start = measured.getLineTop(line)
        val y = start + ((measured.getLineBottom(line) - start) * fraction).toInt()
        translationY = 0f
        scrollTo(0, y - studioInset)
        return y
    }

    private fun align() {
        val measured = layout ?: return
        val line = measured.getLineForOffset(anchor)
        val top = measured.getLineTop(line)
        offset = top.toDouble()
        scrollTo(0, top - studioInset)
        Log.d("ReaderMotion", "line=$line y=$scrollY")
    }

    private fun cancelDrag() {
        tracking = false
        stopGlide()
        velocity?.recycle()
        velocity = null
        if (dragging && onScrub == null) align()
        dragging = false
    }

    fun stopGlide() {
        glide?.forceFinished(true)
    }

    override fun computeScroll() {
        val scroller = glide ?: return super.computeScroll()
        if (scroller.computeScrollOffset()) {
            onScrub?.invoke(scroller.currY)
            postInvalidateOnAnimation()
        }
    }

    private fun release(y: Int, end: Int) {
        val tracker = velocity ?: return
        tracker.computeCurrentVelocity(1000, config.scaledMaximumFlingVelocity.toFloat())
        val speed = -tracker.yVelocity.toInt()
        if (kotlin.math.abs(speed) < config.scaledMinimumFlingVelocity) return
        val scroller = glide ?: OverScroller(context).also { glide = it }
        scroller.fling(0, y, 0, speed, 0, 0, 0, end)
        postInvalidateOnAnimation()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!manualEnabled) return super.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_DOWN && onScrub != null) {
            stoppedGlide = glide?.isFinished == false
            cancelDrag()
            velocity = VelocityTracker.obtain()
        }
        velocity?.addMovement(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                tracking = true
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> cancelDrag()
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                if (!tracking) return true
                val dy = event.y - downY
                if (!dragging && verticalDrag(event.x - downX, dy, slop)) {
                    if ((readableLines()?.size ?: 0) < 2) {
                        cancelDrag()
                        return true
                    }
                    startY = scrollY + studioInset
                    dragging = true
                    onDragStart()
                }
                if (dragging) {
                    val map = readableLines() ?: return true
                    val y = (startY - dy).toInt().coerceIn(0, map.lastTop)
                    val scrub = onScrub
                    if (scrub != null) scrub(y) else scrollTo(0, y)
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        dragging = false
                        if (scrub != null) release(y, map.lastTop) else map.nearest(y)?.let(::select)
                    }
                } else if (event.actionMasked == MotionEvent.ACTION_UP && isClickable && !stoppedGlide) {
                    performClick()
                }
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    tracking = false
                    velocity?.recycle()
                    velocity = null
                }
            }
        }
        return true
    }

    override fun performClick() = super.performClick()

    private var frozen = false
    fun freeze(value: Boolean) {
        if (frozen == value) return
        frozen = value
        if (value) removeCallbacks(tick) else schedule()
    }

    private fun schedule() {
        if (frozen) return
        removeCallbacks(tick)
        lastFrame = System.nanoTime()
        postOnAnimation(tick)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (!changed) return
        if (studio && lines != null && width == studioWidth) return
        studioWidth = width
        lines = null
        cancelDrag()
        if (frozen) {
            align()
            onReflow()
        } else schedule()
    }

    private var studioWidth = 0

    private fun advance() {
        val lines = layout ?: return
        val line = lines.getLineForOffset(anchor)
        val target = lines.getLineTop(line)
        val now = System.nanoTime()
        offset = if (ValueAnimator.areAnimatorsEnabled()) {
            scrollStep(offset, target, lineHeight.toDouble(), (now - lastFrame) / 1e9)
        } else target.toDouble()
        lastFrame = now
        scrollTo(0, offset.toInt())
        if (offset != target.toDouble()) postOnAnimation(tick)
        else Log.d("ReaderMotion", "line=$line y=$scrollY")
    }

    override fun onDetachedFromWindow() {
        cancelDrag()
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }
}
