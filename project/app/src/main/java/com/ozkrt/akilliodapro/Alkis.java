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

    /** Kullanıcının öğrettiği kendi alkışı; yoksa null. Son sayı, ağın bu alkışlara verdiği ortalama puandır. */
    private volatile float[] benim;
    void benimki(float[] o) { benim = o != null && o.length == OZ + 1 ? o : null; }

    double olasilik(float[] f) {
        double p = AlkisAgi.hesapla(f);
        float[] b = benim;
        return b == null ? p : 1 / (1 + Math.exp(-(.265 * puan(p) - 1.48 * uzaklik(f, b) + 5.75)));
    }

    private static double puan(double p) { p = Math.min(1 - 1e-4, Math.max(1e-4, p)); return Math.log(p / (1 - p)); }

    private static double uzaklik(float[] f, float[] b) {
        double t = 0;
        for (int i = 0; i < OZ; i++) { double z = (f[i] - b[i]) / AlkisAgi.YAYILIM[i]; t += Math.min(16, z * z); }
        return t / OZ;
    }

    /** Öğretirken duyulan vuruşlardan örnek çıkarır; birbirine benzemiyorlarsa null. */
    static float[] ogren(java.util.List<float[]> v) {
        float[] o = ortalama(v);
        java.util.List<float[]> s = new java.util.ArrayList<>(v);
        final float[] ilk = o;
        s.sort((x, y) -> Double.compare(uzaklik(x, ilk), uzaklik(y, ilk)));
        s = s.subList(0, Math.max(1, v.size() - 2));                    // en aykırı ikisi atılır
        o = ortalama(s);
        double u = 0; for (float[] f : s) u += uzaklik(f, o) / s.size();
        return u > UYUM ? null : o;
    }
    static double UYUM = 2.5;

    private static float[] ortalama(java.util.List<float[]> v) {
        float[] o = new float[OZ + 1];
        for (float[] f : v) { for (int i = 0; i < OZ; i++) o[i] += f[i] / v.size(); o[OZ] += (float) puan(AlkisAgi.hesapla(f)) / v.size(); }
        return o;
    }
}
