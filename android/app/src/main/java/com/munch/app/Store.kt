package com.munch.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.munch.core.Coach
import com.munch.core.Entry
import com.munch.core.Outcome
import com.munch.core.ReplyTimer
import com.munch.core.Tier
import com.munch.core.Tone
import com.munch.core.Usage
import com.munch.core.Words
import com.munch.core.retain
import java.io.File
import java.security.KeyStore
import java.time.LocalDate
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Everything Munch remembers, all on this phone. Call from the main thread. */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("munch", Context.MODE_PRIVATE)
    private val historyFile = File(context.filesDir, "history.jsonl")

    /** Release builds stay Free until billing exists; debug builds can switch tiers. */
    var tier: Tier
        get() = if (BuildConfig.DEBUG) Tier.valueOf(prefs.getString("tier", Tier.FREE.name)!!) else Tier.FREE
        set(value) = prefs.edit().putString("tier", value.name).apply()

    /** Admin testing: lock for one minute instead of the recommended wait. */
    var shortTimer: Boolean
        get() = BuildConfig.DEBUG && prefs.getBoolean("shortTimer", false)
        set(value) = prefs.edit().putBoolean("shortTimer", value).apply()

    // --- how the keyboard feels. Kept through "delete all my data": these are settings, not data. ---

    /** A row of digits above the letters, like Gboard's number row option. */
    var numberRow: Boolean
        get() = prefs.getBoolean("numberRow", false)
        set(value) = prefs.edit().putBoolean("numberRow", value).apply()

    /** Key buzz: 0 off, 1 light, 2 medium, 3 strong. */
    var keyVibration: Int
        get() = prefs.getInt("keyVibration", 2).coerceIn(0, 3)
        set(value) = prefs.edit().putInt("keyVibration", value.coerceIn(0, 3)).apply()

    /** Key click: 0 off, 1 quiet, 2 normal, 3 loud. */
    var keySound: Int
        get() = prefs.getInt("keySound", 2).coerceIn(0, 3)
        set(value) = prefs.edit().putInt("keySound", value.coerceIn(0, 3)).apply()

    /** Draw the swipe line and light up the keys it crossed. */
    var swipeTrail: Boolean
        get() = prefs.getBoolean("swipeTrail", true)
        set(value) = prefs.edit().putBoolean("swipeTrail", value).apply()

    // --- daily limit ---

    fun today(): Long = LocalDate.now().toEpochDay()

    var usage: Usage
        get() = Usage(prefs.getLong("usageDay", 0), prefs.getInt("usageCount", 0))
        set(value) = prefs.edit().putLong("usageDay", value.day).putInt("usageCount", value.count).apply()

    // --- reply timers, one per chat (app + match) ---

    fun timer(chat: String): ReplyTimer? =
        prefs.getLong("timer:$chat", 0).takeIf { it > 0 }?.let { ReplyTimer(chat, it) }

    /** Remembers which message the wait was served for, so analyzing it again does not restart it. */
    fun startTimer(chat: String, untilMs: Long, messageHash: Int) =
        prefs.edit().putLong("timer:$chat", untilMs).putInt("waited:$chat", messageHash).apply()

    fun endTimer(chat: String) = prefs.edit().remove("timer:$chat").apply()

    fun endAllTimers() = removeByPrefix("timer:", "waited:")

    fun waitedFor(chat: String, messageHash: Int) =
        prefs.contains("waited:$chat") && prefs.getInt("waited:$chat", 0) == messageHash

    /** When he last sent in this chat, to estimate how long she took. */
    fun sentAt(chat: String): Long? = prefs.getLong("sent:$chat", 0).takeIf { it > 0 }

    fun setSentAt(chat: String, timeMs: Long) = prefs.edit().putLong("sent:$chat", timeMs).apply()

    // --- questions to the coach, per thread ---

    fun questionsUsed(chat: String) = prefs.getInt("asked:$chat", 0)

    /** What he told the coach about this thread, kept only as long as the tier keeps history. */
    fun notes(chat: String): String? {
        val age = System.currentTimeMillis() - prefs.getLong("notesAt:$chat", 0)
        val expired = tier.historyDays != Int.MAX_VALUE && age > tier.historyDays * 86_400_000L
        return if (expired) null else prefs.getString("notes:$chat", null)
    }

    fun recordQuestion(chat: String, question: String) {
        val notes = listOfNotNull(notes(chat), question).joinToString(" / ").takeLast(1500)
        prefs.edit()
            .putInt("asked:$chat", questionsUsed(chat) + 1)
            .putString("notes:$chat", notes)
            .putLong("notesAt:$chat", System.currentTimeMillis())
            .apply()
    }

    fun resetQuestions() = removeByPrefix("asked:")

    private fun removeByPrefix(vararg prefixes: String) {
        val edit = prefs.edit()
        prefs.all.keys.filter { key -> prefixes.any(key::startsWith) }.forEach { edit.remove(it) }
        edit.apply()
    }

    /** First confirmed date unlocks the game. A single flag, no conversation data. */
    var dateWon: Boolean
        get() = prefs.getBoolean("dateWon", false)
        set(value) = prefs.edit().putBoolean("dateWon", value).apply()

    // --- history, retained according to the tier ---

    fun history(): List<Entry> = retain(readAll(), tier, System.currentTimeMillis())

    fun historyWith(conversation: String) =
        if (conversation.isEmpty()) emptyList() else history().filter { it.conversation == conversation }

    /** Saving also deletes whatever the current tier no longer keeps. Free keeps nothing. */
    fun add(entry: Entry) = write(history() + retain(listOf(entry), tier, entry.timeMs))

    fun setOutcome(timeMs: Long, outcome: Outcome) =
        write(history().map { if (it.timeMs == timeMs) it.copy(outcome = outcome) else it })

    private fun readAll(): List<Entry> =
        if (historyFile.exists()) historyFile.readLines().mapNotNull(Coach::decode) else emptyList()

    private fun write(entries: List<Entry>) {
        if (entries.isEmpty()) {
            historyFile.delete()
            return
        }
        val temp = File(historyFile.path + ".tmp")
        temp.writeText(entries.joinToString("\n", transform = Coach::encode))
        check(temp.renameTo(historyFile)) { "Could not save history" }
    }

    // --- matches and tone profiles ---

    var conversations: List<String>
        get() = prefs.getString("conversations", "")!!.split('\n').filter { it.isNotBlank() }
        set(value) = prefs.edit().putString("conversations", value.joinToString("\n")).apply()

    /** The match being talked to; empty when none is picked. */
    var conversation: String
        get() = prefs.getString("conversation", "")!!
        set(value) = prefs.edit().putString("conversation", value).apply()

    fun tone(conversation: String): String? = prefs.getString("tone:$conversation", null)

    fun setTone(conversation: String, tone: String) = prefs.edit().putString("tone:$conversation", tone).apply()

    /** The reply voice he picked. Always null on Free. */
    var style: Tone?
        get() = if (tier.tones) Tone.entries.firstOrNull { it.name == prefs.getString("style", null) } else null
        set(value) = prefs.edit().putString("style", value?.name).apply()

    // --- words he types that the built-in list lacks, for suggestions ---

    fun learned(): List<String> = prefs.getString("learned", "")!!.split(' ').filter { it.isNotBlank() }

    fun learn(word: String) {
        val w = word.lowercase()
        if (w.length < 3 || !w.all { it in 'a'..'z' } || Words.isKnown(w, learned())) return
        prefs.edit().putString("learned", (listOf(w) + learned()).take(300).joinToString(" ")).apply()
    }

    fun deleteAllData() {
        historyFile.delete()
        prefs.edit().remove("conversations").remove("conversation").apply()
        prefs.edit().remove("learned").remove("style").apply()
        removeByPrefix("tone:", "timer:", "waited:", "sent:", "notes:", "notesAt:", "asked:")
    }

    // --- the user's Groq key, encrypted with a key that never leaves Android Keystore ---

    var groqKey: String?
        get() = prefs.getString("groq", null)?.let { runCatching { decrypt(it) }.getOrNull() }
        set(value) = prefs.edit().putString("groq", value?.let(::encrypt)).apply()

    private fun secretKey(): SecretKey {
        val keystore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keystore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply { init(spec) }
            .generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, secretKey()) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(plain.toByteArray()), Base64.NO_WRAP)
    }

    private fun decrypt(stored: String): String {
        val bytes = Base64.decode(stored, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, bytes, 0, 12))
        return String(cipher.doFinal(bytes, 12, bytes.size - 12))
    }

    private companion object {
        const val ALIAS = "munch_groq_key"
        const val TRANSFORM = "AES/GCM/NoPadding"
    }
}
