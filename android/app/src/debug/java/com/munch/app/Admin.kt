package com.munch.app

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.CheckBox
import android.widget.EditText
import android.widget.Toast
import com.munch.core.Entry
import com.munch.core.Outcome
import com.munch.core.Tier
import com.munch.core.Usage

private const val SAMPLE_CHAT = "Her: ok your dog is ridiculously cute\n" +
    "Me: he knows it, it's a problem\n" +
    "Her: haha does he come on dates or is he too busy\n" +
    "Her: asking for a friend"
private const val COLD_CHAT = "Me: hey how was your weekend?\nHer: good\nMe: do anything fun?\nHer: not really\n" +
    "Me: we should grab drinks sometime\nHer: maybe, super busy lately"
private const val SAMPLE_PROFILE = "Maya, 27. Climbs on weekends, terrible at karaoke, will judge your taco order."

/** Test tools. Lives in the debug source set, so release builds never contain it. */
fun adminViews(activity: Activity, store: Store, refresh: () -> Unit): List<View> = with(activity) {
    val tier = store.tier
    val left = if (tier.dailyLimit == Int.MAX_VALUE) {
        "no daily cap"
    } else {
        val used = if (store.usage.day == store.today()) store.usage.count else 0
        "$used of ${tier.dailyLimit} used today"
    }

    fun copy(value: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("sample", value))
        Toast.makeText(this, "Copied. Tap the box below, then Analyze or Opener.", Toast.LENGTH_SHORT).show()
    }

    val shortTimer = CheckBox(this).apply {
        text = "1 minute lockout timer"
        isChecked = store.shortTimer
        setOnCheckedChangeListener { _, checked -> store.shortTimer = checked }
    }
    val practice = EditText(this).apply {
        hint = "Practice chat: type here, ⏎ sends"
        inputType = EditorInfo.TYPE_CLASS_TEXT
        imeOptions = EditorInfo.IME_ACTION_SEND
        setOnEditorActionListener { view, _, _ ->
            view.text = ""
            true
        }
    }

    val matchData = store.conversation.takeIf { it.isNotEmpty() }?.let {
        "$it: ${store.historyWith(it).size} saved, tone: ${store.tone(it) ?: "none"}"
    } ?: "No match picked"

    listOf(
        text("ADMIN TEST PANEL", 20f).apply { setTextColor(PINK) },
        text("Tier: ${tier.label} · $left"),
        row(Tier.entries.map { t -> button(if (t == tier) "● ${t.label}" else t.label) { store.tier = t; refresh() } }),
        row(listOf(
            button("Reset daily count") { store.usage = Usage(0, 0); refresh() },
            button("End lockout") { store.endAllTimers(); refresh() },
            button(if (store.dateWon) "Lock game" else "Unlock game") { store.dateWon = !store.dateWon; refresh() },
        )),
        button("Reset question counts") { store.resetQuestions(); refresh() },
        shortTimer,
        button("Load sample match + history") {
            if (store.tier.historyDays == 0) {
                Toast.makeText(this, "Free saves nothing. Pick another tier first.", Toast.LENGTH_SHORT).show()
            } else {
                val name = "Maya (test)"
                store.conversations = (store.conversations + name).distinct()
                store.conversation = name
                val now = System.currentTimeMillis()
                listOf(Outcome.REPLIED, Outcome.NUMBER, Outcome.GHOSTED, Outcome.REPLIED).forEachIndexed { i, outcome ->
                    store.add(Entry(name, now - (4 - i) * 3_600_000L, SAMPLE_CHAT, 40 + i * 10, "medium", outcome))
                }
                refresh()
            }
        },
        row(listOf(
            button("Copy warm chat") { copy(SAMPLE_CHAT) },
            button("Copy cold chat") { copy(COLD_CHAT) },
            button("Copy profile") { copy(SAMPLE_PROFILE) },
        )),
        practice,
        text(matchData),
        button("Refresh") { refresh() },
    )
}
