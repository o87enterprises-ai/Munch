package com.munch.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SuggestBarTest {
    @Test fun `the bar is never empty between words`() {
        listOf("", "hey ", "Hey. ", "xyzzy ", "what are you doing ", "i'm ", "random words here ").forEach { text ->
            assertEquals(3, Words.suggest(text).size, "slots for '$text'")
        }
    }

    @Test fun `a new sentence offers sentence starters`() {
        assertEquals(listOf("I", "You", "Hey"), Words.suggest(""))
        assertEquals(listOf("I", "You", "Hey"), Words.suggest("See you. "))
    }

    @Test fun `after a known word it offers what usually follows`() {
        assertEquals(listOf("you", "god", "goodness"), Words.suggest("thanks and thank "))
        assertEquals("know", Words.suggest("I don't ").first())
    }

    @Test fun `mid word it completes, with a known slip corrected first`() {
        assertTrue("hello" in Words.suggest("hey hel"))
        assertEquals("don't", Words.suggest("I dont").first())
    }

    @Test fun `an unknown word is offered as typed`() {
        assertEquals(listOf("zqxv"), Words.suggest("see zqxv"))
    }

    @Test fun `suggestions never repeat a word`() {
        listOf("", "the ", "a ", "so ").forEach { text ->
            val words = Words.suggest(text)
            assertEquals(words.distinct(), words)
        }
    }
}

class KeyFeelTest {
    @Test fun `stronger levels buzz longer, harder and click louder`() {
        assertEquals(0L, KeyFeel.vibrationMs(0))
        assertTrue(KeyFeel.vibrationMs(1) < KeyFeel.vibrationMs(2) && KeyFeel.vibrationMs(2) < KeyFeel.vibrationMs(3))
        assertTrue(KeyFeel.amplitude(1) < KeyFeel.amplitude(2) && KeyFeel.amplitude(2) < KeyFeel.amplitude(3))
        assertEquals(0f, KeyFeel.volume(0))
        assertTrue(KeyFeel.volume(1) < KeyFeel.volume(2) && KeyFeel.volume(2) < KeyFeel.volume(3))
        assertEquals(1f, KeyFeel.volume(3))
    }

    @Test fun `out of range levels are clamped`() {
        assertEquals(KeyFeel.vibrationMs(3), KeyFeel.vibrationMs(99))
        assertEquals(0L, KeyFeel.vibrationMs(-4))
        assertEquals(4, KeyFeel.vibrationLabels.size)
        assertEquals(4, KeyFeel.soundLabels.size)
    }

    @Test fun `the generated click is a valid wav`() {
        val wav = KeyClick.wav(1900)
        assertEquals("RIFF", String(wav, 0, 4))
        assertEquals("WAVE", String(wav, 8, 4))
        assertEquals("data", String(wav, 36, 4))
        val dataBytes = (wav[40].toInt() and 255) or ((wav[41].toInt() and 255) shl 8) or
            ((wav[42].toInt() and 255) shl 16) or ((wav[43].toInt() and 255) shl 24)
        assertEquals(wav.size - 44, dataBytes)
        val riff = (wav[4].toInt() and 255) or ((wav[5].toInt() and 255) shl 8) or
            ((wav[6].toInt() and 255) shl 16) or ((wav[7].toInt() and 255) shl 24)
        assertEquals(wav.size - 8, riff)
    }

    @Test fun `the click is audible at the start and has died away by the end`() {
        val wav = KeyClick.wav(1900)
        fun sample(i: Int) = ((wav[44 + i * 2 + 1].toInt() shl 8) or (wav[44 + i * 2].toInt() and 255)).toShort().toInt()
        val count = (wav.size - 44) / 2
        val loudest = (0 until count).maxOf { kotlin.math.abs(sample(it)) }
        assertTrue(loudest > 5_000, "loud enough to hear: $loudest")
        assertTrue(loudest < 32_768, "never clips")
        assertTrue(kotlin.math.abs(sample(count - 1)) < 1_500, "fades out instead of ending in a pop")
    }
}
