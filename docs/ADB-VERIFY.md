# Model Studio · Tablet sürüm kontrolü

Proje kökünde Python 3.9+, Android SDK Platform Tools ve Build Tools gerekir. Araçlar ANDROID_HOME, ANDROID_SDK_ROOT veya PATH üzerinden bulunur. Yerel dağıtım dosyası Model-Studio-arm64.apk olmalıdır. Kit hiçbir şey kurmaz, cihazı yeniden başlatmaz, uygulamayı açmaz veya durdurmaz, izin değiştirmez ve günlükleri temizlemez. Kullanıcı hesabı veya model çağrısı gerekmez.

## Kullanım

```powershell
python scripts/verify_adb.py --observe 20
```

- Yalnızca yerel paket ve kurulu sürüm denetimi için `--observe 20` bölümünü çıkarın. Birden fazla hedef varsa `adb devices` ile doğru tableti belirleyip komuta `--serial HEDEF` ekleyin. ADB izni yoksa işlem durur.
- Gözlem için uygulamanın zaten çalışmadığı, çevrimdışı ve hesapsız bir test tableti kullanın. Açılış uygulamanın normal kayıtlarını değiştirebilir. Veri değişmesi istenmeyen cihazda gözlem yapmayın. Süreç zaten açıksa kit testi atlar. Zorla kapatmayın.
- Yalnızca ekrandaki istemden sonra simgeye dokunun. Belirtilen süre boyunca uygulamayı ön planda bırakın. Süre 10–120 saniye olabilir. Ana ekranın yanıt verdiğini ayrıca gözle değerlendirin.
- Yerel APK’nın adı, sürüm kodu, ARM64 hedefi ve kalıcı imza sertifikası proje ile karşılaştırılır. Kurulu tek base.apk dosyasının SHA-256 özeti yerelle aynıysa imzası da doğrulanır. Farklı özet tek başına farklı sertifika kanıtı değildir. Bölünmüş APK veya okunamayan dosya için olumlu sonuç verilmez.
- Soğuk açılış için başlangıçta süreç olmaması, gözlemde tek yeni süreç olayı, sonunda aynı PID ve ön planda MainActivity gerekir. Logcat olay tamponunun son 2.000 kaydında yalnız gözlem aralığındaki paket olayları değerlendirilir. Çökme, ANR veya süreç sonlanması hata sayılır. Kısıtlı veya dönen günlükler eksik olabilir. Bu kontrol tüm çalışma zamanı hatalarını dışlamaz.
- Çıkış kodu 0 istenen otomatik kontroller geçti, 1 uyumsuzluk veya hata, 2 eksik kanıt anlamına gelir. Elle kontroller otomatik sonucu etkilemez. Betik ham günlük, seri numarası veya sohbet içeriği kaydetmez. Sonucu saklamak için konsol özetini ayrı bir yerel test kaydına kopyalayın.

## Elle doğrulama formu

Her denemede yeni bir kopya doldurun. Tarih, cihaz modeli, Android sürümü, uygulama sürümü ve APK özetini ekleyin. Sonuçları GEÇTİ, HATA, BELİRSİZ veya YAPILMADI olarak işaretleyin. Beklenen davranış tek başına kanıt sayılmaz. Kullanıcı dosyalarına, hesaplara ve ücretli sağlayıcılara dokunmayın.

Aşağıdaki yazma gerektiren denemeler sadece ayrıca izin verilmiş, çevrimdışı ve gözden çıkarılabilir test ortamı içindir. Böyle bir ortam yoksa ilgili satırları YAPILMADI bırakın. Gerçek cihazı doldurmayın, mevcut kurulumu kaldırmayın ve uygulama verilerini temizlemeyin.

| Deneme | İşlem ve beklenen sonuç | Sonuç | Gözlem |
|---|---|---|---|
| Ana ekran | Açılıştan sonra menüyü açıp kapatın. Donma veya kapanma olmamalı. | YAPILMADI | — |
| Ekip | Ortak ekip seçicisini açın. Ana ajan, model ve efor alanlarını kontrol edin. Görev başlamadan çalışan alt ajan görünmemeli. | YAPILMADI | — |
| Ekipte devam | Yalnız izole yerel test sağlayıcısı varsa örnek görevde alt ajanı çalıştırıp kontrollü hata üretin. Kısmi yanıt korunmalı ve aynı sohbette yeni mesaj gönderilebilmeli. | YAPILMADI | — |
| Dosya | Örnek PDF, JPEG ve ZIP seçin. Adları ve önizlemeyi kontrol edin. Bir eki kaldırın. Seçiciden iptal edince diğerleri korunmalı. Mesaj göndermeyin. | YAPILMADI | — |
| Taslak | İki farklı proje ve sohbette farklı örnek metin ve ek bırakın. Doğal süreç kapanışı sonrası PID değişimini doğrulayın. Taslaklar karışmamalı. Bir test taslağını silin ve sonraki doğal açılışta geri gelmediğini kontrol edin. | YAPILMADI | — |
| Gönderilmiş taslak | Yalnız çevrimdışı test sağlayıcısında gönderin. Yeniden açıldığında gönderilen metin ve ekler düzenleyicide görünmemeli. | YAPILMADI | — |
| Kurulum | Ayarlarda Ubuntu ve CLI durumlarını ve sürümlerini okuyun. Kurulum veya güncelleme başlatmadan çalışan sürümü kaydedin. | YAPILMADI | — |
| Kurulum kesintisi | Ayrı deneme ortamında hazır yerel arşivle başarılı kurulumu ve kontrollü iptali ayrı ayrı sınayın. Önceki çalışan sürümün iptalden sonra hâlâ çalıştığını doğrulayın. Gerçek disk dolması yerine yerel InstallerTest kullanın. | YAPILMADI | — |

## Kitin kendi testi

`python -B scripts/test_verify_adb.py` yalnız sahte ADB çıktıları kullanır. Gerçek cihaz veya Android uygulama testi olarak raporlanmaz. Betik her çalışmada elle testleri yeniden YAPILMADI olarak başlatır.
