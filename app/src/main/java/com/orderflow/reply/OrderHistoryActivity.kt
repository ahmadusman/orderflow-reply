package com.orderflow.reply

import android.app.DatePickerDialog
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors

/**
 * Order history: every order for one business day (all statuses and all
 * channels — POS, kiosk, QR, web, WhatsApp). Defaults to today; a date picker
 * loads any past day. Read-only, with quick Call / WhatsApp on each order.
 */
class OrderHistoryActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private val io = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())

    private lateinit var container: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var dateBtn: Button

    // "" = today (backend uses the vendor's current business day).
    private var selectedDate: String = ""
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_order_history)
        prefs = Prefs(this)
        container = findViewById(R.id.historyContainer)
        statusText = findViewById(R.id.historyStatus)
        dateBtn = findViewById(R.id.dateBtn)
        findViewById<Button>(R.id.todayBtn).setOnClickListener {
            selectedDate = ""
            updateDateLabel()
            load()
        }
        dateBtn.setOnClickListener { pickDate() }
        findViewById<Button>(R.id.historyRefreshBtn).setOnClickListener { load() }
        updateDateLabel()
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    private fun updateDateLabel() {
        dateBtn.text = if (selectedDate.isBlank()) "Today ▾" else "$selectedDate ▾"
    }

    private fun pickDate() {
        val c = Calendar.getInstance()
        if (selectedDate.isNotBlank()) {
            try {
                val p = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(selectedDate)
                if (p != null) c.time = p
            } catch (_: Throwable) { }
        }
        DatePickerDialog(
            this,
            { _, y, m, d ->
                val mm = (m + 1).toString().padStart(2, '0')
                val dd = d.toString().padStart(2, '0')
                selectedDate = "$y-$mm-$dd"
                updateDateLabel()
                load()
            },
            c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    private fun load() {
        if (prefs.webhookUrl.isBlank() || prefs.vendorId.isBlank()) {
            statusText.text = "Set the webhook URL, API key and vendor id on the main screen first."
            return
        }
        if (busy) return
        busy = true
        statusText.text = "Loading…"
        val date = selectedDate
        io.execute {
            val (orders, err) = OrdersApi.fetchHistory(prefs, date)
            ui.post {
                busy = false
                if (err != null) {
                    statusText.text = "Couldn't load history: $err"
                } else {
                    render(orders ?: emptyList())
                }
            }
        }
    }

    private fun render(orders: List<OrdersApi.Order>) {
        container.removeAllViews()
        if (orders.isEmpty()) {
            statusText.text = "No orders for this day."
            return
        }
        var total = 0.0
        for (o in orders) {
            if (o.status != "cancelled") total += o.total
        }
        statusText.text = "${orders.size} order(s) · ${money(total)} (excl. cancelled)"
        for (o in orders) container.addView(card(o))
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun card(o: OrdersApi.Order): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setBackgroundColor(0x0F000000)
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
            lp.bottomMargin = dp(12)
            layoutParams = lp
        }

        val header = TextView(this).apply {
            text = "#${o.number}   ${statusLabel(o.status)}"
            setTypeface(typeface, Typeface.BOLD)
            textSize = 16f
        }
        card.addView(header)

        val meta = StringBuilder()
        meta.append(channelLabel(o))
        if (o.tableNumber.isNotBlank()) meta.append(" · Table ${o.tableNumber}")
        val t = timeLabel(o.createdDate)
        if (t.isNotBlank()) meta.append(" · $t")
        card.addView(sub(meta.toString()))

        val who = StringBuilder()
        if (o.customerName.isNotBlank()) who.append(o.customerName)
        if (o.customerPhone.isNotBlank()) {
            if (who.isNotEmpty()) who.append(" · ")
            who.append(o.customerPhone)
        }
        if (who.isNotEmpty()) card.addView(sub(who.toString()))

        val names = o.items.joinToString(", ") {
            val q = if (it.qty == it.qty.toLong().toDouble()) it.qty.toLong().toString() else it.qty.toString()
            "$q× ${it.name}"
        }
        if (names.isNotBlank()) card.addView(sub(names))

        val pay = if (o.paymentStatus == "paid") "Paid" else "Unpaid"
        val payMethod = if (o.paymentMethod.isNotBlank()) " (${o.paymentMethod})" else ""
        card.addView(TextView(this).apply {
            text = "Total ${money(o.total)}   •   $pay$payMethod"
            setTypeface(typeface, Typeface.BOLD)
            textSize = 15f
            setPadding(0, dp(6), 0, dp(2))
        })

        if (o.customerPhone.isNotBlank()) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(6), 0, 0)
            }
            row.addView(btn("Call") { dial(o.customerPhone) })
            row.addView(btn("WhatsApp") { openWhatsApp(o.customerPhone) })
            card.addView(row)
        }
        return card
    }

    private fun sub(s: String): TextView = TextView(this).apply {
        text = s
        textSize = 13f
        setPadding(0, dp(1), 0, dp(1))
    }

    private fun btn(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 13f
        minHeight = dp(40)
        val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        lp.marginEnd = dp(6)
        layoutParams = lp
        setOnClickListener { onClick() }
    }

    private fun dial(phone: String) {
        try { startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + phone.trim()))) }
        catch (_: Throwable) { Toast.makeText(this, "Can't open dialer", Toast.LENGTH_SHORT).show() }
    }

    private fun openWhatsApp(phone: String) {
        val digits = phone.filter { it.isDigit() }
        if (digits.isBlank()) { Toast.makeText(this, "No phone number", Toast.LENGTH_SHORT).show(); return }
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$digits"))) }
        catch (_: Throwable) { Toast.makeText(this, "WhatsApp not available", Toast.LENGTH_SHORT).show() }
    }

    private fun money(v: Double): String = String.format(Locale.US, "%.2f", v)

    private fun statusLabel(s: String): String = when (s) {
        "pending" -> "NEW"
        "confirmed" -> "Accepted"
        "preparing" -> "Preparing"
        "ready" -> "Ready"
        "out_for_delivery" -> "Out for delivery"
        "delivered" -> "Delivered"
        "cancelled" -> "Cancelled"
        else -> s
    }

    private fun channelLabel(o: OrdersApi.Order): String {
        if (o.tableNumber.isNotBlank() || o.type == "dine_in") return "Dine-in"
        return when (o.source) {
            "pos" -> "POS"
            "qr_table" -> "QR Table"
            "qr_general" -> "QR"
            "kiosk" -> "Kiosk"
            "web_menu" -> "Web"
            "whatsapp" -> "WhatsApp"
            "table_ordering" -> "Waiter"
            else -> when (o.type) {
                "delivery" -> "Delivery"
                "pickup" -> "Pickup"
                "counter" -> "Counter"
                else -> o.type.ifBlank { "Order" }
            }
        }
    }

    private fun timeLabel(iso: String): String {
        if (iso.isBlank()) return ""
        return try {
            val clean = iso.substringBefore(".").removeSuffix("Z")
            val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US)
            fmt.timeZone = TimeZone.getTimeZone("UTC")
            val d = fmt.parse(clean) ?: return ""
            val out = SimpleDateFormat("MMM d, h:mm a", Locale.US)
            out.format(d)
        } catch (_: Throwable) {
            ""
        }
    }
}
