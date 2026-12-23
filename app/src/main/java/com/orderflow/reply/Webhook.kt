package com.orderflow.reply

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Calls the OrderFlow backend function.
 * Sends: { vendor, sender, message } with header x-api-key.
 * Expects back: { "reply": "..." }  (empty or missing reply = do not send anything)
 */
object Webhook {

    data class Result(val reply: String?, val error: String?)

    fun fetchReply(prefs: Prefs, sender: String, message: String): Result {
        if (prefs.webhookUrl.isBlank()) return Result(null, "No webhook URL set")
        return try {
            val conn = (URL(prefs.webhookUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10_000
                readTimeout = 15_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
                if (prefs.apiKey.isNotBlank()) setRequestProperty("x-api-key", prefs.apiKey)
            }
            val body = JSONObject()
                .put("vendor", prefs.vendorId)
                .put("sender", sender)
                .put("message", message)
                .toString()
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            conn.disconnect()

            if (code !in 200..299) return Result(null, "HTTP $code: ${text.take(140)}")
            val reply = JSONObject(text).optString("reply", "").trim()
            Result(reply.ifBlank { null }, null)
        } catch (e: Throwable) {
            Result(null, e.message ?: "Network error")
        }
    }
}
