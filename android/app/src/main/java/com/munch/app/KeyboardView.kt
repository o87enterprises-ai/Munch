package com.munch.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.SparseArray
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.widget.PopupWindow
import com.munch.core.KeyRows
import com.munch.core.Shift
import com.munch.core.Typing
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max

/**
 * The whole key area as one view that reads its own touches, the way a real keyboard does.
 *
 * - Every pixel belongs to a key: no dead gaps, so a tap never falls between two keys.
 * - A key is chosen where the finger lands, so a little drift before lifting cannot lose or change a letter.
 * - A slide too short to be a swipe is still a tap on the key it started on. Nothing is silently dropped.
 * - Fast typing rolls over: the next finger down commits the previous tap straight away.
 * - Every press buzzes, clicks, lights the key and pops its letter, so there is always proof it registered.
 * - Press and hold on a key for accents, digits and punctuation; slide to pick; lift to type.
 * - Drag across the letters to swipe-type. The line, the keys it crossed and the letters it read stay on screen
 *   for a moment after you lift, with the word they became.
 * - Drag across the space bar to move the cursor. Backspace acts on touch and repeats while held.
 * - Optional number row. Shift, page and label changes redraw this view only.
 */
@SuppressLint("ClickableViewAccessibility")
class KeyboardView(context: Context, private val out: Output) : View(context) {

    /** What the keyboard service must do. Shift and page state live here; the service is told what was typed. */
    interface Output {
        fun onText(value: String)
        fun onSpace()
        fun onBackspace(repeats: Int)
        fun onEnter()
        fun onShift()
        fun onCursor(steps: Int)

        /** Types the word the swipe [path] most likely meant; returns it, or null when nothing matched. */
        fun onSwipe(path: String): String?
        fun onEmoji()
        fun onMic()
    }

    var shift: Shift = Shift.OFF
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** 0 = letters, 1 and 2 = symbol pages. */
    var page: Int = 0
        set(value) {
            if (field == value) return
            field = value
            rebuild()
        }

    var enterLabel: String = "⏎"
        set(value) {
            if (field == value) return
            field = value
            rebuild()
        }

    /** A row of digits above the letters. */
    var numberRow: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            rebuild()
        }

    /** Draw the swipe line and light the keys it crossed. */
    var showTrail: Boolean = true

    private val feedback = KeyFeedback(context, this)

    /** Applies the settings from the Munch app. Called whenever the keyboard opens, so changes show up at once. */
    fun configure(numberRow: Boolean, trail: Boolean, vibration: Int, sound: Int) {
        this.numberRow = numberRow
        showTrail = trail
        feedback.vibration = vibration
        feedback.sound = sound
    }

    fun release() {
        cancelAll()
        feedback.release()
    }

    val onLetters get() = page == 0

    // --- model ---

    private enum class Kind { CHAR, SHIFT, DELETE, SPACE, ENTER, PAGE, EMOJI, MIC }

    private class Key(
        val kind: Kind,
        val label: String,
        val weight: Float,
        val alts: List<String> = emptyList(),
        val hint: String = "",
        val target: Int = 0,
        val letter: Boolean = false,
    ) {
        var left = 0f
        var right = 0f
        var top = 0f
        var bottom = 0f
        val centerX get() = (left + right) / 2
        val centerY get() = (top + bottom) / 2
    }

    /** [lead] and [trail] are empty space in key-widths, so the nine-key row sits centred under the ten-key one. */
    private class Row(val keys: List<Key>, val lead: Float = 0f, val trail: Float = 0f)

    private enum class State { TAP, SWIPE, ALTS, CURSOR, REPEAT, DONE }

    private class Press(val id: Int, val key: Key, val downX: Float, val downY: Float) {
        var state = State.TAP
        var lastX = downX
        var lastY = downY
        val path = StringBuilder()
        var travelled = 0f
        var repeats = 0
        var cursorAnchor = downX
        var altLeft = 0f
        var altRight = true
        var altIndex = 0
        var alts: List<String> = emptyList()
        var longPress: Runnable? = null
        var repeater: Runnable? = null
    }

    private var rows: List<Row> = emptyList()
    private val presses = SparseArray<Press>()
    private val handler = Handler(Looper.getMainLooper())

    // --- look ---

    private val gapX = context.dp(3).toFloat()
    private val gapY = context.dp(4).toFloat()
    private val radius = context.dp(8).toFloat()
    private val slop = context.dp(28).toFloat()
    private val shortSwipe = context.dp(72).toFloat()
    private val cursorSlop = context.dp(18).toFloat()
    private val cursorStep = context.dp(12).toFloat()
    private val sampleStep = context.dp(6).toFloat()
    private val longPressMs = 350L

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dp(2).toFloat()
        color = YELLOW
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val hint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.RIGHT
        color = MUTED
        textSize = sp(10f)
    }
    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dp(6).toFloat()
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = YELLOW
    }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = YELLOW }
    private val box = RectF()

    // --- the swipe trace: the line, the keys it crossed (in order) and when it started to fade ---

    private val trail = Path()
    private val hits = ArrayList<Key>()
    private var tracing = false
    private var fadeStart = 0L
    private val clearTraceTask = Runnable { clearTrace() }

    // --- popups: a reused key preview, the long-press choices, and the swipe's letters ---

    private val preview = Bubble(context, 30f)
    private val previewWindow = popup(preview)
    private val choices = Bubble(context, 22f)
    private val choicesWindow = popup(choices)
    private val tracer = Bubble(context, 18f)
    private val tracerWindow = popup(tracer)
    private val hidePreview = Runnable { dismiss(previewWindow) }

    init {
        rebuild()
    }

    private fun sp(value: Float) =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, resources.displayMetrics)

    private fun popup(content: View) = PopupWindow(content, 1, 1, false).apply {
        isTouchable = false
        isFocusable = false
        isClippingEnabled = false
        inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
    }

    private fun dismiss(window: PopupWindow) {
        runCatching { if (window.isShowing) window.dismiss() }
    }

    // --- layout ---

    private fun rebuild() {
        rows = buildRows()
        layoutKeys()
        requestLayout()
        invalidate()
    }

    private fun buildRows(): List<Row> {
        val built = mutableListOf<Row>()
        if (page == 0) {
            if (numberRow) {
                built += Row(KeyRows.DIGITS.map { d -> Key(Kind.CHAR, d.toString(), 1f, alts = KeyRows.alternates(d)) })
            }
            KeyRows.letters.forEachIndexed { r, letters ->
                // With no number row, the top letters carry their digit as a small hint and a long-press.
                val digits = r == 0 && !numberRow
                val keys = letters.mapIndexed { i, c ->
                    Key(
                        Kind.CHAR, c.toString(), 1f,
                        alts = KeyRows.alternates(c, if (digits) i else -1),
                        hint = if (digits) KeyRows.DIGITS[i].toString() else "",
                        letter = true,
                    )
                }
                built += when (r) {
                    1 -> Row(keys, lead = 0.5f, trail = 0.5f)
                    2 -> Row(listOf(Key(Kind.SHIFT, "", 1.5f)) + keys + Key(Kind.DELETE, "⌫", 1.5f))
                    else -> Row(keys)
                }
            }
        } else {
            KeyRows.symbols[page - 1].forEachIndexed { r, chars ->
                val keys = chars.map { c -> Key(Kind.CHAR, c.toString(), 1f, alts = KeyRows.alternates(c)) }
                built += if (r == 2) {
                    val switch = if (page == 1) Key(Kind.PAGE, "=\\<", 1.5f, target = 2)
                    else Key(Kind.PAGE, "?123", 1.5f, target = 1)
                    Row(listOf(switch) + keys + Key(Kind.DELETE, "⌫", 1.5f))
                } else {
                    Row(keys)
                }
            }
        }
        built += Row(
            listOf(
                if (page == 0) Key(Kind.PAGE, "?123", 1.5f, target = 1) else Key(Kind.PAGE, "ABC", 1.5f, target = 0),
                Key(Kind.EMOJI, "😎", 1f),
                Key(Kind.MIC, "🎤", 1f),
                Key(Kind.CHAR, ",", 1f, alts = KeyRows.alternates(',')),
                Key(Kind.SPACE, "", 4f),
                Key(Kind.CHAR, ".", 1f, alts = KeyRows.alternates('.')),
                Key(Kind.ENTER, enterLabel, 1.5f),
            ),
        )
        return built
    }

    private fun layoutKeys() {
        if (width == 0 || height == 0 || rows.isEmpty()) return
        val rowHeight = height / rows.size.toFloat()
        rows.forEachIndexed { r, row ->
            val total = row.lead + row.keys.sumOf { it.weight.toDouble() }.toFloat() + row.trail
            var x = width * row.lead / total
            row.keys.forEach { key ->
                key.left = x
                x += width * key.weight / total
                key.right = x
                key.top = r * rowHeight
                key.bottom = (r + 1) * rowHeight
            }
        }
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        // The service's own configuration can lag behind a rotation, so also trust the real screen shape.
        val metrics = resources.displayMetrics
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE ||
            metrics.widthPixels > metrics.heightPixels
        val tall = rows.size > 4 // the number row adds a fifth row, so each row gives up a little height
        val rowHeight = context.dp(if (landscape) (if (tall) 36 else 44) else (if (tall) 48 else 54))
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), rowHeight * rows.size)
        Log.d(TAG, "measure: spec=${MeasureSpec.toString(widthSpec)} x ${MeasureSpec.toString(heightSpec)} " +
            "landscape=$landscape rows=${rows.size} -> ${measuredWidth}x$measuredHeight")
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        Log.d(TAG, "size: ${oldw}x$oldh -> ${w}x$h")
        layoutKeys()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        // Key positions are recomputed on every layout, so they can never be left at zero.
        layoutKeys()
        Log.d(TAG, "layout: changed=$changed ${right - left}x${bottom - top} shown=$isShown")
        // Keys at the screen edge were losing touches to the back gesture. Ask the system to leave this area alone.
        if (Build.VERSION.SDK_INT >= 29) {
            val h = bottom - top
            systemGestureExclusionRects = listOf(Rect(0, h - minOf(h, context.dp(200)), right - left, h))
        }
    }

    /** The key under a point. Rows tile the whole view, so edges and the gap beside the short row resolve to a key. */
    private fun keyAt(x: Float, y: Float): Key? {
        if (rows.isEmpty() || height == 0) return null
        val row = rows[(y / (height / rows.size.toFloat())).toInt().coerceIn(0, rows.size - 1)]
        val first = row.keys.first()
        val last = row.keys.last()
        if (x <= first.left) return first
        if (x >= last.right) return last
        return row.keys.firstOrNull { x >= it.left && x < it.right } ?: last
    }

    // --- drawing ---

    /** How visible the trace is: full while the finger is down, then fading to nothing. */
    private fun traceAlpha(): Int {
        if (!showTrail || (hits.isEmpty() && trail.isEmpty)) return 0
        if (tracing) return 255
        val elapsed = SystemClock.uptimeMillis() - fadeStart
        return if (elapsed >= TRACE_MS) 0 else (255 * (1f - elapsed / TRACE_MS.toFloat())).toInt()
    }

    override fun onDraw(canvas: Canvas) {
        val first = rows.firstOrNull()?.keys?.firstOrNull()
        if (first != null && first.right <= first.left && width > 0 && height > 0) {
            Log.w(TAG, "draw: keys had no position (${width}x$height); laying out now")
            layoutKeys()
        }
        val lit = traceAlpha()
        for (row in rows) for (key in row.keys) drawKey(canvas, key, lit)
        if (lit > 0) {
            trailPaint.alpha = lit * 200 / 255
            canvas.drawPath(trail, trailPaint)
            dot.alpha = lit
            for (key in hits) canvas.drawCircle(key.centerX, key.centerY, context.dp(4).toFloat(), dot)
            if (!tracing) postInvalidateOnAnimation()
        }
    }

    private fun isHeld(key: Key): Boolean {
        for (i in 0 until presses.size()) {
            val p = presses.valueAt(i)
            if (p.key === key && p.state != State.DONE) return true
        }
        return false
    }

    private fun drawKey(canvas: Canvas, key: Key, lit: Int) {
        box.set(key.left + gapX, key.top + gapY, key.right - gapX, key.bottom - gapY)
        val held = isHeld(key)
        fill.color = when {
            key.kind == Kind.ENTER -> if (held) ORANGE else YELLOW
            held -> PRESSED
            key.kind == Kind.CHAR || key.kind == Kind.SPACE -> INPUT
            else -> CARD
        }
        canvas.drawRoundRect(box, radius, radius, fill)
        // A held key gets a bright outline as well as a lighter fill, so a touch can always be seen to land.
        if (held && key.kind != Kind.ENTER) canvas.drawRoundRect(box, radius, radius, outline)
        if (lit > 0 && hits.any { it === key }) {
            fill.color = YELLOW
            fill.alpha = lit * 110 / 255
            canvas.drawRoundRect(box, radius, radius, fill)
        }

        if (key.kind == Kind.SPACE) {
            label.textSize = sp(12f)
            label.color = MUTED
            drawCentered(canvas, "Munch")
            return
        }
        val text = when {
            key.kind == Kind.SHIFT -> when (shift) { Shift.OFF -> "⇧"; Shift.ONCE -> "⬆"; Shift.LOCK -> "⇪" }
            key.letter && shift.upper -> key.label.uppercase()
            else -> key.label
        }
        label.textSize = sp(if (key.kind == Kind.CHAR) 22f else 17f)
        label.color = when {
            key.kind == Kind.ENTER -> BACKGROUND
            key.kind == Kind.SHIFT && shift != Shift.OFF -> YELLOW
            else -> 0xFFFFFFFF.toInt()
        }
        drawCentered(canvas, text)
        if (key.hint.isNotEmpty() && !shift.upper) {
            canvas.drawText(key.hint, box.right - context.dp(4), box.top + context.dp(12), hint)
        }
    }

    private fun drawCentered(canvas: Canvas, text: String) {
        val metrics = label.fontMetrics
        canvas.drawText(text, box.centerX(), box.centerY() - (metrics.ascent + metrics.descent) / 2, label)
    }

    // --- touch ---

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                down(e.getPointerId(i), e.getX(i), e.getY(i))
            }
            MotionEvent.ACTION_MOVE -> for (i in 0 until e.pointerCount) {
                // Every sample since the last event, so a fast swipe does not cut its corners.
                for (h in 0 until e.historySize) move(e.getPointerId(i), e.getHistoricalX(i, h), e.getHistoricalY(i, h))
                move(e.getPointerId(i), e.getX(i), e.getY(i))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val i = e.actionIndex
                up(e.getPointerId(i), e.getX(i), e.getY(i))
            }
            MotionEvent.ACTION_CANCEL -> cancelAll()
        }
        return true
    }

    private fun down(id: Int, x: Float, y: Float) {
        // Typing quickly: the finger that just landed means the earlier taps are done. A copy, because a commit
        // can rebuild the keyboard and clear the live list.
        val earlier = (0 until presses.size()).map { presses.valueAt(it) }.filter { it.state == State.TAP }
        earlier.forEach(::commitTap)
        if (!isAttachedToWindow) return
        val key = keyAt(x, y) ?: return
        // A new touch retires the last swipe's trace, unless a swipe is still being drawn by another finger.
        if ((0 until presses.size()).none { presses.valueAt(it).state == State.SWIPE }) clearTrace()
        val press = Press(id, key, x, y)
        presses.put(id, press)
        feedback.tap(special = !key.letter)
        when (key.kind) {
            Kind.SHIFT -> {
                press.state = State.DONE
                out.onShift()
            }
            Kind.DELETE -> startRepeating(press)
            Kind.CHAR -> {
                showPreview(key)
                if (key.alts.isNotEmpty()) {
                    val pending = Runnable { startChoices(press) }
                    press.longPress = pending
                    handler.postDelayed(pending, longPressMs)
                }
            }
            else -> {}
        }
        invalidate()
    }

    private fun move(id: Int, x: Float, y: Float) {
        val press = presses.get(id) ?: return
        when (press.state) {
            State.ALTS -> pickChoice(press, x)
            State.SWIPE -> extendPath(press, x, y)
            State.CURSOR -> moveCursor(press, x)
            State.TAP -> {
                if (press.key.kind == Kind.SPACE && abs(x - press.downX) > cursorSlop) {
                    startCursor(press, x)
                } else if (press.key.letter && onLetters && hypot(x - press.downX, y - press.downY) > slop) {
                    startSwipe(press, x, y)
                }
            }
            State.REPEAT, State.DONE -> {}
        }
    }

    private fun up(id: Int, x: Float, y: Float) {
        val press = presses.get(id) ?: return
        presses.remove(id)
        cancelCallbacks(press)
        when (press.state) {
            State.TAP -> commit(press.key)
            State.SWIPE -> {
                extendPath(press, x, y)
                finishSwipe(press)
            }
            State.ALTS -> {
                dismiss(choicesWindow)
                press.alts.getOrNull(press.altIndex)?.let(out::onText)
            }
            State.REPEAT, State.CURSOR, State.DONE -> {}
        }
        handler.removeCallbacks(hidePreview)
        handler.postDelayed(hidePreview, 60) // lingers a moment, so quick typing does not flicker
        invalidate()
    }

    private fun cancelAll() {
        for (i in 0 until presses.size()) cancelCallbacks(presses.valueAt(i))
        presses.clear()
        clearTrace()
        dismiss(previewWindow)
        dismiss(choicesWindow)
        invalidate()
    }

    private fun cancelCallbacks(press: Press) {
        press.longPress?.let(handler::removeCallbacks)
        press.repeater?.let(handler::removeCallbacks)
        press.longPress = null
        press.repeater = null
    }

    private fun commitTap(press: Press) {
        cancelCallbacks(press)
        press.state = State.DONE
        commit(press.key)
    }

    private fun commit(key: Key) {
        when (key.kind) {
            Kind.CHAR -> out.onText(if (key.letter && shift.upper) key.label.uppercase() else key.label)
            Kind.SPACE -> out.onSpace()
            Kind.ENTER -> out.onEnter()
            Kind.PAGE -> page = key.target
            Kind.EMOJI -> out.onEmoji()
            Kind.MIC -> out.onMic()
            Kind.SHIFT, Kind.DELETE -> {}
        }
    }

    // --- backspace ---

    private fun startRepeating(press: Press) {
        press.state = State.REPEAT
        out.onBackspace(0)
        val step = object : Runnable {
            override fun run() {
                press.repeats++
                out.onBackspace(press.repeats)
                feedback.tick()
                handler.postDelayed(this, Typing.backspaceIntervalMs(press.repeats))
            }
        }
        press.repeater = step
        handler.postDelayed(step, Typing.BACKSPACE_FIRST_REPEAT_MS)
    }

    // --- space bar slide ---

    private fun startCursor(press: Press, x: Float) {
        press.state = State.CURSOR
        press.cursorAnchor = x
        handler.removeCallbacks(hidePreview)
        dismiss(previewWindow)
    }

    private fun moveCursor(press: Press, x: Float) {
        val steps = ((x - press.cursorAnchor) / cursorStep).toInt()
        if (steps == 0) return
        press.cursorAnchor += steps * cursorStep
        feedback.tick()
        out.onCursor(steps)
    }

    // --- swipe typing and its trace ---

    private fun startSwipe(press: Press, x: Float, y: Float) {
        cancelCallbacks(press)
        press.state = State.SWIPE
        press.path.append(press.key.label)
        handler.removeCallbacks(hidePreview)
        dismiss(previewWindow)
        clearTrace()
        tracing = true
        if (showTrail) {
            trail.moveTo(press.downX, press.downY)
            hits += press.key
        }
        extendPath(press, x, y)
    }

    /** Walks the finger's line in small steps, so no letter it crossed is missed however fast it moved. */
    private fun extendPath(press: Press, x: Float, y: Float) {
        val dx = x - press.lastX
        val dy = y - press.lastY
        val distance = hypot(dx, dy)
        val steps = max(1, ceil(distance / sampleStep).toInt())
        var added = false
        for (i in 1..steps) {
            val key = keyAt(press.lastX + dx * i / steps, press.lastY + dy * i / steps)
            if (key != null && key.letter && press.path.lastOrNull() != key.label[0]) {
                press.path.append(key.label[0])
                if (showTrail) hits += key
                added = true
            }
        }
        press.travelled += distance
        if (showTrail) trail.lineTo(x, y)
        press.lastX = x
        press.lastY = y
        if (added) showTrace(spaced(press.path), x)
        invalidate()
    }

    private fun spaced(path: CharSequence) = path.takeLast(16).toString().toList().joinToString(" ")

    /** The finger is up. Too short to be a word: it was a tap that wandered, so type the key it started on. */
    private fun finishSwipe(press: Press) {
        val path = press.path.toString()
        tracing = false
        fadeStart = SystemClock.uptimeMillis()
        if (path.length < 3 || press.travelled < shortSwipe) {
            clearTrace()
            commit(press.key)
            return
        }
        val word = out.onSwipe(path)
        if (word != null) feedback.confirm() else feedback.miss()
        showTrace("${spaced(path)}  →  ${word ?: "no match"}", press.lastX)
        handler.removeCallbacks(clearTraceTask)
        handler.postDelayed(clearTraceTask, TRACE_MS)
        postInvalidateOnAnimation()
    }

    private fun clearTrace() {
        handler.removeCallbacks(clearTraceTask)
        tracing = false
        trail.reset()
        hits.clear()
        dismiss(tracerWindow)
        invalidate()
    }

    /** The letters read so far, in a bubble above the keyboard, so he can see what the swipe actually hit. */
    private fun showTrace(text: String, x: Float) {
        if (!showTrail) return
        val w = tracer.widthFor(text)
        val h = context.dp(40)
        tracer.set(listOf(text), selected = -1, w, h)
        val left = (x - w / 2f).coerceIn(0f, max(0f, width - w.toFloat())).toInt()
        show(tracerWindow, w, h, left, -height - h - context.dp(4))
    }

    // --- long press choices ---

    private fun startChoices(press: Press) {
        press.longPress = null
        if (press.state != State.TAP || presses.get(press.id) !== press) return
        val key = press.key
        press.alts = if (key.letter && shift.upper) key.alts.map { it.uppercase() } else key.alts
        press.state = State.ALTS
        handler.removeCallbacks(hidePreview)
        dismiss(previewWindow)
        feedback.confirm()

        val cell = context.dp(42)
        val cellHeight = context.dp(54)
        val total = cell * press.alts.size
        // The first choice sits right above the key; the rest fan out toward the middle of the screen.
        press.altRight = key.centerX < width / 2f
        val wanted = if (press.altRight) key.centerX - cell / 2f else key.centerX + cell / 2f - total
        press.altLeft = wanted.coerceIn(0f, max(0f, width - total.toFloat()))
        press.altIndex = 0

        val shown = if (press.altRight) press.alts else press.alts.reversed()
        choices.set(shown, selected = if (press.altRight) 0 else shown.lastIndex, cell, cellHeight)
        show(choicesWindow, total, cellHeight, press.altLeft.toInt(), (key.top - height - cellHeight - context.dp(6)).toInt())
    }

    private fun pickChoice(press: Press, x: Float) {
        val cell = context.dp(42).toFloat()
        val visual = ((x - press.altLeft) / cell).toInt().coerceIn(0, press.alts.size - 1)
        val index = if (press.altRight) visual else press.alts.size - 1 - visual
        if (index == press.altIndex) return
        press.altIndex = index
        choices.selected = visual
        feedback.tick()
    }

    // --- key preview ---

    private fun showPreview(key: Key) {
        if (key.label.isBlank()) return
        handler.removeCallbacks(hidePreview)
        val text = if (key.letter && shift.upper) key.label.uppercase() else key.label
        val w = max(context.dp(48), ((key.right - key.left) * 1.25f).toInt())
        val h = context.dp(66)
        preview.set(listOf(text), selected = -1, w, h)
        val x = (key.centerX - w / 2f).coerceIn(0f, max(0f, width - w.toFloat())).toInt()
        show(previewWindow, w, h, x, (key.top - height - h + context.dp(8)).toInt())
    }

    /** Anchored under this view, so the offsets are relative to its bottom-left corner. Never lets a window error break typing. */
    private fun show(window: PopupWindow, w: Int, h: Int, xOffset: Int, yOffset: Int) {
        if (!isAttachedToWindow) return
        runCatching {
            if (window.isShowing) window.update(this, xOffset, yOffset, w, h)
            else {
                window.width = w
                window.height = h
                window.showAsDropDown(this, xOffset, yOffset)
            }
        }
    }

    override fun onDetachedFromWindow() {
        cancelAll()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility != VISIBLE) cancelAll()
    }

    /** Draws the pop-up bubble over a key, the row of choices on a long press, or the swipe's letters. */
    private class Bubble(context: Context, textSp: Float) : View(context) {
        private var items: List<String> = emptyList()
        private var cellWidth = 1
        private var cellHeight = 1
        var selected = -1
            set(value) {
                field = value
                invalidate()
            }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, textSp, context.resources.displayMetrics)
        }
        private val box = RectF()

        /** Width that fits [value] with room around it. */
        fun widthFor(value: String) = text.measureText(value).toInt() + context.dp(28)

        fun set(items: List<String>, selected: Int, cellWidth: Int, cellHeight: Int) {
            this.items = items
            this.cellWidth = cellWidth
            this.cellHeight = cellHeight
            this.selected = selected
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val corner = context.dp(10).toFloat()
            box.set(0f, 0f, items.size * cellWidth.toFloat(), cellHeight.toFloat())
            paint.color = BUBBLE
            canvas.drawRoundRect(box, corner, corner, paint)
            val metrics = text.fontMetrics
            items.forEachIndexed { i, item ->
                box.set(i * cellWidth.toFloat(), 0f, (i + 1) * cellWidth.toFloat(), cellHeight.toFloat())
                if (i == selected) {
                    box.inset(context.dp(2).toFloat(), context.dp(2).toFloat())
                    paint.color = YELLOW
                    canvas.drawRoundRect(box, corner, corner, paint)
                }
                text.color = if (i == selected) BACKGROUND else 0xFFFFFFFF.toInt()
                canvas.drawText(item, i * cellWidth + cellWidth / 2f, cellHeight / 2f - (metrics.ascent + metrics.descent) / 2, text)
            }
        }
    }

    private companion object {
        const val TAG = "MunchKB"
        const val PRESSED = 0xFF5A6492.toInt()
        const val BUBBLE = 0xFF343A58.toInt()

        /** How long the swipe trace stays on screen after the finger lifts. */
        const val TRACE_MS = 900L
    }
}
