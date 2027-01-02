# Akıllı Oda Pro: teknik notlar

Kurulum ve kullanım için depo kökündeki README.md dosyasına bak.

## Teknik not (KLAP protokolü)
Bağlantı, Tapo'nun **yerel ağ KLAP protokolü** ile yapılıyor: email+şifreden
türetilen bir hash ile prizle doğrudan Wi-Fi üzerinden konuşuluyor, hiçbir şey
TP-Link bulutuna gitmiyor. Bu, 2022 sonrası firmware'li P110'ların hemen
hepsinde kullanılan protokol. Eğer "Tapo hesabı doğrulanamadı" hatası alırsan:
- Email/şifreyi kontrol et (Tapo app'teki hesapla birebir aynı olmalı).
- IP'yi kontrol et (DHCP ile değişmiş olabilir — router'da prize **statik IP**
  ayarlamanı öneririm, yoksa IP değiştikçe ayarı güncellemen gerekir).
Eğer cihazın çok eski firmware'liyse (KLAP öncesi "securePassthrough" protokolü),
bana söyle, o yola göre `TapoKlapClient.kt`'ye bir alternatif istemci eklerim.
