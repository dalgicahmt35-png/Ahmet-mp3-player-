# Ahmet MP3 Player

Android için Kotlin + Jetpack Compose + AndroidX Media3 tabanlı müzik çalar.

## Özellikler
- Telefonda bulunan müzikleri MediaStore üzerinden listeleme.
- Şarkı ve sanatçı adına göre arama.
- Favori şarkıları kalıcı olarak saklama.
- Media3 ile arka planda oynatma ve medya oturumu.

## APK derlemesi
GitHub Actions, her push işleminde Android debug APK üretir. Derleme tamamlandığında **Actions → Android APK Build → Artifacts** bölümünden APK indirilebilir.

Not: Bu sürüm yerel müzik dosyalarını çalar. Lisanslı bir çevrimiçi müzik sağlayıcısı ve çevrimdışı önbellek entegrasyonu henüz eklenmemiştir.
