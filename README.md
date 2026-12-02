# Turk IPTV Player v1.5

Kendi M3U8 / M3U bağlantılarınızı ekleyip oynatabileceğiniz Android oynatıcı (Kotlin, Jetpack Compose, Media3).

Yenilikler: grup filtreleri, kanal logoları, "Yenile" (kayıtlı liste adreslerini güncelleme),
Android TV / kumanda desteği, kartlı arayüz, son izlenen kanal, oynatıcıda önceki/sonraki kanal,
yayın hatasında otomatik yeniden deneme.

APK için GitHub Actions kullanın: dosyaları depoya yükleyin, Actions > Build APK > SekoPlayer-apk.

## Kumanda (Android TV)
- Kanal +/- , Yukarı/Aşağı ok, Sayfa +/-, Medya sonraki/önceki: kanal değiştirir
- Rakam tuşları: kanal numarası girin (örn. 1 2), 2 saniye sonra o kanala geçer
- Sol ok veya Menü: kanal listesi (OK ile seç, Geri ile kapat)
- OK: bilgi çubuğunu aç/kapat, Oynat/Duraklat tuşları çalışır, Geri: çıkış

## Katalog görünümü (v1.5)
- Solda menü: Tümü, Favoriler, Son izlenen, açılır/kapanır KATEGORİLER (ULUSAL, HABER, BELGESEL, SİNEMA, SPOR, ÇOCUK, MÜZİK, DİNİ, YEREL, DİĞER)
- Sağda kanal kataloğu: her kategori açılır/kapanır bölüm, kanallar logolu kartlar
- Kendi listenizi eklediğinizde otomatik eklenen varsayılan liste gizlenir
- Kanala uzun basın (TV'de OK'a uzun basın): favori / sil

## Ana ekran (v1.6)
Canlı TV, Filmler, Diziler, Favoriler, Listelerim ve Liste ekle kutuları; saat/tarih; "kaldığın yerden devam et".
Listelerim ekranında her liste ayrı yenilenir/silinir. Xtream kodu (sunucu, kullanıcı, şifre) ile giriş desteklenir;
Xtream listelerindeki /movie/ ve /series/ içerikleri Filmler ve Diziler bölümüne ayrılır.
