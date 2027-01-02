package com.ozkrt.akilliodapro

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocketFactory

open class BulutHata(mesaj: String, val kod: Int = 0) : Exception(mesaj)
class JetonGecersiz(m: String) : BulutHata(m)
class DesteklenmeyenIstek(m: String) : BulutHata(m)
class CihazCevrimdisi : BulutHata("TP-Link cihazı çevrimdışı gösteriyor. Elektriği ve evdeki internet açık mı?")
/** Yeni cihazdan girişte TP-Link e-postayla kod ister. */
class KodGerekli : BulutHata("TP-Link e-postana bir doğrulama kodu gönderdi")
/** Şifre yanlış ya da hesap kilitli: kullanıcı düzeltmeden tekrar giriş denenmez, yoksa kilit uzar. */
class GirisReddedildi(m: String) : BulutHata(m)

/**
 * Evde değilken kullanılan yol: komut TP-Link'in sunucusundan cihaza gider (Tapo uygulamasının yaptığı gibi).
 * Resmî olarak belgelenmiş bir API değildir; TP-Link değiştirirse çalışmayabilir.
 */
class TapoBulut(
    private val email: String, private val sifre: String,
    private val oku: (String) -> String, private val yaz: (Map<String, String>) -> Unit,
    private val tls: SSLSocketFactory?, private val anaSunucu: String = "https://n-wap.i.tplinkcloud.com",
    private val guvenilir: (URL) -> Boolean = { u -> u.protocol == "https" && ALANLAR.any { u.host == it || u.host.endsWith(".$it") } }
) {
    companion object {
        private val ALANLAR = listOf("tplinkcloud.com", "tplinknbu.com")
        private const val UYGULAMA = "TP-Link_Tapo_Android"
        private const val SURUM = "3.4.451"
        // Kullanıcıya değil uygulamaya ait, herkesçe bilinen imza anahtarları
        private const val ERISIM = "4d11b6b9d5ea4d19a829adbb9714b057"
        private const val IMZA = "6ed7d97f3e73467f8a5bab90b577ba4c"
        private const val ZAMAN = "9999999999"
        private const val IOT = "nbu.iot-app-server.app-v2"
    }

    private val terminal: String = oku("bulutTerm").ifEmpty { UUID.randomUUID().toString().also { yaz(mapOf("bulutTerm" to it)) } }
    private var sunucu = oku("bulutSunucu").ifEmpty { anaSunucu }
    @Volatile private var jeton = oku("bulutJeton")
    private var surec: String? = null
    private var liste: List<JSONObject>? = null
    private var gecisBicimi = 0
    private var iotSunucu: String? = null
    private val yol = java.util.concurrent.ConcurrentHashMap<String, String>()

    val bagli get() = jeton.isNotEmpty()

    // --- HTTP ---
    private fun baglanti(adres: String): HttpURLConnection {
        val u = URL(adres)
        if (!guvenilir(u)) throw BulutHata("TP-Link'e ait olmayan sunucu: ${u.host}")
        return (u.openConnection() as HttpURLConnection).apply {
            if (this is HttpsURLConnection && tls != null) sslSocketFactory = tls
            connectTimeout = 10000; readTimeout = 15000
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", "Dalvik/2.1.0 (Linux; U; Android 14)")
            setRequestProperty("Content-Type", "application/json;charset=UTF-8")
        }
    }

    private fun gonder(con: HttpURLConnection, govde: String?): Pair<Int, String> {
        if (govde != null) { con.doOutput = true; con.outputStream.use { it.write(govde.toByteArray()) } }
        val kod = con.responseCode
        val metin = (if (kod < 400) con.inputStream else con.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
        return kod to metin
    }

    /** İmzalı v2 isteği; zarfı (error_code, msg, result) döndürür. */
    private fun istek(taban: String, yolu: String, govde: JSONObject, jetonla: String? = null): JSONObject {
        val metin = govde.toString()
        val sorgu = linkedMapOf("appName" to UYGULAMA, "appVer" to SURUM, "netType" to "wifi", "termID" to terminal, "ospf" to "Android 14",
            "brand" to "TPLINK", "locale" to "en_US", "model" to "Android", "termName" to "AkilliOda", "termMeta" to "AkilliOda")
        if (jetonla != null) sorgu["token"] = jetonla
        val con = baglanti(taban.trimEnd('/') + yolu + "?" + sorgu.entries.joinToString("&") { it.key + "=" + URLEncoder.encode(it.value, "UTF-8") })
        con.requestMethod = "POST"
        val md5 = Base64.getEncoder().encodeToString(MessageDigest.getInstance("MD5").digest(metin.toByteArray()))
        val tek = UUID.randomUUID().toString()
        val imza = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec(IMZA.toByteArray(), "HmacSHA1")) }
            .doFinal("$md5\n$ZAMAN\n$tek\n$yolu".toByteArray()).joinToString("") { "%02x".format(it) }
        con.setRequestProperty("Content-MD5", md5)
        con.setRequestProperty("X-Authorization", "Timestamp=$ZAMAN, Nonce=$tek, AccessKey=$ERISIM, Signature=$imza")
        val (kod, cevap) = gonder(con, metin)
        if (kod == 404 || kod == 405) throw DesteklenmeyenIstek("TP-Link bu isteği tanımıyor (HTTP $kod)")
        if (kod != 200) throw BulutHata("TP-Link sunucusu HTTP $kod döndürdü", kod)
        return try { JSONObject(cevap) } catch (e: org.json.JSONException) { throw BulutHata("TP-Link'ten okunamayan cevap geldi") }
    }

    private fun denetle(z: JSONObject): JSONObject {
        when (val k = z.optInt("error_code", -1)) {
            0 -> return z.optJSONObject("result") ?: JSONObject()
            -20651, -20675 -> throw JetonGecersiz("oturum süresi doldu")
            -20103, -20104 -> throw DesteklenmeyenIstek("TP-Link isteği kabul etmedi ($k)")
            -20571 -> throw CihazCevrimdisi()
            else -> throw BulutHata("TP-Link hatası: ${z.optString("msg").ifEmpty { "bilinmiyor" }} ($k)", k)
        }
    }

    // --- Giriş ---
    private fun hesap() = JSONObject().put("appType", UYGULAMA).put("cloudUserName", email)

    @Synchronized fun giris() {
        surec = null
        val yer = istek(anaSunucu, "/api/v2/account/getAccountStatusAndUrl", hesap())
        if (yer.optInt("error_code", -1) == 0) yer.optJSONObject("result")?.let { r ->
            sunucu = r.optString("appServerUrlV2").ifEmpty { r.optString("appServerUrl") }.ifEmpty { anaSunucu }
        }
        val g = hesap().put("cloudPassword", sifre).put("appVersion", SURUM).put("platform", "Android").put("refreshTokenNeeded", true)
            .put("supportBindAccount", false).put("terminalUUID", terminal).put("terminalName", "Akilli Oda").put("terminalMeta", "Akilli Oda")
        girisSonucu(istek(sunucu, "/api/v2/account/login", g))
    }

    private fun girisSonucu(z: JSONObject) {
        val r = z.optJSONObject("result") ?: JSONObject()
        val dis = z.optInt("error_code", -1)
        if (dis == 0 && r.optString("token").isNotEmpty()) { jetonKaydet(r); return }
        val k = if (dis != 0) dis else r.optString("errorCode").toIntOrNull() ?: 0      // hata bazen result içinde gelir
        val s = r.optString("mfaProcessId").ifEmpty { r.optString("MFAProcessId") }
        when {
            k == -20661 -> throw GirisReddedildi("TP-Link çok fazla hatalı girişten hesabı ${r.optString("lockedMinutes").ifEmpty { "bir süre" }.let { if (it[0].isDigit()) "$it dakika" else it }} kilitledi. Süre dolmadan deneme")
            k == -20601 || k == -20675 -> throw GirisReddedildi("TP-Link email ya da şifreyi kabul etmedi. ⚙'dan düzelt")
            k == -20677 || s.isNotEmpty() -> { surec = s.ifEmpty { null }; kodIste(); throw KodGerekli() }
            else -> throw BulutHata("TP-Link girişi olmadı: ${z.optString("msg").ifEmpty { r.optString("errorMsg") }} ($k)", k)
        }
    }

    private fun kodIste() {
        if (surec == null) return   // bu durumda kodu girişin kendisi gönderir
        try {
            istek(sunucu, "/api/v2/account/getEmailVC4TerminalMFA",
                hesap().put("cloudPassword", sifre).put("terminalUUID", terminal).put("locale", "en_US"))
        } catch (e: BulutHata) { }
    }

    @Synchronized fun kodGir(kod: String) {
        val temel = { hesap().put("cloudPassword", sifre).put("code", kod).put("terminalUUID", terminal) }
        val bagla = { j: JSONObject -> j.put("mfaProcessId", surec).put("mfaType", 1).put("terminalBindEnabled", true).put("supportBindAccount", false) }
        val bicimler = if (surec == null) listOf(temel()) else listOf(bagla(temel()), temel(), bagla(hesap().put("code", kod)))
        var son: BulutHata? = null
        for (b in bicimler) {
            val z = istek(sunucu, "/api/v2/account/checkMFACodeAndLogin", b)
            val r = z.optJSONObject("result") ?: JSONObject()
            if (z.optInt("error_code", -1) == 0 && r.optString("token").isNotEmpty()) { surec = null; jetonKaydet(r); return }
            val k = z.optInt("error_code", -1).let { if (it != 0) it else r.optString("errorCode").toIntOrNull() ?: 0 }
            son = BulutHata("Kod kabul edilmedi ($k). Kodu kontrol et ya da tekrar Bağlan'a bas", k)
            if (k != -20103 && k != -20104) break      // yanlış kodla ikinci bir deneme harcanmasın
        }
        throw son!!
    }

    private fun jetonKaydet(r: JSONObject) {
        jeton = r.getString("token")
        val m = mutableMapOf("bulutJeton" to jeton, "bulutSunucu" to sunucu)
        r.optString("refreshToken").let { if (it.isNotEmpty()) m["bulutYenile"] = it }
        yaz(m)
    }

    fun cikis() { jeton = ""; yaz(mapOf("bulutJeton" to "", "bulutYenile" to "", "bulutSunucu" to "")) }

    @Synchronized private fun yenile(eski: String) {
        if (jeton != eski && jeton.isNotEmpty()) return      // başka bir iş az önce yeniledi
        val y = oku("bulutYenile")
        if (y.isNotEmpty()) {
            val z = istek(sunucu, "/api/v2/account/refreshToken", JSONObject().put("appType", UYGULAMA).put("refreshToken", y).put("terminalUUID", terminal))
            val r = z.optJSONObject("result") ?: JSONObject()
            if (z.optInt("error_code", -1) == 0 && r.optString("token").isNotEmpty()) { jetonKaydet(r); return }
        }
        try { giris() } catch (e: BulutHata) {
            if (e is KodGerekli || e is GirisReddedildi) cikis()
            throw e
        }
    }

    private fun <T> jetonlu(is_: (String) -> T): T {
        val j = jeton
        if (j.isEmpty()) throw BulutHata("Uzaktan kullanım bağlı değil")
        return try { is_(j) } catch (e: JetonGecersiz) { yenile(j); is_(jeton) }
    }

    // --- Cihazlar ---
    @Synchronized fun cihazlar(): List<JSONObject> = liste ?: jetonlu { j ->
        val turler = JSONArray(listOf("SMART.TAPOPLUG", "SMART.TAPOBULB"))
        val dizi = try {
            denetle(istek(sunucu, "/api/v2/common/getDeviceListByPage", JSONObject().put("deviceTypeList", turler).put("index", 0).put("limit", 20), j))
        } catch (e: DesteklenmeyenIstek) {
            denetle(istek(sunucu, "/", JSONObject().put("method", "getDeviceList"), j))
        }.optJSONArray("deviceList") ?: JSONArray()
        (0 until dizi.length()).map { dizi.getJSONObject(it) }.also { if (it.isNotEmpty()) liste = it }
    }

    fun bilgi(c: JSONObject): JSONObject = emir(c, "get_device_info", null)
    fun ayarla(c: JSONObject, p: JSONObject) { emir(c, "set_device_info", p) }

    private fun emir(c: JSONObject, metot: String, p: JSONObject?): JSONObject {
        val no = c.getString("deviceId")
        // Yeni platformdaki cihazlara yalnızca IoT sunucusundan ulaşılır; listede yazmasa da çevrimdışı görünürse orası denenir.
        val yollar = yol[no]?.let { listOf(it) } ?: if (c.optString("accessPlatform").equals("IOT", true)) listOf("iot") else listOf("v2", "iot")
        var ilk: BulutHata? = null
        for (y in yollar) try {
            return jetonlu { j -> if (y == "v2") gecis(c, metot, p, j) else iot(c, metot, p, j) }.also { yol[no] = y }
        } catch (e: BulutHata) {
            if (e is KodGerekli || e is GirisReddedildi) throw e
            if (ilk == null) ilk = e
        }
        yol.remove(no)
        throw ilk!!
    }

    private fun cihazSonucu(v: Any?): JSONObject {
        val o = when (v) { is JSONObject -> v; is String -> JSONObject(v); else -> throw BulutHata("cihazdan boş cevap geldi") }
        val k = o.optInt("error_code", 0)
        if (k == -1003) throw DesteklenmeyenIstek("cihaz isteği okuyamadı")
        if (k != 0) throw BulutHata("cihaz hata kodu döndürdü: $k", k)
        return o.optJSONObject("result") ?: JSONObject()
    }

    private fun gecis(c: JSONObject, metot: String, p: JSONObject?, j: String): JSONObject {
        val taban = c.optString("appServerUrlV2").ifEmpty { c.optString("appServerUrl") }.ifEmpty { sunucu }
        val no = c.getString("deviceId")
        val emir = JSONObject().put("method", metot).also { if (p != null) it.put("params", p) }
        var son: BulutHata? = null
        for (i in 0..2) {
            val b = (gecisBicimi + i) % 3
            try {
                val z = when (b) {
                    0 -> istek(taban, "/api/v2/common/passthrough", JSONObject().put("deviceId", no).put("requestData", emir), j)
                    1 -> istek(taban, "/api/v2/common/passthrough", JSONObject().put("deviceId", no).put("requestData", emir.toString()), j)
                    else -> istek(taban, "/", JSONObject().put("method", "passthrough").put("params", JSONObject().put("deviceId", no).put("requestData", emir)), j)
                }
                return cihazSonucu(denetle(z).opt("responseData")).also { gecisBicimi = b }
            } catch (e: DesteklenmeyenIstek) { son = e }
        }
        throw son!!
    }

    // --- TP-Link'in yeni IoT sunucusu ---
    private fun iotAdres(j: String): String = iotSunucu ?: run {
        val u = denetle(istek(sunucu, "/api/v2/common/getAppServiceUrl", JSONObject().put("serviceIds", JSONArray(listOf(IOT))), j))
            .optJSONObject("serviceUrls")?.optString(IOT).orEmpty()
        if (u.isEmpty()) throw BulutHata("TP-Link IoT sunucusunu bildirmedi")
        u.trimEnd('/').also { iotSunucu = it }
    }

    private fun iotIstek(metot: String, yolu: String, govde: JSONObject?, j: String): JSONObject {
        val con = baglanti(iotAdres(j) + yolu)
        con.requestMethod = metot
        mapOf("Authorization" to "ut|$j", "app-cid" to "app:$UYGULAMA:$terminal", "x-app-name" to UYGULAMA, "x-app-version" to SURUM,
            "x-term-id" to terminal, "x-ospf" to "Android 14", "x-net-type" to "wifi", "x-locale" to "en_US").forEach { (a, b) -> con.setRequestProperty(a, b) }
        val (kod, metin) = gonder(con, govde?.toString())
        val o = try { JSONObject(metin) } catch (e: org.json.JSONException) { JSONObject() }
        if (kod == 401) throw JetonGecersiz("oturum süresi doldu")
        if (kod == 408 || kod == 504) throw CihazCevrimdisi()
        if (kod == 400 && "MODEL_SCHEMA_CHECK_FAILED" in metin) throw DesteklenmeyenIstek("sunucu bu komutu cihazın modeli için kabul etmiyor")
        if (kod !in 200..299) throw BulutHata("TP-Link IoT sunucusu HTTP $kod döndürdü: ${o.optString("message")}", kod)
        return o
    }

    private fun golge(no: String, j: String): JSONObject {
        val d = iotIstek("GET", "/v1/things/shadows?thingNames=" + URLEncoder.encode(no, "UTF-8"), null, j).optJSONArray("shadows") ?: JSONArray()
        return (0 until d.length()).map { d.getJSONObject(it) }.firstOrNull { it.optString("thingName", no) == no }
            ?: throw BulutHata("cihazın durumu sunucuda bulunamadı")
    }

    private fun iot(c: JSONObject, metot: String, p: JSONObject?, j: String): JSONObject {
        val no = c.getString("deviceId")
        val kisi = URLEncoder.encode(no, "UTF-8")
        var g = golge(no, j)
        val son = g.optJSONObject("state")?.optJSONObject("reported") ?: throw BulutHata("cihazın durumu sunucuda boş")
        // Gölgede alan adları farklı olabilir: device_on → on, color_temp → colorTemp
        val adlar = mapOf("device_on" to listOf("on"), "brightness" to listOf("brightness"), "hue" to listOf("hue"),
            "saturation" to listOf("saturation"), "color_temp" to listOf("color_temp", "colorTemp"))
        if (metot == "get_device_info") return JSONObject(son.toString()).also { o ->
            adlar.forEach { (bizim, onun) -> onun.firstOrNull { son.has(it) }?.let { a -> o.put(bizim, if (bizim == "device_on") acikMi(son.get(a)) else son.get(a)) } }
        }
        val istenen = JSONObject()
        for (k in p!!.keys()) {
            val a = adlar[k]?.firstOrNull { son.has(it) } ?: throw BulutHata("bu ayar internetten değiştirilemiyor ($k)")
            istenen.put(a, p.get(k))
        }
        repeat(2) {
            val r = iotIstek("PATCH", "/v1/things/$kisi/shadows",
                JSONObject().put("state", JSONObject().put("desired", istenen)).put("version", g.getInt("version") + 1), j)
            when (val k = r.optInt("code", 0)) {
                0 -> return JSONObject()
                11000 -> g = JSONObject().put("version", r.optJSONObject("data")?.optInt("curVersion") ?: throw BulutHata("sunucu sürümü bildirmedi"))
                else -> throw BulutHata("TP-Link yeni durumu kabul etmedi ($k)", k)
            }
        }
        throw BulutHata("TP-Link yeni durumu kabul etmedi, tekrar dene")
    }

    private fun acikMi(v: Any) = v == true || v == 1 || v == "1"
}
