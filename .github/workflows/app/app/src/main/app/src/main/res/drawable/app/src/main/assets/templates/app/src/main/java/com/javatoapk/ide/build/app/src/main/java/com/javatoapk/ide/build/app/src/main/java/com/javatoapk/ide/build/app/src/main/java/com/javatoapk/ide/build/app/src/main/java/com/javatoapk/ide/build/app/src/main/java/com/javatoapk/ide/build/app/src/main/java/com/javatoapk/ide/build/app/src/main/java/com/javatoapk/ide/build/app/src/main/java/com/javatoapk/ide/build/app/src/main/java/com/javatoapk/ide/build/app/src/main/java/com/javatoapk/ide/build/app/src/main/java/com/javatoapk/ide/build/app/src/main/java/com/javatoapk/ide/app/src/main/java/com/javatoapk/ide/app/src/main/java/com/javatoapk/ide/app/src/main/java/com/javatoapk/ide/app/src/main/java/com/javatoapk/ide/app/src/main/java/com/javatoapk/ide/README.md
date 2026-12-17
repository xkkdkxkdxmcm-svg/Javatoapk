# JavaToAPK

Android telefonunda Java yazın, **internet olmadan** cihaz üzerinde derleyin, kurulabilir ve imzalı **APK** üretin.

## Nasıl çalışır?

```
.java  ──ECJ──▶  .class  ──D8──▶  classes.dex  ──┐
AndroidManifest.xml (düz) ──BinaryXml──▶ ikili manifest ──┼─▶ ZIP ─▶ apksig (v1/v2/v3) ─▶ kurulabilir .apk
assets/, libs/*.jar, src/main/resources ──────────┘
```

* **ECJ** (Eclipse derleyicisi): Java 8, 11, 17, 21, 25 dil düzeyleri. Standart kütüphane olarak yalnızca
  `android.jar` kullanılır; Android'de bulunmayan her API derleme hatası olarak yakalanır.
* **D8**: Java bayt kodunu Dalvik'e çevirir, lambda / record / try-with-resources gibi özellikleri indirger.
* **BinaryXml**: aapt2 olmadan manifest'i Android'in ikili XML biçimine çevirir.
* **apksig**: APK'yı cihazda üretilen RSA-2048 anahtarla imzalar (v2/v3). Anahtar uygulamanın özel klasöründe
  saklanır; aynı cihazdan çıkan APK'lar aynı imzayı taşır.
* `android.jar`, GitHub Actions derlemesi sırasında SDK'dan alınıp uygulamaya gömülür; ilk açılışta cihaza
  çıkarılır. Sonrasında internet gerekmez.

## GitHub Actions ile APK almak

1. Bu dosyaların hepsini depoya ekleyin (`main` dalına commit).
2. **Actions** sekmesi → son çalışma → **Artifacts** → `JavaToAPK-debug-apk` → indirip zip'ten çıkarın.
3. Telefona kurun (bilinmeyen kaynaklardan yüklemeye izin verin).

Gradle sarmalayıcı dosyaları (`gradlew`, `gradle-wrapper.jar`) depoda yoktur; workflow Gradle 8.13'ü kendisi kurar.
Bilgisayarınızda Android Studio ile açmak isterseniz proje klasöründe bir kez `gradle wrapper` çalıştırın.

İmza anahtarı (debug keystore) Actions önbelleğinde saklanır; önbellek silinirse yeni anahtar üretilir ve
telefonda eski sürümü kaldırıp yeniden kurmanız gerekir.

## Proje yapısı (uygulamada)

```
MyProject/
├── project.properties        # ad, paket, Java sürümü, minSdk, çalışma türü, izinler
├── src/main/java/...         # .java dosyaları (paket klasörleriyle)
├── src/main/resources/       # APK köküne kopyalanır
├── assets/                   # APK içinde assets/ olur
├── libs/*.jar                # harici kütüphaneler
└── AndroidManifest.xml       # (isteğe bağlı) yoksa otomatik üretilir
```

Çalışma türleri: **Activity** (`extends Activity` bulunursa) veya **Konsol** (`main` bulunursa; çıktı ve `System.in`
girişi için hazır bir ekran üretilir).

## Bilinen sınırlar

* `res/` XML kaynakları ve `R` sınıfı desteklenmez (aapt2 yok). Arayüzü Java koduyla kurun.
* Maven/Gradle bağımlılıkları indirilmez; JAR dosyalarını `libs/` klasörüne koyun.
* AWT, Swing, JavaFX, `java.net.http`, JMX vb. Android'de olmadığı için hata verir (uyumluluk denetimi bunları listeler).
* D8'in okuyabildiği en yüksek sınıf dosyası sürümü kütüphane sürümüne bağlıdır; Java 25 dil düzeyinde D8 hata verirse
  proje ayarlarından Java 21 veya 17'ye düşürün.
  
