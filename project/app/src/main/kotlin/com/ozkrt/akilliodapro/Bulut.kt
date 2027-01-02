package com.ozkrt.akilliodapro

import android.content.Context
import org.json.JSONObject
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.concurrent.Executors
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/** "Evde değilken de kullan": TP-Link oturumunu ve hangi cihazın hangisi olduğunu tutar. */
object Bulut {
    private val sira = Executors.newSingleThreadExecutor()
    private var bulut: TapoBulut? = null
    @Volatile private var kodBekliyor = false
    @Volatile private var yazi = ""

    /** Ekran için: {bagli, kod, yazi} */
    @Volatile var dinleyici: ((JSONObject) -> Unit)? = null

    fun bagliMi(c: Context) = !PrizKontrol.ayarlar(c).getString("bulutJeton", "").isNullOrEmpty()

    fun durum(c: Context): JSONObject = JSONObject().put("bagli", bagliMi(c)).put("kod", kodBekliyor)
        .put("yazi", yazi.ifEmpty { if (bagliMi(c)) "Bağlı. Evde değilken butonlar internetten çalışır" else "Kapalı. Uygulama sadece evdeki Wi-Fi'da çalışır" })

    private fun bildir(c: Context, y: String) { yazi = y; dinleyici?.invoke(durum(c)) }

    @Synchronized private fun al(c: Context): TapoBulut = bulut ?: run {
        val p = PrizKontrol.ayarlar(c)
        val email = p.getString("email", "") ?: ""
        val sifre = p.getString("sifre", "") ?: ""
        if (email.isEmpty() || sifre.isEmpty()) throw Uyari("Önce ⚙'dan Tapo email ve şifreni gir")
        TapoBulut(email, sifre, { p.getString(it, "") ?: "" }, { m -> p.edit().apply { m.forEach { (a, b) -> putString(a, b) } }.apply() }, tls(c))
            .also { bulut = it }
    }

    fun baglan(c: Context) = calistir(c) { it.giris(); kodBekliyor = false; say(it) }
    fun kodGir(c: Context, kod: String) = calistir(c) { it.kodGir(kod); kodBekliyor = false; say(it) }
    fun kes(c: Context) = sira.execute {
        try { al(c).cikis() } catch (e: Exception) { }
        unut(); kodBekliyor = false; bildir(c, "")
    }
    @Synchronized fun unut() { bulut = null }

    /** Hesap değiştiyse eski oturum silinir. */
    fun hesapDegisti(c: Context) = kes(c)

    private fun say(b: TapoBulut): String {
        val l = b.cihazlar()
        val priz = l.count { priz(it) }; val isik = l.count { ampul(it) }
        return if (l.isEmpty()) "Bağlandı ama hesapta priz ya da ampul görünmüyor. ⚙'daki hesap Tapo'dakiyle aynı mı?" else "Bağlandı: $priz priz, $isik ampul"
    }

    private fun calistir(c: Context, is_: (TapoBulut) -> String) = sira.execute {
        bildir(c, "Bağlanıyor…")
        try { bildir(c, is_(al(c))) } catch (e: Exception) {
            if (e is KodGerekli) kodBekliyor = true
            bildir(c, if (e is java.io.IOException) "TP-Link'e ulaşılamadı. İnternetini kontrol et" else e.message ?: e.toString())
        }
    }

    private fun priz(d: JSONObject) = d.optString("deviceType").contains("PLUG", true)
    private fun ampul(d: JSONObject) = d.optString("deviceType").contains("BULB", true)
    private fun sade(mac: String) = mac.filter { it.isLetterOrDigit() }.uppercase()

    fun prizler(c: Context): List<Hedef> = sec(c, listOf("ipmac"), ::priz).take(1)
    fun ampuller(c: Context): List<Hedef> = sec(c, listOf("isik1mac", "isik2mac"), ::ampul)

    /** Evde tanınan cihazın MAC adresiyle eşleşen; hiçbiri eşleşmezse o türdeki hepsi. */
    private fun sec(c: Context, macAdlari: List<String>, tur: (JSONObject) -> Boolean): List<Hedef> {
        if (!bagliMi(c)) throw Uyari("Evde değilsin. Dışarıdan kullanmak için aşağıda “Evde değilken de kullan”da Bağlan'a bas")
        val b = al(c)
        val p = PrizKontrol.ayarlar(c)
        val macler = macAdlari.map { sade(p.getString(it, "") ?: "") }.filter { it.isNotEmpty() }
        val l = b.cihazlar().filter(tur)
        if (l.isEmpty()) throw Uyari("TP-Link hesabında bu cihaz görünmüyor")
        return l.filter { sade(it.optString("deviceMac")) in macler }.ifEmpty { l }.map { BulutCihaz(b, it) }
    }

    /** TP-Link sunucuları kendi sertifika kurumunu kullanır; sistemdekilere ek olarak yalnızca bu bağlantılarda ona güvenilir. */
    private fun tls(c: Context): SSLSocketFactory {
        val kokler = c.assets.open("tplink_ca.pem").use { CertificateFactory.getInstance("X.509").generateCertificates(it) }
        return tlsKur(kokler.map { it as X509Certificate })
    }

    internal fun tlsKur(kokler: List<X509Certificate>): SSLSocketFactory {
        fun tm(ks: KeyStore?) = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(ks) }
            .trustManagers.first { it is X509TrustManager } as X509TrustManager
        val sistem = tm(null)
        val tplink = tm(KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null); kokler.forEachIndexed { i, k -> setCertificateEntry("k$i", k) } })
        val ikisi = object : X509TrustManager {
            override fun checkServerTrusted(z: Array<X509Certificate>, t: String) =
                try { tplink.checkServerTrusted(z, t) } catch (e: java.security.cert.CertificateException) { sistem.checkServerTrusted(z, t) }
            override fun checkClientTrusted(z: Array<X509Certificate>, t: String) = sistem.checkClientTrusted(z, t)
            override fun getAcceptedIssuers() = sistem.acceptedIssuers + tplink.acceptedIssuers
        }
        return SSLContext.getInstance("TLS").apply { init(null, arrayOf(ikisi), null) }.socketFactory
    }
}
