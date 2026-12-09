package com.munch.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

// Munch brand colors, from web_interface/style.css.
val BACKGROUND = 0xFF0D0F1A.toInt()
val CARD = 0xFF1E2235.toInt()
val INPUT = 0xFF252A3D.toInt()
val YELLOW = 0xFFFFB800.toInt()
val ORANGE = 0xFFFF8C00.toInt()
val CYAN = 0xFF00D4FF.toInt()
val PINK = 0xFFFF3366.toInt()
val PURPLE = 0xFF7B61FF.toInt()
val GREEN = 0xFF00C853.toInt()
val MUTED = 0xFF8B8D9A.toInt()
private val WHITE = 0xFFFFFFFF.toInt()

fun Context.dp(value: Int) = (value * resources.displayMetrics.density).toInt()

fun Context.text(value: CharSequence, size: Float = 15f, color: Int = WHITE) = TextView(this).apply {
    text = value
    textSize = size
    setTextColor(color)
    setPadding(dp(8), dp(4), dp(8), dp(4))
}

private fun Context.rounded(fill: GradientDrawable, radius: Int = 12) =
    fill.apply { cornerRadius = dp(radius).toFloat() }

private fun Context.press(content: GradientDrawable) =
    RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), content, null)

fun Context.button(label: CharSequence, onClick: () -> Unit) = Button(this).apply {
    text = label
    isAllCaps = false
    setTextColor(WHITE)
    stateListAnimator = null
    background = press(rounded(GradientDrawable().apply { setColor(INPUT) }, 10))
    minHeight = dp(44)
    minimumHeight = dp(44)
    setOnClickListener { onClick() }
}

/** The yellow-to-orange call to action. */
fun Button.primary() = apply {
    background = context.press(context.rounded(
        GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(YELLOW, ORANGE)),
    ))
    setTextColor(BACKGROUND)
    setTypeface(typeface, Typeface.BOLD)
}

fun Context.column(vararg views: View) = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    views.forEach { addView(it) }
}

fun Context.card(vararg views: View) = column(*views).apply {
    background = rounded(GradientDrawable().apply { setColor(CARD) }, 16)
    setPadding(dp(12), dp(12), dp(12), dp(12))
    layoutParams = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
    ).apply { setMargins(0, dp(8), 0, dp(8)) }
}

/** A row whose children share the width, in proportion to [weights] when given. */
fun Context.row(views: List<View>, weights: List<Float> = emptyList()) = LinearLayout(this).apply {
    isBaselineAligned = false
    views.forEachIndexed { i, view ->
        val params = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weights.getOrElse(i) { 1f })
        params.setMargins(dp(2), dp(2), dp(2), dp(2))
        addView(view, params)
    }
}

/** Progress ring with the score in the middle. */
class ScoreRing(context: Context, private val score: Int, private val label: String) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onMeasure(widthSpec: Int, heightSpec: Int) = setMeasuredDimension(context.dp(110), context.dp(110))

    override fun onDraw(canvas: Canvas) {
        val stroke = context.dp(9).toFloat()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = INPUT
        canvas.drawArc(stroke, stroke, width - stroke, height - stroke, 0f, 360f, false, paint)
        paint.color = if (score >= 60) GREEN else if (score >= 45) YELLOW else PINK
        canvas.drawArc(stroke, stroke, width - stroke, height - stroke, -90f, score * 3.6f, false, paint)
        paint.style = Paint.Style.FILL
        paint.color = WHITE
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = context.dp(24).toFloat()
        canvas.drawText(label, width / 2f, height / 2f + context.dp(8), paint)
    }
}
