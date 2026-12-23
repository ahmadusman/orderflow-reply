package com.orderflow.reply

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Calls the OrderFlow backend function (one URL, several actions).
 * - Inbound reply:   { vendor, sender, message }            -> { reply }
 * - Outbox fetch:    { vendor, action:"outbox_fetch" }      -> { messages:[{id,to,text}] }
 * - Outbox ack:      { vendor, action:"outbox_ack", id, status }
 * All requests send the x-api-key header.
 */
object Webhook {

    data class Result(val reply: String?, val error: String?)
    data class Outbound(val id: String, val to: String, val text: String)

    fun fetchReply(prefs: Prefs, sender: String, message: String): Result {
        if (prefs.webhookUrl.isBlank()) return Result(null, "No webhook URL set")
        val body = JSONObject()
            .put("vendor", prefs.vendorId)
            .put("sender", sender)
            .put("message", message)
        return try {
            val (code, text) = post(prefs, body)
            if (code !in 200..299) return Result(null, "HTTP $code: ${text.take(140)}")
            val reply = JSONObject(text).optString("reply", "").trim()
            Result(reply.ifBlank { null }, null)
        } catch (e: Throwable) {
            Result(null, e.message ?: "Network error")
        }
    }

    /** Pull any queued outbound status messages for this vendor. */
    fun fetchOutbox(prefs: Prefs): List<Outbound> {
        if (prefs.webhookUrl.isBlank()) return emptyList()
        val body = JSONObject().put("vendor", prefs.vendorId).put("action", "outbox_fetch")
        return try {
            val (code, text) = post(prefs, body)
            if (code !in 200..299) return emptyList()
            val arr = JSONObject(text).optJSONArray("messages") ?: return emptyList()
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id", "")
                val to = o.optString("to", "")
                val txt = o.optString("text", "")
                if (id.isBlank() || to.isBlank() || txt.isBlank()) null else Outbound(id, to, txt)
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /** Report whether a queued message was delivered ("sent") or not ("failed"). */
    fun ackOutbox(prefs: Prefs, id: String, status: String) {
        if (prefs.webhookUrl.isBlank()) return
        val body = JSONObject()
            .put("vendor", prefs.vendorId)
            .put("action", "outbox_ack")
            .put("id", id)
            .put("status", status)
        try { post(prefs, body) } catch (_: Throwable) {}
    }

    /** Returns (httpCode, responseBody). */
    private fun post(prefs: Prefs, body: JSONObject): Pair<Int, String> {
        val conn = (URL(prefs.webhookUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 15_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
            if (prefs.apiKey.isNotBlank()) setRequestProperty("x-api-key", prefs.apiKey)
        }
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        conn.disconnect()
        return code to text
    }
}
