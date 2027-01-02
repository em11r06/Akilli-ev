package com.ozkrt.akilliodapro;

import android.content.Context;
import android.content.Intent;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.speech.RecognitionListener;
import android.speech.RecognitionSupport;
import android.speech.RecognitionSupportCallback;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

/** Mikrofonu tek elden yönetir: alkış + konuşma parçaları aynı kayıttan gelir. */
class Ses implements Dinleyici.Olay {
    interface Bildir { void olay(String tur, String veri); }

    private final Context c; private final Bildir b;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Dinleyici d = new Dinleyici(this);
    private volatile boolean alkis, ses, bas = true; private boolean calis;
    private Thread is; private volatile int nesil = 0;

    // 0: telefon içi, 1: telefonun varsayılan tanıyıcısı
    private final List<Integer> motorlar = new ArrayList<Integer>();
    private int motor = 0, bosSayi = 0; private boolean basardi = false;
    private SpeechRecognizer sr; private boolean mesgul, canli, komutVerildi; private int oturum = 0;
    private short[] bekleyen;

    Ses(Context c, Bildir b) { this.c = c; this.b = b; motorBul(); }

    private void motorBul() {
        if (Build.VERSION.SDK_INT < 33) return;
        if (SpeechRecognizer.isRecognitionAvailable(c)) motorlar.add(1);
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(c)) return;
        try {
            final SpeechRecognizer k = SpeechRecognizer.createOnDeviceSpeechRecognizer(c);
            k.checkRecognitionSupport(niyet(), new Executor() { public void execute(Runnable r) { h.post(r); } }, new RecognitionSupportCallback() {
                public void onSupportResult(RecognitionSupport s) {
                    if (varMi(s.getInstalledOnDeviceLanguages())) { motorlar.add(0, 0); motor = 0; }
                    else if (varMi(s.getSupportedOnDeviceLanguages())) { try { k.triggerModelDownload(niyet()); } catch (Exception e) { } }
                    birak(k); durumSes();
                }
                public void onError(int e) { birak(k); }
            });
        } catch (Exception e) { }
    }
    private static boolean varMi(List<String> l) { for (String s : l) if (s.toLowerCase().startsWith("tr")) return true; return false; }
    private static void birak(SpeechRecognizer k) { try { k.destroy(); } catch (Exception e) { } }

    private Intent niyet() {
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR");
        i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, c.getPackageName());
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5);
        return i;
    }

    void ayar(boolean alkis, boolean ses, boolean bas, int has) {
        boolean yeniSes = ses && !this.ses;
        this.alkis = alkis; this.ses = ses; this.bas = bas; d.hassasiyet(has);
        if (yeniSes) { bosSayi = 0; if (motorlar.isEmpty()) motorBul(); }
        if (calis) guncelle();
    }
    void benimAlkisim(float[] o) { d.benimAlkisim(o); }
    /** Öğretmeyi başlatır ya da bırakır; mikrofon açık değilse false. */
    boolean ogret(boolean basla) {
        if (basla && (!calis || !alkis || is == null)) return false;
        d.ogretmeye(basla); return true;
    }
    void basla() { calis = true; guncelle(); }
    void dur() { calis = false; mikKapat(); srKapat(); b.olay("konus", "0"); }

    private void guncelle() {
        if ((alkis || ses) && !canli) mikAc(); else if (!alkis && !ses) mikKapat();
        if (!canli) b.olay("dAlkis", alkis ? "Dinliyor. İki kez alkışla" : "Kapalı");
        durumSes();
    }
    private void durumSes() {
        if (!ses) { b.olay("dSes", "Kapalı"); return; }
        if (motorlar.isEmpty()) { b.olay("dSes", "Sürekli dinleme bu telefonda çalışmıyor, üstteki butonu kullan"); return; }
        b.olay("dSes", bas ? "Dinliyor. “Oda, ışık kapan” de" : "Dinliyor. “Işık kapan” de");
    }

    private void mikAc() {
        if (is != null) return;
        final int benim = ++nesil;
        is = new Thread(new Runnable() { public void run() { kaydet(benim); } }, "mikrofon");
        is.start();
    }
    private void mikKapat() {
        nesil++; Thread t = is; is = null;
        if (t != null) try { t.join(600); } catch (InterruptedException e) { }
    }
    private void kaydet(final int benim) {
        AudioRecord r = null;
        try {
            int min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            r = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min * 4, 16000));
            if (r.getState() != AudioRecord.STATE_INITIALIZED) throw new IllegalStateException("mikrofon açılamadı");
            d.sifirla(); r.startRecording();
            short[] buf = new short[320];
            while (nesil == benim) {
                int n = r.read(buf, 0, buf.length);
                if (n < 0) throw new IllegalStateException("mikrofon hatası " + n);
                d.besle(buf, n);
            }
        } catch (final Exception e) {
            h.post(new Runnable() { public void run() { if (nesil == benim) {
                is = null; b.olay("dAlkis", "Mikrofon meşgul, tekrar deneniyor");
                h.postDelayed(new Runnable() { public void run() { if (nesil == benim && calis && is == null) guncelle(); } }, 5000);
            } } });
        } finally { if (r != null) { try { r.stop(); } catch (Exception e) { } r.release(); } }
    }

    // --- Dinleyici olayları (mikrofon iş parçacığında) ---
    public void ciftAlkis() { if (alkis) gonder("alkis2", ""); }
    public void tekAlkis() { if (alkis) gonder("alkis1", ""); }
    public void ilkAlkis() { if (alkis) gonder("alkis0", ""); }
    public void vurus(double benzer, boolean sayildi) { if (alkis) gonder("vurus", Math.round(benzer * 100) + ":" + (sayildi ? 1 : 0)); }
    public void ogretim(int kac, boolean bitti, float[] ornek) {
        if (!bitti) { gonder("ogret", "" + kac); return; }
        StringBuilder s = new StringBuilder();
        for (float v : ornek) s.append(s.length() == 0 ? "" : ",").append(v);
        gonder("ornek", s.toString());
    }
    public void konusma(final short[] pcm) {
        if (!ses) return;
        h.post(new Runnable() { public void run() { if (!calis || !ses || canli) return; if (mesgul) bekleyen = pcm; else tani(pcm); } });
    }
    private void gonder(final String t, final String v) { h.post(new Runnable() { public void run() { if (calis) b.olay(t, v); } }); }

    // --- Konuşma tanıma (ana iş parçacığında) ---
    private void tani(final short[] pcm) {
        if (motorlar.isEmpty()) return;
        ParcelFileDescriptor[] boru;
        try { boru = ParcelFileDescriptor.createPipe(); } catch (Exception e) { return; }
        srKapat(); mesgul = true; komutVerildi = false;
        final int bu = ++oturum;
        Intent i = niyet();
        i.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, boru[0]);
        i.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1);
        i.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT);
        i.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16000);
        try {
            sr = motorlar.get(motor % motorlar.size()) == 0 ? SpeechRecognizer.createOnDeviceSpeechRecognizer(c) : SpeechRecognizer.createSpeechRecognizer(c);
            sr.setRecognitionListener(new Kulak(bu, bas, boru[0]));
            sr.startListening(i);
        } catch (Exception e) { kapat(boru[0]); kapat(boru[1]); bitti(bu, true, 0); return; }
        final ParcelFileDescriptor yaz = boru[1];
        new Thread(new Runnable() { public void run() {
            try {
                OutputStream o = new ParcelFileDescriptor.AutoCloseOutputStream(yaz);
                byte[] x = new byte[(pcm.length + 8000) * 2];     // sona yarım saniye sessizlik
                for (int k = 0; k < pcm.length; k++) { x[2 * k] = (byte) pcm[k]; x[2 * k + 1] = (byte) (pcm[k] >> 8); }
                for (int k = 0; k < x.length; k += 3200) o.write(x, k, Math.min(3200, x.length - k));
                o.close();
            } catch (Exception e) { kapat(yaz); }
        } }, "ses-gonder").start();
        h.postDelayed(new Runnable() { public void run() { if (oturum == bu && mesgul) bitti(bu, false, 0); } }, 9000);
    }
    private static void kapat(ParcelFileDescriptor p) { try { if (p != null) p.close(); } catch (Exception e) { } }

    /** Butonla tek seferlik dinleme: mikrofonu telefonun tanıyıcısına bırakır, "oda" demek gerekmez. */
    void konus() {
        if (canli) { srKapat(); canliBitti(); return; }
        if (!SpeechRecognizer.isRecognitionAvailable(c)) { b.olay("uyari", "Telefonda konuşma tanıma yok. Google uygulamasını güncelleyip tekrar dene."); return; }
        b.olay("uyari", ""); mikKapat(); srKapat(); canli = true; mesgul = true; komutVerildi = false; bekleyen = null;
        final int bu = ++oturum; b.olay("konus", "1");
        try {
            sr = SpeechRecognizer.createSpeechRecognizer(c);
            sr.setRecognitionListener(new Kulak(bu, false, null)); sr.startListening(niyet());
        } catch (Exception e) { bitti(bu, true, 0); return; }
        h.postDelayed(new Runnable() { public void run() { if (oturum == bu && mesgul) bitti(bu, false, 0); } }, 12000);
    }
    private void canliBitti() { canli = false; mesgul = false; b.olay("konus", "0"); if (calis) guncelle(); }

    private void srKapat() { oturum++; mesgul = false; if (sr != null) { SpeechRecognizer k = sr; sr = null; try { k.cancel(); } catch (Exception e) { } birak(k); } }

    private void bitti(int bu, boolean agir, int hata) {
        if (bu != oturum) return;
        boolean canliydi = canli; srKapat();
        if (canliydi) {
            if (hata != 0 && !komutVerildi) b.olay("uyari", aciklama(hata));
            canliBitti(); return;
        }
        if (agir && !motorlar.isEmpty()) { motorlar.remove(motor % motorlar.size()); motor = 0; bosSayi = 0; basardi = false; durumSes(); }
        else if (!basardi && ++bosSayi >= 6 && motorlar.size() > 1) { motor = (motor + 1) % motorlar.size(); bosSayi = 0; }
        else if (!basardi && bosSayi >= 10) { motorlar.clear(); bosSayi = 0; durumSes(); }
        if (bekleyen != null && calis && ses) { short[] p = bekleyen; bekleyen = null; tani(p); }
    }
    private static String aciklama(int e) {
        if (e == SpeechRecognizer.ERROR_NO_MATCH || e == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) return "Anlayamadım, tekrar basıp söyle.";
        if (e == SpeechRecognizer.ERROR_NETWORK || e == SpeechRecognizer.ERROR_NETWORK_TIMEOUT || e == SpeechRecognizer.ERROR_SERVER) return "Konuşma tanıma için internet gerekiyor.";
        if (e == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) return "Mikrofon izni yok. Telefonun ayarlarından ver.";
        return "Konuşma tanıma çalışmadı (kod " + e + ").";
    }

    private class Kulak implements RecognitionListener {
        final int bu; final boolean basSart; final ParcelFileDescriptor oku;
        Kulak(int bu, boolean basSart, ParcelFileDescriptor oku) { this.bu = bu; this.basSart = basSart; this.oku = oku; }
        private void bak(Bundle r, boolean son) {
            if (bu != oturum || r == null) return;
            ArrayList<String> l = r.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
            if (l == null || l.isEmpty() || l.get(0) == null || l.get(0).trim().isEmpty()) return;
            if (oku != null) { basardi = true; bosSayi = 0; }
            if (komutVerildi) return;
            String k = null;
            for (String s : l) { k = Komut.coz(s, basSart); if (k != null && !son && !Komut.kesinMi(k)) k = null; if (k != null) break; }
            if (son || k != null) b.olay("duyulan", l.get(0));
            if (k != null) { komutVerildi = true; b.olay("uyari", ""); b.olay("komut", k); }
            else if (son && canli) b.olay("uyari", "Komutu çıkaramadım. “Işık kapan”, “kırmızı ışık” ya da “uzatma aç” gibi söyle.");
        }
        public void onResults(Bundle r) { bak(r, true); kapat(oku); bitti(bu, false, 0); }
        public void onPartialResults(Bundle r) { bak(r, false); }
        public void onError(int e) {
            kapat(oku);
            boolean agir = e == SpeechRecognizer.ERROR_CLIENT || e == SpeechRecognizer.ERROR_AUDIO || e == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS
                || e == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED || e == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE;
            bitti(bu, agir && !basardi, e);
        }
        public void onReadyForSpeech(Bundle p) { } public void onBeginningOfSpeech() { } public void onRmsChanged(float v) { }
        public void onBufferReceived(byte[] x) { } public void onEndOfSpeech() { } public void onEvent(int t, Bundle p) { }
    }
}
