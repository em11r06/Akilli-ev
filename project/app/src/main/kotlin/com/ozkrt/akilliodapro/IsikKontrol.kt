package com.ozkrt.akilliodapro

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors

/** Tek bir ampul. IP değişirse MAC adresinden yeniden bulunur. */
class Ampul(
    private val email: String, private val sifre: String, ip: String, mac: String,
    private val kaydet: (ip: String, mac: String) -> Unit,
    private val bul: (mac: String) -> String? = { m -> CihazBul.ara().firstOrNull { it.mac.equals(m, true) }?.ip }
) {
    var ip = ip; private set
    private var mac = mac
    private var istemci: TapoKlapClient? = null

    private fun baglan(): TapoKlapClient = TapoKlapClient(ip, email, sifre, 2500).also { it.girisYap() }

    private fun <T> ile(is_: (TapoKlapClient) -> T): T {
        istemci?.let { i -> try { return is_(i) } catch (e: Exception) { istemci = null } }   // oturum düşmüş olabilir
        val yeni = try { baglan() } catch (ilk: java.io.IOException) {
            val bulunan = if (mac.isEmpty()) null else bul(mac)
            if (bulunan == null || bulunan == ip) throw ilk
            ip = bulunan; kaydet(ip, mac)
            baglan()
        }
        val sonuc = is_(yeni)
        istemci = yeni
        return sonuc
    }

    @Synchronized fun bilgi(): JSONObject = ile { it.bilgi() }.also {
        val m = it.optString("mac")
        if (m.isNotEmpty() && m != mac) { mac = m; kaydet(ip, mac) }
    }

    @Synchronized fun ayarla(p: JSONObject) = ile { it.ayarla(JSONObject(p.toString())) }
}

/** Bütün ışık komutları (buton, alkış, ses) buradan geçer ve sırayla uygulanır. */
object IsikKontrol {
    val RENKLER: Map<String, JSONObject> = linkedMapOf(
        "beyaz" to beyaz(4500, 100), "sari" to beyaz(2700, 80), "los" to beyaz(2500, 8),
        "kirmizi" to renk(0), "turuncu" to renk(28), "yesil" to renk(120),
        "mavi" to renk(230), "mor" to renk(275), "pembe" to renk(325)
    )
    private fun beyaz(isi: Int, parlak: Int) = JSONObject().put("color_temp", isi).put("brightness", parlak)
    private fun renk(ton: Int) = JSONObject().put("hue", ton).put("saturation", 100).put("color_temp", 0).put("brightness", 100)

    private val sira = Executors.newSingleThreadExecutor()
    private val havuz = Executors.newCachedThreadPool()
    private var ampuller: List<Ampul>? = null

    /** Ekran açıksa her değişiklik buraya da bildirilir: (tamam, mesaj, durum). */
    @Volatile var dinleyici: ((Boolean, String, JSONObject?) -> Unit)? = null

    fun unut() { sira.execute { ampuller = null } }

    private fun hazirla(prefs: SharedPreferences): List<Ampul> = ampuller ?: run {
        val email = prefs.getString("email", "") ?: ""
        val sifre = prefs.getString("sifre", "") ?: ""
        val l = if (email.isEmpty() || sifre.isEmpty()) emptyList() else listOf("isik1", "isik2").mapNotNull { ad ->
            val ip = prefs.getString(ad, "") ?: ""
            if (ip.isEmpty()) null else Ampul(email, sifre, ip, prefs.getString(ad + "mac", "") ?: "", { yeniIp, mac ->
                prefs.edit().putString(ad, yeniIp).putString(ad + "mac", mac).apply()
            })
        }
        ampuller = l
        l
    }

    fun ayarliMi(c: Context): Boolean {
        val p = PrizKontrol.ayarlar(c)
        return !p.getString("email", "").isNullOrEmpty() && (!p.getString("isik1", "").isNullOrEmpty() || !p.getString("isik2", "").isNullOrEmpty())
    }

    fun ac(c: Context, acik: Boolean, neyle: String, sonuc: ((Boolean) -> Unit)? = null) =
        calistir(c, sonuc) { l -> uygula(l, JSONObject().put("device_on", acik)); "$neyle: ışık " + if (acik) "açıldı" else "kapandı" }

    /** Gerçek durumu ampulden okuyup tersine çevirir (Tapo uygulamasından değiştirilmiş olabilir). */
    fun degistir(c: Context, neyle: String, sonuc: ((Boolean) -> Unit)? = null) = calistir(c, sonuc) { l ->
        val acik = !oku(l).getBoolean("device_on")
        uygula(l, JSONObject().put("device_on", acik))
        "$neyle: ışık " + if (acik) "açıldı" else "kapandı"
    }

    fun renkVer(c: Context, ad: String, neyle: String, sonuc: ((Boolean) -> Unit)? = null) {
        val r = RENKLER[ad] ?: return
        calistir(c, sonuc) { l -> uygula(l, JSONObject(r.toString()).put("device_on", true)); "$neyle: " + ADLAR[ad] }
    }

    /** deger: "40", "+" ya da "-" */
    fun parlaklik(c: Context, deger: String, neyle: String, sonuc: ((Boolean) -> Unit)? = null) = calistir(c, sonuc) { l ->
        val y = when (deger) {
            "+" -> minOf(100, oku(l).optInt("brightness", 50) + 25)
            "-" -> oku(l).optInt("brightness", 50).let { if (it > 25) it - 25 else maxOf(1, it / 2) }
            else -> deger.toInt().coerceIn(1, 100)
        }
        uygula(l, JSONObject().put("brightness", y).put("device_on", true))
        "$neyle: ışık %$y"
    }

    fun durumSor(c: Context) = calistir(c, null, sessiz = true) { l -> sonOkunan = oku(l); "" }

    private val ADLAR = mapOf("beyaz" to "beyaz ışık", "sari" to "sarı ışık", "los" to "loş sarı ışık", "kirmizi" to "kırmızı ışık",
        "turuncu" to "turuncu ışık", "yesil" to "yeşil ışık", "mavi" to "mavi ışık", "mor" to "mor ışık", "pembe" to "pembe ışık")

    private var sonOkunan: JSONObject? = null

    private fun calistir(c: Context, sonuc: ((Boolean) -> Unit)?, sessiz: Boolean = false, is_: (List<Ampul>) -> String) {
        val prefs = PrizKontrol.ayarlar(c)
        sira.execute {
            try {
                val l = hazirla(prefs)
                if (l.isEmpty()) throw IllegalStateException("Önce ⚙ ayarlardan ampulü ekle")
                uyari = ""
                val m = is_(l)
                dinleyici?.invoke(true, if (uyari.isEmpty()) m else "$m ($uyari)", sonOkunan)
                sonuc?.invoke(true)
            } catch (e: Exception) {
                if (!sessiz || ayarliMi(c)) dinleyici?.invoke(false, mesaj(e), null)
                sonuc?.invoke(false)
            }
        }
    }

    private var uyari = ""

    /** Hepsine aynı anda sorar, ilk cevap vereni kullanır. */
    private fun oku(l: List<Ampul>): JSONObject {
        val s = ExecutorCompletionService<JSONObject>(havuz)
        l.forEach { a -> s.submit(Callable { a.bilgi() }) }
        var hata: Exception? = null
        repeat(l.size) { try { return s.take().get() } catch (e: java.util.concurrent.ExecutionException) { hata = e.cause as? Exception ?: e } }
        throw hata!!
    }

    /** Hepsine aynı anda gönderir; en az biri başarılıysa tamamdır. */
    private fun uygula(l: List<Ampul>, p: JSONObject) {
        val isler = l.map { a -> havuz.submit(Callable { a.ayarla(p) }) }
        var hata: Exception? = null
        var tamam = 0
        isler.forEach { try { it.get(); tamam++ } catch (e: java.util.concurrent.ExecutionException) { hata = e.cause as? Exception ?: e } }
        if (tamam == 0) throw hata!!
        if (tamam < l.size) uyari = "ampullerden birine ulaşılamadı"
        sonOkunan = JSONObject((sonOkunan ?: JSONObject()).toString()).also { o -> p.keys().forEach { k -> o.put(k, p.get(k)) } }
    }

    private fun mesaj(e: Exception): String = when (e) {
        is java.io.IOException -> "Ampule ulaşılamadı. Duvardaki anahtar açık mı, aynı Wi-Fi'da mısın?"
        else -> (if (e is SecurityException) "Işık: " else "") + (e.message ?: e.toString()).replace("\n", " ")
    }
}
