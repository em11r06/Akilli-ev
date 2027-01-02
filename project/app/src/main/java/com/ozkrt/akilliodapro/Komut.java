package com.ozkrt.akilliodapro;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Duyulan cümleyi komuta çevirir. Sonuç: "isik:0", "isik:1", "priz:0", "priz:1",
 * "renk:kirmizi", "parlak:40", "parlak:+", "parlak:-" ya da null.
 */
public class Komut {
    private static Set<String> k(String... s) { return new HashSet<String>(Arrays.asList(s)); }
    private static final Set<String> ISIK = k("ışık", "ışığı", "ışığın", "ışıkları", "ışıklar", "ışıkların", "ışı", "ışıg", "lamba", "lambayı", "ampul", "ampulü", "ısık", "isik", "ışığ");
    private static final Set<String> PRIZ = k("uzatma", "uzatmayı", "uzatmaya", "uzatman", "priz", "prizi", "pirizi", "piriz", "prizler", "prizleri");
    private static final Set<String> KAPAT = k("kapan", "kapat", "kapa", "kapansın", "kapatın", "kapatsana", "kapansana", "söndür", "sön");
    private static final Set<String> AC = k("aç", "açıl", "açılsın", "açsana", "açın", "yak", "yan", "yansın", "ac", "acil", "acıl");
    private static final Set<String> KIS = k("kıs", "kısın", "kıssana", "kısar", "azalt", "düşür", "karart");
    private static final Set<String> ARTIR = k("artır", "arttır", "yükselt", "parlat", "güçlendir");
    private static final Set<String> YAP = k("yap", "yapsana", "yapar", "olsun", "çevir", "döndür", "geç", "al");
    private static final Map<String, String> RENK = new HashMap<String, String>();
    private static final Map<String, Integer> SAYI = new HashMap<String, Integer>();
    static {
        String[][] r = {
            {"kirmizi", "kırmızı", "kırmızıya", "kızıl"}, {"mavi", "mavi", "maviye"}, {"yesil", "yeşil", "yeşile"},
            {"mor", "mor", "mora"}, {"turuncu", "turuncu", "turuncuya"}, {"pembe", "pembe", "pembeye"},
            {"beyaz", "beyaz", "beyaza"}, {"sari", "sarı", "sarıya"}, {"los", "loş", "kısık", "hafif"}
        };
        for (String[] x : r) for (int i = 1; i < x.length; i++) RENK.put(x[i], x[0]);
        String[] s = {"on", "yirmi", "otuz", "kırk", "elli", "altmış", "yetmiş", "seksen", "doksan", "yüz"};
        for (int i = 0; i < s.length; i++) SAYI.put(s[i], (i + 1) * 10);
        SAYI.put("beş", 5);
    }

    /** Aç/kapat cümle bitmeden uygulanabilir; renk ve parlaklık için cümlenin sonu beklenir. */
    public static boolean kesinMi(String komut) { return komut.startsWith("isik:") || komut.startsWith("priz:"); }

    public static String coz(String cumle, boolean basKelime) {
        if (cumle == null) return null;
        String s = cumle.toLowerCase(new Locale("tr", "TR")).replace("%", " yüzde ").replaceAll("[^a-zçğıöşü0-9 ]", " ").trim().replaceAll("\\s+", " ");
        s = (" " + s + " ").replace(" o da ", " oda ").replace(" odam ", " oda ").trim();
        String[] w = s.split(" ");
        int bas = 0;
        if (basKelime) {
            bas = -1;
            for (int i = 0; i < w.length; i++) if (w[i].equals("oda")) bas = i + 1;
            if (bas < 0) return null;
        }
        int hedef = -1, yon = -1, hedefYer = -1;
        boolean priz = false, isik = false, yap = false;
        for (int i = bas; i < w.length; i++) {
            if (ISIK.contains(w[i])) { hedef = 0; hedefYer = i; yon = -1; isik = true; }
            else if (PRIZ.contains(w[i])) { hedef = 1; hedefYer = i; yon = -1; priz = true; }
            else if (hedef >= 0 && yon < 0 && i - hedefYer <= 3) {
                if (KAPAT.contains(w[i])) yon = 0; else if (AC.contains(w[i])) yon = 1;
            }
            if (YAP.contains(w[i]) || AC.contains(w[i])) yap = true;
        }
        // "sarı ışık kapan" kapatmadır, "kırmızı ışık aç" renk değiştirmedir
        if (hedef >= 0 && yon == 0) return (hedef == 0 ? "isik:" : "priz:") + 0;
        if (!priz && w.length - bas <= 7) {
            String ek = renkYaDaParlaklik(w, bas, isik, isik || (basKelime && yap));
            if (ek != null) return ek;
        }
        if (hedef < 0 || yon < 0) return null;
        return (hedef == 0 ? "isik:" : "priz:") + yon;
    }

    private static String renkYaDaParlaklik(String[] w, int bas, boolean isik, boolean renkOlur) {
        String renk = null;
        for (int i = bas; i < w.length; i++) {
            String r = RENK.get(w[i]);
            if (r != null && !"los".equals(renk)) renk = r;      // "loş sarı" = loş
        }
        if (isik) {
            for (int i = bas; i < w.length - 1; i++) if (w[i].equals("yüzde")) {
                int y = sayi(w[i + 1]);
                if (y > 0 && y % 10 == 0 && y < 100 && i + 2 < w.length && sayi(w[i + 2]) == 5 && !Character.isDigit(w[i + 1].charAt(0))) y += 5;
                if (y >= 1 && y <= 100) return "parlak:" + y;
            }
            for (int i = bas; i < w.length; i++) {
                if (KIS.contains(w[i])) return "parlak:-";
                if (ARTIR.contains(w[i])) return "parlak:+";
            }
        }
        return renk != null && renkOlur ? "renk:" + renk : null;
    }

    private static int sayi(String s) {
        Integer k = SAYI.get(s);
        if (k != null) return k;
        String r = s.replaceAll("[^0-9].*$", "");
        return r.isEmpty() || r.length() > 3 ? -1 : Integer.parseInt(r);
    }
}
