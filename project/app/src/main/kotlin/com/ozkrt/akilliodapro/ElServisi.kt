package com.ozkrt.akilliodapro

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import java.util.concurrent.Executors

/** Ekran kapalıyken ve uygulama kapatıldığında da kamerayla el algılayan ön plan servisi. */
class ElServisi : LifecycleService() {

    companion object {
        const val DURDUR = "com.ozkrt.akilliodapro.DURDUR"
        private const val KANAL = "el_algilama"
        private const val BILDIRIM = 7
        private const val BILDIRIM_DURDU = 8

        private fun kanalAc(c: Context) = c.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(KANAL, "Arka planda algılama", NotificationManager.IMPORTANCE_LOW))

        /** Dokununca uygulamayı açan bildirim; kamera ve mikrofon ancak uygulama açılınca başlayabilir. */
        fun dokunBildir(c: Context, baslik: String, yazi: String) {
            kanalAc(c)
            val ac = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            c.getSystemService(NotificationManager::class.java).notify(BILDIRIM_DURDU, NotificationCompat.Builder(c, KANAL)
                .setSmallIcon(R.drawable.ic_bildirim).setContentTitle(baslik).setContentText(yazi)
                .setContentIntent(ac).setAutoCancel(true).build())
        }

        @Volatile var calisiyor = false
            private set
        /** Uygulama ekranı açıksa durum yazılarını buradan alır. */
        @Volatile var dinleyici: ((String) -> Unit)? = null
        @Volatile var sonucDinleyici: ((Boolean, String, Boolean) -> Unit)? = null
    }

    private val BOLGE = arrayOf(
        doubleArrayOf(0.0, 0.0, 1.0), doubleArrayOf(.25, .2, .5), doubleArrayOf(0.0, .2, .5), doubleArrayOf(.5, .2, .5),
        doubleArrayOf(.25, .5, .5), doubleArrayOf(0.0, .5, .5), doubleArrayOf(.5, .5, .5), doubleArrayOf(.25, 0.0, .5)
    )

    private val isParcacigi = Executors.newSingleThreadExecutor()
    private var tanima: ElTanima? = null
    private var saglayici: ProcessCameraProvider? = null
    private var analiz: ImageAnalysis? = null
    private var yonDinleyici: OrientationEventListener? = null
    private var uyanik: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    private val tutmaAcik = Tutma()
    private val tutmaYumruk = Tutma()
    private var bolge = 0
    private var bosKare = 0
    private var sayac = 0
    private var sonKare = 0L
    private var sonEl = 0L
    private var sonYazi = 0L
    @Volatile private var bitti = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == DURDUR) {
            // Kalıcı kapatma uygulamadaki anahtardan; buradaki yalnızca uygulama tekrar açılana kadar durdurur
            dinleyici?.invoke("DURDU")
            stopSelf()
            return START_NOT_STICKY
        }
        if (calisiyor) {
            try { onPlanaGec() } catch (e: Exception) { } // yeni verilen mikrofon izni servis türüne eklensin
            SesYonetici.servis(this, true)
            return START_STICKY
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            onPlanaGec()
        } catch (e: Exception) {
            // Telefon servisi kapatıp kendisi yeniden başlattıysa Android kamerayı ancak uygulama açılınca verir
            if (intent == null) durduBildir()
            dinleyici?.invoke("Arka plan başlatılamadı: ${e.message}")
            stopSelf()
            return START_NOT_STICKY
        }
        calisiyor = true
        getSystemService(NotificationManager::class.java).cancel(BILDIRIM_DURDU)
        EvAgi.basla(this)
        EvAgi.dinleyiciler.add(evDegisti)
        ekranAcildi = object : BroadcastReceiver() { override fun onReceive(x: Context, i: Intent) { EvAgi.basla(x) } }
            .also { registerReceiver(it, IntentFilter(Intent.ACTION_SCREEN_ON)) }
        uyuUyan()
        return START_STICKY
    }

    private val evDegisti: () -> Unit = { uyuUyan() }
    private var ekranAcildi: BroadcastReceiver? = null
    private var uyanikMi = false

    /** Evdeyken algılar; evden çıkınca kamera, mikrofon ve kilitler bırakılır, dönünce kendiliğinden açılır. */
    private fun uyuUyan() {
        if (bitti) return
        val uyansin = !EvAgi.disarida
        if (uyansin && !uyanikMi) { uyanikMi = true; kilitleriAl(); kamerayiBaslat() }
        else if (!uyansin && uyanikMi) {
            uyanikMi = false
            kamerayiKapat(); kilitleriBirak()
        }
        SesYonetici.servis(this, true)
        if (!uyansin) dinleyici?.invoke("Evde değilsin, uyuyor")
        getSystemService(NotificationManager::class.java).notify(BILDIRIM, bildirimKur())
    }

    private fun kamerayiKapat() {
        yonDinleyici?.disable(); yonDinleyici = null
        analiz?.clearAnalyzer(); analiz = null
        saglayici?.unbindAll()
    }

    private fun kilitleriBirak() {
        uyanik?.let { if (it.isHeld) it.release() }; uyanik = null
        wifi?.let { if (it.isHeld) it.release() }; wifi = null
    }

    private fun durduBildir() = dokunBildir(this, "Akıllı Oda durdu", "Telefon uygulamayı kapattı. Devam etmesi için dokun")

    private fun kanalAc() = kanalAc(this)

    private fun bildirimKur(): android.app.Notification {
        kanalAc()
        val ac = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val dur = PendingIntent.getService(this, 1, Intent(this, ElServisi::class.java).setAction(DURDUR), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, KANAL)
            .setSmallIcon(R.drawable.ic_bildirim)
            .setContentTitle(if (EvAgi.disarida) "Akıllı Oda uyuyor" else "Akıllı Oda açık")
            .setContentText(if (EvAgi.disarida) "Evde değilsin. Eve gelince kendiliğinden başlar" else "Avuç/yumruk → priz · Çift alkış → ışık")
            .setOnlyAlertOnce(true)
            .setContentIntent(ac)
            .addAction(0, "Durdur", dur)
            .setOngoing(true)
            .build()
    }

    private fun onPlanaGec() {
        val tur = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or
                (if (SesYonetici.izinVar(this)) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
        } else 0
        ServiceCompat.startForeground(this, BILDIRIM, bildirimKur(), tur)
    }

    @Suppress("DEPRECATION")
    private fun kilitleriAl() {
        uyanik = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AkilliOda:el").apply { acquire() }
        wifi = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "AkilliOda:wifi").apply { acquire() }
    }

    private fun kamerayiBaslat() {
        val gelecek = ProcessCameraProvider.getInstance(this)
        gelecek.addListener({
            if (bitti || !uyanikMi) return@addListener
            try {
                val p = gelecek.get()
                val cozunurluk = ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(Size(1280, 960), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
                    ).build()
                val a = ImageAnalysis.Builder()
                    .setResolutionSelector(cozunurluk)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setTargetRotation(Surface.ROTATION_0)
                    .build()
                a.setAnalyzer(isParcacigi) { kare -> isle(kare) }
                p.unbindAll()
                p.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, a)
                saglayici = p
                analiz = a
                yonDinleyici = object : OrientationEventListener(this) {
                    override fun onOrientationChanged(derece: Int) {
                        if (derece == ORIENTATION_UNKNOWN) return
                        analiz?.targetRotation = when (derece) {
                            in 45..134 -> Surface.ROTATION_270
                            in 135..224 -> Surface.ROTATION_180
                            in 225..314 -> Surface.ROTATION_90
                            else -> Surface.ROTATION_0
                        }
                    }
                }.also { if (it.canDetectOrientation()) it.enable() }
            } catch (e: Exception) {
                dinleyici?.invoke("Kamera açılamadı: ${e.message}")
                stopSelf()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun isle(goruntu: ImageProxy) {
        try {
            val t = SystemClock.elapsedRealtime()
            // Pil için: el yakın zamanda görüldüyse ~14 kare/sn, yoksa ~6 kare/sn
            val aralik = if (t - sonEl < 15_000) 70L else 160L
            if (bitti || t - sonKare < aralik) return
            sonKare = t

            val ham = goruntu.toBitmap()
            val derece = goruntu.imageInfo.rotationDegrees
            val v = if (derece == 0) ham else Bitmap.createBitmap(
                ham, 0, 0, ham.width, ham.height, Matrix().apply { postRotate(derece.toFloat()) }, true
            )
            try {
                birKare(v, t)
            } finally {
                if (v !== ham) v.recycle()
                ham.recycle()
            }
        } catch (e: Exception) {
            dinleyici?.invoke("Algılama hatası: ${e.message}")
        } finally {
            goruntu.close()
        }
    }

    private fun isikOlc(v: Bitmap): Float {
        val k = Bitmap.createScaledBitmap(v, 16, 16, true)
        var toplam = 0f
        for (y in 0 until 16) for (x in 0 until 16) {
            val p = k.getPixel(x, y)
            toplam += Color.red(p) * .3f + Color.green(p) * .59f + Color.blue(p) * .11f
        }
        if (k !== v) k.recycle()
        return toplam / 256f / 255f
    }

    private fun birKare(v: Bitmap, t: Long) {
        val el = tanima ?: ElTanima(this).also { tanima = it }
        if (sayac++ % 12 == 0) {
            val parlak = isikOlc(v)
            el.kazanc = if (parlak < .32f) minOf(4f, .42f / maxOf(parlak, .04f)) else 1f
        }
        val oran = v.width.toDouble() / v.height
        var iyiAcik: Acik? = null
        var iyiYumruk: Yumruk? = null
        var enAcik: Acik? = null
        var enYumruk: Yumruk? = null
        for (e in el.bul(v, BOLGE[bolge])) {
            sonEl = t
            val a = Mantik.avuc(e.lm, oran)
            val y = Mantik.yumruk(e.lm, oran)
            if (enAcik == null || a.boy > enAcik.boy) { enAcik = a; enYumruk = y }
            if (a.tamam && (iyiAcik == null || a.boy > iyiAcik.boy)) iyiAcik = a
            if (y.tamam && (iyiYumruk == null || y.boy > iyiYumruk.boy)) iyiYumruk = y
        }

        if (iyiAcik != null || iyiYumruk != null) {
            bosKare = 0
        } else {
            val tutuluyor = (tutmaAcik.bas != null && !tutmaAcik.kilit) || (tutmaYumruk.bas != null && !tutmaYumruk.kilit)
            val sinir = if (tutuluyor) 4 else if (enAcik != null) 3 else 1
            if (++bosKare >= sinir) { bolge = (bolge + 1) % BOLGE.size; bosKare = 0 }
        }

        val ac = tutmaAcik.kare(iyiAcik != null, iyiAcik?.x ?: 0.0, iyiAcik?.y ?: 0.0, iyiAcik?.boy ?: 0.0, t)
        val kapa = tutmaYumruk.kare(iyiYumruk != null, iyiYumruk?.x ?: 0.0, iyiYumruk?.y ?: 0.0, iyiYumruk?.boy ?: 0.0, t)

        if (t - sonYazi > 300) {
            sonYazi = t
            dinleyici?.invoke(
                when {
                    tutmaAcik.kilit -> "Avuç kilitli. Tekrar için elini indir"
                    tutmaYumruk.kilit -> "Yumruk kilitli. Tekrar için elini aç"
                    iyiAcik != null -> "Açık avuç, sabit tut…"
                    iyiYumruk != null -> "Yumruk, sabit tut…"
                    enAcik != null && enYumruk != null ->
                        "Elini görüyorum: " + if (enYumruk.kacTane >= 2) enYumruk.neden else enAcik.neden
                    else -> "Arka planda bakıyor, el göremiyorum"
                }
            )
        }

        if (ac) { tutmaYumruk.sifirla(); priz(true) }
        if (kapa) { tutmaAcik.sifirla(); priz(false) }
    }

    private fun priz(acik: Boolean) {
        PrizKontrol.ayarla(this, acik) { tamam, mesaj ->
            if (tamam) titret(40L) else titret(400L)
            sonucDinleyici?.invoke(tamam, mesaj, acik)
        }
    }

    @Suppress("DEPRECATION")
    private fun titret(ms: Long) {
        (getSystemService(Context.VIBRATOR_SERVICE) as Vibrator)
            .vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    override fun onDestroy() {
        bitti = true
        calisiyor = false
        SesYonetici.servis(this, false)
        EvAgi.dinleyiciler.remove(evDegisti)
        ekranAcildi?.let { unregisterReceiver(it) }
        kamerayiKapat()
        isParcacigi.execute { tanima?.kapat(); tanima = null }
        isParcacigi.shutdown()
        kilitleriBirak()
        super.onDestroy()
    }
}
