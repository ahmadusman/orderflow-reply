package com.orderflow.reply

import android.app.Notification
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import java.util.concurrent.ConcurrentHashMap

/**
 * Remembers the most recent inline-reply handle for each WhatsApp chat, so the app
 * can send a proactive message (e.g. an order status update) back into that chat
 * silently — without opening WhatsApp. Shared in-process between the notification
 * listener (which fills it) and the background poller (which sends).
 *
 * A handle is only valid while WhatsApp keeps it alive, so this works for recent/
 * active chats; stale handles simply fail to send and the caller falls back.
 */
object ReplyCache {

    private data class Handle(
        val action: Notification.Action,
        val remoteInput: RemoteInput,
        val ts: Long
    )

    private val map = ConcurrentHashMap<String, Handle>()

    private fun norm(s: String) = s.trim().lowercase()

    /** Called by the listener whenever it sees a chat's reply action. */
    fun remember(sender: String, action: Notification.Action, remoteInput: RemoteInput) {
        if (sender.isBlank()) return
        map[norm(sender)] = Handle(action, remoteInput, System.currentTimeMillis())
    }

    /**
     * Try to send [text] into the chat identified by [sender].
     * Returns true only if the reply action fired successfully.
     */
    fun send(ctx: Context, sender: String, text: String): Boolean {
        if (sender.isBlank() || text.isBlank()) return false
        val h = map[norm(sender)] ?: return false
        return try {
            val intent = Intent()
            val results = Bundle().apply { putCharSequence(h.remoteInput.resultKey, text) }
            RemoteInput.addResultsToIntent(h.action.remoteInputs, intent, results)
            h.action.actionIntent.send(ctx, 0, intent)
            true
        } catch (_: Throwable) {
            false
        }
    }
}
