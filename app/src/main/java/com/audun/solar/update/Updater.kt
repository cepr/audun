package com.audun.solar.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import org.json.JSONObject

/** Finds, downloads and installs new releases from GitHub. Network calls block: run them off the UI thread. */
class Updater(private val context: Context, private val currentVersion: String) {

    /** The latest published release, or null if it has no APK. Throws on network failure. */
    fun fetchLatest(): Release? = open(LATEST_URL, "application/vnd.github+json").useBody { conn, input ->
        Release.parse(JSONObject(input.bufferedReader().readText()))
    }

    /** Downloads [url] to [dest], reporting progress in percent (-1 when the size is unknown). */
    fun download(url: String, dest: File, onProgress: (Int) -> Unit) {
        open(url, "application/octet-stream").useBody { conn, input ->
            val total = conn.contentLength.toLong()
            var done = 0L
            var lastPct = -2
            dest.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    val pct = if (total > 0) (done * 100 / total).toInt() else -1
                    if (pct != lastPct) {
                        lastPct = pct
                        onProgress(pct)
                    }
                }
            }
            if (total > 0 && done != total) throw IOException("download cut short: $done of $total bytes")
        }
    }

    /**
     * Hands [apk] to the system installer. Android then asks the user to confirm;
     * the update replaces this app only if it carries the same signature.
     */
    fun install(apk: File) {
        if (Build.VERSION.SDK_INT < 24) installWithIntent(apk) else installWithSession(apk)
    }

    /**
     * Before Android 7: opens the installer's own screen on the file. Install sessions exist
     * from Android 5, but Samsung's Android 5 installer has no screen to confirm one.
     */
    @Suppress("DEPRECATION")
    private fun installWithIntent(apk: File) {
        // The installer runs as another user and reads the file by its path.
        if (!apk.setReadable(true, false)) throw IOException("cannot make $apk readable")
        context.startActivity(
            Intent(Intent.ACTION_INSTALL_PACKAGE, Uri.fromFile(apk)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /** Android 7 and later: an install session, confirmed through [UpdateResultReceiver]. */
    private fun installWithSession(apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            apk.inputStream().use { input ->
                session.openWrite("update.apk", 0, apk.length()).use { out ->
                    input.copyTo(out)
                    session.fsync(out)
                }
            }
            var flags = PendingIntent.FLAG_UPDATE_CURRENT
            // The installer adds its result to the intent, so it must stay mutable (FLAG_MUTABLE, API 31).
            if (Build.VERSION.SDK_INT >= 31) flags = flags or 0x02000000
            val pi = PendingIntent.getBroadcast(
                context, id, Intent(context, UpdateResultReceiver::class.java), flags,
            )
            session.commit(pi.intentSender)
        }
    }

    /** Opens a GET, following up to [MAX_REDIRECTS] redirects so every hop uses [GithubTls]. */
    private fun open(start: String, accept: String): HttpURLConnection {
        var url = URL(start)
        repeat(MAX_REDIRECTS + 1) {
            if (url.protocol != "https") throw IOException("refusing non-HTTPS URL $url")
            val c = url.openConnection() as HttpsURLConnection
            c.sslSocketFactory = GithubTls.socketFactory(context)
            c.instanceFollowRedirects = false
            c.connectTimeout = 10_000
            c.readTimeout = 30_000
            c.useCaches = false
            c.setRequestProperty("Accept", accept)
            c.setRequestProperty("User-Agent", "Audun/$currentVersion")
            when (val code = c.responseCode) {
                200 -> return c
                301, 302, 303, 307, 308 -> {
                    val next = c.getHeaderField("Location")
                    c.disconnect()
                    url = URL(url, next ?: throw IOException("redirect without Location"))
                }
                else -> {
                    c.disconnect()
                    throw IOException("HTTP $code from ${url.host}")
                }
            }
        }
        throw IOException("too many redirects")
    }

    private inline fun <T> HttpURLConnection.useBody(block: (HttpURLConnection, InputStream) -> T): T =
        try {
            inputStream.use { block(this, it) }
        } finally {
            disconnect()
        }

    companion object {
        private const val LATEST_URL = "https://api.github.com/repos/cepr/audun/releases/latest"
        private const val MAX_REDIRECTS = 5
    }
}
