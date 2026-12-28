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
    // chat key -> timestamp of the last inbound message we already forwarded, so
    // WhatsApp's repeated re-posts of the same notification are forwarded once.
    private val lastMsgTime = HashMap<String, Long>()
    // chat key -> the exact text we last sent into that chat, so our own outgoing
    // reply is never read back as an incoming message and answered again.
    private val lastSentText = HashMap<String, String>()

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
        var msgTime = 0L
        var fromSelf = false

        // WhatsApp uses MessagingStyle; the last message is the newest incoming one.
        try {
            val style = NotificationCompat.MessagingStyle
                .extractMessagingStyleFromNotification(n)
            if (style != null) {
                if (style.isGroupConversation || !style.conversationTitle.isNullOrBlank()) isGroup = true
                style.messages.lastOrNull()?.let { m ->
                    // A message with no Person was sent by the STORE itself (self).
                    // WhatsApp re-posts the chat notification after we reply, so our
                    // own outgoing text would otherwise be read back as an incoming
                    // message and answered — the stray duplicate reply.
                    if (m.person == null) fromSelf = true
                    message = m.text?.toString()
                    msgTime = m.timestamp
                    m.person?.name?.toString()?.let { if (it.isNotBlank()) sender = it }
                }
            }
        } catch (_: Throwable) { /* fall back to EXTRA_TEXT below */ }

        if (fromSelf) return // never answer our own outgoing message echoed back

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

        // Forward each inbound message to the backend once, and let IT decide
        // whether to reply. WhatsApp re-posts the same chat notification several
        // times as it syncs, so without a guard the same message is forwarded
        // repeatedly — each pass sees the order session at a different step and
        // fires a second, stray reply. We dedupe by the message's OWN timestamp
        // per chat: re-posts share a timestamp and are skipped, while a genuinely
        // new message — the next order step, or TRACK/STOP, even when its text
        // repeats like "1" — has a new timestamp and always goes through. (No
        // time cooldown, so a TRACK/STOP tapped right after the confirmation is
        // never dropped.)
        val key = sbn.key ?: sender!!
        // Echo guard: if this text is exactly what we last sent into this chat,
        // it is our own reply bouncing back in the notification — ignore it.
        if (message!!.trim() == (lastSentText[key] ?: "").trim()) return
        // Re-post guard: the same message (same timestamp) is forwarded once.
        if (msgTime > 0L && lastMsgTime[key] == msgTime) return
        if (msgTime > 0L) lastMsgTime[key] = msgTime
        val fSender = sender!!
        val fMessage = message!!
        io.execute {
            val result = Webhook.fetchReply(prefs, fSender, fMessage)
            val reply = result.reply
            if (reply.isNullOrBlank()) return@execute
            lastSentText[key] = reply
            sendReply(action, remoteInput, reply)
        }
    }

    /**
     * Pull the customer's phone number out of an order hand-off message. Picks
     * the longest run of >= 9 digits (ignoring +, spaces, dashes) so a price or
     * order number is never mistaken for a phone. Returns digits only.
     */
    private fun extractPhone(text: String?): String? {
        if (text == null) return null
        var best = ""
        val run = StringBuilder()
        for (ch in text) {
            when {
                ch.isDigit() -> run.append(ch)
                ch == '+' || ch == '-' -> { /* connector inside a number — keep the run open */ }
                else -> {
                    if (run.length > best.length) best = run.toString()
                    run.setLength(0)
                }
            }
        }
        if (run.length > best.length) best = run.toString()
        return if (best.length >= 9) best else null
    }

    /** A display name that is itself a phone number (unsaved contact) -> its digits. */
    private fun phoneShaped(s: String?): String? {
        if (s == null) return null
        val sb = StringBuilder()
        for (ch in s) if (ch.isDigit()) sb.append(ch)
        return if (sb.length >= 9) sb.toString() else null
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
