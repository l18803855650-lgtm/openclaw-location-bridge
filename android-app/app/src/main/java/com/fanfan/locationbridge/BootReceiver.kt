package ai.openclaw.locationbridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (!BridgePrefs.isServiceEnabled(context)) return
        startBridgeService(context, LocationBridgeService.ACTION_START)
    }
}
