package com.ozkrt.akilliodapro

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.content.ContextCompat
import org.json.JSONObject

/** Alkış ve ses. Ekran açıkken uygulama, kilitliyken arka plan servisi kullanır; mikrofon tek yerden yönetilir. */
@SuppressLint("StaticFieldLeak") // yalnızca applicationContext tutulur
object SesYonetici : Ses.Bildir {
    /** Ekrandaki yazılar için (tür, veri). */
    @Volatile var dinleyici: ((String, String) -> Unit)? = null

    private val ana = Handler(Looper.getMainLooper())
    private var c: Context? = null
    private var ses: Ses? = null
    private var ekran = false
    private var servis = false
    private var calisiyor = false

    fun izinVar(c: Context) = ContextCompat.checkSelfPermission(c, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun ekran(c: Context, acik: Boolean) { ekran = acik; guncelle(c) }
    fun servis(c: Context, acik: Boolean) { servis = acik; guncelle(c) }

    /** Ana iş parçacığında çağrılır. */
    private fun guncelle(baglam: Context) {
        val app = baglam.applicationContext
        c = app
        val uyku = EvAgi.disarida       // evde değilken yalnızca "Bas ve söyle" butonu çalışır
        val olsun = (ekran || (servis && !uyku)) && izinVar(app)
        if (olsun) {
            val s = ses ?: Ses(app, this).also { ses = it }
            val p = PrizKontrol.ayarlar(app)
            s.ayar(!uyku && p.getBoolean("alkis", true), !uyku && p.getBoolean("ses", true), p.getBoolean("basKelime", true), p.getInt("hassas", 1))
            s.benimAlkisim(ornek(app))
            if (!calisiyor) { calisiyor = true; s.basla() }
            if (uyku) { olay("dAlkis", "Evde değilsin, uyuyor"); olay("dSes", "Evde değilsin, uyuyor") }
        } else {
            if (calisiyor) { calisiyor = false; ses?.dur() }
            if (ekran && !izinVar(app)) { olay("dAlkis", "Mikrofon izni yok"); olay("dSes", "Mikrofon izni yok") }
        }
    }

    fun ayarKaydet(c: Context, alkis: Boolean, ses: Boolean, bas: Boolean, hassas: Int) {
        PrizKontrol.ayarlar(c).edit().putBoolean("alkis", alkis).putBoolean("ses", ses).putBoolean("basKelime", bas).putInt("hassas", hassas).apply()
        ana.post { guncelle(c) }
    }

    fun ayarOku(c: Context): JSONObject = PrizKontrol.ayarlar(c).let {
        JSONObject().put("alkis", it.getBoolean("alkis", true)).put("ses", it.getBoolean("ses", true))
            .put("bas", it.getBoolean("basKelime", true)).put("has", it.getInt("hassas", 1))
            .put("ogrendi", it.contains(ORNEK))
    }

    private const val ORNEK = "alkisim2"
    private fun ornek(c: Context): FloatArray? = PrizKontrol.ayarlar(c).getString(ORNEK, null)?.let { s ->
        try { s.split(",").map { it.toFloat() }.toFloatArray() } catch (e: NumberFormatException) { null }
    }

    /** Kullanıcının kendi alkışını öğretmesi (ekran açıkken). */
    fun ogret(c: Context, basla: Boolean) { ana.post { guncelle(c); if (ses?.ogret(basla) != true && basla) olay("ogret", "mikrofon") } }
    fun ogretiUnut(c: Context) { PrizKontrol.ayarlar(c).edit().remove(ORNEK).apply(); ana.post { guncelle(c) } }

    private var sonDuyulan = ""

    /** Ev durumu değişince. */
    fun tazele() { c?.let { guncelle(it) } }

    fun konus() { ana.post { ses?.konus() } }

    override fun olay(tur: String, veri: String) {
        val app = c ?: return
        when (tur) {
            "alkis2" -> IsikKontrol.degistir(app, "Çift alkış") { titret(app, it) }
            "duyulan" -> sonDuyulan = veri
            "komut" -> komut(app, veri)
            "ornek" -> {
                PrizKontrol.ayarlar(app).edit().putString(ORNEK, veri).apply()
                ses?.benimAlkisim(ornek(app)); titret(app, true)
                return dinleyici?.invoke("ogret", "tamam") ?: Unit
            }
        }
        dinleyici?.invoke(tur, veri)
    }

    private fun komut(app: Context, k: String) {
        val (ne, deger) = k.split(":", limit = 2)
        val uzak = EvAgi.disarida       // dışarıdayken komut ancak butona basılarak gelebilir
        val neyle = if (sonDuyulan.isEmpty()) "Ses" else "Ses “$sonDuyulan”"
        when (ne) {
            "isik" -> IsikKontrol.ac(app, deger == "1", neyle, uzak) { titret(app, it) }
            "renk" -> IsikKontrol.renkVer(app, deger, neyle, uzak) { titret(app, it) }
            "parlak" -> IsikKontrol.parlaklik(app, deger, neyle, uzak) { titret(app, it) }
            "priz" -> PrizKontrol.ayarla(app, deger == "1", uzak) { tamam, mesaj ->
                titret(app, tamam)
                ElServisi.sonucDinleyici?.invoke(tamam, mesaj, deger == "1")
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun titret(app: Context, tamam: Boolean) {
        (app.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator)
            .vibrate(VibrationEffect.createOneShot(if (tamam) 40L else 400L, VibrationEffect.DEFAULT_AMPLITUDE))
    }
}
