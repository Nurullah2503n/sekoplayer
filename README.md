# Seko Player v1.2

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
