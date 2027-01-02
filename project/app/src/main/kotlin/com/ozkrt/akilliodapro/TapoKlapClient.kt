package com.ozkrt.akilliodapro

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Tapo "KLAP" yerel ağ protokolü istemcisi.
 * Modern (2022+) firmware'li Tapo P100/P110 cihazları bu protokolü kullanır.
 * Kimlik doğrulama, TP-Link/Tapo bulut hesabının email+şifresinden türetilen
 * bir hash ile cihazla *yerel ağ üzerinden* yapılır (internete çıkmaz).
 */
class TapoKlapClient(
    private val ip: String, private val email: String, private val password: String,
    private val zamanAsimi: Int = 5000
) {

    private var cookie: String? = null
    private var key: ByteArray? = null
    private var ivPrefix: ByteArray? = null
    private var seq: Int = 0
    private var sig: ByteArray? = null
    private val terminalUUID: String = UUID.randomUUID().toString()

    private fun sha256(vararg parts: ByteArray): ByteArray {
        val d = MessageDigest.getInstance("SHA-256")
        parts.forEach { d.update(it) }
        return d.digest()
    }

    private fun sha1(s: String): ByteArray =
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray(Charsets.UTF_8))

    private fun authHash(): ByteArray = sha256(sha1(email), sha1(password))

    /** El sıkışma (handshake1 + handshake2). Başarısızsa exception fırlatır. */
    fun girisYap() {
        val localSeed = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val h1 = postRaw("/app/handshake1", localSeed, null)
        val body1 = h1.second
        if (h1.third == 403) throw SecurityException("cihaz bağlantıya izin vermedi. Tapo uygulamasında Third-Party Compatibility ayarını aç (açıksa kapatıp tekrar aç)")
        if (h1.third != 200) throw IllegalStateException("cihaz bu bağlantı türünü desteklemiyor (HTTP ${h1.third}). Tapo uygulamasından cihazın yazılımını güncelle")
        if (body1.size < 48) throw IllegalStateException("handshake1 cevabı eksik (${body1.size} bayt)")
        val remoteSeed = body1.copyOfRange(0, 16)
        val serverHash = body1.copyOfRange(16, 48)
        val ah = authHash()
        val beklenen = sha256(localSeed, remoteSeed, ah)
        if (!beklenen.contentEquals(serverHash)) {
            throw SecurityException("Tapo hesabı doğrulanamadı: email/şifre bu cihaza ait TP-Link hesabıyla eşleşmiyor")
        }
        cookie = h1.first

        val payload2 = sha256(remoteSeed, localSeed, ah)
        val h2 = postRaw("/app/handshake2", payload2, cookie)
        if (h2.third != 200) throw IllegalStateException("handshake2 reddedildi (HTTP ${h2.third})")

        key = sha256("lsk".toByteArray(), localSeed, remoteSeed, ah).copyOfRange(0, 16)
        val fullIv = sha256("iv".toByteArray(), localSeed, remoteSeed, ah)
        ivPrefix = fullIv.copyOfRange(0, 12)
        seq = ((fullIv[28].toInt() and 0xFF) shl 24) or
              ((fullIv[29].toInt() and 0xFF) shl 16) or
              ((fullIv[30].toInt() and 0xFF) shl 8) or
              (fullIv[31].toInt() and 0xFF)
        sig = sha256("ldk".toByteArray(), localSeed, remoteSeed, ah).copyOfRange(0, 28)
    }

    private fun ivSeq(): ByteArray {
        val s = seq
        val seqBytes = byteArrayOf(
            ((s shr 24) and 0xFF).toByte(), ((s shr 16) and 0xFF).toByte(),
            ((s shr 8) and 0xFF).toByte(), (s and 0xFF).toByte()
        )
        return ivPrefix!! + seqBytes
    }

    /** Şifrelenmiş komut gönderir. method+params JSON olarak cihaza gider. */
    fun komutGonder(method: String, params: JSONObject?): JSONObject {
        if (key == null) throw IllegalStateException("önce girisYap() çağrılmalı")
        seq += 1
        val req = JSONObject()
        req.put("method", method)
        if (params != null) req.put("params", params)
        req.put("requestTimeMils", System.currentTimeMillis())
        req.put("terminalUUID", terminalUUID)

        val plain = pkcs7Pad(req.toString().toByteArray(Charsets.UTF_8))
        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(ivSeq()))
        val ciphertext = cipher.doFinal(plain)

        val seqBytes = byteArrayOf(
            ((seq shr 24) and 0xFF).toByte(), ((seq shr 16) and 0xFF).toByte(),
            ((seq shr 8) and 0xFF).toByte(), (seq and 0xFF).toByte()
        )
        val signature = sha256(sig!!, seqBytes, ciphertext)
        val body = signature + ciphertext

        val (_, respBody, status) = postRaw("/app/request?seq=$seq", body, cookie)
        if (status != 200) throw IllegalStateException("cihaz isteği reddetti (HTTP $status)")

        val encPart = respBody.copyOfRange(32, respBody.size)
        val dcipher = Cipher.getInstance("AES/CBC/NoPadding")
        dcipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(ivSeq()))
        val decPadded = dcipher.doFinal(encPart)
        val dec = pkcs7Unpad(decPadded)
        return JSONObject(String(dec, Charsets.UTF_8))
    }

    fun prizAc(acik: Boolean) = ayarla(JSONObject().put("device_on", acik))

    /** Cihazın anlık durumu (device_on, brightness, hue, saturation, color_temp, mac...). */
    fun bilgi(): JSONObject {
        val r = komutGonder("get_device_info", null)
        val hata = r.optInt("error_code", -999)
        if (hata != 0) throw IllegalStateException("cihaz hata kodu döndürdü: $hata")
        return r.getJSONObject("result")
    }

    fun ayarla(p: JSONObject) {
        val r = komutGonder("set_device_info", p)
        val hata = r.optInt("error_code", -999)
        if (hata != 0) throw IllegalStateException("cihaz hata kodu döndürdü: $hata")
    }

    private fun pkcs7Pad(data: ByteArray): ByteArray {
        val padLen = 16 - (data.size % 16)
        val out = ByteArray(data.size + padLen)
        System.arraycopy(data, 0, out, 0, data.size)
        for (i in data.size until out.size) out[i] = padLen.toByte()
        return out
    }

    private fun pkcs7Unpad(data: ByteArray): ByteArray {
        val padLen = data[data.size - 1].toInt() and 0xFF
        if (padLen in 1..16) return data.copyOfRange(0, data.size - padLen)
        return data
    }

    /** Ham POST. Dönen: Triple(Set-Cookie değeri, body bayt dizisi, HTTP durum kodu) */
    private fun postRaw(path: String, body: ByteArray, cookieHeader: String?): Triple<String?, ByteArray, Int> {
        val url = URL("http://$ip$path")
        val con = url.openConnection() as HttpURLConnection
        con.requestMethod = "POST"
        con.doOutput = true
        con.connectTimeout = zamanAsimi
        con.readTimeout = zamanAsimi
        con.setRequestProperty("Content-Type", "application/octet-stream")
        if (cookieHeader != null) con.setRequestProperty("Cookie", cookieHeader)
        con.outputStream.use { it.write(body) }
        val status = con.responseCode
        val stream = if (status in 200..299) con.inputStream else con.errorStream
        val respBytes = stream?.readBytes() ?: ByteArray(0)
        var newCookie = cookieHeader
        con.headerFields["Set-Cookie"]?.firstOrNull()?.let { raw ->
            newCookie = raw.substringBefore(";")
        }
        con.disconnect()
        return Triple(newCookie, respBytes, status)
    }
}
