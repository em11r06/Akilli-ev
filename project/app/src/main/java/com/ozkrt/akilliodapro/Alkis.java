package com.ozkrt.akilliodapro;

/** Kısa bir vuruşun el çırpma olup olmadığını sesin rengine ve sönüşüne bakarak bulan küçük sinir ağı. */
final class Alkis {
    static final int N = 256, BANT = 12, OZ = BANT * 4 + 4;
    private static final int[] SINIR = new int[BANT + 1];
    private static final float[] PENCERE = new float[N], COS = new float[N / 2], SIN = new float[N / 2];
    static {
        for (int i = 0; i <= BANT; i++) SINIR[i] = (int) Math.round(3 * Math.pow(126 / 3.0, i / (double) BANT));   // ~190 Hz - 7,9 kHz
        for (int i = 1; i <= BANT; i++) if (SINIR[i] <= SINIR[i - 1]) SINIR[i] = SINIR[i - 1] + 1;
        for (int i = 0; i < N; i++) PENCERE[i] = (float) (.5 - .5 * Math.cos(2 * Math.PI * i / (N - 1)));
        for (int i = 0; i < N / 2; i++) { COS[i] = (float) Math.cos(2 * Math.PI * i / N); SIN[i] = (float) -Math.sin(2 * Math.PI * i / N); }
    }

    /** halka: son sesler; son: toplam yazılan örnek; geri: vuruş karesinin başı kaç örnek geride. */
    static float[] oznitelik(short[] halka, long son, int geri) {
        int on = 800, len = on + geri;
        float[] x = new float[len];
        for (int i = 0; i < len; i++) { long k = son - len + i; x[i] = k < 0 ? 0 : halka[(int) (k % halka.length)] / 32768f; }
        int tepe = on; float t = 0;
        for (int i = on - 160; i < on + 480; i++) if (Math.abs(x[i]) > t) { t = Math.abs(x[i]); tepe = i; }
        float[] f = new float[OZ];
        int[] yer = {tepe - 64, tepe + 320, tepe + 960, on - 640};      // vuruş, 20 ms, 60 ms sonrası, öncesi
        double ana = 0;
        for (int w = 0; w < 4; w++) {
            double[] g = bantlar(x, Math.max(0, Math.min(len - N, yer[w])));
            if (w == 0) { for (double v : g) ana += v; ana += 1e-12; }
            for (int b = 0; b < BANT; b++) f[w * BANT + b] = (float) Math.max(-7, Math.log10(g[b] / ana + 1e-9));
        }
        double e = 0; int gecis = 0, doygun = 0;
        for (int i = tepe - 32; i < tepe + 224 && i < len; i++) { e += x[i] * x[i]; if (x[i] * x[i - 1] < 0) gecis++; if (Math.abs(x[i]) > .7f * t) doygun++; }
        f[OZ - 4] = (float) Math.log10(t * t / (e / 256 + 1e-12) + 1e-9);      // sivrilik
        f[OZ - 3] = gecis / 128f;
        f[OZ - 2] = doygun / 20f;
        double k1 = 0, k2 = 0; for (int i = tepe - 16; i < tepe + 48; i++) k1 += x[i] * x[i]; for (int i = tepe + 48; i < tepe + 240; i++) k2 += x[i] * x[i];
        f[OZ - 1] = (float) Math.log10((k2 + 1e-12) / (k1 + 1e-12));           // ilk milisaniyelerdeki sönüş
        return f;
    }

    private static double[] bantlar(float[] x, int bas) {
        float[] re = new float[N], im = new float[N];
        for (int i = 0; i < N; i++) re[Integer.reverse(i) >>> 24] = x[bas + i] * PENCERE[i];
        for (int b = 2; b <= N; b <<= 1) for (int i = 0; i < N; i += b) for (int j = 0, a = 0; j < b / 2; j++, a += N / b) {
            int p = i + j, q = p + b / 2;
            float r = re[q] * COS[a] - im[q] * SIN[a], m = re[q] * SIN[a] + im[q] * COS[a];
            re[q] = re[p] - r; im[q] = im[p] - m; re[p] += r; im[p] += m;
        }
        double[] g = new double[BANT];
        for (int b = 0; b < BANT; b++) for (int i = SINIR[b]; i < SINIR[b + 1]; i++) g[b] += re[i] * re[i] + im[i] * im[i];
        return g;
    }

    /** Kullanıcının öğrettiği alkışlar (her biri OZ sayı) ve onlardan çıkan ölçüler. */
    private static final class Ornek { double[] orta; double genis, puan, pay; }
    private volatile Ornek benim;

    /** Öğretilen örnekler arka arkaya dizilidir; null ya da bozuksa genel tanımaya dönülür. */
    boolean benimki(float[] o) {
        benim = null;
        if (o == null || o.length < 4 * OZ || o.length % OZ != 0) return false;
        int n = o.length / OZ;
        java.util.List<double[]> v = new java.util.ArrayList<>();
        for (int i = 0; i < n; i++) { double[] f = new double[OZ]; for (int j = 0; j < OZ; j++) f[j] = o[i * OZ + j]; v.add(f); }
        final double[] ilk = orta(v, -1);
        v.sort((x, y) -> Double.compare(uzaklik(x, ilk), uzaklik(y, ilk)));
        v = v.subList(0, Math.max(3, n * 3 / 4));                        // aykırı vuruşlar (kapı, tıkırtı) atılır
        Ornek b = new Ornek(); b.orta = orta(v, -1);
        double[] u = new double[v.size()], g = new double[v.size()];
        double top = 0;
        for (int i = 0; i < u.length; i++) { u[i] = uzaklik(v.get(i), orta(v, i)); g[i] = ag(v.get(i)); top += u[i] / u.length; b.puan += g[i] / u.length; }
        b.genis = Math.max(1, Math.min(GENIS, top / 1.1));                // alkışları değişkense o kadar hoşgörülü
        double az = 99; for (int i = 0; i < u.length; i++) az = Math.min(az, ham(b, u[i], g[i]));
        b.pay = Math.max(0, Math.min(PAY, .8 - az));                     // kendi öğrettiği alkışlar mutlaka geçmeli
        benim = b; return true;
    }
    static double GENIS = 2.5, PAY = 4, KAYMA = 1, ORTA_PUAN = 1;

    boolean kisisel() { return benim != null; }

    double olasilik(float[] f) {
        double p = AlkisAgi.hesapla(f);
        Ornek b = benim;
        if (b == null) return p;
        double[] d = new double[OZ]; for (int i = 0; i < OZ; i++) d[i] = f[i];
        // genel tanımanın kabul ettiği alkış öğretince de kabul edilir: öğretmek hiçbir zaman kötüleştirmez
        double l = Math.max(ham(b, uzaklik(d, b.orta), puan(p)) + b.pay, puan(p) + KAYMA);
        return 1 / (1 + Math.exp(-l));
    }

    private static double ham(Ornek b, double uzak, double g) { return .265 * (g - Math.min(0, b.puan - ORTA_PUAN)) - 1.48 * uzak / b.genis + 5.75; }
    private static double puan(double p) { p = Math.min(1 - 1e-4, Math.max(1e-4, p)); return Math.log(p / (1 - p)); }
    private static double ag(double[] d) { float[] f = new float[OZ]; for (int i = 0; i < OZ; i++) f[i] = (float) d[i]; return puan(AlkisAgi.hesapla(f)); }

    private static double uzaklik(double[] f, double[] b) {
        double t = 0;
        for (int i = 0; i < OZ; i++) { double z = (f[i] - b[i]) / AlkisAgi.YAYILIM[i]; t += Math.min(16, z * z); }
        return t / OZ;
    }
    private static double[] orta(java.util.List<double[]> v, int haric) {
        double[] o = new double[OZ]; int n = v.size() - (haric >= 0 ? 1 : 0);
        for (int k = 0; k < v.size(); k++) if (k != haric) for (int i = 0; i < OZ; i++) o[i] += v.get(k)[i] / n;
        return o;
    }
}
