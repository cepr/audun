package com.audun.solar

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Opens the dashboard when the tablet finishes booting, e.g. after a power cut,
 * and after an update has replaced the app. Android 10 and later block apps from
 * opening themselves from the background unless the user has allowed them to
 * display over other apps; MainActivity asks for that.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        try {
            context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            Log.w("Audun", "could not open the dashboard on ${intent.action}: $e")
        }
    }
}
