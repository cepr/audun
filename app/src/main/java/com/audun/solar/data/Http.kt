package com.audun.solar.data

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object Http {
    /** GET a small JSON document. Throws on any network or parse failure. */
    fun getJson(url: String, connectMs: Int = 2000, readMs: Int = 3000): JSONObject {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = connectMs
            c.readTimeout = readMs
            c.useCaches = false
            c.setRequestProperty("Connection", "close")
            if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode}")
            val text = c.inputStream.bufferedReader().use { it.readText() }
            return JSONObject(text)
        } finally {
            c.disconnect()
        }
    }
}
