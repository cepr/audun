package com.audun.solar

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.util.Log
import android.view.View
import android.view.WindowManager
import com.audun.solar.history.HistoryDb
import com.audun.solar.history.Recorder
import com.audun.solar.ui.DashboardView
import com.audun.solar.ui.WallDisplay
import java.util.concurrent.Executors
import org.json.JSONObject

class MainActivity : Activity() {
    private lateinit var dashboard: DashboardView
    private lateinit var poller: Poller
    private val historyDb by lazy { HistoryDb(applicationContext) }
    private val dbThread = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 28) {
            // Draw behind a phone's camera cutout too; the view keeps clear of it itself.
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        dashboard = DashboardView(this)
        setContentView(dashboard)
        poller = Poller(getSharedPreferences("devices", MODE_PRIVATE), Recorder(historyDb)) { dashboard.state = it }
        dashboard.onHistoryRequest = { day ->
            dbThread.execute {
                val data = historyDb.loadDay(day)
                runOnUiThread { if (dashboard.historyDayMs == day) dashboard.history = data }
            }
        }
        dashboard.onHeaterTap = { confirmHeaterSwitch() }
        applyConfig(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (applyConfig(intent)) {
            poller.stop()
            poller.start()
        }
    }

    /**
     * Setup over adb: `am start -n com.audun.solar/.MainActivity --es tuya_config_b64 <base64 JSON>`
     * stores the Tuya device IDs and local keys (see Poller.saveTuyaConfig).
     */
    private fun applyConfig(intent: Intent?): Boolean {
        val b64 = intent?.getStringExtra("tuya_config_b64") ?: return false
        return try {
            poller.saveTuyaConfig(JSONObject(String(Base64.decode(b64, Base64.DEFAULT))))
            Log.i("Audun", "Tuya device settings stored")
            true
        } catch (e: Exception) {
            Log.w("Audun", "bad tuya_config_b64: $e")
            false
        }
    }

    private fun confirmHeaterSwitch() {
        val s = dashboard.state
        val on = s.freshHeater(System.currentTimeMillis())?.on ?: return
        if (s.heaterTarget != null) return
        AlertDialog.Builder(this)
            .setTitle(if (on) R.string.heater_off_q else R.string.heater_on_q)
            .setPositiveButton(if (on) R.string.switch_off else R.string.switch_on) { _, _ -> poller.setHeater(!on) }
            .setNegativeButton(R.string.cancel, null)
            .setOnDismissListener { hideSystemBars() }
            .show()
    }

    override fun onStart() {
        super.onStart()
        poller.start()
        dashboard.post(brightnessTick)
    }

    override fun onStop() {
        dashboard.removeCallbacks(brightnessTick)
        poller.stop()
        super.onStop()
    }

    /** At night the backlight goes to its minimum; a touch brings it back for a while. */
    private val brightnessTick = object : Runnable {
        override fun run() {
            val dim = WallDisplay.isDimmed(System.currentTimeMillis(), dashboard.lastTouchMs)
            val wanted = if (dim) NIGHT_BRIGHTNESS else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            val lp = window.attributes
            if (lp.screenBrightness != wanted) {
                lp.screenBrightness = wanted
                window.attributes = lp
            }
            dashboard.postDelayed(this, 1000)
        }
    }

    private companion object {
        const val NIGHT_BRIGHTNESS = 0.01f
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    /** Wall-tablet mode: hide status and navigation bars until the user swipes them in. */
    @Suppress("DEPRECATION")
    private fun hideSystemBars() {
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }
}
