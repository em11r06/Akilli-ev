package com.ozkrt.akilliodapro

/** Komutun evdeki Wi-Fi'dan mı, internetten mi gideceğine karar verir. */
object YolSec {
    fun <H, T> calistir(uzak: Boolean, bulutBagli: Boolean, yerel: () -> List<H>, bulut: () -> List<H>, yokMesaji: String, is_: (List<H>) -> T): T {
        if (EvAgi.disarida) {
            if (!uzak) throw Uyari("Evde değilsin. Dışarıdayken sadece ekrandaki butonlar çalışır")
            return is_(bulut())      // bağlı değilse ne yapılacağını söyler
        }
        val l = yerel()
        if (l.isEmpty()) { if (uzak && bulutBagli) return is_(bulut()) else throw Uyari(yokMesaji) }
        try { return is_(l) } catch (e: Exception) {
            if (!uzak || !bulutBagli) throw e
            try { return is_(bulut()) } catch (e2: Exception) { throw if (e2 is java.io.IOException) e else e2 }
        }
    }
}
