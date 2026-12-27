package com.orderflow.reply

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Owner order-console calls to the OrderFlow backend (whatsappAutoReply) —
 * the SAME URL + x-api-key the auto-reply bridge already uses.
 *   { vendor, action:"orders_fetch" }                      -> active orders
 *   { vendor, action:"orders_history", date?:"YYYY-MM-DD" } -> one day, all statuses
 *   { vendor, action:"order_action", order_id, status_action, reason?, prep_minutes? }
 */
object OrdersApi {

    data class Line(
        val name: String,
        val qty: Double,
        val variation: String,
        val customizations: List<String>
    )

    data class Order(
        val id: String,
        val number: String,
        val status: String,
        val type: String,
        val source: String,
        val paymentStatus: String,
        val paymentMethod: String,
        val total: Double,
        val customerName: String,
        val customerPhone: String,
        val customerAddress: String,
        val tableNumber: String,
        val notes: String,
        val createdDate: String,
        val items: List<Line>
    )

    /** Active orders (pending … out_for_delivery). (orders, null) or (null, error). */
    fun fetchOrders(prefs: Prefs): Pair<List<Order>?, String?> {
        if (prefs.webhookUrl.isBlank()) return null to "Set the connection in the main screen first"
        val body = JSONObject().put("vendor", prefs.vendorId).put("action", "orders_fetch")
        return request(prefs, body)
    }

    /** All orders for one business day. date = "YYYY-MM-DD", or blank for today. */
    fun fetchHistory(prefs: Prefs, date: String): Pair<List<Order>?, String?> {
        if (prefs.webhookUrl.isBlank()) return null to "Set the connection in the main screen first"
        val body = JSONObject().put("vendor", prefs.vendorId).put("action", "orders_history")
        if (date.isNotBlank()) body.put("date", date)
        return request(prefs, body)
    }

    private fun request(prefs: Prefs, body: JSONObject): Pair<List<Order>?, String?> {
        return try {
            val (code, text) = post(prefs, body)
            if (code !in 200..299) return null to "HTTP $code: ${text.take(160)}"
            parseOrders(text) to null
        } catch (e: Throwable) {
            null to (e.message ?: "Network error")
        }
    }

    private fun parseOrders(text: String): List<Order> {
        val arr = JSONObject(text).optJSONArray("orders") ?: JSONArray()
        val list = ArrayList<Order>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val itemsArr = o.optJSONArray("items") ?: JSONArray()
            val lines = ArrayList<Line>(itemsArr.length())
            for (j in 0 until itemsArr.length()) {
                val li = itemsArr.optJSONObject(j) ?: continue
                val cz = li.optJSONArray("customizations") ?: JSONArray()
                val czList = ArrayList<String>(cz.length())
                for (k in 0 until cz.length()) {
                    val v = cz.optString(k, "")
                    if (v.isNotBlank()) czList.add(v)
                }
                lines.add(
                    Line(
                        li.optString("name", "Item"),
                        li.optDouble("quantity", 1.0),
                        li.optString("variation", ""),
                        czList
                    )
                )
            }
            list.add(
                Order(
                    o.optString("id", ""),
                    o.optString("order_number", ""),
                    o.optString("status", ""),
                    o.optString("order_type", ""),
                    o.optString("source", ""),
                    o.optString("payment_status", ""),
                    o.optString("payment_method", ""),
                    o.optDouble("total_amount", 0.0),
                    o.optString("customer_name", ""),
                    o.optString("customer_phone", ""),
                    o.optString("customer_address", ""),
                    o.optString("table_number", ""),
                    o.optString("notes", ""),
                    o.optString("created_date", ""),
                    lines
                )
            )
        }
        return list
    }

    data class Rider(
        val id: String,
        val name: String,
        val phone: String,
        val vehicle: String,
        val status: String
    )

    /** The vendor's active delivery riders. (riders, null) or (null, error). */
    fun fetchRiders(prefs: Prefs): Pair<List<Rider>?, String?> {
        if (prefs.webhookUrl.isBlank()) return null to "No connection set"
        val body = JSONObject().put("vendor", prefs.vendorId).put("action", "riders_list")
        return try {
            val (code, text) = post(prefs, body)
            if (code !in 200..299) return null to "HTTP $code: ${text.take(160)}"
            val arr = JSONObject(text).optJSONArray("riders") ?: JSONArray()
            val list = ArrayList<Rider>(arr.length())
            for (i in 0 until arr.length()) {
                val r = arr.optJSONObject(i) ?: continue
                list.add(
                    Rider(
                        r.optString("id", ""),
                        r.optString("name", "Rider"),
                        r.optString("phone", ""),
                        r.optString("vehicle_type", ""),
                        r.optString("current_status", "available")
                    )
                )
            }
            list to null
        } catch (e: Throwable) {
            null to (e.message ?: "Network error")
        }
    }

    /** Dispatch a rider to a delivery order. (true, null) or (false, error). */
    fun assignRider(prefs: Prefs, orderId: String, riderId: String): Pair<Boolean, String?> {
        if (prefs.webhookUrl.isBlank()) return false to "No connection set"
        val body = JSONObject()
            .put("vendor", prefs.vendorId)
            .put("action", "assign_rider")
            .put("order_id", orderId)
            .put("rider_id", riderId)
        return try {
            val (code, text) = post(prefs, body)
            if (code !in 200..299) {
                val msg = try { JSONObject(text).optString("error", "") } catch (_: Throwable) { "" }
                false to (if (msg.isBlank()) "HTTP $code" else msg)
            } else {
                true to null
            }
        } catch (e: Throwable) {
            false to (e.message ?: "Network error")
        }
    }

    /** (true, null) on success; (false, errorText) on failure. */
    fun orderAction(
        prefs: Prefs,
        orderId: String,
        action: String,
        reason: String?,
        prepMinutes: Int?
    ): Pair<Boolean, String?> {
        if (prefs.webhookUrl.isBlank()) return false to "No connection set"
        val body = JSONObject()
            .put("vendor", prefs.vendorId)
            .put("action", "order_action")
            .put("order_id", orderId)
            .put("status_action", action)
        if (!reason.isNullOrBlank()) body.put("reason", reason)
        if (prepMinutes != null && prepMinutes > 0) body.put("prep_minutes", prepMinutes)
        return try {
            val (code, text) = post(prefs, body)
            if (code !in 200..299) {
                val msg = try { JSONObject(text).optString("error", "") } catch (_: Throwable) { "" }
                false to (if (msg.isBlank()) "HTTP $code" else msg)
            } else {
                true to null
            }
        } catch (e: Throwable) {
            false to (e.message ?: "Network error")
        }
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
        val txt = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        conn.disconnect()
        return code to txt
    }
}
