package com.ozkrt.akilliodapro

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.util.concurrent.Executors

/** Uygulama ekranı ve arka plan servisi prizi buradan yönetir (komutlar sırayla gider). */
object PrizKontrol {
    private val sira = Executors.newSingleThreadExecutor()
    private var istemci: TapoKlapClient? = null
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

    fun ayarla(context: Context, acik: Boolean, sonuc: (Boolean, String) -> Unit) {
        val prefs = ayarlar(context)
        sira.execute {
            val email = prefs.getString("email", "") ?: ""
            val sifre = prefs.getString("sifre", "") ?: ""
            val ip = prefs.getString("ip", "") ?: ""
            if (email.isEmpty() || sifre.isEmpty() || ip.isEmpty()) {
                sonuc(false, "Önce ayarlardan Tapo hesabı ve priz IP girilmeli")
                return@execute
            }
            try {
                try {
                    val i = istemci ?: TapoKlapClient(ip, email, sifre).also { it.girisYap(); istemci = it }
                    i.prizAc(acik)
                } catch (ilk: Exception) {
                    // oturum düşmüş olabilir, bir kez daha el sıkışıp dene
                    val yeni = TapoKlapClient(ip, email, sifre)
                    yeni.girisYap()
                    yeni.prizAc(acik)
                    istemci = yeni
                }
                sonDurum = acik
                sonuc(true, if (acik) "Priz açıldı" else "Priz kapandı")
            } catch (e: Exception) {
                istemci = null
                sonuc(false, "Hata: " + (e.message ?: e.toString()).replace("\n", " "))
            }
        }
    }
}
