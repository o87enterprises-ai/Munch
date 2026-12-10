package com.munch.core

/** Voices for the drafted replies. Paid tiers only. Style, never insults or pressure; [Coach] rules still apply. */
enum class Tone(val label: String, val blurb: String, val directive: String) {
    MYSTERIOUS(
        "Mysterious", "Says less, leaves her curious",
        "short, understated and intriguing. Leave things unsaid, never over-explain, answer a question with a hint.",
    ),
    BAD_BOY(
        "Bad Boy", "Cocky, teasing, unbothered",
        "confident, mischievous and a little cocky. Tease her, never need her approval, never apologise for who he is.",
    ),
    PRETTY_BOY(
        "Pretty Boy", "Smooth, polished, charming",
        "smooth, polished and effortlessly charming. Sharp compliments delivered with style, relaxed and a bit vain.",
    ),
    COMEDIAN(
        "Comedian", "Makes her laugh first",
        "funny first: witty one-liners, absurd observations, self-aware jokes. Land a laugh before anything else.",
    ),
    PLAYFUL(
        "Playful", "Light banter and fun energy",
        "light, teasing and fun. Banter, playful challenges, upbeat energy, an emoji only when it adds something.",
    ),
    HARD_TO_GET(
        "Hard to Get", "Mr. Get Money: busy, high value",
        "a busy, high-value man focused on his goals. Warm but never eager, brief, never chases. She earns his " +
            "time and any plan happens on his terms. Calm, never cold or cruel.",
    );

    fun next(): Tone? = entries.getOrNull(ordinal + 1)

    companion object {
        /** Cycle order for a single button: none, then each tone, then back to none. */
        fun cycle(current: Tone?): Tone? = if (current == null) entries.first() else current.next()
    }
}

/** At most ten, all masculine. */
val MASCULINE_EMOJIS = listOf("💪", "😎", "😏", "🔥", "👊", "🤙", "🏋️", "🍺", "🦁", "🏆")

/** Shift is one-shot (sticky until the next letter); a quick second tap locks caps. */
enum class Shift {
    OFF, ONCE, LOCK;

    fun tap(quickSecondTap: Boolean) = when (this) {
        OFF -> ONCE
        ONCE -> if (quickSecondTap) LOCK else OFF
        LOCK -> OFF
    }

    fun afterLetter() = if (this == ONCE) OFF else this

    val upper get() = this != OFF
}

/** Word suggestions and swipe decoding, all on the device. */
object Words {
    private val common = (
        "the be to of and a in that have i it for not on with he as you do at this but his by from they we say " +
            "her she or an will my one all would there their what so up out if about who get which go me when make " +
            "can like time no just him know take people into year your good some could them see other than then " +
            "now look only come its over think also back after use two how our work first well way even new want " +
            "because any these give day most us is are was were am been being had has did does done said going got " +
            "here yes hey hi hello thanks thank please sorry love miss lol haha yeah yep nope okay ok cool nice " +
            "great awesome amazing beautiful pretty cute fun funny sweet gorgeous tonight tomorrow today weekend " +
            "later soon morning night evening dinner lunch coffee drink drinks wine beer food pizza movie movies " +
            "music song gym workout game games dog dogs cat cats travel trip beach home house place where why " +
            "while let lets tell talk text call phone number meet meeting date plan plans free busy tired sleep " +
            "wake job school really very much more many little big long still never always sometimes maybe " +
            "probably definitely actually honestly seriously exactly totally absolutely truly kinda gonna wanna " +
            "gotta should might must need needs feel feeling feels thought thoughts thing things something " +
            "anything everything nothing someone anyone everyone nobody try trying tried keep kept start started " +
            "stop wait waiting ask asked answer show same different better best worse worst bad hard easy " +
            "interesting boring weird crazy wild random serious sure right wrong true real different together " +
            "tell told told remember forget forgot believe hope wish wonder guess mean means meant sounds sound " +
            "looks looking looked sounds seems seem again already yet ever once twice around away down off " +
            "before during until since through between without within against another every each both few " +
            "family friend friends brother sister mom dad kids work working worked live living lived city town " +
            "life world week month year years hour hours minute minutes second right left far near close open " +
            "bar club party concert festival hike hiking run running walk walking drive driving flight " +
            "restaurant brunch breakfast dessert tacos sushi burger steak whiskey tequila gym lift lifting " +
            "sports football basketball soccer fishing hunting boxing fight fighting grind hustle money goals " +
            "business busy career boss own smile laugh laughing laughed kiss hug eyes face body style vibe " +
            "energy mood story stories picture pictures photo photos profile bio swipe match matched message " +
            "messages reply replied respond response ghost ghosted sorry honest honestly"
        ).split(' ').filter { it.isNotBlank() }.distinct()

    private val after = mapOf(
        "i" to listOf("am", "love", "think"),
        "you" to listOf("are", "look", "should"),
        "what" to listOf("are", "do", "about"),
        "how" to listOf("are", "was", "about"),
        "are" to listOf("you", "we", "there"),
        "do" to listOf("you", "we", "not"),
        "thank" to listOf("you", "god", "goodness"),
        "see" to listOf("you", "what", "if"),
        "let" to listOf("me", "us", "it"),
        "want" to listOf("to", "a", "some"),
        "going" to listOf("to", "out", "back"),
        "good" to listOf("morning", "night", "idea"),
        "wanna" to listOf("grab", "go", "see"),
        "this" to listOf("weekend", "is", "week"),
        "when" to listOf("are", "do", "is"),
        "sounds" to listOf("good", "fun", "great"),
        "the" to listOf("best", "same", "only"),
        "a" to listOf("little", "lot", "bit"),
        "to" to listOf("be", "see", "go"),
        "it" to listOf("is", "was", "would"),
        "is" to listOf("it", "a", "the"),
        "that" to listOf("is", "sounds", "was"),
        "and" to listOf("i", "then", "the"),
        "but" to listOf("i", "it", "you"),
        "so" to listOf("what", "how", "much"),
        "just" to listOf("a", "got", "want"),
        "not" to listOf("sure", "really", "bad"),
        "be" to listOf("there", "a", "able"),
        "have" to listOf("a", "to", "you"),
        "can" to listOf("you", "i", "we"),
        "will" to listOf("be", "you", "do"),
        "would" to listOf("you", "love", "be"),
        "my" to listOf("place", "favorite", "day"),
        "your" to listOf("place", "day", "favorite"),
        "we" to listOf("should", "can", "could"),
        "they" to listOf("are", "were", "said"),
        "hey" to listOf("there", "what", "how"),
        "thanks" to listOf("for", "so", "again"),
        "yeah" to listOf("i", "that", "it"),
        "lol" to listOf("that", "i", "you"),
        "haha" to listOf("yeah", "that", "i"),
        "no" to listOf("way", "problem", "worries"),
        "yes" to listOf("i", "please", "definitely"),
        "i'm" to listOf("so", "not", "just"),
        "don't" to listOf("know", "think", "worry"),
        "it's" to listOf("a", "not", "so"),
        "can't" to listOf("wait", "believe", "stop"),
        "that's" to listOf("so", "what", "funny"),
        "you're" to listOf("so", "a", "the"),
    )

    /** Fills the slots when nothing is known about the previous word, so the bar is never empty. */
    private val fallback = listOf("the", "I", "you", "and", "to")
    private val sentenceFallback = listOf("What", "How", "Haha")

    val starters = listOf("I", "You", "Hey")

    /** Words with an apostrophe. Matched without it, so "dont" and "don" both find "don't". */
    private val contractions = listOf(
        "I'm", "I've", "I'll", "I'd", "it's", "let's", "that's", "what's", "there's", "here's", "he's", "she's",
        "don't", "can't", "won't", "didn't", "doesn't", "isn't", "wasn't", "aren't", "weren't", "couldn't",
        "shouldn't", "wouldn't", "haven't", "hasn't", "hadn't", "you're", "they're", "you've", "you'll", "we've",
    )

    private fun key(word: String) = word.lowercase().replace("'", "")

    /** Up to [limit] completions of [prefix], learned words first, never the same word he already typed. */
    fun complete(prefix: String, learned: List<String> = emptyList(), limit: Int = 3): List<String> {
        if (prefix.isEmpty()) return emptyList()
        val p = prefix.lowercase()
        val letters = key(prefix)
        if (letters.isEmpty()) return emptyList()
        return (learned.asSequence() + common.asSequence() + contractions.asSequence())
            .filter { key(it).startsWith(letters) && it.lowercase() != p }
            .distinct().take(limit).map { match(prefix, it) }.toList()
    }

    /** Likely next words after [previous]; empty when nothing is known. */
    fun next(previous: String, limit: Int = 3): List<String> =
        after[previous.lowercase()].orEmpty().take(limit)

    /**
     * What the suggestion bar shows for the text before the cursor. Always the same three slots: completions while
     * a word is being typed (a correction first if the word is a known slip), else what usually comes next, else
     * sensible defaults, so the bar never goes empty between words.
     */
    fun suggest(before: String, learned: List<String> = emptyList(), limit: Int = 3): List<String> {
        val partial = before.takeLastWhile { it.isLetter() || it == '\'' }
        if (partial.isNotEmpty()) {
            val fix = AutoFix.fix(partial)
            val done = complete(partial, learned, limit)
            val words = (listOfNotNull(fix) + done).distinct().take(limit)
            // Nothing completes it (a name, a typo): offer the word as typed so it can still be finished with a tap.
            return words.ifEmpty { listOf(partial) }
        }
        val previous = before.trimEnd().takeLastWhile { it.isLetter() || it == '\'' }
        val words = if (Typing.sentenceStart(before)) starters + sentenceFallback else next(previous) + fallback
        return words.distinct().take(limit)
    }

    /**
     * Words a swipe could mean. [path] holds the letters the finger crossed, in order. A word fits when it starts
     * and ends on the path's first and last letter and its letters appear in order along the path.
     * Detours cost points, so the tidiest, most common word comes first.
     */
    fun swipe(path: String, learned: List<String> = emptyList(), limit: Int = 3): List<String> {
        val p = path.lowercase().filter { it in 'a'..'z' }.fold("") { acc, c -> if (acc.lastOrNull() == c) acc else acc + c }
        if (p.isEmpty()) return emptyList()
        // Contractions go first so "it's" beats "its" and "let's" beats "lets": that is what texting means.
        val pool = (learned + contractions + common).distinct()
        return pool.asSequence()
            .map { it to key(it) }
            .filter { (_, k) -> k.isNotEmpty() && (k.length > 1 || p.length == 1) }
            .filter { (_, k) -> k.first() == p.first() && k.last() == p.last() }
            .map { (word, k) -> word to k.fold("") { acc, c -> if (acc.lastOrNull() == c) acc else acc + c } }
            .filter { (_, collapsed) -> isSubsequence(collapsed, p) }
            .mapIndexed { index, (word, collapsed) -> word to index + 12 * (p.length - collapsed.length) }
            .sortedBy { it.second }
            .map { it.first }.take(limit).toList()
    }

    private fun isSubsequence(word: String, path: String): Boolean {
        var i = 0
        for (c in path) if (i < word.length && word[i] == c) i++
        return i == word.length
    }

    /** Keeps his capitalisation: "He" -> "Hello", "HE" -> "HELLO". */
    private fun match(typed: String, word: String) = when {
        typed.length > 1 && typed.all { it.isUpperCase() } -> word.uppercase()
        typed.first().isUpperCase() -> word.replaceFirstChar { it.uppercase() }
        else -> word
    }

    fun isKnown(word: String, learned: List<String>) = word.lowercase().let { it in common || it in learned }
}
