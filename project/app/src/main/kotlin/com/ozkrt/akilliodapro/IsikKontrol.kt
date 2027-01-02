package com.ozkrt.akilliodapro

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors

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
    private var ampuller: List<Hedef>? = null

    /** Ekran açıksa her değişiklik buraya da bildirilir: (tamam, mesaj, durum). */
    @Volatile var dinleyici: ((Boolean, String, JSONObject?) -> Unit)? = null

    fun unut() { sira.execute { ampuller = null } }

    private fun hazirla(prefs: SharedPreferences): List<Hedef> = ampuller ?: run {
        val email = prefs.getString("email", "") ?: ""
        val sifre = prefs.getString("sifre", "") ?: ""
        val l = if (email.isEmpty() || sifre.isEmpty()) emptyList() else listOf("isik1", "isik2").mapNotNull { ad ->
            val ip = prefs.getString(ad, "") ?: ""
            if (ip.isEmpty()) null else YerelCihaz(email, sifre, ip, prefs.getString(ad + "mac", "") ?: "", { yeniIp, mac ->
                prefs.edit().putString(ad, yeniIp).putString(ad + "mac", mac).apply()
            })
        }
        ampuller = l
        l
    }

    fun ac(c: Context, acik: Boolean, neyle: String, uzak: Boolean = false, sonuc: ((Boolean) -> Unit)? = null) =
        calistir(c, sonuc, uzak) { l -> uygula(l, JSONObject().put("device_on", acik)); "$neyle: ışık " + if (acik) "açıldı" else "kapandı" }

    /** Gerçek durumu ampulden okuyup tersine çevirir (Tapo uygulamasından değiştirilmiş olabilir). */
    fun degistir(c: Context, neyle: String, uzak: Boolean = false, sonuc: ((Boolean) -> Unit)? = null) = calistir(c, sonuc, uzak) { l ->
        val acik = !oku(l).getBoolean("device_on")
        uygula(l, JSONObject().put("device_on", acik))
        "$neyle: ışık " + if (acik) "açıldı" else "kapandı"
    }

    fun renkVer(c: Context, ad: String, neyle: String, uzak: Boolean = false, sonuc: ((Boolean) -> Unit)? = null) {
        val r = RENKLER[ad] ?: return
        calistir(c, sonuc, uzak) { l -> uygula(l, JSONObject(r.toString()).put("device_on", true)); "$neyle: " + ADLAR[ad] }
    }

    /** deger: "40", "+" ya da "-" */
    fun parlaklik(c: Context, deger: String, neyle: String, uzak: Boolean = false, sonuc: ((Boolean) -> Unit)? = null) = calistir(c, sonuc, uzak) { l ->
        val y = when (deger) {
            "+" -> minOf(100, oku(l).optInt("brightness", 50) + 25)
            "-" -> oku(l).optInt("brightness", 50).let { if (it > 25) it - 25 else maxOf(1, it / 2) }
            else -> deger.toInt().coerceIn(1, 100)
        }
        uygula(l, JSONObject().put("brightness", y).put("device_on", true))
        "$neyle: ışık %$y"
    }

    fun durumSor(c: Context) = calistir(c, null, uzak = Bulut.bagliMi(c), sessiz = true) { l -> sonOkunan = oku(l); "" }

    private val ADLAR = mapOf("beyaz" to "beyaz ışık", "sari" to "sarı ışık", "los" to "loş sarı ışık", "kirmizi" to "kırmızı ışık",
        "turuncu" to "turuncu ışık", "yesil" to "yeşil ışık", "mavi" to "mavi ışık", "mor" to "mor ışık", "pembe" to "pembe ışık")

    private var sonOkunan: JSONObject? = null

    /** uzak: evde değilken internetten denensin mi (yalnızca ekrandaki butonlar). */
    private fun calistir(c: Context, sonuc: ((Boolean) -> Unit)?, uzak: Boolean = false, sessiz: Boolean = false, is_: (List<Hedef>) -> String) {
        val app = c.applicationContext ?: c
        sira.execute {
            try {
                uyari = ""
                val m = YolSec.calistir(uzak, Bulut.bagliMi(app), { hazirla(PrizKontrol.ayarlar(app)) }, { Bulut.ampuller(app) }, "Önce ⚙ ayarlardan ampulü ekle", is_)
                if (m.isNotEmpty()) Gecmis.ekle(app, m)
                dinleyici?.invoke(true, if (uyari.isEmpty()) m else "$m ($uyari)", sonOkunan)
                sonuc?.invoke(true)
            } catch (e: Exception) {
                if (!sessiz) dinleyici?.invoke(false, mesaj(e), null)
                sonuc?.invoke(false)
            }
        }
    }

    private var uyari = ""

    /** Hepsine aynı anda sorar, ilk cevap vereni kullanır. */
    private fun oku(l: List<Hedef>): JSONObject {
        val s = ExecutorCompletionService<JSONObject>(havuz)
        l.forEach { a -> s.submit(Callable { a.bilgi() }) }
        var hata: Exception? = null
        repeat(l.size) { try { return s.take().get() } catch (e: java.util.concurrent.ExecutionException) { hata = e.cause as? Exception ?: e } }
        throw hata!!
    }

    /** Hepsine aynı anda gönderir; en az biri başarılıysa tamamdır. */
    private fun uygula(l: List<Hedef>, p: JSONObject) {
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
        is CihazCevrimdisi -> "Ampul çevrimdışı görünüyor. Duvardaki anahtar ve evdeki internet açık mı?"
        else -> (if (e is SecurityException) "Işık: " else "") + (e.message ?: e.toString()).replace("\n", " ")
    }
}
