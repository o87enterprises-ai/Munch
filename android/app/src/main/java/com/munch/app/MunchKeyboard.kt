package com.munch.app

import android.annotation.SuppressLint
import android.content.ClipboardManager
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
import com.munch.core.Analysis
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
    private var symbols = false
    private var emojiOpen = false
    private var suggestBar: LinearLayout? = null
    private var suggestionsOff = false

    /** The word the last swipe typed and the other words it could have meant. */
    private var lastSwipe: Pair<String, List<String>>? = null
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

    override fun onCreate() {
        super.onCreate()
        store = Store(this)
    }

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
                view.setPadding(0, 0, 0, insets.systemWindowInsetBottom)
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
            symbols = type and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_NUMBER
            emojiOpen = false
            lastSwipe = null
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
        render()
        // Words spoken in the voice screen are typed once the keyboard is back.
        Voice.pending?.let { heard ->
            Voice.pending = null
            main.post { insert("$heard ") }
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        main.removeCallbacks(tick)
        cancelThreadRead()
        super.onFinishInputView(finishingInput)
    }

    override fun onDestroy() {
        main.removeCallbacks(tick)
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
        main.post(::refreshSuggestions)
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
        val box = text(asking.draft.ifEmpty { "Tell it what it's missing, or ask…" } + "▏", 16f).apply {
            setTextColor(if (asking.draft.isEmpty()) MUTED else 0xFFFFFFFF.toInt())
            setBackgroundColor(INPUT)
            minLines = 2
            maxLines = 4
            gravity = android.view.Gravity.BOTTOM
        }
        return column(
            row(listOf(text(title, 14f, YELLOW), button("Send") { send() }.primary()), listOf(3f, 1f)),
            box,
        )
    }

    private fun edit(change: (String) -> String) {
        val asking = session ?: return
        asking.draft = change(asking.draft).take(1000)
        render()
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
                    button("space") { type(" ") }.tight(),
                    button("⌫") { backspace() }.tight().repeatWhileHeld(::backspace),
                ),
                listOf(1.5f, 5f, 1.5f),
            ),
        )
    }

    private fun keys(): View {
        if (emojiOpen) return emojiKeys()
        val rows = if (symbols) {
            listOf("1234567890", "@#$%&-+()/", "*\"':;!?_=")
        } else {
            listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
        }
        val views = rows.mapIndexed { index, letters ->
            val keys = letters.map { c ->
                val label = if (shift.upper && !symbols) c.uppercaseChar().toString() else c.toString()
                button(label) { type(label) }.tight().also { if (!symbols) it.tag = c }
            }.toMutableList<View>()
            val weights = MutableList(keys.size) { 1f }
            if (index == 2) {
                if (!symbols) {
                    val label = when (shift) { Shift.OFF -> "⇧"; Shift.ONCE -> "⬆"; Shift.LOCK -> "⇪" }
                    keys.add(0, button(label) { tapShift() }.tight().apply {
                        if (shift != Shift.OFF) setTextColor(YELLOW)
                    })
                    weights.add(0, 1.5f)
                }
                keys.add(button("⌫") { backspace() }.tight().repeatWhileHeld(::backspace))
                weights.add(1.5f)
            }
            row(keys, weights)
        }
        val bottom = row(
            listOf(
                button(if (symbols) "abc" else "123") { symbols = !symbols; render() }.tight(),
                button("😎") { emojiOpen = true; render() }.tight(),
                button("🎤") { listen() }.tight(),
                button(",") { type(",") }.tight(),
                button("space") { type(" ") }.tight(),
                button(".") { type(".") }.tight(),
                button("⏎") { enter() }.tight(),
            ),
            listOf(1.5f, 1f, 1f, 1f, 4f, 1f, 1.5f),
        )
        if (symbols) return column(*(views + bottom).toTypedArray())
        // Letters sit in a layer that turns a drag into a swipe; a plain tap still types.
        val letters = SwipeKeys(this, ::swiped).apply { views.forEach { addView(it) } }
        return column(letters, bottom)
    }

    private fun tapShift() {
        val now = android.os.SystemClock.uptimeMillis()
        shift = shift.tap(now - lastShiftTap < 400)
        lastShiftTap = now
        render()
    }

    private fun listen() {
        startActivity(Intent(this, VoiceActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // --- text in and out, into the app or into Munch's own question box ---

    private fun insert(value: String) {
        if (composing) edit { it + value } else currentInputConnection?.commitText(value, 1)
        main.post(::refreshSuggestions)
    }

    private fun deleteBack(count: Int) {
        if (composing) edit { it.dropLast(count) } else currentInputConnection?.deleteSurroundingText(count, 0)
    }

    private fun textBefore(): String =
        if (composing) session?.draft.orEmpty().takeLast(40)
        else currentInputConnection?.getTextBeforeCursor(40, 0)?.toString().orEmpty()

    private fun cased(word: String) = when (shift) {
        Shift.LOCK -> word.uppercase()
        Shift.ONCE -> word.replaceFirstChar { it.uppercase() }
        Shift.OFF -> word
    }

    private fun swiped(path: String) {
        val words = Words.swipe(path, store.learned())
        if (words.isEmpty()) return
        val before = textBefore()
        val gap = if (before.isNotEmpty() && !before.last().isWhitespace()) " " else ""
        val word = cased(words.first())
        val alternatives = words.drop(1).map(::cased)
        val upper = shift
        shift = shift.afterLetter()
        insert("$gap$word ")
        lastSwipe = word to alternatives
        if (upper == Shift.ONCE) render()
    }

    // --- predictions ---

    private fun refreshSuggestions() {
        val bar = suggestBar ?: return
        bar.removeAllViews()
        val hidden = suggestionsOff || panel != null || activeTimer() != null
        bar.visibility = if (hidden) View.GONE else View.VISIBLE
        if (hidden) return
        val swipe = lastSwipe
        val before = textBefore()
        val partial = before.takeLastWhile { it.isLetter() || it == '\'' }
        val picks: List<Pair<String, () -> Unit>> = when {
            swipe != null && swipe.second.isNotEmpty() -> swipe.second.map { alt ->
                alt to {
                    deleteBack(swipe.first.length + 1)
                    lastSwipe = null
                    insert("$alt ")
                }
            }
            partial.isNotEmpty() -> Words.complete(partial, store.learned()).map { word ->
                word to {
                    deleteBack(partial.length)
                    insert("$word ")
                }
            }
            else -> {
                val previous = before.trimEnd().takeLastWhile { it.isLetter() }
                val next = if (before.isBlank()) Words.starters else Words.next(previous)
                val gap = if (before.isNotEmpty() && !before.last().isWhitespace()) " " else ""
                next.map { word -> word to { insert("$gap$word ") } }
            }
        }
        if (picks.isEmpty()) {
            bar.visibility = View.GONE
            return
        }
        picks.forEach { (word, pick) ->
            val chip = button(word) { lastSwipe = null; pick() }.tight().apply { textSize = 15f; minimumHeight = dp(36); minHeight = dp(36) }
            bar.addView(chip, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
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

    private fun backspace() {
        lastSwipe = null
        if (composing) edit { it.dropLast(1) } else sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        main.post(::refreshSuggestions)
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
        lastSwipe = null
        val before = shift
        if (value.first().isLetter()) shift = shift.afterLetter()
        // A finished word is learned so it is suggested next time.
        if (!suggestionsOff && !value.first().isLetterOrDigit()) {
            textBefore().takeLastWhile { it.isLetter() }.takeIf { it.isNotEmpty() }?.let(store::learn)
        }
        insert(value)
        if (!composing && shift != before) render()
    }

    private fun enter() {
        if (composing) return send()
        val options = currentInputEditorInfo?.imeOptions ?: 0
        val action = options and EditorInfo.IME_MASK_ACTION
        val performs = options and EditorInfo.IME_FLAG_NO_ENTER_ACTION == 0 &&
            action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED
        if (performs) {
            currentInputConnection?.performEditorAction(action)
            if (action == EditorInfo.IME_ACTION_SEND) markSent()
        } else {
            currentInputConnection?.commitText("\n", 1)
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
}
