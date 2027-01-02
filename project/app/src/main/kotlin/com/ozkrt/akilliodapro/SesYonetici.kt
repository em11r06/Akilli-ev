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
        val olsun = (ekran || servis) && izinVar(app)
        if (olsun) {
            val s = ses ?: Ses(app, this).also { ses = it }
            val p = PrizKontrol.ayarlar(app)
            s.ayar(p.getBoolean("alkis", true), p.getBoolean("ses", true), p.getBoolean("basKelime", true), p.getInt("hassas", 1))
            if (!calisiyor) { calisiyor = true; s.basla() }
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
    }

    fun konus() { ana.post { ses?.konus() } }

    override fun olay(tur: String, veri: String) {
        val app = c ?: return
        when (tur) {
            "alkis2" -> IsikKontrol.degistir(app, "Çift alkış") { titret(app, it) }
            "komut" -> komut(app, veri)
        }
        dinleyici?.invoke(tur, veri)
    }

    private fun komut(app: Context, k: String) {
        val (ne, deger) = k.split(":", limit = 2)
        when (ne) {
            "isik" -> IsikKontrol.ac(app, deger == "1", "Ses") { titret(app, it) }
            "renk" -> IsikKontrol.renkVer(app, deger, "Ses") { titret(app, it) }
            "parlak" -> IsikKontrol.parlaklik(app, deger, "Ses") { titret(app, it) }
            "priz" -> PrizKontrol.ayarla(app, deger == "1") { tamam, mesaj ->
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
