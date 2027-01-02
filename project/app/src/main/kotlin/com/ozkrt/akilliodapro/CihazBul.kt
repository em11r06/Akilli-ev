package com.ozkrt.akilliodapro

import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.security.KeyPairGenerator
import java.util.Base64
import java.util.zip.CRC32

class Cihaz(val ip: String, val mac: String, val model: String, val tur: String, val baglanti: String)

/** Aynı Wi-Fi'daki Tapo cihazlarını bulur (UDP 20002 yayını). IP'leri elle aramaya gerek kalmaz. */
object CihazBul {
    private val ESKI_SORU = byteArrayOf(2, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0x46, 0x3c, 0xb5.toByte(), 0xd3.toByte())

    private val yeniSoru: ByteArray by lazy {
        val acik = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().public.encoded
        val pem = "-----BEGIN PUBLIC KEY-----\n" + Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(acik) + "\n-----END PUBLIC KEY-----\n"
        soruKur(JSONObject().put("params", JSONObject().put("rsa_key", pem)).toString().toByteArray())
    }

    internal fun soruKur(govde: ByteArray): ByteArray {
        val b = ByteArray(16 + govde.size)
        b[0] = 2; b[3] = 1
        b[4] = (govde.size shr 8).toByte(); b[5] = govde.size.toByte()
        b[6] = 17
        val seri = ByteArray(4).also { java.security.SecureRandom().nextBytes(it) }
        seri.copyInto(b, 8)
        byteArrayOf(0x5A, 0x6B, 0x7C, 0x8D.toByte()).copyInto(b, 12)
        govde.copyInto(b, 16)
        val crc = CRC32().apply { update(b) }.value
        for (i in 0..3) b[12 + i] = (crc shr (24 - 8 * i)).toByte()
        return b
    }

    internal fun coz(veri: ByteArray, uzunluk: Int, gonderen: String): Cihaz? = try {
        val r = JSONObject(String(veri, 16, uzunluk - 16, Charsets.UTF_8)).getJSONObject("result")
        Cihaz(
            r.optString("ip").ifEmpty { gonderen }, r.optString("mac"), r.optString("device_model"), r.optString("device_type"),
            r.optJSONObject("mgt_encrypt_schm")?.optString("encrypt_type") ?: ""
        )
    } catch (e: Exception) { null }

    private fun adresler(): List<InetAddress> {
        val l = linkedSetOf<InetAddress>(InetAddress.getByName("255.255.255.255"))
        try {
            for (n in NetworkInterface.getNetworkInterfaces()) if (n.isUp && !n.isLoopback)
                for (a in n.interfaceAddresses) a.broadcast?.let { l.add(it) }
        } catch (e: Exception) { }
        return l.toList()
    }

    fun ara(sure: Long = 2500, hedefler: List<InetAddress> = adresler(), kapi: Int = 20002): List<Cihaz> {
        val bulunan = LinkedHashMap<String, Cihaz>()
        DatagramSocket().use { s ->
            s.broadcast = true
            s.soTimeout = 250
            val bas = System.nanoTime()
            fun gecen() = (System.nanoTime() - bas) / 1_000_000
            var gonderildi = 0
            val tampon = ByteArray(8192)
            while (gecen() < sure) {
                if (gonderildi < 3 && gecen() >= gonderildi * 500L) {
                    gonderildi++
                    for (h in hedefler) for (q in listOf(yeniSoru, ESKI_SORU)) try { s.send(DatagramPacket(q, q.size, h, kapi)) } catch (e: java.io.IOException) { }
                }
                val p = DatagramPacket(tampon, tampon.size)
                try { s.receive(p) } catch (e: SocketTimeoutException) { continue }
                if (p.length > 16) coz(tampon, p.length, p.address.hostAddress ?: "")?.let { bulunan[it.mac.ifEmpty { it.ip }] = it }
            }
        }
        return bulunan.values.toList()
    }
}
