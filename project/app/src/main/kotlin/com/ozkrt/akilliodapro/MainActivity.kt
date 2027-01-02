package com.ozkrt.akilliodapro

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var prefs: android.content.SharedPreferences
    private lateinit var guncelleme: Guncelleme
    private val BILDIRIM_ISTEK = 1002
    private val KAMERA_ISTEK = 1001

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        prefs = PrizKontrol.ayarlar(this)
        if (!prefs.getBoolean("arkaTazelendi", false)) // eski sürümde bildirimdeki Durdur ayarı kalıcı kapatıyordu
            prefs.edit().putBoolean("arkaTazelendi", true).putBoolean("arkaPlan", true).apply()
        EvAgi.dinleyiciler.add(evDegisti)
        EvAgi.basla(this)
        guncelleme = Guncelleme(this) { tur, veri -> jsCagir("window.guncelleme && window.guncelleme(${JSONObject.quote(tur)}, ${JSONObject.quote(veri)})") }

        webView = WebView(this)
        setContentView(webView, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        ayarlaWebView()

        val eksik = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
            .filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (eksik.isNotEmpty()) ActivityCompat.requestPermissions(this, eksik.toTypedArray(), KAMERA_ISTEK)

        webView.addJavascriptInterface(Yerli(), "Yerli")
        webView.loadUrl("https://appassets.androidplatform.net/assets/index.html")
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun ayarlaWebView() {
        val s: WebSettings = webView.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.mediaPlaybackRequiresUserGesture = false
        s.allowFileAccess = true

        // Model ve wasm dosyalari file:// uzerinden fetch edilemez
        val yukleyici = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()
        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                yukleyici.shouldInterceptRequest(request.url)
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread {
                    if (PermissionRequest.RESOURCE_VIDEO_CAPTURE in request.resources &&
                        ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                        request.grant(arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE))
                    } else {
                        request.deny()
                    }
                }
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.isEmpty()) return // istek yarıda kesildi, cevap değil
        // Mikrofon izni sonradan verildiyse çalışan servis de mikrofonu kilitliyken kullanabilsin
        if (ElServisi.calisiyor) ContextCompat.startForegroundService(this, Intent(this, ElServisi::class.java))
        if (requestCode == KAMERA_ISTEK) {
            webView.reload()
        }
    }

    private fun servisiBaslat() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), KAMERA_ISTEK)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            // Bildirim izni reddedilse de servis çalışır; sadece bildirim görünmez
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), BILDIRIM_ISTEK)
        }
        ContextCompat.startForegroundService(this, Intent(this, ElServisi::class.java))
    }

    private val evDegisti: () -> Unit = {
        SesYonetici.tazele()
        jsCagir("window.evDurum && window.evDurum(${EvAgi.disarida})")
        if (gorunur) durumlariSor()
    }
    private var gorunur = false

    private fun durumlariSor() {
        IsikKontrol.durumSor(this)
        PrizKontrol.durumSor(this) { jsCagir("window.prizDurum && window.prizDurum($it)") }
    }

    override fun onResume() {
        super.onResume()
        gorunur = true
        guncelleme.gorundu()
        EvAgi.basla(this)
        Bulut.dinleyici = { d -> jsCagir("window.bulutDurum && window.bulutDurum($d)") }
        ElServisi.dinleyici = { m -> jsCagir("window.servisDurum && window.servisDurum(${JSONObject.quote(m)})") }
        ElServisi.sonucDinleyici = { tamam, mesaj, acik ->
            jsCagir("window.servisSonuc && window.servisSonuc($tamam, ${JSONObject.quote(mesaj)}, $acik)")
        }
        IsikKontrol.dinleyici = { tamam, mesaj, d -> jsCagir("window.isikSonuc && window.isikSonuc($tamam, ${JSONObject.quote(mesaj)}, ${d ?: "null"})") }
        SesYonetici.dinleyici = { tur, veri -> jsCagir("window.olay && window.olay(${JSONObject.quote(tur)}, ${JSONObject.quote(veri)})") }
        SesYonetici.ekran(this, true)
        pilIzniSor()
        durumlariSor()
        jsCagir("window.servisKontrol && window.servisKontrol()")
    }

    override fun onPause() {
        gorunur = false
        guncelleme.gizlendi()
        SesYonetici.ogret(this, false)
        Bulut.dinleyici = null
        ElServisi.dinleyici = null
        ElServisi.sonucDinleyici = null
        IsikKontrol.dinleyici = null
        SesYonetici.dinleyici = null
        SesYonetici.ekran(this, false)
        super.onPause()
    }

    override fun onDestroy() {
        EvAgi.dinleyiciler.remove(evDegisti)
        guncelleme.kapat()
        webView.destroy()
        super.onDestroy()
    }

    /** Samsung ve Honor, pil kısıtlaması olan uygulamayı ekran kilitliyken durdurabiliyor; bir kez sorulur. */
    @SuppressLint("BatteryLife")
    private fun pilIzniSor() {
        if (!ElServisi.calisiyor || prefs.getBoolean("pilSoruldu", false)) return
        if (getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) return
        prefs.edit().putBoolean("pilSoruldu", true).apply()
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (e: Exception) { }
    }

    private fun titretCihaz() {
        val v: Vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(VIBRATOR_SERVICE) as Vibrator
        }
        v.vibrate(VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    private fun jsCagir(kod: String) {
        runOnUiThread { if (!isDestroyed) webView.evaluateJavascript(kod, null) }
    }

    inner class Yerli {

        @JavascriptInterface
        fun titret() = titretCihaz()

        @JavascriptInterface
        fun ayarKaydet(email: String, sifre: String, ip: String, isik1: String, isik2: String) {
            val hesapDegisti = prefs.getString("email", "") != email || (sifre.isNotEmpty() && prefs.getString("sifre", "") != sifre)
            val e = prefs.edit().putString("email", email)
            if (sifre.isNotEmpty()) e.putString("sifre", sifre) // boşsa kayıtlı şifre kalır
            for ((ad, yeni) in listOf("ip" to ip, "isik1" to isik1, "isik2" to isik2))
                if (prefs.getString(ad, "") != yeni) e.putString(ad, yeni).remove(ad + "mac")
            e.apply()
            PrizKontrol.unut() // yeni bilgilerle tekrar giriş yapılsın
            IsikKontrol.unut()
            if (hesapDegisti) Bulut.hesapDegisti(this@MainActivity)
            runOnUiThread { durumlariSor() }
        }

        @JavascriptInterface
        fun ayarOku(): String {
            val o = JSONObject()
            o.put("email", prefs.getString("email", "") ?: "")
            o.put("ip", prefs.getString("ip", "") ?: "")
            o.put("isik1", prefs.getString("isik1", "") ?: "")
            o.put("isik2", prefs.getString("isik2", "") ?: "")
            o.put("varMi", !prefs.getString("email", "").isNullOrEmpty() && !prefs.getString("sifre", "").isNullOrEmpty())
            return o.toString()
        }

        @JavascriptInterface
        fun cihazBul() {
            Thread {
                val l = org.json.JSONArray()
                try {
                    CihazBul.ara().forEach { l.put(JSONObject().put("ip", it.ip).put("model", it.model).put("tur", it.tur).put("baglanti", it.baglanti)) }
                } catch (e: Exception) { }
                jsCagir("window.cihazlar && window.cihazlar($l)")
            }.start()
        }

        @JavascriptInterface
        fun isikAyarla(acik: Boolean) = IsikKontrol.ac(this@MainActivity, acik, "Buton", true)

        @JavascriptInterface
        fun isikRenk(ad: String) = IsikKontrol.renkVer(this@MainActivity, ad, "Buton", true)

        @JavascriptInterface
        fun isikParlak(yuzde: Int) = IsikKontrol.parlaklik(this@MainActivity, "$yuzde", "Buton", true)

        @JavascriptInterface
        fun isikDurum() { runOnUiThread { durumlariSor() } }

        @JavascriptInterface
        fun sesAyar(alkis: Boolean, ses: Boolean, bas: Boolean, hassas: Int) = SesYonetici.ayarKaydet(this@MainActivity, alkis, ses, bas, hassas)

        @JavascriptInterface
        fun sesOku(): String = SesYonetici.ayarOku(this@MainActivity).toString()

        @JavascriptInterface
        fun konus() {
            if (SesYonetici.izinVar(this@MainActivity)) SesYonetici.konus()
            else runOnUiThread { ActivityCompat.requestPermissions(this@MainActivity, arrayOf(Manifest.permission.RECORD_AUDIO), BILDIRIM_ISTEK) }
        }

        @JavascriptInterface
        fun surum(): String = guncelleme.ad

        @JavascriptInterface
        fun guncelleBak(elle: Boolean) = guncelleme.bak(elle)

        @JavascriptInterface
        fun guncelle() { runOnUiThread { guncelleme.kur() } }

        @JavascriptInterface
        fun guncelleElle() { runOnUiThread { guncelleme.elleKur() } }

        @JavascriptInterface
        fun guncelleTarayici() { runOnUiThread { guncelleme.tarayici() } }

        @JavascriptInterface
        fun alkisOgret(basla: Boolean) = SesYonetici.ogret(this@MainActivity, basla)

        @JavascriptInterface
        fun alkisUnut() = SesYonetici.ogretiUnut(this@MainActivity)

        @JavascriptInterface
        fun isikGecmis(): String = Gecmis.oku(this@MainActivity).toString()

        @JavascriptInterface
        fun prizAyarla(acik: Boolean, uzak: Boolean) {
            PrizKontrol.ayarla(this@MainActivity, acik, uzak) { tamam, mesaj ->
                jsCagir("window.tapoSonuc($tamam, ${JSONObject.quote(mesaj)}, $acik)")
            }
        }

        @JavascriptInterface
        fun arkaPlanIstenen(): Boolean = prefs.getBoolean("arkaPlan", true) &&
            ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

        @JavascriptInterface
        fun arkaCalisiyor(): Boolean = ElServisi.calisiyor

        @JavascriptInterface
        fun disarida(): Boolean = EvAgi.disarida

        @JavascriptInterface
        fun bulutDurumu(): String = Bulut.durum(this@MainActivity).toString()

        @JavascriptInterface
        fun bulutBaglan() = Bulut.baglan(this@MainActivity.applicationContext)

        @JavascriptInterface
        fun bulutKod(kod: String) = Bulut.kodGir(this@MainActivity.applicationContext, kod)

        @JavascriptInterface
        fun bulutKes() = Bulut.kes(this@MainActivity.applicationContext)

        @JavascriptInterface
        fun pilKisitli(): Boolean = !getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)

        @JavascriptInterface
        fun pilAc() { runOnUiThread { prefs.edit().putBoolean("pilSoruldu", false).apply(); pilIzniSor() } }

        /** Uygulama en son neden kapandı (sorun ararken işe yarar). */
        @JavascriptInterface
        fun sonKapanma(): String {
            if (Build.VERSION.SDK_INT < 30) return ""
            val k = getSystemService(android.app.ActivityManager::class.java).getHistoricalProcessExitReasons(packageName, 0, 1).firstOrNull() ?: return ""
            val neden = when (k.reason) {
                android.app.ApplicationExitInfo.REASON_CRASH, android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "uygulama hata verdi"
                android.app.ApplicationExitInfo.REASON_ANR -> "uygulama dondu"
                android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "bellek yetmedi"
                android.app.ApplicationExitInfo.REASON_USER_REQUESTED, android.app.ApplicationExitInfo.REASON_USER_STOPPED -> "elle kapatıldı"
                android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "çok pil kullandı diye telefon kapattı"
                android.app.ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "güncellendi"
                else -> "kod ${k.reason} ${k.description ?: ""}"
            }
            return java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale("tr")).format(java.util.Date(k.timestamp)) + ": " + neden
        }

        @JavascriptInterface
        fun arkaPlan(acik: Boolean) {
            prefs.edit().putBoolean("arkaPlan", acik).apply()
            runOnUiThread { if (acik) servisiBaslat() else stopService(Intent(this@MainActivity, ElServisi::class.java)) }
        }
    }
}
