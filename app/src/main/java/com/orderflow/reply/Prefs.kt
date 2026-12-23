package com.orderflow.reply

import android.content.Context

/** Simple settings store. */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("orderflow_reply", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = sp.getBoolean("enabled", false)
        set(v) = sp.edit().putBoolean("enabled", v).apply()

    /** Full URL of the OrderFlow webhook backend function. */
    var webhookUrl: String
        get() = sp.getString("url", "") ?: ""
        set(v) = sp.edit().putString("url", v.trim()).apply()

    /** API key this phone sends to the webhook (set in OrderFlow). */
    var apiKey: String
        get() = sp.getString("key", "") ?: ""
        set(v) = sp.edit().putString("key", v.trim()).apply()

    /** The restaurant/vendor id in OrderFlow this phone replies for. */
    var vendorId: String
        get() = sp.getString("vendor", "") ?: ""
        set(v) = sp.edit().putString("vendor", v.trim()).apply()

    /** Minimum seconds between two auto-replies to the same chat (anti-loop). */
    var cooldownSec: Int
        get() = sp.getInt("cooldown", 20)
        set(v) = sp.edit().putInt("cooldown", v).apply()

    /** Also reply inside WhatsApp Business (com.whatsapp.w4b). */
    var includeBusiness: Boolean
        get() = sp.getBoolean("w4b", true)
        set(v) = sp.edit().putBoolean("w4b", v).apply()
}
