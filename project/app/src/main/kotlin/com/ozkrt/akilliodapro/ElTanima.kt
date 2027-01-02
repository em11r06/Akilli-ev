package com.ozkrt.akilliodapro

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.*

class El(val lm: List<Nokta>, val skor: Float)

/** el.js'in karşılığı: avuç bulma + 21 nokta, aynı modellerle. */
class ElTanima(context: Context) {
    private val N = 192
    private val M = 224
    private val avuc = yukle(context, "el/avuc.tflite")
    private val nokta = yukle(context, "el/nokta.tflite")

    private val bmN = Bitmap.createBitmap(N, N, Bitmap.Config.ARGB_8888)
    private val bmM = Bitmap.createBitmap(M, M, Bitmap.Config.ARGB_8888)
    private val cvN = Canvas(bmN)
    private val cvM = Canvas(bmM)
    private val boya = Paint(Paint.FILTER_BITMAP_FLAG)
    private val pxN = IntArray(N * N)
    private val pxM = IntArray(M * M)
    private val girisN = tampon(N * N * 3)
    private val girisM = tampon(M * M * 3)

    private val iKutu = cikis(avuc, "Identity")
    private val iPuan = cikis(avuc, "Identity_1")
    private val iLm = cikis(nokta, "Identity")
    private val iSkor = cikis(nokta, "Identity_1")

    private val capa: DoubleArray = run {
        val l = ArrayList<Double>(4032)
        for ((n, k) in listOf(24 to 2, 12 to 6))
            for (y in 0 until n) for (x in 0 until n) repeat(k) { l.add((x + .5) / n); l.add((y + .5) / n) }
        l.toDoubleArray()
    }

    var kazanc = 1f
    private var izlenen: Kare? = null

    fun kapat() { avuc.close(); nokta.close() }

    private fun yukle(c: Context, yol: String): Interpreter {
        val b = c.assets.open(yol).use { it.readBytes() }
        val bb = ByteBuffer.allocateDirect(b.size).order(ByteOrder.nativeOrder())
        bb.put(b); bb.rewind()
        return Interpreter(bb, Interpreter.Options().setNumThreads(2))
    }

    private fun cikis(i: Interpreter, ad: String): Int =
        (0 until i.outputTensorCount).firstOrNull { i.getOutputTensor(it).name() == ad }
            ?: throw IllegalStateException("model çıkışı bulunamadı: $ad")

    private fun tampon(n: Int): ByteBuffer = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder())

    private fun doldur(bm: Bitmap, n: Int, px: IntArray, buf: ByteBuffer) {
        bm.getPixels(px, 0, n, 0, 0, n, n)
        buf.rewind()
        val k = kazanc / 255f
        for (p in px) {
            buf.putFloat(min(1f, Color.red(p) * k))
            buf.putFloat(min(1f, Color.green(p) * k))
            buf.putFloat(min(1f, Color.blue(p) * k))
        }
        buf.rewind()
    }

    private fun calistir(m: Interpreter, giris: ByteBuffer): Map<Int, FloatBuffer> {
        val ham = HashMap<Int, Any>()
        val tamponlar = HashMap<Int, ByteBuffer>()
        for (i in 0 until m.outputTensorCount) {
            val b = tampon(m.getOutputTensor(i).numElements())
            tamponlar[i] = b
            ham[i] = b
        }
        m.runForMultipleInputsOutputs(arrayOf<Any>(giris), ham)
        return tamponlar.mapValues { (_, b) -> b.rewind(); b.asFloatBuffer() }
    }

    private class Aday(val p: Double, val x: Double, val y: Double, val w: Double, val h: Double,
                       val k0x: Double, val k0y: Double, val k2x: Double, val k2y: Double)

    private fun avucAra(v: Bitmap, b: DoubleArray): List<Kare> {
        val sx = b[0] * v.width; val sy = b[1] * v.height
        val sw = b[2] * v.width; val sh = b[2] * v.height
        val s = N / max(sw, sh); val ox = (N - sw * s) / 2; val oy = (N - sh * s) / 2
        cvN.drawColor(Color.BLACK)
        cvN.save()
        cvN.clipRect(ox.toFloat(), oy.toFloat(), (ox + sw * s).toFloat(), (oy + sh * s).toFloat())
        val m = Matrix()
        m.postTranslate(-sx.toFloat(), -sy.toFloat())
        m.postScale(s.toFloat(), s.toFloat())
        m.postTranslate(ox.toFloat(), oy.toFloat())
        cvN.drawBitmap(v, m, boya)
        cvN.restore()
        doldur(bmN, N, pxN, girisN)
        val o = calistir(avuc, girisN)
        val kutu = o.getValue(iKutu); val puan = o.getValue(iPuan)

        val l = ArrayList<Aday>()
        for (i in 0 until 2016) {
            val ham = puan.get(i).toDouble()
            if (ham < 0) continue
            val j = i * 18
            val ax = capa[2 * i] * N; val ay = capa[2 * i + 1] * N
            fun k(t: Int) = kutu.get(j + t).toDouble()
            l.add(Aday(1 / (1 + exp(-min(60.0, ham))), k(0) + ax, k(1) + ay, k(2), k(3), k(4) + ax, k(5) + ay, k(8) + ax, k(9) + ay))
        }
        l.sortByDescending { it.p }
        val sec = ArrayList<Aday>()
        for (a in l) if (sec.size < 2 && sec.all { hypot(a.x - it.x, a.y - it.y) > max(a.w, it.w) * .5 }) sec.add(a)

        fun px(x: Double) = (x - ox) / s + sx
        fun py(y: Double) = (y - oy) / s + sy
        return sec.map { a ->
            val d = max(a.w, a.h) / s
            val r = PI / 2 - atan2(-(py(a.k2y) - py(a.k0y)), px(a.k2x) - px(a.k0x))
            Kare(px(a.x) + d * .5 * sin(r), py(a.y) - d * .5 * cos(r), d * 2.6, r)
        }
    }

    private fun noktaBul(v: Bitmap, q: Kare): El? {
        val s = M / q.d
        cvM.drawColor(Color.BLACK)
        val m = Matrix()
        m.postTranslate(-q.cx.toFloat(), -q.cy.toFloat())
        m.postScale(s.toFloat(), s.toFloat())
        m.postRotate(Math.toDegrees(-q.r).toFloat())
        m.postTranslate(M / 2f, M / 2f)
        cvM.drawBitmap(v, m, boya)
        doldur(bmM, M, pxM, girisM)
        val o = calistir(nokta, girisM)
        val p = o.getValue(iLm)
        val skor = o.getValue(iSkor).get(0)
        if (!(skor > .5f)) return null
        val c = cos(q.r); val n = sin(q.r)
        val lm = (0 until 21).map { i ->
            val x = (p.get(3 * i) / M - .5) * q.d
            val y = (p.get(3 * i + 1) / M - .5) * q.d
            Nokta((q.cx + x * c - y * n) / v.width, (q.cy + x * n + y * c) / v.height, p.get(3 * i + 2) / M * q.d / v.width)
        }
        return El(lm, skor)
    }

    fun bul(v: Bitmap, bolge: DoubleArray): List<El> {
        izlenen?.let { q ->
            val e = noktaBul(v, q)
            if (e != null) {
                izlenen = if (e.skor > 0.7f) Mantik.sonrakiKare(e.lm, v.width, v.height) else null
                return listOf(e)
            }
            izlenen = null
        }
        val l = ArrayList<El>()
        for (q in avucAra(v, bolge)) {
            val e = noktaBul(v, q) ?: continue
            l.add(e)
            if (e.skor > 0.7f) { izlenen = Mantik.sonrakiKare(e.lm, v.width, v.height); break }
        }
        return l
    }
}
