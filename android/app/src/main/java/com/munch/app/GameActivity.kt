package com.munch.app

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import com.munch.core.Game
import kotlin.math.abs
import kotlin.math.min

class GameActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(GameView(this))
    }
}

private class GameView(context: Context) : View(context) {
    private var game = Game()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var downX = 0f
    private var downY = 0f

    private val loop = object : Runnable {
        override fun run() {
            game.tick()
            invalidate()
            postDelayed(this, (220L - game.round * 10).coerceAtLeast(130))
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        post(loop)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(loop)
        super.onDetachedFromWindow()
    }

    /** Swipe to steer; tap to restart after the game ends. */
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                if (game.over) game = Game()
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - downX
                val dy = event.y - downY
                if (maxOf(abs(dx), abs(dy)) > context.dp(24)) {
                    game.steer(
                        if (abs(dx) > abs(dy)) {
                            if (dx > 0) Game.Dir.RIGHT else Game.Dir.LEFT
                        } else {
                            if (dy > 0) Game.Dir.DOWN else Game.Dir.UP
                        },
                    )
                    downX = event.x
                    downY = event.y
                }
            }
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(BACKGROUND)
        val header = context.dp(96).toFloat()
        val size = min(width.toFloat() / game.width, (height - header - context.dp(48)) / game.height)
        val left = (width - size * game.width) / 2

        paint.textAlign = Paint.Align.CENTER
        paint.textSize = context.dp(22).toFloat()
        paint.color = YELLOW
        canvas.drawText("DATE NIGHT DASH", width / 2f, header - context.dp(36), paint)
        paint.textSize = context.dp(16).toFloat()
        paint.color = CYAN
        canvas.drawText("Score ${game.score}   Round ${game.round}   Lives ${game.lives}", width / 2f, header - context.dp(10), paint)

        fun x(cell: Game.Cell) = left + (cell.x + 0.5f) * size
        fun y(cell: Game.Cell) = header + (cell.y + 0.5f) * size

        paint.color = CARD
        for (row in 0 until game.height) for (col in 0 until game.width) {
            val cell = Game.Cell(col, row)
            if (game.isWall(cell)) {
                val r = size * 0.46f
                canvas.drawRoundRect(x(cell) - r, y(cell) - r, x(cell) + r, y(cell) + r, size / 4, size / 4, paint)
            }
        }

        paint.color = YELLOW
        game.sparks.forEach { canvas.drawCircle(x(it), y(it), size * 0.1f, paint) }
        paint.color = PURPLE
        game.colognes.forEach { canvas.drawCircle(x(it), y(it), size * 0.28f, paint) }

        game.flags.forEach { flag ->
            val cx = x(flag.cell)
            val cy = y(flag.cell)
            paint.color = 0xFFCCCCCC.toInt()
            canvas.drawRect(cx - size * 0.28f, cy - size * 0.38f, cx - size * 0.18f, cy + size * 0.4f, paint)
            paint.color = if (game.charmed > 0) 0xFFFFFFFF.toInt() else 0xFFE53935.toInt()
            canvas.drawPath(Path().apply {
                moveTo(cx - size * 0.18f, cy - size * 0.38f)
                lineTo(cx + size * 0.38f, cy - size * 0.18f)
                lineTo(cx - size * 0.18f, cy + size * 0.04f)
                close()
            }, paint)
        }

        paint.color = PINK
        drawHeart(canvas, x(game.player), y(game.player), size * 0.42f)

        if (game.over) {
            paint.textSize = context.dp(26).toFloat()
            paint.color = 0xFFFFFFFF.toInt()
            canvas.drawText("Tap to play again", width / 2f, header + size * game.height / 2, paint)
        }
    }

    private fun drawHeart(canvas: Canvas, x: Float, y: Float, r: Float) {
        canvas.drawPath(Path().apply {
            moveTo(x, y + r)
            cubicTo(x - r * 1.9f, y - r * 0.3f, x - r * 0.7f, y - r * 1.4f, x, y - r * 0.45f)
            cubicTo(x + r * 0.7f, y - r * 1.4f, x + r * 1.9f, y - r * 0.3f, x, y + r)
            close()
        }, paint)
    }
}
