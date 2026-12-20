package com.audun.solar.data.tuya

import android.util.Log

/** Where to find a device and how to talk to it. [ip]/[version] null means "use discovery". */
data class TuyaDeviceConfig(val id: String, val key: String, val ip: String? = null, val version: String? = null, val port: Int = 6668)

/**
 * Keeps one connection to a Tuya device open on its own thread, polls its data points
 * and carries out queued "set" commands. A slow or absent device never delays the others.
 */
class TuyaWorker(
    private val name: String,
    private val config: TuyaDeviceConfig,
    private val discovery: TuyaDiscovery,
    private val onDps: (Map<String, Any>) -> Unit,
    private val onCommandDone: () -> Unit = {},
) {
    private val lock = Object()
    private var pending: Pair<String, Any>? = null
    @Volatile private var thread: Thread? = null

    fun start() {
        if (thread != null) return
        thread = Thread({ run() }, "tuya-$name").also { it.start() }
    }

    fun stop() {
        thread?.interrupt()
        thread = null
    }

    /** Queues a command; the worker sends it at once and reports back through [onCommandDone]. */
    fun set(dp: String, value: Any) {
        synchronized(lock) {
            pending = dp to value
            lock.notifyAll()
        }
    }

    private fun run() {
        val me = Thread.currentThread()
        var conn: TuyaConnection? = null
        try {
            while (thread === me) {
                val cmd = synchronized(lock) { pending.also { pending = null } }
                // A command gets a second try on a fresh connection, since the open one may have gone stale.
                for (attempt in 1..2) {
                    try {
                        if (conn == null) {
                            val found = discovery.devices[config.id]
                            val ip = config.ip ?: found?.ip
                            val version = config.version ?: found?.version
                            if (ip != null && version != null) {
                                conn = TuyaConnection(ip, config.id, config.key.toByteArray(), version, config.port).also { it.connect() }
                                Log.i(TAG, "$name: connected to $ip (v$version)")
                            }
                        }
                        conn?.let { c ->
                            if (cmd != null) c.set(cmd.first, cmd.second)
                            onDps(c.query())
                        }
                        break
                    } catch (e: InterruptedException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "$name: $e")
                        conn?.close()
                        conn = null
                        if (cmd == null) break
                    }
                }
                if (cmd != null) onCommandDone()
                synchronized(lock) { if (pending == null) lock.wait(POLL_INTERVAL_MS) }
            }
        } catch (e: InterruptedException) {
            // stopped
        } finally {
            conn?.close()
        }
    }

    private companion object {
        const val TAG = "Audun"
        const val POLL_INTERVAL_MS = 5_000L
    }
}
