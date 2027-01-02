package com.ozkrt.akilliodapro

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

/** GitHub'daki son sürümü indirir ve kurar. Android, imzası farklı bir dosyayı zaten kabul etmez. */
class Guncelleme(private val c: Context, private val bildir: (tur: String, veri: String) -> Unit) {
    private val kok = "https://github.com/em11r06/Akilli-ev/releases/latest/download/"
    private val is_ = Executors.newSingleThreadExecutor()
    private val EYLEM = "com.ozkrt.akilliodapro.KURULUM"
    private var alici: BroadcastReceiver? = null
    @Volatile private var mesgul = false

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
            if (s.getInt("kod") > kod) bildir("var", s.toString()) else if (elle) bildir("guncel", "")
        } catch (e: Exception) { if (elle) bildir("hata", "Güncellemeye bakılamadı, interneti kontrol et (${e.message})") }
    }

    fun kur() {
        if (!c.packageManager.canRequestPackageInstalls()) {
            bildir("hata", "Açılan ekranda “Bu kaynaktan izin ver”i aç, geri dönüp tekrar Güncelle'ye bas.")
            c.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        if (mesgul) return
        mesgul = true
        is_.execute {
            val dosya = File(c.cacheDir, "yeni.apk")
            try {
                val s = sonSurum()
                indir(ac(kok + "AkilliOdaPro.apk"), dosya, s.getString("sha256"))
                bildir("iniyor", "100")
                oturum(dosya)
            } catch (e: Exception) { bildir("hata", "Güncelleme olmadı: ${e.message}") }
            finally { dosya.delete(); mesgul = false }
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
        if (alici == null) {
            alici = object : BroadcastReceiver() {
                override fun onReceive(x: Context, i: Intent) {
                    when (val d = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -99)) {
                        PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                            @Suppress("DEPRECATION") val onay = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                            if (onay != null) c.startActivity(onay.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                        PackageInstaller.STATUS_SUCCESS -> {}
                        PackageInstaller.STATUS_FAILURE_ABORTED -> bildir("hata", "Kurulum iptal edildi")
                        else -> bildir("hata", "Kurulamadı ($d): ${i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""}")
                    }
                }
            }.also { ContextCompat.registerReceiver(c, it, IntentFilter(EYLEM), ContextCompat.RECEIVER_NOT_EXPORTED) }
        }
        val kurucu = c.packageManager.packageInstaller
        val no = kurucu.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(c.packageName)
            setSize(dosya.length())
        })
        kurucu.openSession(no).use { o ->
            o.openWrite("uygulama", 0, dosya.length()).use { y -> dosya.inputStream().use { it.copyTo(y) }; o.fsync(y) }
            val bayrak = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            o.commit(PendingIntent.getBroadcast(c, no, Intent(EYLEM).setPackage(c.packageName), bayrak).intentSender)
        }
    }

    fun kapat() { alici?.let { c.unregisterReceiver(it) }; alici = null; is_.shutdown() }
}
