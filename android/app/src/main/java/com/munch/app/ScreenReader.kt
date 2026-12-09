package com.munch.app

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import com.munch.core.Coach
import com.munch.core.ScreenText
import com.munch.core.mergeOlder
import com.munch.core.transcript

/**
 * Opt-in accessibility service. It watches nothing: the screen is read (and, on the top tiers,
 * scrolled) only when the user taps Analyze or Opener on the keyboard.
 */
class ScreenReader : AccessibilityService() {
    class Screen(val items: List<ScreenText>, val left: Int, val right: Int)

    override fun onServiceConnected() {
        instance = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    private fun rootOf(app: String): AccessibilityNodeInfo? =
        rootInActiveWindow?.takeIf { it.packageName?.toString() == app }
            ?: windows.mapNotNull { it.root }.firstOrNull { it.packageName?.toString() == app }

    /** The message list is the scrollable area holding the most text; that leaves out headers and input bars. */
    private fun listIn(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val lists = mutableListOf<AccessibilityNodeInfo>()
        walk(root) { if (it.isScrollable) lists += it }
        return lists.maxByOrNull { texts(it).size }
    }

    private fun read(app: String): Screen? {
        val root = rootOf(app) ?: return null
        val list = listIn(root) ?: root
        val items = texts(list).ifEmpty { texts(root) }
        val bounds = Rect().also(list::getBoundsInScreen)
        return items.takeIf { it.isNotEmpty() }?.let { Screen(it, bounds.left, bounds.right) }
    }

    /** False when there is nothing further to scroll to. */
    private fun scroll(app: String, up: Boolean): Boolean {
        val list = rootOf(app)?.let(::listIn) ?: return false
        val visual = if (up) AccessibilityAction.ACTION_SCROLL_UP else AccessibilityAction.ACTION_SCROLL_DOWN
        val action = when {
            visual in list.actionList -> visual.id
            up -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            else -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        }
        return list.performAction(action)
    }

    private fun lines(app: String): List<String> =
        read(app)?.let { transcript(it.items, it.left, it.right).lines() }.orEmpty()

    /** One pass up the thread and back down. Everything runs on the main thread between short pauses. */
    private inner class ThreadRead(
        private val app: String,
        private val onProgress: (Int) -> Unit,
        private val onDone: (String) -> Unit,
    ) {
        private val handler = Handler(Looper.getMainLooper())
        private var collected = emptyList<String>()
        private var scrolled = 0
        private var stale = 0
        private var finished = false

        fun start() {
            collected = lines(app)
            up()
        }

        /** Stop where we are, return to the newest message and report nothing. */
        fun cancel() {
            if (finished) return
            finished = true
            handler.removeCallbacksAndMessages(null)
            down(scrolled + 2) {}
        }

        /** Stop scrolling up and coach on what was collected. */
        fun finish() {
            if (finished) return
            finished = true
            handler.removeCallbacksAndMessages(null)
            down(scrolled + 2) { onDone(collected.joinToString("\n")) }
        }

        private fun up() {
            val enough = scrolled >= MAX_PAGES || collected.sumOf { it.length } >= Coach.MAX_INPUT
            if (enough || !scroll(app, up = true)) return finish()
            scrolled++
            // Give the app time to draw, and to fetch older messages.
            handler.postDelayed({
                val merged = mergeOlder(lines(app), collected)
                stale = if (merged.size > collected.size) 0 else stale + 1
                collected = merged
                onProgress(collected.size)
                if (stale >= 2) finish() else up()
            }, PAGE_DELAY_MS)
        }

        private fun down(remaining: Int, then: () -> Unit) {
            if (remaining <= 0 || !scroll(app, up = false)) return then()
            handler.postDelayed({ down(remaining - 1, then) }, RETURN_DELAY_MS)
        }
    }

    private fun texts(node: AccessibilityNodeInfo): List<ScreenText> {
        val found = mutableListOf<ScreenText>()
        walk(node) {
            val text = it.text?.toString()
            if (!text.isNullOrBlank() && it.isVisibleToUser && !it.isEditable && !it.isPassword) {
                val r = Rect().also(it::getBoundsInScreen)
                found += ScreenText(text, r.left, r.right, r.top)
            }
        }
        return found
    }

    private fun walk(node: AccessibilityNodeInfo, depth: Int = 0, visit: (AccessibilityNodeInfo) -> Unit) {
        if (depth > 60) return
        visit(node)
        for (i in 0 until node.childCount) node.getChild(i)?.let { walk(it, depth + 1, visit) }
    }

    companion object {
        private const val MAX_PAGES = 40
        private const val PAGE_DELAY_MS = 600L
        private const val RETURN_DELAY_MS = 250L

        private var instance: ScreenReader? = null
        private var running: ScreenReader.ThreadRead? = null

        val enabled get() = instance != null

        /** Null when the service is off or [app] shows no text. */
        fun read(app: String): Screen? = instance?.read(app)

        /** Scrolls up to collect the thread, then returns to the bottom. False when the service is off. */
        fun readThread(app: String, onProgress: (Int) -> Unit, onDone: (String) -> Unit): Boolean {
            val reader = instance ?: return false
            running?.cancel()
            running = reader.ThreadRead(app, onProgress, onDone).also { it.start() }
            return true
        }

        fun finishThread() {
            running?.finish()
        }

        fun cancelThread() {
            running?.cancel()
            running = null
        }
    }
}
