package com.munch.core

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** How strong the key buzz and click are, as the 0..3 levels the settings screen cycles through. */
object KeyFeel {
    val vibrationLabels = listOf("Off", "Light", "Medium", "Strong")
    val soundLabels = listOf("Off", "Quiet", "Normal", "Loud")

    /** Length of one key buzz in milliseconds; 0 means none. */
    fun vibrationMs(level: Int): Long = when (level.coerceIn(0, 3)) { 0 -> 0L; 1 -> 9L; 2 -> 14L; else -> 22L }

    /** Strength of the buzz, 1..255, for phones that can vary it. */
    fun amplitude(level: Int): Int = when (level.coerceIn(0, 3)) { 0 -> 0; 1 -> 70; 2 -> 140; else -> 255 }

    /** Click volume, 0..1. */
    fun volume(level: Int): Float = when (level.coerceIn(0, 3)) { 0 -> 0f; 1 -> 0.25f; 2 -> 0.6f; else -> 1f }
}

/** A short key click, made from nothing, so the app ships no sound files. */
object KeyClick {
    /** A mono 16-bit WAV: a quick burst of noise for the "tick", then a decaying tone of [freqHz]. */
    fun wav(freqHz: Int, millis: Int = 26, sampleRate: Int = 22_050): ByteArray {
        val count = sampleRate * millis / 1000
        val data = ByteArray(count * 2)
        var seed = 12345
        for (i in 0 until count) {
            val t = i / sampleRate.toDouble()
            val tone = sin(2 * PI * freqHz * t) * exp(-t * 170)
            seed = seed * 1103515245 + 12345
            val noise = if (i < sampleRate / 700) ((seed shr 16 and 0x7fff) / 16384.0 - 1) * 0.7 else 0.0
            val sample = ((tone * 0.75 + noise) * 30_000).toInt().coerceIn(-32_000, 32_000)
            data[i * 2] = sample.toByte()
            data[i * 2 + 1] = (sample shr 8).toByte()
        }
        return header(data.size, sampleRate) + data
    }

    private fun header(dataBytes: Int, sampleRate: Int): ByteArray {
        fun int(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())
        fun short(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte())
        return "RIFF".toByteArray() + int(36 + dataBytes) + "WAVE".toByteArray() +
            "fmt ".toByteArray() + int(16) + short(1) + short(1) + int(sampleRate) + int(sampleRate * 2) +
            short(2) + short(16) + "data".toByteArray() + int(dataBytes)
    }
}
