package com.munch.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.munch.core.GRADE_MIN_OUTCOMES
import com.munch.core.Groq
import com.munch.core.KeyFeel
import com.munch.core.Outcome
import com.munch.core.grade
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private lateinit var store: Store

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        val tier = store.tier
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.logo)
            adjustViewBounds = true
            contentDescription = "Munch"
            layoutParams = LinearLayout.LayoutParams(dp(220), dp(220)).apply { gravity = Gravity.CENTER_HORIZONTAL }
        }
        val views = mutableListOf<View>(
            logo,
            text("The keyboard that coaches you while you text.", 14f, MUTED).apply { gravity = Gravity.CENTER },
            text("${tier.label} · ${tier.price}", 14f, YELLOW).apply { gravity = Gravity.CENTER },
        )

        if (store.dateWon) {
            views += button("🕹 Play Date Night Dash") {
                startActivity(Intent(this, GameActivity::class.java))
            }.primary()
        }

        if (tier.coaching) views.addAll(statsViews())
        if (tier.historyDays > 0) views.addAll(historyViews())

        val keyField = EditText(this).apply {
            hint = if (store.groqKey == null) "Paste your Groq API key" else "Key saved. Paste to replace."
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val keyStatus = text("")
        views += text("1. Your free Groq key", 18f)
        views += button("Get a key at console.groq.com") {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://console.groq.com/keys")))
        }
        views += keyField
        views += button("Check and save key") { saveKey(keyField.text.toString().trim(), keyStatus) }
        views += keyStatus

        views += text("2. Turn on the keyboard", 18f)
        views += button("Enable Munch Keyboard") { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
        views += button("Switch to Munch Keyboard") {
            getSystemService(InputMethodManager::class.java).showInputMethodPicker()
        }
        views += text("Typing feel", 18f)
        views += cycle("Number row", listOf("Off", "On"), { if (store.numberRow) 1 else 0 }) { store.numberRow = it == 1 }
        views += cycle("Key vibration", KeyFeel.vibrationLabels, { store.keyVibration }) { store.keyVibration = it }
        views += cycle("Key sound", KeyFeel.soundLabels, { store.keySound }) { store.keySound = it }
        views += cycle("Swipe trail", listOf("Off", "On"), { if (store.swipeTrail) 1 else 0 }) { store.swipeTrail = it == 1 }
        views += text(
            "Changes apply the next time the keyboard opens. If you feel no buzz, also check your phone's " +
                "vibration and touch settings.",
            13f, MUTED,
        )
        views += EditText(this).apply { hint = "Tap here and try the keyboard" }

        views += text("3. Let Munch read the chat", 18f)
        views += text(getString(R.string.screen_reader_description), 14f, MUTED)
        views += if (ScreenReader.enabled) {
            text("✓ Screen reading is on", 15f, GREEN)
        } else {
            button("Turn on screen reading") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }.primary()
        }
        views += text("Then open any chat and tap Analyze.")

        if (tier.historyDays > 0) {
            val nameField = EditText(this).apply { hint = "Match's name" }
            views += text("Add a match", 18f)
            views += nameField
            views += button("Add match") {
                val name = nameField.text.toString().replace('\n', ' ').trim()
                if (name.isNotEmpty()) {
                    store.conversations = (store.conversations + name).distinct()
                    store.conversation = name
                    render()
                }
            }
        }

        views += button("Delete all my data") {
            AlertDialog.Builder(this)
                .setMessage("Delete all history, matches and tone profiles from this phone?")
                .setPositiveButton("Delete") { _, _ -> store.deleteAllData(); render() }
                .setNegativeButton("Cancel", null)
                .show()
        }

        // Below the branding, above everything else.
        views.addAll(3, adminViews(this, store, ::render))

        setContentView(ScrollView(this).apply {
            setBackgroundColor(BACKGROUND)
            fitsSystemWindows = true
            addView(column(*views.toTypedArray()).apply { setPadding(dp(16), dp(16), dp(16), dp(16)) })
        })
    }

    /** A button that steps through [options] when tapped and saves the choice. It updates in place, so the keyboard stays up. */
    private fun cycle(title: String, options: List<String>, current: () -> Int, save: (Int) -> Unit): View {
        lateinit var choice: android.widget.Button
        fun caption() = "$title: ${options[current().coerceIn(0, options.lastIndex)]}"
        choice = button(caption()) {
            save((current() + 1) % options.size)
            choice.text = caption()
        }
        return choice
    }

    /** Score ring, success/failure and the "Try This" card, as in the original web design. */
    private fun statsViews(): List<View> {
        val entries = store.history()
        val grade = grade(entries)
        val outcomes = entries.mapNotNull { it.outcome }
        val success = if (outcomes.isEmpty()) 0 else outcomes.count { it != Outcome.GHOSTED } * 100 / outcomes.size
        val numbers = column(
            text("Success/Failure", 16f),
            text("● $success% Success", 14f, GREEN),
            text("${if (outcomes.isEmpty()) 0 else 100 - success}% Failure", 14f, PINK),
        )
        val ring = ScoreRing(this, grade?.score ?: 0, grade?.letter ?: "–")
        val stats = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(ring)
            addView(numbers)
        }
        val tip = grade?.guidance ?: "Log $GRADE_MIN_OUTCOMES outcomes from the keyboard to get your score."
        return listOf(card(stats), card(text("Try This:", 14f, MUTED), text(tip)))
    }

    private fun historyViews(): List<View> {
        val latest = store.history().filter { it.conversation.isNotEmpty() }
            .groupBy { it.conversation }
        val rows = store.conversations.map { name ->
            val entries = latest[name].orEmpty()
            val outcome = entries.lastOrNull { it.outcome != null }?.outcome
            val (status, color) = when {
                outcome == Outcome.GHOSTED -> "Ghosted" to CYAN
                outcome == Outcome.DATE -> "Date set" to GREEN
                outcome == Outcome.NUMBER -> "Got number" to GREEN
                entries.isEmpty() -> "New" to MUTED
                else -> "Active" to PINK
            }
            row(listOf(text(name), text(status, 14f, color).apply { gravity = Gravity.END }), listOf(2f, 1f))
        }
        val heading = text("CONVERSATION HISTORY", 12f, MUTED)
        val body = rows.ifEmpty { listOf(text("No conversations yet", 14f, MUTED)) }
        return listOf(card(heading, *body.toTypedArray()))
    }

    private fun saveKey(key: String, status: android.widget.TextView) {
        if (key.isEmpty()) return
        status.text = "Checking…"
        thread {
            val result = runCatching { Groq.validateKey(key) }
            runOnUiThread {
                result.fold(
                    onSuccess = {
                        store.groqKey = key
                        status.text = "Saved."
                    },
                    onFailure = { status.text = it.message },
                )
            }
        }
    }
}
