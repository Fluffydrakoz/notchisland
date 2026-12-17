package com.notchisland

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (Prefs.bool(c, "enabled", false) && Settings.canDrawOverlays(c)) {
            try { IslandService.start(c) } catch (e: Exception) { }
        }
    }
}
