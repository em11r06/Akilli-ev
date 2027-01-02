package com.ozkrt.akilliodapro;

/** Ham sesi (16 kHz, mono) dinler: çift alkışı bulur, konuşma parçalarını ayırır. Android'e bağlı değildir, bilgisayarda test edilir. */
public class Dinleyici {
    public interface Olay {
        void ciftAlkis();
        void tekAlkis();
        void ilkAlkis();
        void konusma(short[] pcm);
        /** Duyulan her belirgin vuruş: alkışa benzerliği (0-1) ve sayıldı mı. */
        default void vurus(double benzer, boolean alkis) {}
        /** Alkış öğretilirken: kaçıncı vuruş; bitince bütün örnekler. */
        default void ogretim(int kac, boolean bitti, float[] ornek) {}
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

    // Kısa ve keskin her vuruş adaydır; gerçekten el çırpma mı, sesin rengine bakan Alkis sınıfı karar verir.

    private void alkisBak() {
        int h = hassasiyet;
        double esik = h == 0 ? -40 : h == 1 ? -44 : -50;     // en düşük şiddet
        double ustu = h == 0 ? 16 : h == 1 ? 13 : 11;        // ortamın ne kadar üstünde
        double v = y(n);
        if (adayKare < 0) {
            double once = -200;
            for (long k = n - 7; k <= n - 3; k++) once = Math.max(once, y(k));
            if (n - sonAday > 14 && v > zeminY + 8 && v > once + 7) { adayKare = n; adayDb = v; }
        } else {
            if (v > adayDb && n - adayKare <= 3) adayDb = v;
            if (n - adayKare == BEKLE) {
                long k = adayKare; adayKare = -1; sonAday = k;
                boolean guclu = adayDb > esik && adayDb > zeminY + ustu;
                float[] f = guclu || izle != null ? Alkis.oznitelik(halka, yazilan, (int) ((n - k + 1) * HOP)) : null;
                if (izle != null && guclu) izle.aday(k, adayDb, f);
                if (ogrenilen != null) { if (guclu) ogret(k, adayDb, f); return; }
                vurus(k, adayDb, guclu ? alkis.olasilik(f) : 0);
            }
        }
        // ikinciden sonra kısa sessizlik: üçüncü vuruş ya da gürültü gelmezse geçerli
        if (alkis2 >= 0 && adayKare < 0 && n - alkis2 > 45) {
            double son = -200; for (long k = alkis2 + 24; k <= n; k++) son = Math.max(son, y(k));
            boolean sessiz = son < Math.min(db1, db2) - 7;
            alkis1 = alkis2 = -1;
            if (sessiz) olay.ciftAlkis();
        }
        if (alkis1 >= 0 && alkis2 < 0 && adayKare < 0 && n - alkis1 > ara() + 15) { alkis1 = -1; olay.tekAlkis(); }
    }
    static final int BEKLE = 15;
    static final int OGRETIM = 8;
    private final Alkis alkis = new Alkis();
    private volatile java.util.List<float[]> ogrenilen;
    private long sonOgrenilen;

    public void benimAlkisim(float[] o) { kisisel = alkis.benimki(o); }
    private volatile boolean kisisel;
    public void ogretmeye(boolean basla) { ogrenilen = basla ? new java.util.ArrayList<>() : null; alkis1 = alkis2 = -1; }

    private double sonOgrenilenDb;
    private void ogret(long k, double db, float[] f) {
        java.util.List<float[]> l = ogrenilen;
        if (l == null) return;
        // alkışın yankısını ya da elin sonraki tıkırtısını ayrı alkış sayma
        if (!l.isEmpty() && (k - sonOgrenilen < 18 || (k - sonOgrenilen < 40 && db < sonOgrenilenDb - 10))) return;
        sonOgrenilen = k; sonOgrenilenDb = db; l.add(f);
        boolean bitti = l.size() >= OGRETIM;
        float[] o = null;
        if (bitti) { ogrenilen = null; o = new float[l.size() * Alkis.OZ]; for (int i = 0; i < l.size(); i++) System.arraycopy(l.get(i), 0, o, i * Alkis.OZ, Alkis.OZ); }
        olay.ogretim(l.size(), bitti, o);
    }
    private long sonAday = -100; private double db2, p1;
    private final long[] vuruslar = new long[8]; private int vurusNo = 0;
    private final long[] alkislar = new long[4]; private int alkisNo = 0;
    private int ara() { return hassasiyet == 0 ? 80 : hassasiyet == 1 ? 95 : 110; }   // iki alkış arası en çok (10 ms)

    /** Testte her adayın özniteliklerini almak için. */
    interface Izle { void aday(long kare, double db, float[] f); }
    Izle izle;

    private double enBuyukY(long a, long b) { double m = -200; for (long k = Math.max(a, n - GECMIS + 1); k <= b; k++) m = Math.max(m, y(k)); return m; }

    private void vurus(long k, double db, double p) {
        double tek = (kisisel ? ESIK_K : ESIK)[hassasiyet], cift = (kisisel ? CIFT_K : CIFT)[hassasiyet];
        int once = 0;                                               // son 1,5 sn'deki başka vuruşlar: klavye, müzik, konuşma
        for (long x : vuruslar) if (x > 0 && k - x <= 150 && x != alkis1) once++;
        int alk = 0; for (long x : alkislar) if (x > 0 && k - x <= 200 && x != alkis1) alk++;
        if (p < tek) vuruslar[vurusNo++ % vuruslar.length] = k;     // önceki alkışlar yeni denemeyi engellemez
        else alkislar[alkisNo++ % alkislar.length] = k;
        if (p > 0) olay.vurus(p, p >= tek);
        if (alkis2 >= 0) { if (db > Math.min(db1, db2) - 12) alkis1 = alkis2 = -1; return; }   // 3. vuruş
        if (p < tek) { if (alkis1 >= 0 && db > db1 - 12) alkis1 = -1; return; }                  // alkış değil
        if (alkis1 >= 0) {
            long a = k - alkis1;
            double ortada = enBuyukY(alkis1 + 16, k - 3);
            boolean uygun = a >= 18 && a <= ara() && Math.abs(db - db1) <= 12 && (a < 20 || ortada < Math.max(db, db1) - 8) && (p + p1) / 2 > cift;
            if (uygun) { alkis2 = k; db2 = db; return; }
            alkis1 = -1;
            if (a < 18) return;
        }
        if (once > (hassasiyet == 2 ? 1 : 0) || alk > 2) return;        // ikiden çoksa ritim ya da alkış tufanıdır
        alkis1 = k; db1 = db; p1 = p; olay.ilkAlkis();
    }
    static double[] ESIK = {.25, .12, .05}, CIFT = {.4, .25, .12}, ESIK_K = {.6, .45, .3}, CIFT_K = {.75, .6, .4};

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
