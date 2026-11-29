# Seko Player

Kendi M3U8 / M3U bağlantılarınızı ekleyip oynatabileceğiniz Android oynatıcı (Kotlin, Jetpack Compose, Media3).

## APK alma

### Yol 1: Android Studio
1. Android Studio'yu açın: File > Open > bu klasör (SekoPlayer).
2. Gradle senkronizasyonu bitince: Build > Build APK(s).
3. APK: app/build/outputs/apk/debug/app-debug.apk

### Yol 2: Bilgisayara bir şey kurmadan (GitHub)
1. GitHub'da boş bir depo açın, bu klasörün içeriğini yükleyin.
2. Actions sekmesi > "Build APK" çalışır (birkaç dakika).
3. Bittiğinde çalıştırmanın altındaki "SekoPlayer-apk" dosyasını indirin, içinden APK çıkar.

Telefona kurarken "bilinmeyen kaynaklardan kuruluma izin ver" gerekir.

## Kullanım
- "+ M3U8 Ekle": tek yayın adresi ya da çok kanallı .m3u listesi girin (liste ise tüm kanallar eklenir).
- Kanala dokunun: oynatır. ⟳ ile yatay/dikey çevirin. ☆ favori, ✕ sil.
- Tarayıcıda bir .m3u8 linkine dokunup "Seko Player ile aç" da diyebilirsiniz.
- Desteklenen: HLS (.m3u8), DASH (.mpd), MP4/TS, RTSP.
