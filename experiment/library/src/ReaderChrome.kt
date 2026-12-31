package id.surya.smartteleprompter.data

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.FrameLayout
import id.surya.smartteleprompter.dp
import id.surya.smartteleprompter.Indigo
import kotlin.math.min

// Mask only the script. Keep the preview and guide out of the alpha layer.
internal class ScriptWindow(context: Context) : FrameLayout(context) {
    private val mask = Paint().apply { blendMode = BlendMode.DST_IN }
    private var start = 0
    private var end = 0

    fun bounds(top: Int, bottom: Int) {
        if (start == top && end == bottom) return
        start = top
        end = bottom
        val span = (end - start).coerceAtLeast(1).toFloat()
        val fade = min(context.dp(24) / span, 0.25f)
        mask.shader = LinearGradient(0f, start.toFloat(), 0f, start + span,
            intArrayOf(0, Color.BLACK, Color.BLACK, 0),
            floatArrayOf(0f, fade, 1f - min(2 * fade, 0.32f), 1f), Shader.TileMode.CLAMP)
        invalidate()
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (end <= start) return
        val layer = canvas.saveLayer(0f, start.toFloat(), width.toFloat(), end.toFloat(), null)
        canvas.clipRect(0, start, width, end)
        super.dispatchDraw(canvas)
        canvas.drawPaint(mask)
        canvas.restoreToCount(layer)
    }
}

internal fun FrameLayout.scrim(top: Boolean) = View(context).also {
    val colors = intArrayOf(0xe60d0f14.toInt(), 0xb80d0f14.toInt(), 0x640d0f14, 0x000d0f14)
    it.background = GradientDrawable(if (top) GradientDrawable.Orientation.TOP_BOTTOM
        else GradientDrawable.Orientation.BOTTOM_TOP, colors)
    addView(it, FrameLayout.LayoutParams(-1, 0, if (top) android.view.Gravity.TOP else android.view.Gravity.BOTTOM))
}

internal class Shutter : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var progress = 0f
    private var animation: ValueAnimator? = null
    var recording = false
        set(value) {
            if (field == value) return
            field = value
            animation?.cancel()
            animation = ValueAnimator.ofFloat(progress, if (value) 1f else 0f).apply {
                duration = 160
                addUpdateListener { progress = it.animatedValue as Float; invalidateSelf() }
                start()
            }
        }

    override fun draw(canvas: Canvas) {
        val r = min(bounds.width(), bounds.height()) / 2f
        val x = bounds.exactCenterX()
        val y = bounds.exactCenterY()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = r / 15f
        paint.color = Indigo.primary
        canvas.drawCircle(x, y, r - paint.strokeWidth / 2, paint)
        paint.style = Paint.Style.FILL
        paint.color = Indigo.recording
        val half = r * (.8f - .4f * progress)
        val corner = r * (.8f - .68f * progress)
        canvas.drawRoundRect(x-half, y-half, x+half, y+half, corner, corner, paint)
    }
    override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter; invalidateSelf() }
    @Deprecated("Deprecated in Android")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
