package com.munch.app

import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import kotlin.math.hypot

/**
 * The letter rows. A tap still presses a key. A drag that starts on a letter becomes a swipe: the letters the
 * finger crosses are collected and handed over when it lifts. Letter keys carry their character as their tag.
 */
class SwipeKeys(context: Context, private val onSwipe: (String) -> Unit) : LinearLayout(context) {
    private val path = StringBuilder()
    private var downX = 0f
    private var downY = 0f
    private var swiping = false
    private val slop = context.dp(24)
    private val spot = IntArray(2)

    init {
        orientation = VERTICAL
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.rawX
                downY = e.rawY
                swiping = false
                path.setLength(0)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!swiping && hypot(e.rawX - downX, e.rawY - downY) > slop) {
                    val start = keyAt(downX, downY) ?: return false
                    swiping = true
                    path.setLength(0)
                    path.append(start)
                    sample(e.rawX, e.rawY)
                    return true // the pressed key gets a cancel; no tap is typed
                }
            }
        }
        return false
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (swiping) sample(e.rawX, e.rawY)
            MotionEvent.ACTION_UP -> {
                if (swiping) {
                    sample(e.rawX, e.rawY)
                    onSwipe(path.toString())
                }
                swiping = false
            }
            MotionEvent.ACTION_CANCEL -> swiping = false
        }
        return true
    }

    private fun sample(x: Float, y: Float) {
        val c = keyAt(x, y) ?: return
        if (path.lastOrNull() != c) path.append(c)
    }

    private fun keyAt(x: Float, y: Float): Char? = find(this, x, y)

    private fun find(group: ViewGroup, x: Float, y: Float): Char? {
        for (i in 0 until group.childCount) {
            val child: View = group.getChildAt(i)
            if (child is ViewGroup) {
                find(child, x, y)?.let { return it }
            } else if (child.tag is Char) {
                child.getLocationOnScreen(spot)
                if (x >= spot[0] && x < spot[0] + child.width && y >= spot[1] && y < spot[1] + child.height) {
                    return child.tag as Char
                }
            }
        }
        return null
    }
}
