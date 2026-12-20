package com.audun.solar

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Opens the dashboard when the tablet finishes booting, e.g. after a power cut.
 * Works on the Android 5 tablet; Android 10 and later no longer let apps open
 * themselves from the background, so there this does nothing.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        try {
            context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            // not allowed on this Android version
        }
    }
}
