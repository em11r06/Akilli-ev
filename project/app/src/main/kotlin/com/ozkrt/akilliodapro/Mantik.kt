package com.ozkrt.akilliodapro

import kotlin.math.*

/** palm.js ve el.js içindeki karar mantığının birebir Kotlin karşılığı (Android'e bağlı değil). */
class Nokta(val x: Double, val y: Double, val z: Double = 0.0)

class Acik(val tamam: Boolean, val neden: String, val boy: Double, val x: Double, val y: Double)
class Yumruk(val tamam: Boolean, val neden: String, val kacTane: Int, val boy: Double, val x: Double, val y: Double)

/** Döndürülmüş kare bölge (piksel). */
class Kare(val cx: Double, val cy: Double, val d: Double, val r: Double)

object Mantik {
    private fun uz2(a: Nokta, b: Nokta) = hypot(a.x - b.x, a.y - b.y)

    private fun aci(a: Nokta, b: Nokta, c: Nokta): Double {
        val ux = a.x - b.x; val uy = a.y - b.y; val uz = a.z - b.z
        val vx = c.x - b.x; val vy = c.y - b.y; val vz = c.z - b.z
        val d = ux * vx + uy * vy + uz * vz
        val n = sqrt(ux * ux + uy * uy + uz * uz) * sqrt(vx * vx + vy * vy + vz * vz)
        return acos((d / (if (n == 0.0) 1.0 else n)).coerceIn(-1.0, 1.0)) * 57.2958
    }

    fun avuc(lm: List<Nokta>, oran: Double): Acik {
        val p = lm.map { Nokta(it.x * oran, it.y, it.z * oran) }
        val boy = uz2(p[0], p[9]).let { if (it == 0.0) 1e-6 else it }
        val parmak = intArrayOf(5, 9, 13, 17).map { i ->
            aci(p[i], p[i + 1], p[i + 2]) > 130 && aci(p[i], p[i + 1], p[i + 3]) > 130 &&
                uz2(p[i + 3], p[0]) > uz2(p[i + 1], p[0]) * 1.08
        }
        val yukari = p[12].y < p[9].y && p[9].y < p[0].y && abs(p[12].x - p[0].x) < (p[0].y - p[12].y) * 1.4
        val genis = uz2(p[5], p[17]) / boy
        val bas = uz2(p[4], p[9]) / boy
        val tamam = parmak.all { it } && yukari && genis > 0.36 && bas > 0.32
        val neden = when {
            tamam -> ""
            !yukari -> "parmakların yukarı baksın"
            !parmak.all { it } -> "dört parmağını da düz aç"
            bas <= 0.32 -> "başparmağını yana aç"
            else -> "elini kameraya düz çevir"
        }
        return Acik(tamam, neden, boy, (p[0].x + p[9].x) / 2 / oran, (p[0].y + p[9].y) / 2)
    }

    fun yumruk(lm: List<Nokta>, oran: Double): Yumruk {
        val p = lm.map { Nokta(it.x * oran, it.y, it.z * oran) }
        val boy = uz2(p[0], p[9]).let { if (it == 0.0) 1e-6 else it }
        val kacTane = listOf(5 to 8, 9 to 12, 13 to 16, 17 to 20).count { (mcp, uc) -> uz2(p[uc], p[0]) < uz2(p[mcp], p[0]) * 0.92 }
        val merkez = Nokta((p[0].x + p[9].x) / 2, (p[0].y + p[9].y) / 2)
        val sikilik = intArrayOf(8, 12, 16, 20).all { uz2(p[it], merkez) < boy * 0.85 }
        val tamam = kacTane >= 4 && sikilik
        val neden = if (tamam) "" else if (kacTane < 4) "parmakları daha sıkı kapat" else "eli biraz daha yumruk yap"
        return Yumruk(tamam, neden, kacTane, boy, merkez.x / oran, merkez.y)
    }

    /** Bir sonraki karede aynı eli avuç aramadan bulmak için bölge. */
    fun sonrakiKare(lm: List<Nokta>, vw: Int, vh: Int): Kare {
        fun px(i: Int) = lm[i].x * vw
        fun py(i: Int) = lm[i].y * vh
        val hx = (px(5) + px(13)) / 4 + px(9) / 2
        val hy = (py(5) + py(13)) / 4 + py(9) / 2
        val r = PI / 2 - atan2(-(hy - py(0)), hx - px(0))
        val c = cos(-r); val n = sin(-r)
        var x0 = 1e9; var x1 = -1e9; var y0 = 1e9; var y1 = -1e9
        for (i in intArrayOf(0, 1, 2, 3, 5, 6, 9, 10, 13, 14, 17, 18)) {
            val x = px(i) * c - py(i) * n
            val y = px(i) * n + py(i) * c
            x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y)
        }
        val w = x1 - x0; val h = y1 - y0
        val x = (x0 + x1) / 2; val y = (y0 + y1) / 2 - h * .1
        val cr = cos(r); val sr = sin(r)
        return Kare(x * cr - y * sr, x * sr + y * cr, max(w, h) * 2, r)
    }
}

/** 1 saniye sabit tutma + tekrar için eli indirme şartı. */
class Tutma(private val sure: Long = 1000) {
    var bas: Long? = null; private set
    var kilit = false; private set
    private var son = -1_000_000_000L
    private var yer = false
    private var yx = 0.0
    private var yy = 0.0
    private var kareler = 0

    fun sifirla() { bas = null; son = -1_000_000_000L; kilit = false; yer = false; kareler = 0 }

    /** El uygunsa (x, y, boy) verilir, değilse tamam=false. true dönerse tetiklenir. */
    fun kare(tamam: Boolean, x: Double, y: Double, boy: Double, t: Long): Boolean {
        if (tamam) {
            val kaydi = yer && hypot(x - yx, y - yy) > boy * 0.9
            son = t
            if (kilit) return false
            var b = bas
            if (b == null || kaydi) { b = t; bas = t; kareler = 0; yer = true; yx = x; yy = y }
            kareler++
            yx += (x - yx) * 0.15; yy += (y - yy) * 0.15
            if (t - b >= sure && kareler >= 3) { kilit = true; return true }
            return false
        }
        val ara = t - son
        if (kilit) {
            if (ara > 600) { kilit = false; bas = null; yer = false }
        } else if (ara > 450) { bas = null; yer = false }
        return false
    }
}
