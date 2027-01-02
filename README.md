# Akıllı Oda Pro

Tapo P110 prizi ve L530E ampulleri telefondan, el hareketi, alkış ve sesle yöneten Android uygulaması. Cihazlarla yerel ağdan (KLAP) konuşur.

**Kurulum:** [Son sürümü indir](https://github.com/em11r06/Akilli-ev/releases/latest/download/AkilliOdaPro.apk)

| Ne yaparsan | Ne olur |
|---|---|
| Açık avuç / yumruk (1 sn) | Priz açılır / kapanır |
| Çift alkış | Işık açılır ya da kapanır |
| "Oda, ışık kapan", "oda kırmızı ışık", "oda ışığı kıs", "oda ışık yüzde 30" | Işık |
| "Oda, priz aç" | Priz |

## Geliştirme
- Kaynak `project/` klasöründe. `main` dalına her gönderimde GitHub Actions derler ve yeni sürüm yayınlar; uygulama açılışta bunu görüp "Güncelle" gösterir.
- Güncellemede görünecek metin: `project/YENILIKLER.txt`.
- `project/imza.jks` değişirse telefonlardaki uygulama güncellenemez, silinip yeniden kurulması gerekir.
- `IsikKontrol.kt` ışık, `PrizKontrol.kt` priz, `SesYonetici.kt` alkış/ses, `ElServisi.kt` arka plan, `Guncelleme.kt` güncelleme, `CihazBul.kt` IP bulma.
