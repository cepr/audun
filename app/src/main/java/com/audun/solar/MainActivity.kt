package com.audun.solar

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Base64
import android.util.Log
import android.view.View
import android.view.WindowManager
import com.audun.solar.history.HistoryDb
import com.audun.solar.history.Recorder
import com.audun.solar.ui.DashboardView
import com.audun.solar.ui.WallDisplay
import com.audun.solar.update.Release
import com.audun.solar.update.Updater
import java.io.File
import java.util.concurrent.Executors
import org.json.JSONObject

class MainActivity : Activity() {
    private lateinit var dashboard: DashboardView
    private lateinit var poller: Poller
    private val historyDb by lazy { HistoryDb(applicationContext) }
    private val dbThread = Executors.newSingleThreadExecutor()
    private val updateThread = Executors.newSingleThreadExecutor()
    private val currentVersion by lazy { packageManager.getPackageInfo(packageName, 0).versionName ?: "0" }
    private val updater by lazy { Updater(applicationContext, currentVersion) }
    /** The app's own dialog on screen, if any: only one is shown at a time. */
    private var promptDialog: AlertDialog? = null
    /** An update found while another dialog was up; offered once that one closes. */
    private var queuedOffer: Release? = null
    private val uiPrefs by lazy { getSharedPreferences("ui", MODE_PRIVATE) }
    /** An update the user accepted, waiting for them to allow installs in Settings. */
    private var pendingUpdate: Release? = null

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
        applyLocation(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        applyLocation(intent)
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

    /**
     * Setup over adb: `am start -n com.audun.solar/.MainActivity --ef latitude <deg> --ef longitude <deg>`
     * stores where the installation is (north and east positive), for the sunrise time shown at night.
     */
    private fun applyLocation(intent: Intent?) {
        if (intent != null && intent.hasExtra(KEY_LATITUDE) && intent.hasExtra(KEY_LONGITUDE)) {
            val lat = intent.getFloatExtra(KEY_LATITUDE, Float.NaN)
            val lon = intent.getFloatExtra(KEY_LONGITUDE, Float.NaN)
            if (Math.abs(lat) <= 90 && Math.abs(lon) <= 180) {
                uiPrefs.edit().putFloat(KEY_LATITUDE, lat).putFloat(KEY_LONGITUDE, lon).apply()
                Log.i("Audun", "location stored")
            } else {
                Log.w("Audun", "bad latitude/longitude: use --ef with degrees")
            }
        }
        dashboard.location = if (uiPrefs.contains(KEY_LATITUDE) && uiPrefs.contains(KEY_LONGITUDE)) {
            uiPrefs.getFloat(KEY_LATITUDE, 0f).toDouble() to uiPrefs.getFloat(KEY_LONGITUDE, 0f).toDouble()
        } else null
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
        dashboard.post(updateTick)
        // Back from Settings: carry on with the update if installs are now allowed.
        pendingUpdate?.let { r ->
            if (canInstallUpdates()) {
                pendingUpdate = null
                startUpdate(r)
            }
        }
        askForBootStart()
    }

    /**
     * Android 10 and later block apps from opening themselves at boot, except apps the user
     * has allowed to display over other apps. Ask for that once per launch until it is granted
     * or declined for good. See BootReceiver.
     */
    private fun askForBootStart() {
        if (Build.VERSION.SDK_INT < 29 || bootStartAsked || Settings.canDrawOverlays(this)) return
        if (uiPrefs.getBoolean(KEY_NO_BOOT_START, false) || promptDialog?.isShowing == true) return
        bootStartAsked = true
        prompt(
            AlertDialog.Builder(this)
                .setTitle(R.string.boot_start_q)
                .setMessage(R.string.boot_start_explain)
                .setPositiveButton(R.string.open_settings) { _, _ ->
                    try {
                        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                    } catch (e: ActivityNotFoundException) {
                        Log.w("Audun", "no overlay permission screen: $e")
                    }
                }
                .setNegativeButton(R.string.boot_start_no) { _, _ ->
                    uiPrefs.edit().putBoolean(KEY_NO_BOOT_START, true).apply()
                },
        )
    }

    /** Shows one of the app's dialogs. A stray touch on the wall tablet does not count as an answer. */
    private fun prompt(builder: AlertDialog.Builder): AlertDialog {
        val d = builder.setOnDismissListener { onPromptDismissed() }.show()
        d.setCanceledOnTouchOutside(false)
        promptDialog = d
        return d
    }

    private fun onPromptDismissed() {
        hideSystemBars()
        queuedOffer?.let {
            queuedOffer = null
            offerUpdate(it)
        }
    }

    override fun onStop() {
        dashboard.removeCallbacks(brightnessTick)
        dashboard.removeCallbacks(updateTick)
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

    /** Looks for a newer release on GitHub at start, then once a day. */
    private val updateTick = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            // Debug builds carry the debug key, so Android would refuse a release APK over them.
            val debuggable = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
            if (!debuggable && (lastUpdateCheckMs == 0L || now - lastUpdateCheckMs >= UPDATE_INTERVAL_MS)) {
                lastUpdateCheckMs = now
                updateThread.execute {
                    try {
                        val r = updater.fetchLatest()
                        Log.i("Audun", "latest release: ${r?.version}, running $currentVersion")
                        if (r != null && Release.isNewer(r.version, currentVersion)) runOnUiThread { offerUpdate(r) }
                    } catch (e: Exception) {
                        Log.w("Audun", "update check: $e")
                    }
                }
            }
            dashboard.postDelayed(this, UPDATE_TICK_MS)
        }
    }

    private fun offerUpdate(r: Release) {
        if (isFinishing) return
        if (promptDialog?.isShowing == true) {
            queuedOffer = r
            return
        }
        prompt(
            AlertDialog.Builder(this)
                .setTitle(getString(R.string.update_available, r.version))
                .setMessage(R.string.update_question)
                .setPositiveButton(R.string.install) { _, _ -> startUpdate(r) }
                .setNegativeButton(R.string.later, null),
        )
    }

    /** Whether Android lets this app install packages: "Unknown sources" before 8.0, a per-app grant after. */
    @Suppress("DEPRECATION")
    private fun canInstallUpdates(): Boolean =
        if (Build.VERSION.SDK_INT >= 26) packageManager.canRequestPackageInstalls()
        else Settings.Secure.getInt(contentResolver, Settings.Secure.INSTALL_NON_MARKET_APPS, 0) != 0

    private fun startUpdate(r: Release) {
        // Ask for the permission before downloading: the system installer's own prompt for it
        // abandons the install session on recent Android versions.
        if (!canInstallUpdates()) {
            prompt(
                AlertDialog.Builder(this)
                    .setMessage(R.string.unknown_sources_needed)
                    .setPositiveButton(R.string.open_settings) { _, _ ->
                        pendingUpdate = r
                        startActivity(
                            if (Build.VERSION.SDK_INT >= 26) {
                                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
                            } else {
                                Intent(Settings.ACTION_SECURITY_SETTINGS)
                            },
                        )
                    }
                    .setNegativeButton(R.string.cancel, null),
            )
            return
        }
        val progress = prompt(
            AlertDialog.Builder(this)
                .setMessage(getString(R.string.downloading, 0))
                .setCancelable(false),
        )
        updateThread.execute {
            val apk = File(cacheDir, "update.apk")
            val ok = try {
                updater.download(r.apkUrl, apk) { pct ->
                    if (pct >= 0) runOnUiThread { progress.setMessage(getString(R.string.downloading, pct)) }
                }
                updater.install(apk)
                true
            } catch (e: Exception) {
                Log.w("Audun", "update ${r.version}: $e")
                false
            }
            runOnUiThread {
                progress.dismiss()
                if (!ok && !isFinishing) {
                    prompt(
                        AlertDialog.Builder(this)
                            .setMessage(R.string.update_failed)
                            .setPositiveButton(android.R.string.ok, null),
                    )
                }
            }
        }
    }

    private companion object {
        const val NIGHT_BRIGHTNESS = 0.01f
        const val UPDATE_TICK_MS = 60 * 60 * 1000L
        const val UPDATE_INTERVAL_MS = 24 * 60 * 60 * 1000L
        /** Per process, so a restart of the app checks again right away. */
        var lastUpdateCheckMs = 0L
        /** Per process: ask about starting at boot at most once per launch. */
        var bootStartAsked = false
        const val KEY_NO_BOOT_START = "no_boot_start"
        const val KEY_LATITUDE = "latitude"
        const val KEY_LONGITUDE = "longitude"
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
