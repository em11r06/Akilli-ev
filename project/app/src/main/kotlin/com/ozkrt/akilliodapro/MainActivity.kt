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

    override fun onResume() {
        super.onResume()
        ElServisi.dinleyici = { m -> jsCagir("window.servisDurum && window.servisDurum(${JSONObject.quote(m)})") }
        ElServisi.sonucDinleyici = { tamam, mesaj, acik ->
            jsCagir("window.servisSonuc && window.servisSonuc($tamam, ${JSONObject.quote(mesaj)}, $acik)")
        }
        IsikKontrol.dinleyici = { tamam, mesaj, d -> jsCagir("window.isikSonuc && window.isikSonuc($tamam, ${JSONObject.quote(mesaj)}, ${d ?: "null"})") }
        SesYonetici.dinleyici = { tur, veri -> jsCagir("window.olay && window.olay(${JSONObject.quote(tur)}, ${JSONObject.quote(veri)})") }
        SesYonetici.ekran(this, true)
        pilIzniSor()
        IsikKontrol.durumSor(this)
        PrizKontrol.sonDurum?.let { jsCagir("window.prizDurum && window.prizDurum($it)") }
        jsCagir("window.servisKontrol && window.servisKontrol()")
    }

    override fun onPause() {
        ElServisi.dinleyici = null
        ElServisi.sonucDinleyici = null
        IsikKontrol.dinleyici = null
        SesYonetici.dinleyici = null
        SesYonetici.ekran(this, false)
        super.onPause()
    }

    override fun onDestroy() {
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
        runOnUiThread { webView.evaluateJavascript(kod, null) }
    }

    inner class Yerli {

        @JavascriptInterface
        fun titret() = titretCihaz()

        @JavascriptInterface
        fun ayarKaydet(email: String, sifre: String, ip: String, isik1: String, isik2: String) {
            val e = prefs.edit().putString("email", email).putString("ip", ip)
            if (sifre.isNotEmpty()) e.putString("sifre", sifre) // boşsa kayıtlı şifre kalır
            for ((ad, yeni) in listOf("isik1" to isik1, "isik2" to isik2))
                if (prefs.getString(ad, "") != yeni) e.putString(ad, yeni).remove(ad + "mac")
            e.apply()
            PrizKontrol.unut() // yeni bilgilerle tekrar giriş yapılsın
            IsikKontrol.unut()
            IsikKontrol.durumSor(this@MainActivity)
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
        fun isikAyarla(acik: Boolean) = IsikKontrol.ac(this@MainActivity, acik, "Buton")

        @JavascriptInterface
        fun isikRenk(ad: String) = IsikKontrol.renkVer(this@MainActivity, ad, "Buton")

        @JavascriptInterface
        fun isikParlak(yuzde: Int) = IsikKontrol.parlaklik(this@MainActivity, "$yuzde", "Buton")

        @JavascriptInterface
        fun isikDurum() = IsikKontrol.durumSor(this@MainActivity)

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
        fun prizAyarla(acik: Boolean) {
            PrizKontrol.ayarla(this@MainActivity, acik) { tamam, mesaj ->
                jsCagir("window.tapoSonuc($tamam, ${JSONObject.quote(mesaj)}, $acik)")
            }
        }

        @JavascriptInterface
        fun arkaPlanIstenen(): Boolean = prefs.getBoolean("arkaPlan", true) &&
            ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

        @JavascriptInterface
        fun arkaPlan(acik: Boolean) {
            prefs.edit().putBoolean("arkaPlan", acik).apply()
            runOnUiThread { if (acik) servisiBaslat() else stopService(Intent(this@MainActivity, ElServisi::class.java)) }
        }
    }
}
