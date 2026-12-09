package com.munch.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TypingRulesTest {
    @Test fun `a new sentence starts capitalised`() {
        assertTrue(Typing.sentenceStart(""))
        assertTrue(Typing.sentenceStart("Hey. "))
        assertTrue(Typing.sentenceStart("Really? "))
        assertTrue(Typing.sentenceStart("Ok!  "))
        assertTrue(Typing.sentenceStart("line one\n"))
        assertTrue(Typing.sentenceStart("   "))
    }

    @Test fun `mid-sentence and mid-number stay lowercase`() {
        assertFalse(Typing.sentenceStart("hey there"))
        assertFalse(Typing.sentenceStart("hey there "))
        assertFalse(Typing.sentenceStart("Pi is 3."))   // no space after the dot yet
        assertFalse(Typing.sentenceStart("Well, "))
    }

    @Test fun `double space after a word becomes a period`() {
        assertTrue(Typing.doubleSpacePeriod("see you "))
        assertTrue(Typing.doubleSpacePeriod("at 5 "))
        assertFalse(Typing.doubleSpacePeriod("see you. "))
        assertFalse(Typing.doubleSpacePeriod("hey, "))
        assertFalse(Typing.doubleSpacePeriod(" "))
        assertFalse(Typing.doubleSpacePeriod("word"))
    }

    @Test fun `punctuation closes up an automatic space`() {
        assertTrue(Typing.swallowsSpace('.'))
        assertTrue(Typing.swallowsSpace(','))
        assertTrue(Typing.swallowsSpace('?'))
        assertFalse(Typing.swallowsSpace('-'))
        assertFalse(Typing.swallowsSpace('\''))
    }

    @Test fun `delete word takes trailing spaces and one word`() {
        assertEquals(5, Typing.lastWordLength("hey there"))
        assertEquals(7, Typing.lastWordLength("hey there  "))
        assertEquals(2, Typing.lastWordLength("hey, "))      // the comma and the space
        assertEquals(5, Typing.lastWordLength("don't"))      // apostrophe stays inside the word
        assertEquals(3, Typing.lastWordLength("   "))
        assertEquals(0, Typing.lastWordLength(""))
    }

    @Test fun `holding backspace speeds up then eats words`() {
        assertFalse(Typing.backspaceDeletesWord(0))
        assertFalse(Typing.backspaceDeletesWord(13))
        assertTrue(Typing.backspaceDeletesWord(14))
        assertTrue(Typing.backspaceIntervalMs(0) < Typing.backspaceIntervalMs(14))
    }

    @Test fun `missing apostrophes and a lowercase i are fixed`() {
        assertEquals("don't", AutoFix.fix("dont"))
        assertEquals("Don't", AutoFix.fix("Dont"))
        assertEquals("DON'T", AutoFix.fix("DONT"))
        assertEquals("I'm", AutoFix.fix("im"))
        assertEquals("I", AutoFix.fix("i"))
        assertEquals("I'll", AutoFix.fix("i'll"))
        assertEquals("the", AutoFix.fix("teh"))
    }

    @Test fun `real words are never touched`() {
        assertNull(AutoFix.fix("I"))
        assertNull(AutoFix.fix("don't"))
        assertNull(AutoFix.fix("its"))     // a real word, so no guess
        assertNull(AutoFix.fix("ill"))
        assertNull(AutoFix.fix("hello"))
        assertNull(AutoFix.fix(""))
        assertNull(AutoFix.fix("IM"))      // could be anything
    }

    @Test fun `long press gives the digit first on the top row`() {
        assertEquals("1", KeyRows.alternates('q', topRowIndex = 0).first())
        assertEquals(listOf("3", "è", "é", "ê", "ë", "ē"), KeyRows.alternates('e', topRowIndex = 2))
        assertEquals("0", KeyRows.alternates('p', topRowIndex = 9).first())
    }

    @Test fun `punctuation long press reaches the apostrophe`() {
        assertTrue("'" in KeyRows.alternates(','))
        assertTrue("'" in KeyRows.alternates('.'))
        assertTrue(KeyRows.alternates('x').isEmpty())
    }

    @Test fun `layout rows are the right width`() {
        assertEquals(listOf(10, 9, 7), KeyRows.letters.map { it.length })
        KeyRows.symbols.forEach { page ->
            assertEquals(10, page[0].length)
            assertEquals(10, page[1].length)
            assertEquals(7, page[2].length)
        }
    }

    @Test fun `contractions are suggested and swiped`() {
        assertTrue("don't" in Words.complete("don"))
        assertTrue("don't" in Words.complete("dont"))
        assertEquals("I'm", Words.complete("im").first())
        assertEquals("don't", Words.swipe("dont").first())
        assertEquals("it's", Words.swipe("its").first())
    }
}
