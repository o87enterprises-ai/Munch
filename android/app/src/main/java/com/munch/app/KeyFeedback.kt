package com.munch.app

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import com.munch.core.KeyClick
import com.munch.core.KeyFeel
import java.io.File

/**
 * The buzz and click that say a key was hit. They run on Munch's own settings, so they work whether or not the
 * phone's "touch vibration" and "touch sounds" switches are on. The click is generated at first use and played
 * through a SoundPool, which starts instantly; there are no sound files in the app.
 */
class KeyFeedback(private val context: Context, private val view: View) {
    /** 0 off, 1 light, 2 medium, 3 strong. */
    var vibration = 2

    /** 0 off, 1 quiet, 2 normal, 3 loud. */
    var sound = 2

    private val vibrator: Vibrator? = runCatching {
        if (Build.VERSION.SDK_INT >= 31) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }.getOrNull()?.takeIf { it.hasVibrator() }

    private val pool: SoundPool? = runCatching {
        SoundPool.Builder()
            .setMaxStreams(4)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .build()
    }.getOrNull()

    private var letterClick = 0
    private var otherClick = 0

    init {
        // Loading is asynchronous; until it finishes the id is 0 and play() is simply skipped.
        pool?.let { p ->
            runCatching {
                letterClick = p.load(write("key_letter.wav", KeyClick.wav(1900)), 1)
                otherClick = p.load(write("key_other.wav", KeyClick.wav(1250)), 1)
            }
        }
    }

    private fun write(name: String, bytes: ByteArray): String {
        val file = File(context.cacheDir, name)
        file.writeBytes(bytes)
        return file.path
    }

    /** A key went down. [special] is space, backspace, enter and the other non-letters, which sound lower. */
    fun tap(special: Boolean = false) {
        buzz(KeyFeel.vibrationMs(vibration), KeyFeel.amplitude(vibration))
        click(if (special) otherClick else letterClick, 1f)
    }

    /** A swipe was read as a word: a firmer buzz than a tap, so it is clearly different. */
    fun confirm() {
        buzz(KeyFeel.vibrationMs(vibration) * 3 / 2, KeyFeel.amplitude(vibration))
        click(letterClick, 1f)
    }

    /** Small step as a choice or the cursor moves. */
    fun tick() {
        buzz(KeyFeel.vibrationMs(vibration) * 2 / 3, KeyFeel.amplitude(vibration) * 2 / 3)
    }

    /** Something did not register (a swipe that matched no word): two quick pulses, unlike any tap. */
    fun miss() {
        val level = vibration
        if (level == 0) return
        val ms = KeyFeel.vibrationMs(level.coerceAtLeast(2))
        val amp = KeyFeel.amplitude(level.coerceAtLeast(2))
        vibrate(VibrationEffect.createWaveform(longArrayOf(0, ms, 45, ms), intArrayOf(0, amp, 0, amp), -1))
        click(otherClick, 0.7f)
    }

    fun release() {
        pool?.release()
    }

    private fun buzz(ms: Long, amplitude: Int) {
        if (ms <= 0) return
        val strength = if (vibrator?.hasAmplitudeControl() == true) amplitude.coerceIn(1, 255) else VibrationEffect.DEFAULT_AMPLITUDE
        vibrate(VibrationEffect.createOneShot(ms, strength))
    }

    private fun vibrate(effect: VibrationEffect) {
        val device = vibrator
        val sent = device != null && runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                device.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
            } else {
                @Suppress("DEPRECATION")
                device.vibrate(
                    effect,
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
            }
        }.isSuccess
        // No vibrator we can drive: fall back to the system's own key tap, which at least follows its setting.
        if (!sent && vibration > 0) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    private fun click(id: Int, scale: Float) {
        val level = sound
        if (level == 0 || id == 0) return
        val volume = KeyFeel.volume(level) * scale
        pool?.play(id, volume, volume, 1, 0, 1f)
    }
}
