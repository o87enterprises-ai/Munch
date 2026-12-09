package com.munch.core

/** A piece of text on screen and its horizontal position. */
data class ScreenText(val text: String, val left: Int, val right: Int, val top: Int)

private val TIME = Regex("""\d{1,2}:\d{2}|^(today|yesterday|mon|tue|wed|thu|fri|sat|sun)\b""", RegexOption.IGNORE_CASE)

/**
 * Joins a page read after scrolling up with the lines already collected, dropping what both show.
 * Date chips that float at the top of a page are ignored while matching.
 */
fun mergeOlder(older: List<String>, newer: List<String>): List<String> {
    val chips = newer.takeWhile { it.startsWith("[time]") }.size
    for (skip in listOf(0, chips).distinct()) {
        val rest = newer.drop(skip)
        val overlap = (minOf(older.size, rest.size) downTo 1).firstOrNull { older.takeLast(it) == rest.take(it) }
        if (overlap != null) return older + rest.drop(overlap)
    }
    return older + newer
}

/**
 * Turns a message list into "Her:" / "Me:" lines. Chat apps put their bubbles on the left and yours
 * on the right; [listLeft] and [listRight] are the edges of the list.
 */
fun transcript(items: List<ScreenText>, listLeft: Int, listRight: Int): String {
    val width = listRight - listLeft
    return items.sortedBy { it.top }.mapNotNull { item ->
        val text = item.text.replace('\n', ' ').trim()
        if (text.isEmpty()) return@mapNotNull null
        val leftGap = item.left - listLeft
        val rightGap = listRight - item.right
        when {
            text.length < 30 && TIME.containsMatchIn(text) -> "[time] $text"
            rightGap - leftGap > width / 10 -> "Her: $text"
            leftGap - rightGap > width / 10 -> "Me: $text"
            else -> text
        }
    }.joinToString("\n")
}
