package com.munch.app

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.content.Intent
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.munch.core.Analysis
import com.munch.core.AutoFix
import com.munch.core.Coach
import com.munch.core.Entry
import com.munch.core.Groq
import com.munch.core.Lockout
import com.munch.core.Outcome
import com.munch.core.Prompt
import com.munch.core.MASCULINE_EMOJIS
import com.munch.core.ReplyTimer
import com.munch.core.Shift
import com.munch.core.Tone
import com.munch.core.Typing
import com.munch.core.Words
import com.munch.core.replyWait
import com.munch.core.transcript
import java.util.concurrent.Executors

class MunchKeyboard : InputMethodService() {
    private lateinit var store: Store
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()

    private var body: FrameLayout? = null
    private var topBar: LinearLayout? = null
    private var shift = Shift.OFF
    private var lastShiftTap = 0L
    private var emojiOpen = false
    private var suggestBar: LinearLayout? = null
    private var suggestionsOff = false

    /** The key area. One view for the life of the keyboard; shift and page changes only redraw it. */
    private var keyboard: KeyboardView? = null

    /** The text of Munch's own question box, updated in place so typing never rebuilds the keyboard. */
    private var draftView: TextView? = null

    /** The word the last swipe typed and the other words it could have meant. */
    private var lastSwipe: Pair<String, List<String>>? = null

    /** True when the space after the last word was added for him, by a swipe or a suggestion. */
    private var autoSpaced = false
    private var lastSpaceAt = 0L

    /** When Munch last changed the text, so the system echoing that change is not mistaken for him moving the cursor. */
    private var lastEditAt = 0L

    /** The last word corrected as he typed, so one backspace can put back exactly what he typed. */
    private class Fix(val typed: String, val fixed: String, val after: String)

    private var lastFix: Fix? = null

    /** A word he just undid; it is left alone this once. */
    private var keepTyped: String? = null
    private var busy = false
    private var readingThread = false
    private var panel: View? = null

    /** A wait he still owes before replying (Premium and up). Replies stay locked until it starts. */
    private class Wait(val chat: String, val messageHash: Int, var herMinutes: Int)

    private var pendingWait: Wait? = null

    /** The thread last analyzed, which he can ask follow-ups about. */
    private class Session(val chat: String, val transcript: String, val advice: String, val results: View) {
        val exchanges = mutableListOf<Pair<String, String>>()
        var draft = ""
    }

    private var session: Session? = null

    /** While true the keys type into Munch's own box, not into the app. */
    private var composing = false

    /** Lets an answer to his question show during a lockout. Its replies still cannot be inserted. */
    private var overLock = false

    private val app: String get() = currentInputEditorInfo?.packageName.orEmpty()

    /** One timer per app and match, so a long wait for one never blocks the others. */
    private val chatKey: String
        get() = "$app|${if (store.tier.historyDays > 0) store.conversation else ""}"

    private fun activeTimer(): ReplyTimer? =
        store.timer(chatKey)?.takeIf { it.blocks(store.tier, chatKey, System.currentTimeMillis()) }

    private val tick = object : Runnable {
        override fun run() {
            render()
        }
    }

    private val refresh = Runnable { refreshSuggestions() }

    /** Many edits in a row (a held backspace, fast typing) refresh the suggestion bar once, not each time. */
    private fun scheduleSuggestions() {
        main.removeCallbacks(refresh)
        main.post(refresh)
    }

    override fun onCreate() {
        super.onCreate()
        store = Store(this)
    }

    /**
     * In landscape Android defaults to a full-screen editor that squeezes the input view, which left the top bar and
     * suggestions visible but the keys clipped away after a few letters. Keep the normal keyboard in every orientation.
     */
    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onCreateInputView(): View {
        val bar = LinearLayout(this)
        val content = FrameLayout(this)
        val suggest = LinearLayout(this)
        topBar = bar
        suggestBar = suggest
        body = content
        return column(bar, suggest, content).apply {
            setBackgroundColor(BACKGROUND)
            setOnApplyWindowInsetsListener { view, insets ->
                @Suppress("DEPRECATION")
                val raw = insets.systemWindowInsetBottom
                // Only the navigation bar should lift the keys. A bar is never taller than this; anything bigger is the
                // keyboard window's own height leaking in, and padding by it would squeeze the keys to nothing.
                val pad = if (raw in 0..dp(80)) raw else 0
                Log.d("MunchKB", "insets: bottom=$raw applied=$pad")
                view.setPadding(0, 0, 0, pad)
                insets
            }
        }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        if (!restarting) {
            panel = null
            composing = false
            overLock = false
            val type = info?.inputType ?: 0
            keyView().page = if (type and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_NUMBER) 1 else 0
            emojiOpen = false
            lastSwipe = null
            lastFix = null
            keepTyped = null
            autoSpaced = false
            shift = Shift.OFF
            val variation = type and InputType.TYPE_MASK_VARIATION
            // No suggestions or learning in passwords, emails, URLs, or fields that ask for none.
            suggestionsOff = type and InputType.TYPE_MASK_CLASS != InputType.TYPE_CLASS_TEXT ||
                type and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0 ||
                variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                variation == InputType.TYPE_TEXT_VARIATION_URI
        }
        applyFeel()
        render()
        updateAutoCaps()
        // Words spoken in the voice screen are typed once the keyboard is back.
        Voice.pending?.let { heard ->
            Voice.pending = null
            main.post { insert("$heard ") }
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        main.removeCallbacks(tick)
        main.removeCallbacks(refresh)
        cancelThreadRead()
        super.onFinishInputView(finishingInput)
    }

    /** He moved the cursor, tapped elsewhere, or the app changed the text: capitals and suggestions follow. */
    override fun onUpdateSelection(
        oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int, candidatesStart: Int, candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (composing) return
        if (android.os.SystemClock.uptimeMillis() - lastEditAt > ECHO_MS) updateAutoCaps()
        scheduleSuggestions()
    }

    override fun onDestroy() {
        main.removeCallbacks(tick)
        keyboard?.release()
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun cancelThreadRead() {
        if (!readingThread) return
        ScreenReader.cancelThread()
        readingThread = false
        busy = false
        panel = null
    }

    // --- screens ---

    private fun render() {
        val content = body ?: return
        main.removeCallbacks(tick)
        renderTopBar()
        content.removeAllViews()
        draftView = null
        val timer = activeTimer()
        val asking = session?.takeIf { composing && it.chat == chatKey }
        if (asking != null) {
            content.addView(column(composeBox(asking), keys()))
        } else if (timer != null && !(overLock && panel != null)) {
            content.addView(lockView(timer.remainingMs(System.currentTimeMillis())))
            main.postDelayed(tick, 1000)
        } else {
            val open = panel
            if (open != null) {
                (open.parent as? FrameLayout)?.removeView(open)
                content.addView(open)
            } else {
                content.addView(keys())
            }
        }
        scheduleSuggestions()
    }

    private fun renderTopBar() {
        val bar = topBar ?: return
        bar.removeAllViews()
        // While locked there is nothing to insert, so only the match switcher stays.
        val locked = activeTimer() != null
        val buttons = mutableListOf<View>()
        if (!locked) {
            buttons += button("Analyze") { analyze() }.primary()
            if (store.tier.coaching) buttons += button("Opener") { opener() }
        }
        if (!locked && store.tier.tones) {
            buttons += button("🎭 ${store.style?.label ?: "Tone"}") {
                store.style = Tone.cycle(store.style)
                render()
            }
        }
        if (store.tier.historyDays > 0) buttons += button(store.conversation.ifEmpty { "Who?" }) { nextConversation() }
        if (!locked && session?.chat == chatKey && !composing) buttons += button("Ask") { compose() }
        if (composing || (panel != null && (!locked || overLock))) {
            buttons += button("✕") { close() }
        }
        bar.addView(row(buttons), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(52)))
    }

    private fun lockView(remainingMs: Long): View {
        val seconds = (remainingMs + 999) / 1000
        return column(
            text(
                if (seconds >= 3600) "⏱ %d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
                else "⏱ %d:%02d".format(seconds / 60, seconds % 60),
                32f, YELLOW,
            ),
            text("Hold. Let her miss you."),
            button("Reply now? This may hurt your odds.") {
                store.endTimer(chatKey)
                render()
            },
            button("Switch keyboard") { getSystemService(InputMethodManager::class.java).showInputMethodPicker() },
        ).apply {
            // He can still talk it through with the coach while he waits.
            if (session?.chat == chatKey) addView(button("Ask Munch while you wait") { compose() })
        }
    }

    // --- asking the coach ---

    private fun questionsLeft() = store.tier.questionsPerThread - store.questionsUsed(chatKey)

    private fun close() {
        composing = false
        overLock = false
        // During a lockout, keep the results for when it ends.
        panel = if (activeTimer() != null) session?.takeIf { it.chat == chatKey }?.results else null
        render()
    }

    private fun compose() {
        // Without a name the question count and notes would be shared by every chat in the app.
        if (store.conversation.isEmpty()) {
            overLock = true
            return showPanel(text("Pick who this is first: tap Who? (add names in the Munch app), then Analyze."))
        }
        if (questionsLeft() <= 0) {
            overLock = true
            val limit = store.tier.questionsPerThread
            return showPanel(text("You've used all $limit questions for this thread. Unlimited has no cap."))
        }
        composing = true
        render()
    }

    private fun composeBox(asking: Session): View {
        val left = questionsLeft()
        val title = if (store.tier.questionsPerThread == Int.MAX_VALUE) "Ask Munch" else "Ask Munch ($left left)"
        val box = text("", 16f).apply {
            setBackgroundColor(INPUT)
            minLines = 2
            maxLines = 4
            gravity = android.view.Gravity.BOTTOM
        }
        draftView = box
        showDraft(asking)
        return column(
            row(listOf(text(title, 14f, YELLOW), button("Send") { send() }.primary()), listOf(3f, 1f)),
            box,
        )
    }

    private fun showDraft(asking: Session) {
        draftView?.apply {
            text = asking.draft.ifEmpty { "Tell it what it's missing, or ask…" } + "▏"
            setTextColor(if (asking.draft.isEmpty()) MUTED else 0xFFFFFFFF.toInt())
        }
    }

    private fun edit(change: (String) -> String) {
        val asking = session ?: return
        asking.draft = change(asking.draft).take(1000)
        // Only the text changes; rebuilding the whole keyboard on every key made this box feel stuck.
        if (draftView != null) showDraft(asking) else render()
    }

    private fun send() {
        val asking = session?.takeIf { it.chat == chatKey } ?: return
        val question = asking.draft.trim()
        if (question.isEmpty() || busy || questionsLeft() <= 0) return
        composing = false
        overLock = true
        val prompt = Coach.questionPrompt(
            asking.transcript, asking.advice, asking.exchanges, store.notes(asking.chat), question,
        )
        ask(prompt, parse = Coach::parseAnswer) { (answer, replies) ->
            // Only an answered question counts.
            store.recordQuestion(asking.chat, question)
            asking.exchanges += question to answer
            asking.draft = ""
            val views = mutableListOf<View>(text("You: $question", 13f, MUTED), text(answer, 16f))
            views += replies.map(::replyButton)
            views += button("Ask another") { compose() }.primary()
            views += button("Back to results") {
                overLock = false
                panel = asking.results
                render()
            }
            showPanel(*views.toTypedArray())
        }
    }

    private fun emojiKeys(): View {
        val cells = MASCULINE_EMOJIS.map { e -> button(e) { type(e) }.tight() }
        return column(
            row(cells.take(5)),
            row(cells.drop(5)),
            row(
                listOf(
                    button("abc") { emojiOpen = false; render() }.tight(),
                    button("space") { space() }.tight(),
                    button("⌫") { backspace() }.tight().repeatWhileHeld(::backspace),
                ),
                listOf(1.5f, 5f, 1.5f),
            ),
        )
    }

    private fun keys(): View {
        if (emojiOpen) return emojiKeys()
        val view = keyView()
        // The same view is reused for the life of the keyboard; let go of whatever held it last.
        (view.parent as? android.view.ViewGroup)?.removeView(view)
        view.shift = shift
        view.enterLabel = if (composing) "➤" else enterLabel(currentInputEditorInfo)
        return view
    }

    /** The settings from the Munch app: number row, swipe trail, key buzz and click. */
    private fun applyFeel() {
        keyView().configure(store.numberRow, store.swipeTrail, store.keyVibration, store.keySound)
    }

    private fun keyView() = keyboard ?: KeyboardView(this, typing).also { keyboard = it }

    /** What the Enter key shows, so he knows whether it sends, searches, moves on or just starts a new line. */
    private fun enterLabel(info: EditorInfo?): String {
        val options = info?.imeOptions ?: 0
        if (options and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) return "⏎"
        return when (options and EditorInfo.IME_MASK_ACTION) {
            EditorInfo.IME_ACTION_SEND -> "➤"
            EditorInfo.IME_ACTION_SEARCH -> "🔍"
            EditorInfo.IME_ACTION_GO, EditorInfo.IME_ACTION_NEXT -> "→"
            EditorInfo.IME_ACTION_DONE -> "✓"
            else -> "⏎"
        }
    }

    /** What the key view reports. It owns shift and the page; this side owns the text. */
    private val typing = object : KeyboardView.Output {
        override fun onText(value: String) = type(value)
        override fun onSpace() = space()
        override fun onBackspace(repeats: Int) = backspaceStep(repeats)
        override fun onEnter() = enter()
        override fun onShift() = tapShift()
        override fun onCursor(steps: Int) = moveCursor(steps)
        override fun onSwipe(path: String): String? = swiped(path)
        override fun onEmoji() {
            emojiOpen = true
            render()
        }
        override fun onMic() = listen()
    }

    private fun tapShift() {
        val now = android.os.SystemClock.uptimeMillis()
        shift = shift.tap(now - lastShiftTap < 400)
        lastShiftTap = now
        keyboard?.shift = shift
    }

    /** Capitals the way a phone does them: the first letter of a sentence, or what the field asks for. */
    private fun updateAutoCaps() {
        if (shift == Shift.LOCK) return
        val wanted = if (composing) {
            Typing.sentenceStart(session?.draft.orEmpty())
        } else {
            val type = currentInputEditorInfo?.inputType ?: 0
            type and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT &&
                (currentInputConnection?.getCursorCapsMode(type) ?: 0) != 0
        }
        val target = if (wanted) Shift.ONCE else Shift.OFF
        if (shift == target) return
        shift = target
        keyboard?.shift = shift
    }

    private fun capsEverywhere() =
        (currentInputEditorInfo?.inputType ?: 0) and InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS != 0

    /** Slide across the space bar: one character per step, left or right. */
    private fun moveCursor(steps: Int) {
        if (composing) return
        val key = if (steps < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
        repeat(kotlin.math.abs(steps)) { sendDownUpKeyEvents(key) }
    }

    private fun listen() {
        startActivity(Intent(this, VoiceActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // --- text in and out, into the app or into Munch's own question box ---

    private fun insert(value: String) {
        lastFix = null
        lastEditAt = android.os.SystemClock.uptimeMillis()
        if (composing) edit { it + value } else currentInputConnection?.commitText(value, 1)
        scheduleSuggestions()
    }

    /** A word and the space after it, as a swipe or a suggestion types it. The space closes up if punctuation follows. */
    private fun insertWord(word: String) {
        insert("$word ")
        autoSpaced = true
        lastSpaceAt = android.os.SystemClock.uptimeMillis()
    }

    private fun deleteBack(count: Int) {
        lastEditAt = android.os.SystemClock.uptimeMillis()
        if (composing) edit { it.dropLast(count) } else currentInputConnection?.deleteSurroundingText(count, 0)
    }

    private fun hasSelection() = !composing && currentInputConnection?.getSelectedText(0)?.isNotEmpty() == true

    private fun textBefore(): String =
        if (composing) session?.draft.orEmpty().takeLast(40)
        else currentInputConnection?.getTextBeforeCursor(40, 0)?.toString().orEmpty()

    private fun cased(word: String) = when (shift) {
        Shift.LOCK -> word.uppercase()
        Shift.ONCE -> word.replaceFirstChar { it.uppercase() }
        Shift.OFF -> word
    }

    private fun swiped(path: String): String? {
        val words = Words.swipe(path, store.learned())
        if (words.isEmpty()) return null
        val before = textBefore()
        val gap = if (before.isNotEmpty() && !before.last().isWhitespace()) " " else ""
        val word = cased(words.first())
        val alternatives = words.drop(1).map(::cased)
        shift = shift.afterLetter()
        keyboard?.shift = shift
        insertWord("$gap$word")
        lastSwipe = word to alternatives
        updateAutoCaps()
        return word
    }

    // --- predictions ---

    /** Always three fixed slots, so the bar is a steady part of the keyboard and never pops in and out. */
    /** The key view must be on screen whenever the plain keyboard is the screen; if it ever is not, put it back. */
    private fun keepKeysOnScreen() {
        val view = keyboard ?: return
        val plain = panel == null && !composing && !emojiOpen && activeTimer() == null
        if (plain && body != null && view.parent == null) {
            Log.w("MunchKB", "keys were detached; rendering again")
            render()
        }
    }

    private fun refreshSuggestions() {
        keepKeysOnScreen()
        val bar = suggestBar ?: return
        bar.removeAllViews()
        // Hidden only where suggestions must not exist (passwords, emails, URLs) or another panel owns the space.
        val hidden = suggestionsOff || panel != null || activeTimer() != null
        bar.visibility = if (hidden) View.GONE else View.VISIBLE
        if (hidden) return
        bar.minimumHeight = dp(44)
        val swipe = lastSwipe
        val before = textBefore()
        val partial = before.takeLastWhile { it.isLetter() || it == '\'' }
        val gap = if (before.isNotEmpty() && !before.last().isWhitespace()) " " else ""
        val picks: List<Pair<String, () -> Unit>> = when {
            // Right after a swipe: the other words it could have meant.
            swipe != null && swipe.second.isNotEmpty() -> swipe.second.map { alt ->
                alt to {
                    deleteBack(swipe.first.length + 1)
                    lastSwipe = null
                    insertWord(alt)
                }
            }
            partial.isNotEmpty() -> Words.suggest(before, store.learned()).map { word ->
                word to {
                    deleteBack(partial.length)
                    insertWord(word)
                }
            }
            else -> Words.suggest(before, store.learned()).map { word -> word to { insertWord("$gap$word") } }
        }
        val slots = 3
        for (slot in 0 until slots) {
            val pick = picks.getOrNull(slot)
            val view: View = if (pick == null) {
                View(this) // an empty slot keeps the other two where they were
            } else {
                button(pick.first) { lastSwipe = null; pick.second(); updateAutoCaps() }.tight().apply {
                    textSize = 15f
                    minimumHeight = dp(36)
                    minHeight = dp(36)
                    maxLines = 1
                }
            }
            bar.addView(view, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(2), dp(2), dp(2), dp(2))
            })
        }
    }

    private fun android.widget.Button.tight() = apply {
        minWidth = 0
        minimumWidth = 0
        setPadding(0, 0, 0, 0)
        textSize = 18f
    }

    private fun backspace() = backspaceStep(0)

    /**
     * The first press undoes the last correction, or removes the whole word a swipe just typed, or deletes one
     * character. Holding repeats quickly, then goes a word at a time.
     */
    private fun backspaceStep(repeats: Int) {
        lastEditAt = android.os.SystemClock.uptimeMillis()
        autoSpaced = false
        val swipe = lastSwipe
        val fix = lastFix
        lastSwipe = null
        lastFix = null
        when {
            repeats == 0 && fix != null && textBefore().endsWith(fix.fixed + fix.after) -> {
                // Put back exactly what he typed, and leave that word alone from now on.
                deleteBack(fix.fixed.length + fix.after.length)
                keepTyped = fix.typed
                insert(fix.typed)
            }
            repeats == 0 && swipe != null && textBefore().endsWith(swipe.first + " ") ->
                deleteBack(swipe.first.length + 1)
            Typing.backspaceDeletesWord(repeats) && !hasSelection() ->
                deleteBack(Typing.lastWordLength(textBefore()).coerceAtLeast(1))
            composing -> edit { it.dropLast(1) }
            // A real key press, so a selection, an emoji or a combined letter goes whole.
            else -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        }
        updateAutoCaps()
        scheduleSuggestions()
    }

    /** Acts on touch, then keeps repeating until the finger lifts. A plain click still works for screen readers. */
    @SuppressLint("ClickableViewAccessibility")
    private fun android.widget.Button.repeatWhileHeld(action: () -> Unit) = apply {
        val repeat = object : Runnable {
            override fun run() {
                action()
                postDelayed(this, 50)
            }
        }
        setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.isPressed = true
                    action()
                    view.postDelayed(repeat, 400)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.isPressed = false
                    view.removeCallbacks(repeat)
                }
            }
            true
        }
        // Stop if the key is removed mid-hold, for example when the keyboard closes.
        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) {
                v.removeCallbacks(repeat)
            }
        })
    }

    private fun showPanel(vararg views: View) {
        val scroll = ScrollView(this).apply {
            addView(column(*views))
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(260))
        }
        panel = scroll
        render()
    }

    // --- typing ---

    private fun type(value: String) {
        val c = value.first()
        val spaceWasAdded = autoSpaced
        autoSpaced = false
        lastSwipe = null
        if (c.isLetter()) shift = shift.afterLetter()
        keyboard?.shift = shift

        // Only the end of a word needs a look at the text before it.
        var before = if (c.isLetterOrDigit() || c == '\'') "" else textBefore()
        // A swipe or suggestion left a space after its word; punctuation closes it up ("hey ." becomes "hey.").
        if (spaceWasAdded && Typing.swallowsSpace(c) && before.length >= 2 && before.last() == ' ' &&
            before[before.length - 2].isLetterOrDigit()
        ) {
            deleteBack(1)
            before = before.dropLast(1)
        }
        if (!suggestionsOff && before.isNotEmpty()) {
            val word = before.takeLastWhile { it.isLetter() || it == '\'' }
            val startsWord = before.dropLast(word.length).lastOrNull()?.isLetterOrDigit() != true
            val fixed = if (word.isNotEmpty() && startsWord && word != keepTyped) AutoFix.fix(word) else null
            if (fixed != null) {
                deleteBack(word.length)
                insert(fixed + value)
                lastFix = Fix(word, fixed, value) // after the insert, which clears it
                keepTyped = null
                updateAutoCaps()
                return
            }
            // A finished word is learned so it is suggested next time.
            before.takeLastWhile { it.isLetter() }.takeIf { it.isNotEmpty() }?.let(store::learn)
        }
        keepTyped = null
        insert(value)
        // Mid-word is never a sentence start, so skip the round trip to the app, unless the field wants ALL CAPS.
        if (!(c.isLetterOrDigit() || c == '\'') || capsEverywhere()) updateAutoCaps()
    }

    /** A second tap on the space bar right after a word turns the first space into a full stop. */
    private fun space() {
        val now = android.os.SystemClock.uptimeMillis()
        if (!suggestionsOff && now - lastSpaceAt < DOUBLE_SPACE_MS && Typing.doubleSpacePeriod(textBefore())) {
            autoSpaced = false
            lastSwipe = null
            deleteBack(1)
            insert(". ")
            lastSpaceAt = 0
            updateAutoCaps()
            return
        }
        type(" ")
        lastSpaceAt = now
    }

    private fun enter() {
        autoSpaced = false
        lastSwipe = null
        lastFix = null
        if (composing) return send()
        val options = currentInputEditorInfo?.imeOptions ?: 0
        val action = options and EditorInfo.IME_MASK_ACTION
        val performs = options and EditorInfo.IME_FLAG_NO_ENTER_ACTION == 0 &&
            action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED
        if (performs) {
            currentInputConnection?.performEditorAction(action)
            if (action == EditorInfo.IME_ACTION_SEND) markSent()
        } else {
            lastEditAt = android.os.SystemClock.uptimeMillis()
            currentInputConnection?.commitText("\n", 1)
            updateAutoCaps()
        }
    }

    private fun markSent() {
        if (store.tier.lockout != Lockout.NONE) store.setSentAt(chatKey, System.currentTimeMillis())
    }

    /** The result panel is kept, so the replies are there when the wait ends. */
    private fun startWait() {
        val wait = pendingWait?.takeIf { it.chat == chatKey } ?: return
        val minutes = if (store.shortTimer) 1 else replyWait(wait.herMinutes)
        store.startTimer(wait.chat, System.currentTimeMillis() + minutes * 60_000L, wait.messageHash)
        pendingWait = null
        render()
    }

    private fun duration(minutes: Int) = when {
        minutes < 60 -> "$minutes min"
        minutes % 60 == 0 -> "${minutes / 60} h"
        else -> "${minutes / 60} h ${minutes % 60} min"
    }

    private fun waitViews(result: Analysis, messageHash: Int): List<View> {
        val lockout = store.tier.lockout
        pendingWait = null
        if (lockout == Lockout.NONE) return emptyList()
        if (lockout == Lockout.TIMER && store.waitedFor(chatKey, messageHash)) {
            return listOf(text("⏱ Wait served. Send when you're ready.", color = GREEN))
        }
        val sinceSent = store.sentAt(chatKey)?.let { ((System.currentTimeMillis() - it) / 60_000).toInt() }
        val source = when {
            result.herReplyMinutes != null -> "from the timestamps"
            sinceSent != null -> "since you last sent"
            else -> "set how long she took"
        }
        val wait = Wait(chatKey, messageHash, result.herReplyMinutes ?: sinceSent ?: 30)
        val label = text("", 16f, YELLOW)
        val start = button("") { startWait() }.primary()
        fun update() {
            label.text = "⏱ She took ${duration(wait.herMinutes)} ($source). Wait ${duration(replyWait(wait.herMinutes))}."
            start.text = "Start ${duration(replyWait(wait.herMinutes))} wait"
        }
        update()
        fun adjust(name: String, value: (Int) -> Int) = button(name) {
            wait.herMinutes = value(wait.herMinutes).coerceIn(1, 7 * 24 * 60)
            update()
        }.tight()
        val adjusters = listOf(
            row(listOf(adjust("5m") { 5 }, adjust("30m") { 30 }, adjust("1h") { 60 }, adjust("3h") { 180 }, adjust("1d") { 1440 })),
            row(listOf(adjust("−10") { it - 10 }, adjust("−1") { it - 1 }, adjust("+1") { it + 1 }, adjust("+10") { it + 10 })),
        )
        if (lockout != Lockout.TIMER) return listOf(label) + adjusters
        pendingWait = wait
        return listOf(label) + adjusters + start + text("Replies unlock after the wait.", 13f, MUTED)
    }

    private fun nextConversation() {
        val names = store.conversations
        if (names.isEmpty()) {
            showPanel(text("Add your matches' names in the Munch app, then tap here to pick one."))
            return
        }
        store.conversation = names[(names.indexOf(store.conversation) + 1) % names.size]
        panel = null
        pendingWait = null
        render()
    }

    // --- AI ---

    private fun clipboardText(): String? = getSystemService(ClipboardManager::class.java)
        .primaryClip?.takeIf { it.itemCount > 0 }
        ?.getItemAt(0)?.coerceToText(this)?.toString()?.trim()?.takeIf { it.isNotEmpty() }

    /** What to coach on: the screen when screen reading is on, else the copied text. */
    private fun analyze() {
        if (busy) return
        if (store.tier.wholeThread && ScreenReader.enabled && store.usage.canUse(store.tier, store.today()) &&
            store.groqKey != null && ScreenReader.read(app) != null
        ) {
            return analyzeThread()
        }
        val screen = ScreenReader.read(app)?.let { transcript(it.items, it.left, it.right) }
        when {
            screen != null -> analyze(screen, "the screen")
            ScreenReader.enabled -> showPanel(text("Couldn't read this screen. Copy her message instead."), copiedButton())
            else -> showPanel(
                text("To read the chat for you, Munch needs screen reading turned on."),
                button("Turn on screen reading") {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.primary(),
                copiedButton(),
            )
        }
    }

    private fun analyzeThread() {
        val startedIn = chatKey
        val progress = text("Reading the whole thread…", 16f, YELLOW)
        busy = true
        readingThread = true
        showPanel(progress, button("Stop here and analyze") { ScreenReader.finishThread() })
        // Let the keyboard settle at its new height before the first page is read.
        main.postDelayed({
            if (!readingThread || startedIn != chatKey) {
                busy = false
                readingThread = false
                return@postDelayed
            }
            val started = ScreenReader.readThread(
                app,
                onProgress = { progress.text = "Reading the whole thread… $it lines" },
                onDone = done@{ thread ->
                    if (!readingThread) return@done // cancelled while scrolling back down
                    busy = false
                    readingThread = false
                    if (startedIn == chatKey && thread.isNotBlank()) analyze(thread, "the whole thread") else render()
                },
            )
            if (!started) {
                busy = false
                readingThread = false
            }
        }, 400)
    }

    private fun copiedButton() =button("Analyze copied text") {
        val copied = clipboardText()
        if (copied == null) showPanel(text("Nothing copied yet.")) else analyze(copied, "your copied text")
    }

    private fun analyze(chat: String, source: String) {
        val tier = store.tier
        // The wait belongs to her last message, however much of the chat is on screen.
        val lastHers = chat.lines().lastOrNull { it.startsWith("Her:") } ?: chat
        val conversation = if (tier.historyDays > 0) store.conversation else ""
        overLock = false
        val notes = if (conversation.isEmpty()) null else store.notes(chatKey)
        val prompt = Coach.analysisPrompt(
            tier, chat, store.historyWith(conversation), store.tone(conversation), notes, store.style,
        )
        ask(prompt, parse = { Coach.parseAnalysis(it, tier) }) { result ->
            val entry = Entry(conversation, System.currentTimeMillis(), chat.takeLast(2000), result.score, result.interest)
            store.add(entry)
            if (conversation.isNotEmpty()) result.tone?.let { store.setTone(conversation, it) }
            val read = "Read from $source: “${chat.lines().last().take(80)}”"
            showResult(result, entry.timeMs, lastHers.hashCode(), read)
            val results = panel
            if (tier.questionsPerThread > 0 && results != null) {
                val advice = "score ${result.score}, ${result.tip} ${result.exit?.reason.orEmpty()}"
                session = Session(chatKey, chat, advice, results)
                render() // adds the Ask button
            }
        }
    }

    private fun opener() {
        val profile = ScreenReader.read(app)?.items?.joinToString("\n") { it.text }
            ?: clipboardText()
            ?: return showPanel(text("Open her profile or copy something from it, then tap Opener."))
        ask(Coach.openerPrompt(profile, store.style), parse = Coach::parseOpeners) { openers ->
            pendingWait = null
            showPanel(text("Tap one to insert"), *openers.map(::replyButton).toTypedArray())
        }
    }

    /** One request at a time. A use is only counted when a result comes back. */
    private fun <T> ask(prompt: Prompt, parse: (String) -> T, onResult: (T) -> Unit) {
        if (busy) return
        val tier = store.tier
        if (!store.usage.canUse(tier, store.today())) {
            return showPanel(text("That's all ${tier.dailyLimit} for today on ${tier.label}. It resets tomorrow."))
        }
        val key = store.groqKey ?: return showPanel(text("Add your Groq key in the Munch app first."))
        val startedIn = app to store.conversation
        busy = true
        showPanel(text("Reading the room…"))
        worker.execute {
            val result = runCatching { parse(Groq.chat(key, prompt)) }
            main.post {
                busy = false
                if (result.isSuccess) store.usage = store.usage.record(store.today())
                // Never offer a reply meant for one chat inside another.
                if (startedIn != app to store.conversation) {
                    panel = null
                    render()
                } else {
                    result.fold(onResult) { showPanel(text(it.message ?: "Something went wrong. Try again.")) }
                }
            }
        }
    }

    private fun showResult(result: Analysis, entryTime: Long, messageHash: Int, read: String) {
        val tier = store.tier
        val views = mutableListOf<View>(
            text("Score ${result.score}/100 · interest ${result.interest}", 18f),
            text(read, 12f, MUTED),
        )
        result.exit?.let {
            val verdict = if (it.walkAway) "🚪 Walk away. Don't reply." else "✅ Worth staying in."
            views += text("$verdict ${it.reason}").apply { setTextColor(PINK) }
        }
        if (result.signals.isNotEmpty()) views += text(result.signals.joinToString("\n") { "• $it" })
        if (result.tip.isNotBlank()) views += text("💡 ${result.tip}")
        if (result.replies.isEmpty()) {
            pendingWait = null
            views += text("No reply recommended.", 16f, PINK)
        } else {
            views += waitViews(result, messageHash)
            views += result.replies.map(::replyButton)
        }
        if (tier.questionsPerThread > 0) {
            views += button("💬 Missing something? Ask Munch") { compose() }.primary()
        }
        views += text("Later, how did it go?", color = MUTED)
        // Every tier can report a date; the other outcomes only feed the score.
        val outcomes = if (tier.coaching) Outcome.entries else listOf(Outcome.DATE)
        views += row(outcomes.map { outcome ->
            button(outcome.label) {
                store.setOutcome(entryTime, outcome)
                val unlocked = outcome == Outcome.DATE && !store.dateWon
                if (outcome == Outcome.DATE) store.dateWon = true
                showPanel(text(
                    if (unlocked) "🎉 First date! You unlocked a game. Open the Munch app." else "Logged.",
                    18f, YELLOW,
                ))
            }
        })
        showPanel(*views.toTypedArray())
    }

    private fun replyButton(reply: String): View = button(reply) {
        if (activeTimer() != null) return@button close() // still waiting: nothing goes in
        if (pendingWait?.chat == chatKey) return@button startWait()
        currentInputConnection?.commitText(reply, 1)
        markSent()
        // Back to the keys so the reply can be edited; the result stays one Analyze away.
        panel = null
        render()
    }

    private companion object {
        /** Two space taps within this long make a full stop. */
        const val DOUBLE_SPACE_MS = 1100L

        /** An edit by Munch is echoed back by the system within this long. */
        const val ECHO_MS = 300L
    }
}
