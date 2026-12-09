package com.munch.core

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Calls Groq with the user's own key. Blocking; run off the main thread. Errors carry a user-facing message. */
object Groq {
    const val MODEL = "openai/gpt-oss-120b"
    private const val BASE = "https://api.groq.com/openai/v1"

    fun validateKey(key: String) {
        request("$BASE/models", key, null)
    }

    fun chat(key: String, prompt: Prompt): String {
        val body = buildJsonObject {
            put("model", MODEL)
            put("reasoning_effort", "low")
            putJsonObject("response_format") { put("type", "json_object") }
            putJsonArray("messages") {
                addJsonObject { put("role", "system"); put("content", prompt.system) }
                addJsonObject { put("role", "user"); put("content", prompt.user) }
            }
        }.toString()
        val response = request("$BASE/chat/completions", key, body)
        return Json.parseToJsonElement(response).jsonObject.getValue("choices").jsonArray[0]
            .jsonObject.getValue("message").jsonObject.getValue("content").jsonPrimitive.content
    }

    fun errorMessage(status: Int) = when (status) {
        401, 403 -> "Invalid Groq API key. Check it in the Munch app."
        429 -> "Groq quota reached on your key. Try again later."
        else -> "Groq error $status. Try again."
    }

    private fun request(url: String, key: String, body: String?): String {
        try {
            val connection = URI(url).toURL().openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 15_000
                connection.readTimeout = 45_000
                connection.setRequestProperty("Authorization", "Bearer $key")
                if (body != null) {
                    connection.requestMethod = "POST"
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "application/json")
                    connection.outputStream.use { it.write(body.toByteArray()) }
                }
                val status = connection.responseCode
                if (status !in 200..299) throw IllegalStateException(errorMessage(status))
                return connection.inputStream.bufferedReader().use { it.readText() }
            } finally {
                connection.disconnect()
            }
        } catch (e: IOException) {
            throw IllegalStateException("No internet connection", e)
        }
    }
}
