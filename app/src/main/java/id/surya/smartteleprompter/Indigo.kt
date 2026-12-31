package id.surya.smartteleprompter

import android.graphics.drawable.GradientDrawable
import android.content.Context
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList

internal object Indigo {
    val background = 0xff0d0f14.toInt()
    val surface = 0xff161a23.toInt()
    val elevated = 0xff1e2330.toInt()
    val container = 0xff252b38.toInt()
    val primary = 0xffe2e8f0.toInt()
    val selected = 0xff252b48.toInt() // Control capture button
    val text = 0xfff1f5f9.toInt()
    val secondary = 0xff94a3b8.toInt()
    val outline = 0xff6b7a90.toInt()
    val divider = 0xff394150.toInt()
    val success = 0xff34d399.toInt()
    val warning = 0xfffbbf24.toInt()
    val error = 0xfff87171.toInt()
    val recording = 0xffef4444.toInt()
    val paper = 0xffffffff.toInt()
    val ink = 0xff000000.toInt()
    val cue = 0x24e2e8f0
    val overlay = 0xe61e2330.toInt()
}

internal fun Context.dp(value: Int) = (value * resources.displayMetrics.density).toInt()
internal fun Context.shape(color: Int, border: Int? = null, radius: Int = 16) =
    GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat()
        setColor(color)
        if (border != null) setStroke(dp(if (border == Indigo.primary) 2 else 1), border)
    }
internal fun Context.touch(color: Int, border: Int? = null, radius: Int = 14) =
    RippleDrawable(ColorStateList.valueOf(if (color == Indigo.primary) 0x33000000 else 0x33ffffff),
        shape(color, border, radius), null)
