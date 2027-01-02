package com.ozkrt.akilliodapro

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors

/**
 * Telefon evde mi? Konum izni istemeden anlar: Wi-Fi'da kendi cihazlarımız (şifremizi doğrulayan priz ya da ampul) cevap veriyorsa evdeyiz.
 * Evde değilken kamera ve mikrofon uyur; yalnızca ekrandaki butonlar çalışır.
 */
@SuppressLint("StaticFieldLeak") // yalnızca applicationContext tutulur
object EvAgi {
    enum class Yer { BILINMIYOR, EVDE, DISARIDA }

    @Volatile var yer = Yer.BILINMIYOR; private set
    val disarida get() = yer == Yer.DISARIDA
    /** Değişince ana iş parçacığında çağrılır. */
    val dinleyiciler = CopyOnWriteArraySet<() -> Unit>()

    private var c: Context? = null
    private val sira = Executors.newSingleThreadExecutor()
    private val ana by lazy { Handler(Looper.getMainLooper()) }
    private val wifi = CopyOnWriteArraySet<Network>()
    private val bakis = Runnable { bak() }
    private val koptu = Runnable { if (wifi.isEmpty()) ayarla(Yer.DISARIDA) }
    private var deneme = 0

    fun basla(baglam: Context) {
        if (c != null) { if (disarida && wifi.isNotEmpty()) { deneme = 0; bakSonra(0) }; return }
        val app = baglam.applicationContext
        c = app
        val y = app.getSystemService(ConnectivityManager::class.java)
        y.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) { wifi.add(n); ana.removeCallbacks(koptu); deneme = 0; bakSonra(1500) }
            override fun onLost(n: Network) { wifi.remove(n); if (wifi.isEmpty()) { ana.removeCallbacks(bakis); ana.postDelayed(koptu, 20_000) } }
        })
        ana.postDelayed(koptu, 3000)   // Wi-Fi hiç yoksa onAvailable gelmez
    }

    private fun bakSonra(ms: Long) { ana.removeCallbacks(bakis); ana.postDelayed(bakis, ms) }

    private fun bak() {
        val app = c ?: return
        sira.execute {
            val p = PrizKontrol.ayarlar(app)
            fun o(a: String) = p.getString(a, "") ?: ""
            val evde = evdeMi(listOf(o("ip"), o("isik1"), o("isik2")), listOf(o("ipmac"), o("isik1mac"), o("isik2mac")), o("email"), o("sifre"))
            ana.post {
                if (wifi.isEmpty()) return@post
                ayarla(if (evde) Yer.EVDE else Yer.DISARIDA)
                // Modem ya da priz yeni açılıyor olabilir: önce sık, sonra seyrek tekrar bak
                if (!evde) bakSonra(if (++deneme <= 10) 60_000 else 600_000)
            }
        }
    }

    internal fun evdeMi(ipler: List<String>, macler: List<String>, email: String, sifre: String, ara: () -> List<Cihaz> = { CihazBul.ara(2000) }): Boolean {
        val dolu = ipler.filter { it.isNotEmpty() }
        if (dolu.isEmpty() || email.isEmpty()) return true     // henüz ayarlanmadı, uyutma
        for (ip in dolu) try {
            TapoKlapClient(ip, email, sifre, 2000).girisYap(); return true
        } catch (e: Exception) { }
        val bilinen = macler.filter { it.isNotEmpty() }
        return bilinen.isNotEmpty() && try { ara().any { a -> bilinen.any { it.equals(a.mac, true) } } } catch (e: Exception) { false }
    }

    /** Yerel komut başarılı olduysa kesin evdeyiz. */
    fun evdeyim() { if (yer != Yer.EVDE && c != null) ana.post { ayarla(Yer.EVDE) } }

    private fun ayarla(y: Yer) {
        if (yer == y) return
        yer = y
        dinleyiciler.forEach { it() }
    }
}
