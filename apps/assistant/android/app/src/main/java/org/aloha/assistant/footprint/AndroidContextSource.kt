package org.aloha.assistant.footprint

import android.bluetooth.BluetoothDevice
import android.content.*
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler

/** Only system connection transitions, no active radio scans and no raw network identifiers. */
internal class AndroidContextSource(private val context:Context,private val handler:Handler,
    private val onEvent:(String)->Unit):AutoCloseable {
    private var registered=false
    private val receiver=object:BroadcastReceiver() {
        override fun onReceive(context:Context,intent:Intent) {
            val event=when(intent.action) {
                WifiManager.NETWORK_STATE_CHANGED_ACTION -> "wifi_state_changed"
                BluetoothDevice.ACTION_ACL_CONNECTED -> "bluetooth_connected"
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> "bluetooth_disconnected"
                else -> return
            }
            handler.post { if(registered)onEvent(event) }
        }
    }
    fun start() {
        val filter=IntentFilter().apply {
            addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        // System Bluetooth broadcasts may originate from a privileged non-system UID.
        if(Build.VERSION.SDK_INT>=33) context.registerReceiver(receiver,filter,Context.RECEIVER_EXPORTED)
        else context.registerReceiver(receiver,filter)
        registered=true
    }
    override fun close() { if(registered){ registered=false;context.unregisterReceiver(receiver) } }
}
