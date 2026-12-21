package com.audun.solar.update

import org.json.JSONObject

/** A published GitHub release that carries an APK. */
data class Release(val version: String, val apkUrl: String) {
    companion object {
        /** Reads a `GET /repos/{owner}/{repo}/releases/latest` answer. Null if it has no usable APK. */
        fun parse(json: JSONObject): Release? {
            if (json.optBoolean("draft") || json.optBoolean("prerelease")) return null
            val version = json.optString("tag_name").removePrefix("v").ifEmpty { return null }
            val assets = json.optJSONArray("assets") ?: return null
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                val url = a.optString("browser_download_url")
                if (a.optString("name").endsWith(".apk") && url.startsWith("https://")) {
                    return Release(version, url)
                }
            }
            return null
        }

        /** True if [candidate] is a later dotted version than [current]; false if either is not numeric. */
        fun isNewer(candidate: String, current: String): Boolean {
            val a = numbers(candidate) ?: return false
            val b = numbers(current) ?: return false
            for (i in 0 until maxOf(a.size, b.size)) {
                val x = a.getOrElse(i) { 0 }
                val y = b.getOrElse(i) { 0 }
                if (x != y) return x > y
            }
            return false
        }

        private fun numbers(v: String): List<Int>? =
            v.trim().removePrefix("v").split('.').map { it.toIntOrNull() ?: return null }
    }
}
