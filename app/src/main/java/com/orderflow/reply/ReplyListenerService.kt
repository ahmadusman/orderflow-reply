package com.orderflow.reply

import android.app.Notification
import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationCompat
import java.util.concurrent.Executors

/**
 * Listens to WhatsApp message notifications, asks the OrderFlow webhook for a
 * reply, and sends that reply straight back into the chat using WhatsApp's own
 * inline "Reply" action (RemoteInput). No WhatsApp API or modification needed.
 */
class ReplyListenerService : NotificationListenerService() {

    private val io = Executors.newSingleThreadExecutor()
    // chat key -> last time we auto-replied (anti-loop / anti-spam)
    private val lastReplyAt = HashMap<String, Long>()

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        try {
            handle(sbn)
        } catch (e: Throwable) {
            Log.w(TAG, "handle failed", e)
        }
    }

    private fun handle(sbn: StatusBarNotification) {
        val prefs = Prefs(this)
        if (!prefs.enabled || prefs.webhookUrl.isBlank()) return

        val pkg = sbn.packageName
        val isWhatsApp = pkg == PKG_WHATSAPP || (prefs.includeBusiness && pkg == PKG_WHATSAPP_BIZ)
        if (!isWhatsApp) return

        val n = sbn.notification ?: return
        // Ignore the grouped "N new messages from M chats" summary.
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return

        // The chat must expose an inline reply action, or we can't answer.
        val action = findReplyAction(n) ?: return
        val remoteInput = action.remoteInputs?.firstOrNull { it.allowFreeFormInput } ?: return

        var sender = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim()
        var message: String? = null
        var isGroup = false

        // WhatsApp uses MessagingStyle; the last message is the newest incoming one.
        try {
            val style = NotificationCompat.MessagingStyle
                .extractMessagingStyleFromNotification(n)
            if (style != null) {
                if (style.isGroupConversation || !style.conversationTitle.isNullOrBlank()) isGroup = true
                style.messages.lastOrNull()?.let { m ->
                    message = m.text?.toString()
                    m.person?.name?.toString()?.let { if (it.isNotBlank()) sender = it }
                }
            }
        } catch (_: Throwable) { /* fall back to EXTRA_TEXT below */ }

        if (message.isNullOrBlank()) message = n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        if (sender.isNullOrBlank() || message.isNullOrBlank()) return
        if (isGroup) return // only answer 1:1 customer chats

        // Remember this chat's reply handle so we can push status updates into it later,
        // even if the cooldown below suppresses an immediate auto-reply.
        //
        // Cache under TWO keys: the display sender (contact name or number) AND
        // the customer's PHONE NUMBER. The store phone may have the customer
        // saved as a contact, so the chat title is a name — but the OrderFlow
        // order hand-off message carries the number (e.g. "Phone: +9230...").
        // The server routes status updates by that number, so caching the same
        // handle under the number lets the update reach the right chat.
        ReplyCache.remember(sender!!, action, remoteInput)
        val phoneKey = extractPhone(message) ?: phoneShaped(sender)
        if (phoneKey != null) ReplyCache.remember(phoneKey, action, remoteInput)

        val key = sbn.key ?: sender!!
        val now = System.currentTimeMillis()
        if (now - (lastReplyAt[key] ?: 0L) < prefs.cooldownSec * 1000L) return

        val fSender = sender!!
        val fMessage = message!!
        io.execute {
            val result = Webhook.fetchReply(prefs, fSender, fMessage)
            val reply = result.reply ?: return@execute
            lastReplyAt[key] = System.currentTimeMillis()
            sendReply(action, remoteInput, reply)
        }
    }

    /**
     * Pull the customer's phone number out of an order hand-off message. Picks
     * the longest run of >= 9 digits (ignoring +, spaces, dashes) so a price or
     * order number is never mistaken for a phone. Returns digits only.
     */
    private fun extractPhone(text: String?): String? {
        if (text.isNullOrBlank()) return null
        return Regex("""[\d][\d\s\-]{7,}[\d]""")
            .findAll(text)
            .map { it.value.filter { c -> c.isDigit() } }
            .filter { it.length >= 9 }
            .maxByOrNull { it.length }
    }

    /** A display name that is itself a phone number (unsaved contact) -> its digits. */
    private fun phoneShaped(s: String?): String? {
        val d = s?.filter { it.isDigit() } ?: return null
        return if (d.length >= 9) d else null
    }

    /** Find the notification action that carries a free-form text RemoteInput. */
    private fun findReplyAction(n: Notification): Notification.Action? {
        val actions = n.actions ?: return null
        for (a in actions) {
            val ri = a?.remoteInputs ?: continue
            if (ri.any { it.allowFreeFormInput }) return a
        }
        return null
    }

    private fun sendReply(action: Notification.Action, ri: RemoteInput, reply: String) {
        try {
            val intent = Intent()
            val results = Bundle().apply { putCharSequence(ri.resultKey, reply) }
            RemoteInput.addResultsToIntent(action.remoteInputs, intent, results)
            action.actionIntent.send(this, 0, intent)
        } catch (e: Throwable) {
            Log.w(TAG, "sendReply failed", e)
        }
    }

    override fun onListenerConnected() {
        Log.i(TAG, "Notification listener connected")
    }

    companion object {
        private const val TAG = "OrderFlowReply"
        private const val PKG_WHATSAPP = "com.whatsapp"
        private const val PKG_WHATSAPP_BIZ = "com.whatsapp.w4b"
    }
}
