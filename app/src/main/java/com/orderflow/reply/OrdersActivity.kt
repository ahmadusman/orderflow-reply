package com.orderflow.reply

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.media.RingtoneManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors

/**
 * Owner order console. Lists the vendor's active orders and drives each one
 * through its lifecycle via OrdersApi.orderAction — which, on the backend,
 * auto-queues the customer's WhatsApp update. Polls every 15s while open and
 * sounds an alert when a new pending order arrives.
 */
class OrdersActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private val io = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())

    private lateinit var container: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var refreshBtn: Button

    private var seenIds = HashSet<String>()
    private var firstLoad = true
    private var busy = false

    private val poll = object : Runnable {
        override fun run() {
            loadOrders(false)
            ui.postDelayed(this, 15_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_orders)
        prefs = Prefs(this)
        container = findViewById(R.id.ordersContainer)
        statusText = findViewById(R.id.ordersStatus)
        refreshBtn = findViewById(R.id.refreshBtn)
        refreshBtn.setOnClickListener { loadOrders(true) }
    }

    override fun onResume() {
        super.onResume()
        firstLoad = true
        seenIds = HashSet()
        ui.post(poll)
    }

    override fun onPause() {
        super.onPause()
        ui.removeCallbacks(poll)
    }

    // ---- data ----

    private fun loadOrders(manual: Boolean) {
        if (prefs.webhookUrl.isBlank() || prefs.vendorId.isBlank()) {
            statusText.text = "Set the webhook URL, API key and vendor id on the main screen first."
            return
        }
        if (busy) return
        busy = true
        if (manual) statusText.text = "Refreshing…"
        io.execute {
            val (orders, err) = OrdersApi.fetchOrders(prefs)
            ui.post {
                busy = false
                if (err != null) {
                    statusText.text = "Couldn't load orders: $err"
                } else {
                    render(orders ?: emptyList())
                }
            }
        }
    }

    private fun render(orders: List<OrdersApi.Order>) {
        val ids = HashSet(orders.map { it.id })
        val hasNew = !firstLoad && orders.any { it.status == "pending" && !seenIds.contains(it.id) }
        if (hasNew) alertNewOrder()
        seenIds = ids
        firstLoad = false

        statusText.text = if (orders.isEmpty()) "No active orders right now." else "${orders.size} active order(s)."
        container.removeAllViews()
        for (o in orders) container.addView(card(o))
    }

    private fun alertNewOrder() {
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            RingtoneManager.getRingtone(applicationContext, uri)?.play()
        } catch (_: Throwable) { }
        try {
            @Suppress("DEPRECATION")
            val v = getSystemService(VIBRATOR_SERVICE) as? android.os.Vibrator
            @Suppress("DEPRECATION")
            v?.vibrate(400)
        } catch (_: Throwable) { }
    }

    // ---- views ----

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun card(o: OrdersApi.Order): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setBackgroundColor(0x0F000000)
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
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
        meta.append(typeLabel(o))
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

        if (o.customerAddress.isNotBlank()) card.addView(sub("📍 ${o.customerAddress}"))

        for (li in o.items) {
            val qty = if (li.qty == li.qty.toLong().toDouble()) li.qty.toLong().toString() else li.qty.toString()
            val line = StringBuilder("• $qty × ${li.name}")
            if (li.variation.isNotBlank()) line.append(" (${li.variation})")
            if (li.customizations.isNotEmpty()) line.append(" — ${li.customizations.joinToString(", ")}")
            card.addView(itemLine(line.toString()))
        }

        if (o.notes.isNotBlank()) card.addView(sub("📝 ${o.notes}"))

        val pay = if (o.paymentStatus == "paid") "Paid" else "UNPAID"
        val payMethod = if (o.paymentMethod.isNotBlank()) " (${o.paymentMethod})" else ""
        val totals = TextView(this).apply {
            text = "Total ${money(o.total)}   •   $pay$payMethod"
            setTypeface(typeface, Typeface.BOLD)
            textSize = 15f
            setPadding(0, dp(6), 0, dp(2))
        }
        card.addView(totals)

        card.addView(actionRow(o))
        riderRow(o)?.let { card.addView(it) }
        paymentRow(o)?.let { card.addView(it) }
        card.addView(contactRow(o))
        return card
    }

    private fun sub(s: String): TextView = TextView(this).apply {
        text = s
        textSize = 13f
        setPadding(0, dp(1), 0, dp(1))
    }

    private fun itemLine(s: String): TextView = TextView(this).apply {
        text = s
        textSize = 13f
        setPadding(dp(4), dp(1), 0, dp(1))
    }

    private fun actionRow(o: OrdersApi.Order): View {
        val row = flowRow()
        when (o.status) {
            "pending" -> {
                row.addView(actionBtn("Accept") { promptAccept(o) })
                row.addView(actionBtn("Reject") { promptReason(o, "reject") })
            }
            "confirmed" -> {
                row.addView(actionBtn("Start preparing") { act(o, "preparing", null, null) })
                row.addView(actionBtn("Cancel") { promptReason(o, "cancel") })
            }
            "preparing" -> {
                row.addView(actionBtn("Mark ready") { act(o, "ready", null, null) })
                row.addView(actionBtn("Cancel") { promptReason(o, "cancel") })
            }
            "ready" -> {
                if (o.type == "delivery") {
                    row.addView(actionBtn("Out for delivery") { act(o, "out_for_delivery", null, null) })
                } else {
                    row.addView(actionBtn("Mark delivered") { act(o, "deliver", null, null) })
                }
                row.addView(actionBtn("Cancel") { promptReason(o, "cancel") })
            }
            "out_for_delivery" -> {
                row.addView(actionBtn("Mark delivered") { act(o, "deliver", null, null) })
                row.addView(actionBtn("Cancel") { promptReason(o, "cancel") })
            }
        }
        return row
    }

    // Any unpaid, non-cancelled order gets a "Mark paid" button (cash collected
    // or a transfer confirmed). Hides once the order is paid.
    private fun paymentRow(o: OrdersApi.Order): View? {
        if (o.paymentStatus == "paid") return null
        if (o.status == "cancelled") return null
        val row = flowRow()
        row.addView(actionBtn("Mark paid") { act(o, "mark_paid", null, null) })
        return row
    }

    // Delivery orders get an Assign/Reassign rider button at dispatchable stages.
    private fun riderRow(o: OrdersApi.Order): View? {
        if (o.type != "delivery") return null
        if (o.status !in listOf("confirmed", "preparing", "ready", "out_for_delivery")) return null
        val row = flowRow()
        val label = if (o.status == "out_for_delivery") "Reassign rider" else "Assign rider"
        row.addView(actionBtn(label) { promptAssignRider(o) })
        return row
    }

    private fun promptAssignRider(o: OrdersApi.Order) {
        if (busy) return
        busy = true
        statusText.text = "Loading riders…"
        io.execute {
            val (riders, err) = OrdersApi.fetchRiders(prefs)
            ui.post {
                busy = false
                statusText.text = ""
                if (err != null) {
                    Toast.makeText(this, "Couldn't load riders: $err", Toast.LENGTH_LONG).show()
                    return@post
                }
                val list = riders ?: emptyList()
                if (list.isEmpty()) {
                    Toast.makeText(this, "No active riders. Add one in your dashboard.", Toast.LENGTH_LONG).show()
                    return@post
                }
                val labels = list.map { r ->
                    val s = if (r.status == "on_delivery") " — on delivery" else ""
                    "${r.name}$s"
                }.toTypedArray()
                AlertDialog.Builder(this)
                    .setTitle("Assign rider — #${o.number}")
                    .setItems(labels) { _, which -> doAssign(o, list[which]) }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }
    }

    private fun doAssign(o: OrdersApi.Order, rider: OrdersApi.Rider) {
        if (busy) return
        busy = true
        statusText.text = "Assigning ${rider.name}…"
        io.execute {
            val (ok, msg) = OrdersApi.assignRider(prefs, o.id, rider.id)
            ui.post {
                busy = false
                if (ok) {
                    Toast.makeText(this, "${rider.name} assigned to #${o.number}", Toast.LENGTH_SHORT).show()
                    sendRiderBrief(o, rider)
                    loadOrders(true)
                } else {
                    Toast.makeText(this, "Failed: ${msg ?: "unknown"}", Toast.LENGTH_LONG).show()
                    statusText.text = "Assign failed: ${msg ?: "unknown"}"
                }
            }
        }
    }

    /**
     * After a rider is assigned, open a WhatsApp chat to the rider pre-filled with the
     * full delivery brief. The owner just taps send. This reliably reaches any rider
     * number (the silent bridge can't start a new chat with a number it has never seen).
     */
    private fun sendRiderBrief(o: OrdersApi.Order, rider: OrdersApi.Rider) {
        val digits = rider.phone.filter { it.isDigit() }
        if (digits.isBlank()) {
            Toast.makeText(this, "${rider.name} has no phone number — can't send brief", Toast.LENGTH_LONG).show()
            return
        }
        val sb = StringBuilder()
        sb.append("🛵 New delivery — Order #").append(o.number).append("\n")
        if (o.customerName.isNotBlank()) sb.append("Customer: ").append(o.customerName).append("\n")
        if (o.customerPhone.isNotBlank()) sb.append("Phone: ").append(o.customerPhone).append("\n")
        if (o.customerAddress.isNotBlank()) {
            sb.append("Address: ").append(o.customerAddress).append("\n")
            val q = URLEncoder.encode(o.customerAddress, "UTF-8").replace("+", "%20")
            sb.append("Location: https://www.google.com/maps/search/?api=1&query=").append(q).append("\n")
        }
        val itemNames = o.items.joinToString(", ") { li ->
            val n = li.qty
            val qtyStr = if (n == Math.rint(n)) n.toInt().toString() else n.toString()
            val prefix = if (n != 1.0) "$qtyStr\u00d7 " else ""
            prefix + li.name + (if (li.variation.isNotBlank()) " (${li.variation})" else "")
        }
        if (itemNames.isNotBlank()) sb.append("Items: ").append(itemNames).append("\n")
        val amount = "Rs " + money(o.total)
        if (o.paymentStatus == "paid") sb.append("Total: ").append(amount).append(" (PAID)")
        else sb.append("Collect on delivery: ").append(amount)
        try {
            val url = "https://wa.me/$digits?text=" +
                URLEncoder.encode(sb.toString(), "UTF-8").replace("+", "%20")
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Throwable) {
            Toast.makeText(this, "WhatsApp not available", Toast.LENGTH_SHORT).show()
        }
    }

    private fun contactRow(o: OrdersApi.Order): View {
        val row = flowRow()
        if (o.customerPhone.isNotBlank()) {
            row.addView(actionBtn("Call") { dial(o.customerPhone) })
            row.addView(actionBtn("WhatsApp") { openWhatsApp(o.customerPhone) })
        }
        return row
    }

    private fun flowRow(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, dp(6), 0, 0)
    }

    private fun actionBtn(label: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 13f
            minHeight = dp(40)
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            lp.marginEnd = dp(6)
            layoutParams = lp
            setOnClickListener { if (!busy) onClick() }
        }
    }

    // ---- actions ----

    private fun promptAccept(o: OrdersApi.Order) {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = "Minutes (optional)"
        }
        AlertDialog.Builder(this)
            .setTitle("Accept #${o.number}")
            .setMessage("Ready in how many minutes? Leave blank to skip. The customer is told on WhatsApp.")
            .setView(input)
            .setPositiveButton("Accept") { _, _ ->
                val mins = input.text.toString().trim().toIntOrNull()
                act(o, "accept", null, mins)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun promptReason(o: OrdersApi.Order, action: String) {
        val presets = arrayOf("Out of stock", "Kitchen closed", "Too busy", "Address problem", "Other…")
        AlertDialog.Builder(this)
            .setTitle(if (action == "reject") "Reject #${o.number}" else "Cancel #${o.number}")
            .setItems(presets) { _, which ->
                if (which == presets.size - 1) {
                    val input = EditText(this).apply { hint = "Reason (sent to customer)" }
                    AlertDialog.Builder(this)
                        .setTitle("Reason")
                        .setView(input)
                        .setPositiveButton("Send") { _, _ ->
                            act(o, action, input.text.toString().trim().ifBlank { null }, null)
                        }
                        .setNegativeButton("Back", null)
                        .show()
                } else {
                    act(o, action, presets[which], null)
                }
            }
            .setNegativeButton("Back", null)
            .show()
    }

    private fun act(o: OrdersApi.Order, action: String, reason: String?, prep: Int?) {
        if (busy) return
        busy = true
        statusText.text = "Updating #${o.number}…"
        io.execute {
            val (ok, msg) = OrdersApi.orderAction(prefs, o.id, action, reason, prep)
            ui.post {
                busy = false
                if (ok) {
                    Toast.makeText(this, "#${o.number} updated", Toast.LENGTH_SHORT).show()
                    loadOrders(true)
                } else {
                    Toast.makeText(this, "Failed: ${msg ?: "unknown"}", Toast.LENGTH_LONG).show()
                    statusText.text = "Update failed: ${msg ?: "unknown"}"
                }
            }
        }
    }

    private fun dial(phone: String) {
        try {
            startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + phone.trim())))
        } catch (_: Throwable) {
            Toast.makeText(this, "Can't open dialer", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openWhatsApp(phone: String) {
        val digits = phone.filter { it.isDigit() }
        if (digits.isBlank()) {
            Toast.makeText(this, "No phone number", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$digits")))
        } catch (_: Throwable) {
            Toast.makeText(this, "WhatsApp not available", Toast.LENGTH_SHORT).show()
        }
    }

    // ---- labels ----

    private fun money(v: Double): String = String.format(Locale.US, "%.2f", v)

    private fun statusLabel(s: String): String = when (s) {
        "pending" -> "NEW"
        "confirmed" -> "Accepted"
        "preparing" -> "Preparing"
        "ready" -> "Ready"
        "out_for_delivery" -> "Out for delivery"
        else -> s
    }

    private fun typeLabel(o: OrdersApi.Order): String {
        val t = if (o.tableNumber.isNotBlank() || o.type == "dine_in") "Dine-in"
        else when (o.type) {
            "delivery" -> "Delivery"
            "pickup" -> "Pickup"
            "counter" -> "Counter"
            "kiosk" -> "Kiosk"
            else -> o.type.ifBlank { "Order" }
        }
        return t
    }

    private fun timeLabel(iso: String): String {
        if (iso.isBlank()) return ""
        return try {
            val clean = iso.substringBefore(".").removeSuffix("Z")
            val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US)
            fmt.timeZone = TimeZone.getTimeZone("UTC")
            val t = fmt.parse(clean)?.time ?: return ""
            val mins = ((System.currentTimeMillis() - t) / 60000L).toInt()
            when {
                mins < 1 -> "just now"
                mins < 60 -> "${mins}m ago"
                else -> "${mins / 60}h ${mins % 60}m ago"
            }
        } catch (_: Throwable) {
            ""
        }
    }
}
