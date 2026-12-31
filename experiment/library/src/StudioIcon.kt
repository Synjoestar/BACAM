package id.surya.smartteleprompter.data

import android.graphics.*
import android.graphics.drawable.Drawable
import androidx.core.graphics.withSave
import id.surya.smartteleprompter.Indigo
import id.surya.smartteleprompter.speech.ReaderMode

internal enum class Mark(data: String) {
    CAMERA("M4 5H14Q16 5 16 7V17Q16 19 14 19H4Q2 19 2 17V7Q2 5 4 5Z M17 10L22 6V18L17 14Z"),
    STOP("M4 4H20V20H4Z"),
    FLIP("M3 4V10H9 M3 10A9 9 0 0 1 20 8 M21 20V14H15 M21 14A9 9 0 0 1 4 16"),
    MENU("M4 6H20 M4 12H20 M4 18H20"),
    PLAY("M6 4Q6 2 8 3L21 11Q22 12 21 13L8 21Q6 22 6 20Z"),
    PAUSE("M6 4H10V20H6Z M14 4H18V20H14Z"),
    SETTINGS("M10 2H14L15 5L17 6L20 6L22 10L20 12V13L22 15L20 19L17 18L15 19L14 22H10L9 19L7 18L4 19L2 15L4 13V11L2 9L4 5L7 6L9 5Z M15.5 12A3.5 3.5 0 1 1 8.5 12A3.5 3.5 0 1 1 15.5 12"),
    SCRIPT("M5 3H19Q21 3 21 5V19Q21 21 19 21H5Q3 21 3 19V5Q3 3 5 3Z M7 8H17 M7 12H17 M7 16H13"),
    SEARCH("M16 10A6 6 0 1 1 4 10A6 6 0 1 1 16 10 M14.5 14.5L21 21"),
    SORT("M3 6H21 M3 12H15 M3 18H9"),
    INFO("M12 2.5A9.5 9.5 0 1 1 12 21.5A9.5 9.5 0 1 1 12 2.5 M12 11V16 M12 7.5V7.6"),
    CLOCK("M12 2.5A9.5 9.5 0 1 1 12 21.5A9.5 9.5 0 1 1 12 2.5 M12 6.5V12L16 14"),
    GUIDE("M2 1L22 12L2 23Z"),
    BACK("M11 5L4 12L11 19 M4 12H20");

    val path = androidx.core.graphics.PathParser.createPathFromPathData(data)
}

internal class Glyph(private val size: Int, private val mark: Mark, tint: Int) : Drawable() {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = tint
        strokeWidth = 2f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        style = when (mark) {
            Mark.CAMERA, Mark.PLAY, Mark.PAUSE, Mark.STOP, Mark.GUIDE -> Paint.Style.FILL
            else -> Paint.Style.STROKE
        }
    }
    override fun draw(canvas: Canvas) = canvas.withSave {
        translate(bounds.left.toFloat(), bounds.top.toFloat())
        scale(bounds.width() / 24f, bounds.height() / 24f)
        drawPath(mark.path, ink)
    }
    override fun getIntrinsicHeight() = size
    override fun getIntrinsicWidth() = size
    override fun setAlpha(alpha: Int) { ink.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(filter: ColorFilter?) { ink.colorFilter = filter; invalidateSelf() }
    @Deprecated("Deprecated in Android")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

internal class StudioIcon(private val size: Int, private val mode: ReaderMode, tint: Int) : Drawable() {
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.8f
        strokeCap = Paint.Cap.ROUND
        color = tint
    }

    override fun draw(canvas: Canvas) = canvas.withSave {
        translate(bounds.left.toFloat(), bounds.top.toFloat())
        scale(bounds.width() / 24f, bounds.height() / 24f)
        drawRoundRect(9f, 2f, 15f, 14f, 3f, 3f, stroke)
        drawArc(5f, 4f, 19f, 18f, 0f, 180f, false, stroke)
        drawLine(12f, 18f, 12f, 21f, stroke)
        drawLine(9f, 21f, 15f, 21f, stroke)
        if (mode.matchesScript) {
            drawLine(18f, 4f, 22f, 4f, stroke)
            drawLine(18f, 7f, 22f, 7f, stroke)
        }
    }

    override fun getIntrinsicHeight() = size
    override fun getIntrinsicWidth() = size
    override fun setAlpha(alpha: Int) { stroke.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(filter: ColorFilter?) { stroke.colorFilter = filter; invalidateSelf() }
    @Deprecated("Deprecated in Android")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
