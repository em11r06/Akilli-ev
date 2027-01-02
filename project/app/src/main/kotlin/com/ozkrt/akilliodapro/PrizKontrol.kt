package com.ozkrt.akilliodapro

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONObject
import java.util.concurrent.Executors

/** Uygulama ekranı ve arka plan servisi prizi buradan yönetir (komutlar sırayla gider). */
object PrizKontrol {
    private val sira = Executors.newSingleThreadExecutor()
    private var istemci: YerelCihaz? = null
    private var onbellek: SharedPreferences? = null

    @Volatile var sonDurum: Boolean? = null
        private set

    @Synchronized
    fun ayarlar(context: Context): SharedPreferences = onbellek ?: run {
        val app = context.applicationContext
        val anahtar = MasterKey.Builder(app).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(
            app, "tapo_ayar", anahtar,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        ).also { onbellek = it }
    }

    fun unut() { sira.execute { istemci = null } }

    private fun hazirla(prefs: SharedPreferences): List<Hedef> = istemci?.let { listOf(it) } ?: run {
        val email = prefs.getString("email", "") ?: ""
        val sifre = prefs.getString("sifre", "") ?: ""
        val ip = prefs.getString("ip", "") ?: ""
        if (email.isEmpty() || sifre.isEmpty() || ip.isEmpty()) emptyList()
        else listOf(YerelCihaz(email, sifre, ip, prefs.getString("ipmac", "") ?: "", { yeniIp, mac ->
            prefs.edit().putString("ip", yeniIp).putString("ipmac", mac).apply()
        }).also { istemci = it })
    }

    private fun <T> gonder(c: Context, uzak: Boolean, is_: (Hedef) -> T): T =
        YolSec.calistir(uzak, Bulut.bagliMi(c), { hazirla(ayarlar(c)) }, { Bulut.prizler(c) }, "Önce ayarlardan Tapo hesabı ve priz IP girilmeli") { is_(it.first()) }

    /** uzak: evde değilken internetten denensin mi (yalnızca ekrandaki butonlar). */
    fun ayarla(context: Context, acik: Boolean, uzak: Boolean = false, sonuc: (Boolean, String) -> Unit) {
        val app = context.applicationContext ?: context
        sira.execute {
            try {
                gonder(app, uzak) { it.ayarla(JSONObject().put("device_on", acik)) }
                sonDurum = acik
                sonuc(true, if (acik) "Priz açıldı" else "Priz kapandı")
            } catch (e: Exception) { sonuc(false, mesaj(e)) }
        }
    }

    /** Prizin gerçek durumunu sorar; ulaşılamazsa sessiz kalır. */
    fun durumSor(context: Context, sonuc: (Boolean) -> Unit) {
        val app = context.applicationContext ?: context
        sira.execute {
            try {
                val a = gonder(app, Bulut.bagliMi(app)) { it.bilgi() }.getBoolean("device_on")
                sonDurum = a
                sonuc(a)
            } catch (e: Exception) { }
        }
    }

    private fun mesaj(e: Exception) = when (e) {
        is java.io.IOException -> "Prize ulaşılamadı. Aynı Wi-Fi'da mısın, priz takılı mı?"
        is CihazCevrimdisi -> "Priz çevrimdışı görünüyor. Takılı mı, evdeki internet açık mı?"
        is Uyari -> e.message!!
        else -> "Priz: " + (e.message ?: e.toString()).replace("\n", " ")
    }
}
