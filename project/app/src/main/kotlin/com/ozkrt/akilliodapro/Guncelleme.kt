package com.ozkrt.akilliodapro

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

/** GitHub'daki son sürümü indirir ve kurar. Android, imzası farklı bir dosyayı zaten kabul etmez. */
class Guncelleme(private val c: Activity, private val bildir: (tur: String, veri: String) -> Unit) {
    private val kok = "https://github.com/em11r06/Akilli-ev/releases/latest/download/"
    private val is_ = Executors.newSingleThreadExecutor()
    private val dosya get() = File(File(c.cacheDir, "guncelleme").apply { mkdirs() }, "AkilliOdaPro.apk")
    private var gorunur = false
    private var izinBekle = false
    @Volatile private var mesgul = false

    init { acik = this }

    val kod: Int get() = c.packageManager.getPackageInfo(c.packageName, 0).let {
        if (Build.VERSION.SDK_INT >= 28) it.longVersionCode.toInt() else @Suppress("DEPRECATION") it.versionCode
    }
    val ad: String get() = c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: ""

    private fun ac(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10000; readTimeout = 20000; useCaches = false
        setRequestProperty("User-Agent", "AkilliOdaPro")
        if (responseCode != 200) throw java.io.IOException("sunucu cevabı $responseCode")
    }

    private fun sonSurum() = JSONObject(ac(kok + "surum.json").inputStream.use { it.readBytes() }.toString(Charsets.UTF_8))

    fun bak(elle: Boolean) = is_.execute {
        try {
            val s = sonSurum()
            if (s.getInt("kod") > kod) bildir("var", s.toString()) else { dosya.delete(); if (elle) bildir("guncel", "") }
        } catch (e: Exception) { if (elle) bildir("hata", "Güncellemeye bakılamadı, interneti kontrol et (${e.message})") }
    }

    fun kur() {
        if (!c.packageManager.canRequestPackageInstalls()) {
            bildir("hata", "Açılan ekranda “Bu kaynaktan izin ver”i aç ve geri dön, güncelleme kendiliğinden başlar.")
            izinBekle = true
            c.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        if (mesgul) return
        mesgul = true
        is_.execute {
            try {
                val s = sonSurum()
                try { indir(ac(kok + "AkilliOdaPro.apk"), dosya, s.getString("sha256")) } catch (e: Exception) { dosya.delete(); throw e }
                bildir("iniyor", "100")
                oturum(dosya)
            } catch (e: Exception) { bildir(if (dosya.exists()) "elle" else "hata", "Güncelleme olmadı: ${e.message}") }
            finally { mesgul = false }
        }
    }

    private fun indir(con: HttpURLConnection, dosya: File, sha: String) {
        val toplam = con.contentLengthLong
        val ozet = MessageDigest.getInstance("SHA-256")
        var inen = 0L; var son = -1
        con.inputStream.use { g -> dosya.outputStream().use { o ->
            val b = ByteArray(65536)
            while (true) {
                val n = g.read(b); if (n < 0) break
                o.write(b, 0, n); ozet.update(b, 0, n); inen += n
                val y = if (toplam > 0) (inen * 99 / toplam).toInt() else 0
                if (y != son) { son = y; bildir("iniyor", "$y") }
            }
        } }
        if (!ozet.digest().joinToString("") { "%02x".format(it) }.equals(sha, true)) throw java.io.IOException("dosya eksik indi, tekrar dene")
    }

    private fun oturum(dosya: File) {
        val kurucu = c.packageManager.packageInstaller
        kurucu.mySessions.forEach { try { kurucu.abandonSession(it.sessionId) } catch (e: Exception) { } }   // yarım kalmış eski denemeler
        val no = kurucu.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(c.packageName)
            setSize(dosya.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        })
        kurucu.openSession(no).use { o ->
            o.openWrite("uygulama", 0, dosya.length()).use { y -> dosya.inputStream().use { it.copyTo(y) }; o.fsync(y) }
            val bayrak = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            o.commit(PendingIntent.getBroadcast(c, no, Intent(c, KurulumAlici::class.java), bayrak).intentSender)
        }
    }

    /** Ana iş parçacığında, KurulumAlici'dan gelir. */
    private fun sonuc(durum: Int, ileti: String) = when (durum) {
        PackageInstaller.STATUS_PENDING_USER_ACTION -> { bildir("onay", ""); if (gorunur) onayAc() else Unit }
        PackageInstaller.STATUS_SUCCESS -> Unit
        PackageInstaller.STATUS_FAILURE_ABORTED -> bildir("onay", "Kurulum onaylanmadı")
        PackageInstaller.STATUS_FAILURE_STORAGE -> bildir("hata", "Telefonda yer yok, biraz yer açıp tekrar dene")
        else -> bildir("elle", "Kurulamadı ($durum) $ileti")
    }

    /** Ekran görünür olunca: bekleyen onay varsa açılır (arka plandayken Android ekran açtırmaz). */
    fun gorundu() { gorunur = true; if (onay != null) onayAc()
        else if (izinBekle) { izinBekle = false; if (c.packageManager.canRequestPackageInstalls()) kur() }
    }
    fun gizlendi() { gorunur = false }

    private fun onayAc() {
        val i = onay ?: return
        onay = null
        try { c.startActivity(i) } catch (e: Exception) { bildir("onay", "Kurulum ekranı açılamadı") }
    }

    /** "Kurulumu aç" butonu: indirilen dosyayı telefonun kendi kurucusunda açar. */
    fun elleKur() {
        if (!dosya.exists()) { kur(); return }
        try {
            c.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(FileProvider.getUriForFile(c, c.packageName + ".dosya", dosya), "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (e: Exception) { bildir("elle", "Kurulum ekranı açılamadı (${e.message})") }
    }

    fun tarayici() { try { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(kok + "AkilliOdaPro.apk"))) } catch (e: Exception) { bildir("hata", "Tarayıcı açılamadı") } }

    fun kapat() { if (acik === this) acik = null; is_.shutdown() }

    companion object {
        /** Ekrandaki güncelleyici; kurulum cevabı buna iletilir. */
        private var acik: Guncelleme? = null
        private var onay: Intent? = null
        fun cevap(durum: Int, ileti: String, o: Intent?) { onay = o; acik?.sonuc(durum, ileti) }
    }
}

/** Android'in kurucusundan gelen cevap. */
class KurulumAlici : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val onay = if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            else @Suppress("DEPRECATION") i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        Guncelleme.cevap(i.getIntExtra(PackageInstaller.EXTRA_STATUS, -99), i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "", onay)
    }
}

/** Güncelleme uygulamayı kapatır; kamera ve mikrofon ancak uygulama açılınca yeniden başlayabilir. */
class GuncellendiAlici : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action == Intent.ACTION_MY_PACKAGE_REPLACED && PrizKontrol.ayarlar(c).getBoolean("arkaPlan", true))
            ElServisi.dokunBildir(c, "Güncellendi", "Algılamanın devam etmesi için dokun")
    }
}
