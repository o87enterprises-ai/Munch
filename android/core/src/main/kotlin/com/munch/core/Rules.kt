package com.munch.core

import kotlin.math.roundToInt

private const val DAY_MS = 86_400_000L
private const val NO_CAP = Int.MAX_VALUE

enum class Lockout { NONE, SUGGEST, TIMER }

/** The tier table. Every feature gate reads from here. */
enum class Tier(
    val label: String,
    val price: String,
    val dailyLimit: Int,
    val historyDays: Int,
    val lockout: Lockout,
    /** Account score, exit advice, bad boy openers. */
    val coaching: Boolean,
    val toneBuilding: Boolean,
) {

    FREE("Free", "$0", 3, 0, Lockout.NONE, false, false),
    PRO("Pro", "$0.99", 10, 3, Lockout.SUGGEST, false, false),
    PREMIUM("Premium", "$9.99", NO_CAP, 7, Lockout.TIMER, true, false),
    UNLIMITED("Unlimited", "$19.99", NO_CAP, NO_CAP, Lockout.TIMER, true, true);

    /** Scroll up and read the whole thread instead of only what is on screen. */
    val wholeThread get() = this == PREMIUM || this == UNLIMITED

    /** The reply voices (mysterious, bad boy, ...). Every paid tier, never Free. */
    val tones get() = this != FREE

    /** Questions he can type to the coach about one thread. */
    val questionsPerThread
        get() = when (this) {
            FREE, PRO -> 0
            PREMIUM -> 3
            UNLIMITED -> NO_CAP
        }
}

/** Analyzes used on one local calendar day. */
data class Usage(val day: Long, val count: Int) {
    private fun countOn(today: Long) = if (day == today) count else 0

    fun canUse(tier: Tier, today: Long) = countOn(today) < tier.dailyLimit

    fun record(today: Long) = Usage(today, countOn(today) + 1)
}

enum class Outcome(val label: String, val weight: Double) {
    REPLIED("She replied", 0.6),
    NUMBER("Got number", 0.9),
    DATE("Date set", 1.0),
    GHOSTED("Ghosted", 0.0),
}

data class Entry(
    val conversation: String,
    val timeMs: Long,
    val chat: String,
    val score: Int,
    val interest: String,
    val outcome: Outcome? = null,
)

fun retain(entries: List<Entry>, tier: Tier, nowMs: Long): List<Entry> = when (tier.historyDays) {
    0 -> emptyList()
    NO_CAP -> entries
    else -> entries.filter { it.timeMs >= nowMs - tier.historyDays * DAY_MS }
}

data class ReplyTimer(val app: String, val untilMs: Long) {
    fun remainingMs(nowMs: Long) = (untilMs - nowMs).coerceAtLeast(0)

    fun blocks(tier: Tier, currentApp: String, nowMs: Long) =
        tier.lockout == Lockout.TIMER && currentApp == app && remainingMs(nowMs) > 0
}

private const val MAX_HER_MINUTES = 7 * 24 * 60

/** Wait as long as she took, plus 10%, rounded up. Never look eager. */
fun replyWait(herMinutes: Int): Int = (herMinutes.coerceIn(0, MAX_HER_MINUTES) * 11 + 9).div(10).coerceAtLeast(1)

data class Grade(val score: Int, val letter: String, val guidance: String)

const val GRADE_MIN_OUTCOMES = 3

/** Null until there is enough to judge. */
fun grade(entries: List<Entry>): Grade? {
    val outcomes = entries.mapNotNull { it.outcome }
    if (outcomes.size < GRADE_MIN_OUTCOMES) return null

    val score = (10 + 90 * outcomes.sumOf { it.weight } / outcomes.size).roundToInt()
    val letter = when {
        score >= 90 -> "A"
        score >= 75 -> "B"
        score >= 60 -> "C"
        score >= 45 -> "D"
        else -> "F"
    }
    val ghostRate = outcomes.count { it == Outcome.GHOSTED }.toDouble() / outcomes.size
    val guidance = when {
        ghostRate >= 0.5 -> "Half or more go quiet. Send less, shorter, and stop chasing."
        outcomes.none { it == Outcome.NUMBER || it == Outcome.DATE } ->
            "You get replies but never close. Ask for the number or the date."
        score >= 75 -> "Working. Keep your pace and keep asking to meet."
        else -> "Some land. Match her effort and move to a plan sooner."
    }
    return Grade(score, letter, guidance)
}
