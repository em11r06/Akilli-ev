package com.ozkrt.akilliodapro;

/** Ham sesi (16 kHz, mono) dinler: çift alkışı bulur, konuşma parçalarını ayırır. Android'e bağlı değildir, bilgisayarda test edilir. */
public class Dinleyici {
    public interface Olay {
        void ciftAlkis();
        void tekAlkis();
        void ilkAlkis();
        void konusma(short[] pcm);
    }

    static final int HOP = 160;           // 10 ms
    static final int GECMIS = 128;        // 1,28 sn'lik enerji geçmişi
    private final Olay olay;
    private volatile int hassasiyet = 1;  // 0 düşük, 1 normal, 2 yüksek

    private final short[] kare = new short[HOP];
    private int dolu = 0;
    private long n = 0;                   // kare sayacı
    private double onceki = 0;
    private final double[] yuksek = new double[GECMIS];   // tiz bölge gücü (dB)
    private final double[] tam = new double[GECMIS];      // tüm ses gücü (dB)
    private double zeminY = -60, zeminT = -55;            // ortam gürültüsü (dB)

    // alkış durumu
    private long adayKare = -1; private double adayDb;
    private long alkis1 = -1, alkis2 = -1; private double db1;
    private long sonBozucu = -1000;

    // konuşma durumu
    private final short[] halka = new short[16000 * 7];
    private long yazilan = 0;
    private long konusmaBas = -1, sonSesli = -1; private int sesliSayi = 0;

    public Dinleyici(Olay o) { olay = o; for (int i = 0; i < GECMIS; i++) { yuksek[i] = -60; tam[i] = -55; } }

    public void hassasiyet(int h) { hassasiyet = Math.max(0, Math.min(2, h)); }

    public void sifirla() { adayKare = alkis1 = alkis2 = konusmaBas = -1; sesliSayi = 0; dolu = 0; }

    public void besle(short[] b, int len) {
        for (int i = 0; i < len; i++) {
            kare[dolu++] = b[i];
            if (dolu == HOP) { dolu = 0; isle(); }
        }
    }

    private double y(long k) { return yuksek[(int) (k % GECMIS)]; }
    private double t(long k) { return tam[(int) (k % GECMIS)]; }

    private void isle() {
        double eT = 0, eY = 0;
        for (int i = 0; i < HOP; i++) {
            double s = kare[i] / 32768.0;
            double f = (s - onceki) * 0.5; onceki = s;     // basit tiz süzgeci
            eT += s * s; eY += f * f;
            halka[(int) (yazilan++ % halka.length)] = kare[i];
        }
        double dT = 10 * Math.log10(eT / HOP + 1e-9), dY = 10 * Math.log10(eY / HOP + 1e-9);
        yuksek[(int) (n % GECMIS)] = dY; tam[(int) (n % GECMIS)] = dT;
        // zemin: hızlı iner, yavaş çıkar
        zeminY += dY < zeminY ? (dY - zeminY) * 0.10 : Math.min(0.03, (dY - zeminY) * 0.01);
        zeminT += dT < zeminT ? (dT - zeminT) * 0.10 : Math.min(0.03, (dT - zeminT) * 0.01);
        if (n > 20) { alkisBak(); konusmaBak(dT); }
        n++;
    }

    // Alkış adayları: "kesin" = çabuk sönen, geniş bantlı vuruş. Çiftin en az biri kesin olmalı, diğeri daha gevşek kabul edilir.
    private boolean kesin1;

    private void alkisBak() {
        double esik = hassasiyet == 0 ? -32 : hassasiyet == 1 ? -38 : -48;   // en düşük şiddet
        double ustu = hassasiyet == 0 ? 20 : hassasiyet == 1 ? 14 : 11;      // ortamın ne kadar üstünde
        double v = y(n);
        if (adayKare < 0) {
            double once = -200;
            for (long k = n - 7; k <= n - 3; k++) once = Math.max(once, y(k));
            boolean yeni = n - Math.max(alkis1, alkis2) > 14;
            if (yeni && v > esik && v > zeminY + ustu && v > once + 9) { adayKare = n; adayDb = v; }
        } else {
            if (v > adayDb && n - adayKare <= 3) adayDb = v;
            if (n - adayKare == 14) {
                double son = -200; for (long k = n - 3; k <= n; k++) son = Math.max(son, y(k));
                double tiz = adayDb - enBuyukT(adayKare, adayKare + 3);
                boolean kesin = son < adayDb - 9 && tiz > -15, gevsek = son < adayDb - 5 && tiz > -19;
                long k = adayKare; adayKare = -1;
                if (kesin || gevsek) vurus(k, adayDb, kesin); else { iptal(k); }
            }
        }
        // ikinciden sonra kısa sessizlik: üçüncü vuruş ya da gürültü gelmezse geçerli
        if (alkis2 >= 0 && adayKare < 0 && n - alkis2 > 42) {
            double son = -200; for (long k = alkis2 + 24; k <= n; k++) son = Math.max(son, y(k));
            boolean sessiz = son < db1 - 7;
            alkis1 = alkis2 = -1;
            if (sessiz) olay.ciftAlkis(); else sonBozucu = n;
        }
        if (alkis1 >= 0 && alkis2 < 0 && adayKare < 0 && n - alkis1 > ARA + 15) { boolean g = kesin1; alkis1 = -1; if (g) olay.tekAlkis(); }
    }
    static final int ARA = 110;   // iki alkış arası en çok 1,1 sn

    private double enBuyukT(long a, long b) { double m = -200; for (long k = a; k <= b; k++) m = Math.max(m, t(k)); return m; }
    private void iptal(long k) { alkis1 = alkis2 = -1; sonBozucu = k; }

    private void vurus(long k, double db, boolean kesin) {
        if (alkis2 >= 0) { iptal(k); return; }                      // 3. vuruş: alkış tufanı, klavye...
        if (alkis1 >= 0) {
            long ara = k - alkis1;
            double araDb = 0; int s = 0;
            for (long i = Math.max(alkis1 + 14, k - 100); i < k - 2; i++) { araDb += y(i); s++; }
            boolean uygun = ara >= 17 && ara <= ARA && Math.abs(db - db1) <= 16 && (s == 0 || araDb / s < Math.min(db, db1) - 7) && (kesin || kesin1);
            if (uygun) { alkis2 = k; return; }
            if (ara < 17) { iptal(k); return; }
            alkis1 = -1;                                            // bu vuruş yeni bir çiftin ilki olabilir
        }
        if (k - sonBozucu < 35) { sonBozucu = k; return; }
        double once = 0; int s = 0; for (long i = Math.max(0, k - 40); i <= k - 3; i++) { once += y(i); s++; }
        if (s > 0 && once / s > db - 10) { sonBozucu = k; return; }
        alkis1 = k; db1 = db; kesin1 = kesin; if (kesin) olay.ilkAlkis();
    }

    private void konusmaBak(double dT) {
        boolean sesli = dT > Math.max(-48, zeminT + 9);
        if (konusmaBas < 0) {
            sesliSayi = sesli ? sesliSayi + 1 : Math.max(0, sesliSayi - 1);
            if (sesliSayi >= 12) { konusmaBas = Math.max(0, n - 45); sonSesli = n; sesliSayi = 0; }
            return;
        }
        if (sesli) { sonSesli = n; sesliSayi++; }
        boolean bitti = n - sonSesli > 55, uzun = n - konusmaBas > 500;
        if (bitti || uzun) {
            int kareSay = (int) (n - konusmaBas);
            if (sesliSayi >= 18) {
                int len = Math.min(kareSay * HOP, halka.length - HOP);
                short[] o = new short[len];
                for (int i = 0; i < len; i++) o[i] = halka[(int) ((yazilan - len + i) % halka.length)];
                olay.konusma(o);
            }
            konusmaBas = -1; sesliSayi = 0;
        }
    }
}
