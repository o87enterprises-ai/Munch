package com.munch.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val DAY = 86_400_000L

class RulesTest {
    private fun entry(ageDays: Int = 0, outcome: Outcome? = null) =
        Entry("Emma", 100 * DAY - ageDays * DAY, "hey", 50, "medium", outcome)

    @Test fun `daily limits per tier`() {
        assertTrue(Usage(1, 2).canUse(Tier.FREE, 1))
        assertFalse(Usage(1, 3).canUse(Tier.FREE, 1))
        assertTrue(Usage(1, 9).canUse(Tier.PRO, 1))
        assertFalse(Usage(1, 10).canUse(Tier.PRO, 1))
        assertTrue(Usage(1, 10_000).canUse(Tier.PREMIUM, 1))
    }

    @Test fun `count resets on a new day`() {
        assertTrue(Usage(1, 3).canUse(Tier.FREE, 2))
        assertEquals(Usage(2, 1), Usage(1, 3).record(2))
        assertEquals(Usage(1, 4), Usage(1, 3).record(1))
    }

    @Test fun `history retention per tier`() {
        val all = listOf(entry(0), entry(2), entry(5), entry(30))
        fun kept(tier: Tier) = retain(all, tier, 100 * DAY).size
        assertEquals(0, kept(Tier.FREE))
        assertEquals(2, kept(Tier.PRO))
        assertEquals(3, kept(Tier.PREMIUM))
        assertEquals(4, kept(Tier.UNLIMITED))
    }

    @Test fun `only timer tiers block, only in the same app, only until it ends`() {
        val timer = ReplyTimer("tinder", 1_000)
        assertTrue(timer.blocks(Tier.PREMIUM, "tinder", 0))
        assertTrue(timer.blocks(Tier.UNLIMITED, "tinder", 0))
        assertFalse(timer.blocks(Tier.PRO, "tinder", 0))
        assertFalse(timer.blocks(Tier.PREMIUM, "notes", 0))
        assertFalse(timer.blocks(Tier.PREMIUM, "tinder", 1_000))
    }

    @Test fun `tones are for paid tiers only`() {
        assertFalse(Tier.FREE.tones)
        assertTrue(listOf(Tier.PRO, Tier.PREMIUM, Tier.UNLIMITED).all { it.tones })
        val chat = "Her: hey"
        val styled = Coach.analysisPrompt(Tier.PRO, chat, emptyList(), null, style = Tone.COMEDIAN)
        assertTrue(Tone.COMEDIAN.directive in styled.system)
        val free = Coach.analysisPrompt(Tier.FREE, chat, emptyList(), null, style = Tone.COMEDIAN)
        assertFalse(Tone.COMEDIAN.directive in free.system)
        assertEquals(6, Tone.entries.size)
        assertNull(Tone.cycle(Tone.HARD_TO_GET))
        assertEquals(Tone.MYSTERIOUS, Tone.cycle(null))
    }

    @Test fun `at most ten emojis`() {
        assertTrue(MASCULINE_EMOJIS.size <= 10)
        assertEquals(MASCULINE_EMOJIS.size, MASCULINE_EMOJIS.toSet().size)
    }

    @Test fun `shift is sticky for one letter and locks on a double tap`() {
        assertEquals(Shift.ONCE, Shift.OFF.tap(false))
        assertEquals(Shift.OFF, Shift.ONCE.afterLetter())
        assertEquals(Shift.LOCK, Shift.ONCE.tap(true))
        assertEquals(Shift.LOCK, Shift.LOCK.afterLetter())
        assertEquals(Shift.OFF, Shift.LOCK.tap(false))
    }

    @Test fun `suggestions and swipe`() {
        assertTrue("hello" in Words.complete("hel"))
        assertEquals("Hello", Words.complete("Hell").first())
        assertTrue(Words.complete("zzzz").isEmpty())
        assertEquals(listOf("you"), Words.next("thank").take(1).filter { it == "you" })
        assertEquals("to", Words.swipe("tyuio").first())
        assertEquals("the", Words.swipe("tghjke").first())
        assertTrue(Words.swipe("").isEmpty())
    }

    @Test fun `grade needs three outcomes`() {
        assertNull(grade(listOf(entry(outcome = Outcome.DATE), entry(outcome = Outcome.DATE), entry())))
    }

    @Test fun `grade spans F to A`() {
        assertEquals("A", grade(List(3) { entry(outcome = Outcome.DATE) })?.letter)
        val ghosted = assertNotNull(grade(List(3) { entry(outcome = Outcome.GHOSTED) }))
        assertEquals(10, ghosted.score)
        assertEquals("F", ghosted.letter)
    }
}

class WaitAndGameTest {
    @Test fun `wait is her reply time plus ten percent, rounded up`() {
        assertEquals(11, replyWait(10))
        assertEquals(66, replyWait(60))
        assertEquals(6, replyWait(5))
        assertEquals(1, replyWait(0))
        assertEquals(11_088, replyWait(1_000_000))
    }

    @Test fun `her reply time is read only when the model gives one`() {
        fun parse(extra: String) = Coach.parseAnalysis("""{"replies": ["a"]$extra}""", Tier.PREMIUM).herReplyMinutes
        assertNull(parse(""))
        assertNull(parse(""", "herReplyMinutes": null"""))
        assertEquals(42, parse(""", "herReplyMinutes": 42"""))
    }

    @Test fun `every spark in the maze can be reached`() {
        val game = Game()
        assertTrue(Game.MAZE.all { it.length == game.width })
        val seen = mutableSetOf(game.player)
        val queue = ArrayDeque(seen)
        while (queue.isNotEmpty()) {
            val cell = queue.removeFirst()
            Game.Dir.entries.map(cell::step).filter { !game.isWall(it) && seen.add(it) }.forEach(queue::add)
        }
        assertTrue(seen.containsAll(game.sparks + game.colognes + game.flags.map { it.cell }))
    }

    @Test fun `standing still ends the game and walls stop the player`() {
        val game = Game(kotlin.random.Random(1))
        val start = game.player
        game.steer(Game.Dir.UP)
        game.tick()
        assertEquals(start, game.player)
        repeat(2_000) { game.tick() }
        assertTrue(game.over)
    }
}

class QuestionTest {
    @Test fun `premium gets three questions a thread, unlimited has no cap, others none`() {
        assertEquals(listOf(0, 0, 3, Int.MAX_VALUE), Tier.entries.map { it.questionsPerThread })
    }

    @Test fun `what he says reaches the coach`() {
        val prompt = Coach.questionPrompt("Her: hi", "keep it light", listOf("q1" to "a1"), "we met at a bar", "q2")
        listOf("Her: hi", "keep it light", "q1", "a1", "we met at a bar", "q2").forEach { assertTrue(it in prompt.user) }
        assertTrue("met at a bar" in Coach.analysisPrompt(Tier.PREMIUM, "hi", emptyList(), null, "met at a bar").user)
        assertFalse("met at a bar" in Coach.analysisPrompt(Tier.PRO, "hi", emptyList(), null, "met at a bar").user)
    }

    @Test fun `an answer is required, replies are optional`() {
        assertEquals("wait" to emptyList<String>(), Coach.parseAnswer("""{"answer": "wait"}"""))
        assertFailsWith<IllegalArgumentException> { Coach.parseAnswer("""{"replies": ["a"]}""") }
    }
}

class ScreenChatTest {
    @Test fun `pages are merged without repeating the overlap`() {
        assertEquals(listOf("a", "b", "c", "d"), mergeOlder(listOf("a", "b", "c"), listOf("b", "c", "d")))
        assertEquals(listOf("a", "b", "c", "d"), mergeOlder(listOf("a", "b"), listOf("c", "d")))
        assertEquals(listOf("a", "b", "c"), mergeOlder(listOf("a", "b"), listOf("[time] Mon", "b", "c")))
        // A page already contained in what we have adds nothing.
        assertEquals(listOf("a", "b"), mergeOlder(listOf("a", "b"), listOf("a", "b")))
    }

    @Test fun `only premium and unlimited read the whole thread`() {
        assertEquals(listOf(Tier.PREMIUM, Tier.UNLIMITED), Tier.entries.filter { it.wholeThread })
    }

    @Test fun `bubbles are assigned by side and ordered top to bottom`() {
        val items = listOf(
            ScreenText("Like 2.5 hrs", 20, 290, 750),
            ScreenText("I live in Orosi Ca", 20, 368, 240),
            ScreenText("How many hours from sac?", 370, 902, 620),
            ScreenText("Mon, 4:06 PM", 30, 203, 870),
        )
        assertEquals(
            "Her: I live in Orosi Ca\nMe: How many hours from sac?\nHer: Like 2.5 hrs\n[time] Mon, 4:06 PM",
            transcript(items, 0, 923),
        )
    }

    @Test fun `walking away may come with no replies`() {
        val a = Coach.parseAnalysis(
            """{"replies": [], "exit": {"walkAway": true, "reason": "she said no"}}""", Tier.PREMIUM,
        )
        assertTrue(a.replies.isEmpty())
    }

    @Test fun `replies given as objects are still read`() {
        val a = Coach.parseAnalysis("""{"replies": [{"text": "a"}, {"message": "b"}]}""", Tier.FREE)
        assertEquals(listOf("a", "b"), a.replies)
    }
}

class CoachTest {
    private val reply = """{"score": 140, "interest": "high", "signals": ["asked a question"],
        "replies": ["a", "b", "c", "d"], "waitMinutes": 25, "tip": "t",
        "exit": {"walkAway": true, "reason": "one-word answers"}, "tone": "likes banter"}"""

    @Test fun `exit advice and tone are gated by tier`() {
        val pro = Coach.parseAnalysis(reply, Tier.PRO)
        assertNull(pro.exit)
        assertNull(pro.tone)
        val premium = Coach.parseAnalysis(reply, Tier.PREMIUM)
        assertEquals(true, premium.exit?.walkAway)
        assertNull(premium.tone)
        assertEquals("likes banter", Coach.parseAnalysis(reply, Tier.UNLIMITED).tone)
    }

    @Test fun `values are clamped and replies capped at three`() {
        val a = Coach.parseAnalysis(reply, Tier.FREE)
        assertEquals(100, a.score)
        assertEquals(3, a.replies.size)
    }

    @Test fun `a response without replies is rejected`() {
        assertFailsWith<IllegalArgumentException> { Coach.parseAnalysis("""{"score": 5}""", Tier.FREE) }
        assertFailsWith<IllegalArgumentException> { Coach.parseOpeners("""{"openers": []}""") }
    }

    @Test fun `free tier sends no history or tone to the model`() {
        val past = listOf(Entry("Emma", 0, "SECRET-PAST", 50, "low"))
        val free = Coach.analysisPrompt(Tier.FREE, "hi", past, "SECRET-TONE")
        assertFalse("SECRET" in free.user)
        assertFalse("walkAway" in free.system)
        val unlimited = Coach.analysisPrompt(Tier.UNLIMITED, "hi", past, "SECRET-TONE")
        assertTrue("SECRET-PAST" in unlimited.user && "SECRET-TONE" in unlimited.user)
        assertTrue("walkAway" in unlimited.system)
    }

    @Test fun `history survives a round trip and skips damaged lines`() {
        val e = Entry("Emma", 5, "line one\nline \"two\"", 70, "high", Outcome.NUMBER)
        assertEquals(e, Coach.decode(Coach.encode(e)))
        assertFalse('\n' in Coach.encode(e))
        assertNull(Coach.decode("{broken"))
    }
}
