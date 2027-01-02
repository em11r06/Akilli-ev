package com.ozkrt.akilliodapro

import org.json.JSONObject

/** Komut gönderilebilen cihaz: evde doğrudan (YerelCihaz), dışarıda internetten (BulutCihaz). */
interface Hedef {
    fun bilgi(): JSONObject
    fun ayarla(p: JSONObject)
}

/** Yerel ağdaki cihaz. IP değişirse MAC adresinden yeniden bulunur. */
class YerelCihaz(
    private val email: String, private val sifre: String, ip: String, mac: String,
    private val kaydet: (ip: String, mac: String) -> Unit,
    private val bul: (mac: String) -> String? = { m -> CihazBul.ara().firstOrNull { it.mac.equals(m, true) }?.ip }
) : Hedef {
    var ip = ip; private set
    private var mac = mac
    private var istemci: TapoKlapClient? = null

    private fun baglan(): TapoKlapClient = TapoKlapClient(ip, email, sifre, 2500).also { it.girisYap() }

    private fun <T> ile(is_: (TapoKlapClient) -> T): T {
        istemci?.let { i -> try { return is_(i) } catch (e: Exception) { istemci = null } }   // oturum düşmüş olabilir
        val yeni = try { baglan() } catch (ilk: java.io.IOException) {
            val bulunan = if (mac.isEmpty()) null else bul(mac)
            if (bulunan == null || bulunan == ip) throw ilk
            ip = bulunan; kaydet(ip, mac)
            baglan()
        }
        val sonuc = is_(yeni)
        istemci = yeni
        EvAgi.evdeyim()
        return sonuc
    }

    @Synchronized override fun bilgi(): JSONObject = ile { it.bilgi() }.also {
        val m = it.optString("mac")
        if (m.isNotEmpty() && m != mac) { mac = m; kaydet(ip, mac) }
    }

    @Synchronized override fun ayarla(p: JSONObject) = ile { it.ayarla(JSONObject(p.toString())) }
}

/** TP-Link sunucusu üzerinden ulaşılan cihaz. */
class BulutCihaz(private val bulut: TapoBulut, private val cihaz: JSONObject) : Hedef {
    override fun bilgi() = bulut.bilgi(cihaz)
    override fun ayarla(p: JSONObject) = bulut.ayarla(cihaz, p)
}

/** Kullanıcıya olduğu gibi gösterilecek hata. */
class Uyari(mesaj: String) : Exception(mesaj)
