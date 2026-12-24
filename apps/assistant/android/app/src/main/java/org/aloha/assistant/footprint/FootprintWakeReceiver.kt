package org.aloha.assistant.footprint

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Best-effort wake check for a live session; never starts a service after kill/reboot. */
class FootprintWakeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = callback ?: return
        val pending = goAsync()
        action { pending.finish() }
    }
    companion object {
        @Volatile internal var callback: ((() -> Unit) -> Unit)? = null
    }
}
