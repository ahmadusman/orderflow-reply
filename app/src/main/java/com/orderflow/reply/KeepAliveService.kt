package com.orderflow.reply

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * Foreground service that keeps the app alive AND polls the OrderFlow outbox for
 * queued order-status messages, sending each one silently into the customer's chat
 * via the cached reply handle (ReplyCache).
 */
class KeepAliveService : Service() {

    private var poller: ScheduledExecutorService? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, n)
        }
        startPolling()
        return START_STICKY
    }

    private fun startPolling() {
        if (poller != null) return
        poller = Executors.newSingleThreadScheduledExecutor().also {
            it.scheduleWithFixedDelay({
                try { pollOutbox() } catch (_: Throwable) {}
            }, 15, POLL_SECONDS, TimeUnit.SECONDS)
        }
    }

    private fun pollOutbox() {
        val prefs = Prefs(this)
        if (!prefs.enabled || prefs.webhookUrl.isBlank()) return
        val messages = Webhook.fetchOutbox(prefs)
        for (m in messages) {
            val ok = ReplyCache.send(applicationContext, m.to, m.text)
            Webhook.ackOutbox(prefs, m.id, if (ok) "sent" else "failed")
        }
    }

    override fun onDestroy() {
        poller?.shutdownNow()
        poller = null
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "OrderFlow Reply", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL)
            .setContentTitle("OrderFlow Reply is on")
            .setContentText("Answering WhatsApp orders & sending status updates")
            .setSmallIcon(R.drawable.ic_stat)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL = "orderflow_reply"
        private const val NOTIF_ID = 1001
        private const val POLL_SECONDS = 25L

        fun start(ctx: Context) {
            val i = Intent(ctx, KeepAliveService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(i)
            else ctx.startService(i)
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, KeepAliveService::class.java))
        }
    }
}
