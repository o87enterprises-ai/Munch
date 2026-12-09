package com.munch.core

/**
 * How typing should behave, kept apart from the views so it can be tested. The keyboard asks these questions;
 * none of it touches Android.
 */
object Typing {
    /** True when the next letter starts a sentence: empty field, a new line, or after . ! ? and a space. */
    fun sentenceStart(before: String): Boolean {
        if (before.isEmpty() || before.last() == '\n') return true
        val trimmed = before.trimEnd(' ')
        if (trimmed.length == before.length) return false // "3.14" or a word still being typed
        if (trimmed.isEmpty() || trimmed.last() == '\n') return true
        return trimmed.last() in ".!?"
    }

    /** A second space right after a word turns the first into ". ". [before] ends with the word and one space. */
    fun doubleSpacePeriod(before: String): Boolean =
        before.length >= 2 && before.last() == ' ' && before[before.length - 2].let { it.isLetterOrDigit() }

    /** Punctuation that closes up the space a suggestion or swipe added after the word. */
    fun swallowsSpace(c: Char) = c in ",.!?;:"

    /** How many characters one "delete word" removes: trailing spaces, then the word (or punctuation run) before. */
    fun lastWordLength(before: String): Int {
        var i = before.length
        while (i > 0 && before[i - 1].isWhitespace()) i--
        if (i == 0) return before.length
        val word = before[i - 1].let { it.isLetterOrDigit() || it == '\'' }
        while (i > 0 && !before[i - 1].isWhitespace() && (before[i - 1].let { it.isLetterOrDigit() || it == '\'' }) == word) i--
        return before.length - i
    }

    /** First press deletes one character; holding repeats, quickly at first, then a word at a time. */
    const val BACKSPACE_FIRST_REPEAT_MS = 380L

    fun backspaceIntervalMs(repeats: Int): Long = if (repeats < BACKSPACE_WORD_AFTER) 55L else 140L

    fun backspaceDeletesWord(repeats: Int): Boolean = repeats >= BACKSPACE_WORD_AFTER

    private const val BACKSPACE_WORD_AFTER = 14
}

/** Fixes the few mistakes nobody means: missing apostrophes, a lowercase "i", and a handful of habitual typos. */
object AutoFix {
    private val fixes = mapOf(
        "i" to "I", "im" to "I'm", "i'm" to "I'm", "ive" to "I've", "i've" to "I've", "i'll" to "I'll", "i'd" to "I'd",
        "dont" to "don't", "cant" to "can't", "wont" to "won't", "didnt" to "didn't", "doesnt" to "doesn't",
        "isnt" to "isn't", "wasnt" to "wasn't", "arent" to "aren't", "werent" to "weren't",
        "couldnt" to "couldn't", "shouldnt" to "shouldn't", "wouldnt" to "wouldn't",
        "havent" to "haven't", "hasnt" to "hasn't", "hadnt" to "hadn't",
        "youre" to "you're", "theyre" to "they're", "thats" to "that's", "whats" to "what's",
        "theres" to "there's", "heres" to "here's", "youve" to "you've", "youll" to "you'll", "weve" to "we've",
        "teh" to "the", "thier" to "their", "becuase" to "because", "definately" to "definitely",
        "wierd" to "weird", "alot" to "a lot", "tomorow" to "tomorrow", "recieve" to "receive",
    )

    /** The corrected form of a finished [word], or null when it needs no fix. Keeps his capitalisation. */
    fun fix(word: String): String? {
        if (word.isEmpty()) return null
        val target = fixes[word.lowercase()] ?: return null
        val shouting = word.length > 1 && word.all { it.isUpperCase() || it == '\'' }
        // "IM" or "TEH" could be an acronym or a joke; only longer shouted words are safe to carry across.
        if (shouting && word.length <= 2) return null
        val shaped = when {
            shouting -> target.uppercase()
            word.first().isUpperCase() -> target.replaceFirstChar { it.uppercase() }
            else -> target
        }
        return shaped.takeIf { it != word }
    }
}

/** Layouts and the extra characters under a long press. */
object KeyRows {
    val letters = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
    const val DIGITS = "1234567890"

    /** Two symbol pages. Row three is only seven keys wide: the page switch and backspace take the rest. */
    val symbols = listOf(
        listOf("1234567890", "@#$%&-+()/", "*\"':;!?"),
        listOf("~`|•√π÷×¶∆", "£¢€¥^°={}\\", "[]<>©®™"),
    )

    private val under = mapOf(
        'a' to "àáâäæãå", 'e' to "èéêëē", 'i' to "ìíîïī", 'o' to "òóôöœõø", 'u' to "ùúûüū",
        'c' to "çćč", 'n' to "ñń", 's' to "ßśš", 'y' to "ýÿ", 'z' to "žźż", 'l' to "ł", 'd' to "ð",
        '.' to "?!,:;'\"", ',' to "'\";:-!?",
        '-' to "–—•", '$' to "£€¥¢", '!' to "¡", '?' to "¿", '"' to "“”«»", '\'' to "‘’",
        '%' to "‰", '=' to "≠≈", '+' to "±", '0' to "°",
    )

    /**
     * What a long press offers on [c], in the order shown. On the top letter row the digit comes first, so a
     * press-and-hold types the number without sliding.
     */
    fun alternates(c: Char, topRowIndex: Int = -1): List<String> {
        val digit = if (topRowIndex in DIGITS.indices) listOf(DIGITS[topRowIndex].toString()) else emptyList()
        return digit + under[c.lowercaseChar()].orEmpty().map { it.toString() }
    }
}
