package com.ozkrt.akilliodapro

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Işığı en son neyin, ne zaman değiştirdiği. Kendiliğinden açılıp kapanınca sebebi bulmak için. */
object Gecmis {
    private const val AD = "isikGecmis"

    @Synchronized fun ekle(c: Context, ne: String) {
        val p = PrizKontrol.ayarlar(c)
        val eski = oku(c)
        val y = JSONArray().put(JSONObject().put("t", System.currentTimeMillis()).put("ne", ne))
        for (i in 0 until minOf(eski.length(), 7)) y.put(eski.get(i))
        p.edit().putString(AD, y.toString()).apply()
    }

    fun oku(c: Context): JSONArray = try { JSONArray(PrizKontrol.ayarlar(c).getString(AD, "[]")) } catch (e: Exception) { JSONArray() }
}
