package com.orderflow.reply

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.materialswitch.MaterialSwitch
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private val io = Executors.newSingleThreadExecutor()

    private lateinit var urlField: EditText
    private lateinit var keyField: EditText
    private lateinit var vendorField: EditText
    private lateinit var cooldownField: EditText
    private lateinit var enableSwitch: MaterialSwitch
    private lateinit var statusText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)

        urlField = findViewById(R.id.url)
        keyField = findViewById(R.id.key)
        vendorField = findViewById(R.id.vendor)
        cooldownField = findViewById(R.id.cooldown)
        enableSwitch = findViewById(R.id.enable)
        statusText = findViewById(R.id.status)

        urlField.setText(prefs.webhookUrl)
        keyField.setText(prefs.apiKey)
        vendorField.setText(prefs.vendorId)
        cooldownField.setText(prefs.cooldownSec.toString())
        enableSwitch.isChecked = prefs.enabled

        findViewById<Button>(R.id.ordersBtn).setOnClickListener { openOrders() }
        findViewById<Button>(R.id.historyBtn).setOnClickListener { openHistory() }
        findViewById<Button>(R.id.saveBtn).setOnClickListener { save() }
        findViewById<Button>(R.id.accessBtn).setOnClickListener { openNotificationAccess() }
        findViewById<Button>(R.id.batteryBtn).setOnClickListener { requestIgnoreBattery() }
        findViewById<Button>(R.id.testBtn).setOnClickListener { testWebhook() }
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    /** Persist just the connection fields, then open the order console. */
    private fun openOrders() {
        saveConnection()
        startActivity(Intent(this, OrdersActivity::class.java))
    }

    /** Persist the connection fields, then open order history. */
    private fun openHistory() {
        saveConnection()
        startActivity(Intent(this, OrderHistoryActivity::class.java))
    }

    private fun saveConnection() {
        prefs.webhookUrl = urlField.text.toString()
        prefs.apiKey = keyField.text.toString()
        prefs.vendorId = vendorField.text.toString()
    }

    private fun save() {
        prefs.webhookUrl = urlField.text.toString()
        prefs.apiKey = keyField.text.toString()
        prefs.vendorId = vendorField.text.toString()
        prefs.cooldownSec = cooldownField.text.toString().toIntOrNull()?.coerceIn(0, 600) ?: 20
        prefs.enabled = enableSwitch.isChecked

        if (prefs.enabled) KeepAliveService.start(this) else KeepAliveService.stop(this)
        Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show()
        refreshStatus()
    }

    private fun openNotificationAccess() {
        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }

    private fun requestIgnoreBattery() {
        try {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (_: Throwable) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:$packageName")))
        }
    }

    private fun testWebhook() {
        save()
        statusText.text = "Testing webhook…"
        io.execute {
            val r = Webhook.fetchReply(prefs, "+10000000000", "status")
            runOnUiThread {
                statusText.text = if (r.error != null)
                    "Test failed: ${r.error}"
                else
                    "Webhook OK. Sample reply:\n${r.reply ?: "(empty reply)"}"
            }
        }
    }

    private fun refreshStatus() {
        val access = if (hasNotificationAccess()) "granted" else "NOT granted — tap \"Grant access\""
        val state = if (prefs.enabled) "ON" else "OFF"
        statusText.text = "Auto-reply: $state\nNotification access: $access"
    }

    private fun hasNotificationAccess(): Boolean {
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        val cn = ComponentName(this, ReplyListenerService::class.java)
        return flat.split(":").any {
            val c = ComponentName.unflattenFromString(it)
            c != null && c == cn
        }
    }
}
