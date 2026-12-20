package com.audun.solar

import com.audun.solar.data.tuya.TuyaCodec
import com.audun.solar.data.tuya.TuyaConnection
import com.audun.solar.data.tuya.TuyaDiscovery
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeNotNull
import org.junit.Test

/** Expected bytes were produced by tinytuya 1.22 (see tools/fake_tuya_device.py). */
class TuyaCodecTest {
    private val key = "0123456789abcdef".toByteArray()
    private val sessionKey = hex("66c0d72e3ec70800f70b18898e76c684")

    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    @Test fun packsV33QueryLikeTinytuya() {
        val json = """{"gwId":"abc","devId":"abc","uid":"abc","t":"1700000000"}""".toByteArray()
        val frame = TuyaCodec.pack(1, TuyaCodec.DP_QUERY, TuyaCodec.aes(key, json, true), null)
        assertEquals(
            "000055aa000000010000000a000000484fccec16027646a67de7d69a81745b28f453edabddc7e4a952cbebbac1e4aed6552ae08abc57c95ce6eea621e55242e765ac5e1d1e3c3c395817ca95740225b43360e9580000aa55",
            frame.hex(),
        )
    }

    @Test fun packsV33ControlWithPlainVersionHeader() {
        val payload = TuyaCodec.versionHeader("3.3") + TuyaCodec.aes(key, """{"dps":{"1":true}}""".toByteArray(), true)
        assertEquals(
            "000055aa000000020000000700000037332e33000000000000000000000000c27ee03f8be481e63320de7dc6eb429664215f365b0dad6b2ac8fab15b1d40bd81908fde0000aa55",
            TuyaCodec.pack(2, TuyaCodec.CONTROL, payload, null).hex(),
        )
    }

    @Test fun derivesSessionKey() {
        val local = ByteArray(16) { it.toByte() }
        val remote = ByteArray(16) { (100 + it).toByte() }
        assertArrayEquals(sessionKey, TuyaCodec.sessionKey(key, local, remote))
    }

    @Test fun packsV34ControlWithEncryptedHeaderAndHmac() {
        val plain = TuyaCodec.versionHeader("3.4") + """{"protocol":5,"t":1700000000,"data":{"dps":{"1":false}}}""".toByteArray()
        assertEquals(
            "000055aa000000030000000d00000074e83c44d2b11a6f3c76eb5859bc3390fbd78326e53d680c0218d3ac3dee846cccaa9107ec337ba666a06cb6dd2be9e16807e7153a166b14d2d2bb9bc3235217e118e4ea18b597138334791294d8e8e44028344bdb2fbab07e945ca2b7a0c135d2ad0bd3a008395c321970080b95d0c97d0000aa55",
            TuyaCodec.pack(3, TuyaCodec.CONTROL_NEW, TuyaCodec.aes(sessionKey, plain, true), sessionKey).hex(),
        )
    }

    private val v34Reply = "000055aa000000090000001000000048000000003c6a70cb67fd17bf9a5f1ebea2d1c3437b4ed95968880eb3dfb0a63c63d6b4a3d34e8329c3b52dd44d2f0e3cdb94dc8722683fd3710ff5f405492e3c90894a6f0000aa55"

    @Test fun unpacksV34DeviceReply() {
        val f = TuyaCodec.unpack(hex(v34Reply), sessionKey)
        assertEquals(9, f.seq)
        assertEquals(TuyaCodec.DP_QUERY_NEW, f.cmd)
        assertEquals(0, f.retcode)
        assertEquals("""{"dps":{"1":true,"9":0}}""", String(TuyaCodec.aes(sessionKey, f.payload, false)))
    }

    @Test fun rejectsFrameSignedWithAnotherKey() {
        assertThrows(java.io.IOException::class.java) { TuyaCodec.unpack(hex(v34Reply), key) }
    }

    @Test fun parsesRealDiscoveryBroadcast() {
        // Captured from the Smart Switch on the home network.
        val datagram = hex(
            "000055aa00000000000000130000009c0000000023d01e5fef56833314cef60fb086ed33a0c04a4bd65a7eeb8081f1221829790fe36f75c75f83785601ae8c65099476d041eb9788f5cfbb76692160e8480280d37256f992ef0bb3c9946f6ca8e2e148532e0dbc9a92c3317286ebf238be579786cd2a29b69cdb43d44ff453cc2c817959e0ae78ac728c33a25f105984f5a8432e7a23e3b2249f5adf48a714f851aaf439329426a00000aa55",
        )
        val (id, loc) = TuyaDiscovery.parse(datagram)!!
        assertEquals("bfe3f6c553e90be95bmoaf", id)
        assertEquals(TuyaDiscovery.Location("192.168.0.238", "3.3"), loc)
    }

    /**
     * End-to-end against tools/fake_tuya_device.py. Runs only when FAKE_TUYA is set,
     * e.g. FAKE_TUYA="3.3:16833,3.4:16834,3.3:16835" (version:port, all on localhost).
     */
    @Test fun talksToSimulatedDevices() {
        val spec = System.getenv("FAKE_TUYA")
        assumeNotNull(spec)
        for (entry in spec!!.split(",")) {
            val (version, port) = entry.split(":")
            TuyaConnection("127.0.0.1", "abc", key, version, port.toInt()).use { c ->
                c.connect()
                assertEquals("$entry initial", true, c.query()["1"])
                c.set("1", false)
                assertEquals("$entry after off", false, c.query()["1"])
                c.set("1", true)
                assertEquals("$entry after on", true, c.dps["1"])
            }
        }
    }
}
