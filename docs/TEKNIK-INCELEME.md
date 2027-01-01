# Model Studio 7.0.0-dev.6 (56) teknik değişiklik raporu

30 Aralık 2026 · ARM64 · minSdk 26 · targetSdk 28

## Kapsam ve kanıt

Başlangıç değerlendirmesi AntiGem 21bb781, AndCode 97af64d ve Model Studio 7.0.0-dev.4 kaynaklarını karşılaştırdı. İlk ağırlıklı sonuçlar 87, 85,5 ve 78,5 idi. Bu sonuçlar yeni sürüme taşınmadı. Yeni bir karşılaştırmada aynı ölçütler ve ağırlıklar kullanılmalı. Yıldız, topluluk, tanıtım ve eski ekran görüntüleri kapsam dışı.

| Alan | Ağırlık | Uygulanan değişiklik | Sınanacak davranış |
| --- | ---: | --- | --- |
| Mimari ve bakım | %15 | Önizleme köprüsü, editör durumu, kurtarma, sözdizimi ve Git satır eşlemesi ayrı bileşenlere taşındı. | Eski WebView kapandığında yeni köprü korunuyor mu? |
| Ajanlar ve çalışma ortamları | %15 | Antigravity sınırlı profili terminal yalıtımı istiyor. Tarayıcı bağlantısının sahibi uygulama, WebView zayıf referansla tutuluyor. | Sağlayıcı bu seçeneği kabul ediyor mu? |
| Editör, Git, terminal | %15 | Sora 0.23.7, satır numaraları, geri al ve yinele, bul ve değiştir, taslak farkı, iki sütunlu Git, canlı komut çıktısı, stdin, EOF ve durdurma. | Uzun dosya, dışarıdan değişen dosya, Türkçe karakterler, son satır ve komut iptali. |
| Arayüz ve erişilebilirlik | %15 | Sabitlenmiş ve seçili oturumlar erişilebilirlik ağacına eklendi. Dar ekranda klavye, 600/680/1050 dp eşikleri ve dokunma alanları ele alındı. | Gerçek TalkBack gezinme sırası, klavye ve pencere yeniden boyutlandırması. |
| Ekip ve otomasyon | %10 | Kaydedilmemiş açık taslakları etkileyen ekip kaydı ve geri alma durduruluyor. Öneri ile taslak karşılaştırılabiliyor. | Otomatik kayıt, elle onay, iptal ve çakışma. |
| İzinler ve veri koruma | %10 | Ayrı anahtarla şifrelenen kurtarma kayıtları, sürüm kontrolü, atomik dosya değişimi, yazma öncesi tekrar okuma. | Uygulama yeniden açıldığında aynı dosya yolunda kurtarma ve başarısız kayıt. |
| Test ve CI | %15 | Motor ve uygulama birim testleri, Android test paketi, lint, mimari ve SQLite kontrolleri ile rapor arşivleme iş akışına eklendi. | Derleme, test çalıştırma ve CI sonuçları ayrı kaydedilmeli. |
| Android uyumu | %5 | Kullanıcı kararıyla hedef 28 korunuyor. Test için ayrı kimlik kullanılıyor. | ARM64 cihazda yerel çalışma ortamı ve izin akışları. |

## Uygulama ayrıntıları

- Editörün temel durumu diskten alınan başlangıç metni, güncel taslak ve yazılmakta olan kopyadan oluşur. Kayıt sırasında kullanıcı yazmaya devam edebilir. Sonradan gelen tuşlar yeni taslak olarak kalır. Dosya ağacını yenilemek açık dosyayı kapatmaz.
- Şifreli kayıt son girişten 350 ms sonra başlar. Bu süre içinde veya yazma tamamlanmadan süreç sonlandırılırsa son girişler kaybolabilir. Kurtarma aynı dosya yeniden açıldığında yapılır. Dosya başına 256 KiB sınırı vardır. Kısmi önizleme üzerine yazılamaz.
- Java için Sora dil modülü, Kotlin, Python, JavaScript, TypeScript ve diğer yaygın uzantılar için yerel sözcük renklendirmesi kullanılır. Kurulu dil sunucularıyla LSP üzerinden ek bilgi alınabilir.
- Git görünümü eldeki birleşik farkın tüm satırlarını tembel yükler. Yan yana gösterim aynı bloktaki silinen ve eklenen satırları sırayla eşler. Git komutunun çıktı sınırı sürer.
- Terminal sekmesinin canlı görünümü en fazla 32.768 karakter taşır. Geçmiş 400 girdi ve 1.048.576 karakterle sınırlıdır. Standart akışlar üzerinden çalışan komutlara satır gönderilebilir. Aynı sekmeden ayrıca tam ekran PTY açılabilir.
- Erişim profilinde sağlayıcıya gönderilen yalıtım isteği manuel terminali veya root ve Shizuku yetkilerini kısıtlamaz. Ana paketin dağıtım ve cihaz kontrol yolları korunmuştur.
- Test derlemesi için Gradle özelliği `-PreviewBuild=true`. Kimlikler `com.modelstudio.mobile.review` ve `com.modelstudio.mobile.review.test`. Üretim paketi, verileri ve dağıtılan APK değiştirilmez.

## Altı teknik alanda yapılan ek çalışmalar

### 1. Etkileşimli terminal

Ayarlar içindeki terminal sayfasında etkin sekmenin PTY düğmesi tam ekranı açar. Geri düğmesi görünümü kapatır ve süreci korur. Durdur düğmesi, sekmeyi kapatma ve motoru durdurma süreci sonlandırır. Android uygulamasının süreci öldürülürse kabuk oturumu da kapanır.

- `android/native_helpers/studio_pty.c` bir PTY açar, alt süreci oturum lideri yapar, denetleyici terminale bağlar ve kabuk sarmalayıcısını çalıştırır. Girdi ile boyut değişimi ayrı çerçeveler taşır.
- `PtySessions.kt` sekme başına süreç, kuyruk ve son 512 KiB çıktıyı tutar. Görünüm yeniden bağlanınca bu bölüm yeniden çizilir. Uzun süre kapalı kalan tam ekran uygulamalarda tüm önceki terminal durumu bire bir geri gelmeyebilir.
- `PtyPanel.kt` yerel xterm.js ve Fit eklentisini kullanır. WebView genel web gezintisine kapalıdır. Esc, Tab, Ctrl+C/D/Z, yön tuşları ve Enter dokunmatik olarak kullanılabilir. Gerçek cihazda IME, ekran boyutu değişikliği ve tam ekran araçlar henüz denenmedi.

### 2. Mimari

Önceki incelemedeki 4.804 satırlık IdeViewModel 4.131 satıra, 2.047 satırlık StudioRuntime 1.477 satıra indi. Ana sınıflar hâlâ büyük. Sağlayıcı komutları, yan sohbet, uzaktan geçmiş eşitleme, cihaz eylemleri, kitaplık işlemleri, proje dizini, konuşma ayrıştırma ve istem kuralları ayrı bileşenlere taşındı. Aynı anda gelen iki yenileme sonucundan eski olanın yeni durumu ezmesine karşı sıra denetimi var.

### 3. Dil sunucuları

Düzenleme araç çubuğunda LSP seçilir. Sunucu açık dosya ve proje için Termux içinde çalışır. Proje içeriği standart girdi ve çıktı üzerinden iletilir. Sunucunun kendi ağ erişimi ve proje yapılandırması ayrıca değerlendirilmelidir.

| Dosya | Sunucu | Kurulum |
| --- | --- | --- |
| JS, JSX, TS, TSX | typescript-language-server | Uygulamadaki kurulum seçeneği |
| Python | pyright-langserver | Uygulamadaki kurulum seçeneği |
| C, C++ | clangd | Termux clang-tools paketi |
| Go, Rust | gopls, rust-analyzer | Termux paketleri |
| Kotlin, Java | kotlin-language-server, jdtls | Termux PATH üzerinde hazır olmalı |

Tamamlama, sembol bilgisi, tanım ve sunucunun yayımladığı tanılar desteklenir. Aynı dosyadaki konuma gidilebilir. Farklı dosyadaki tanımın yolu gösterilir. Çok satırlı tamamlama düzenlemeleri, ek içe aktarmalar ve proje çapında yeniden adlandırma uygulanmaz. Paket bulunabilirliği, dil sunucusu sürümü ve açılış süresi cihaz ortamına bağlıdır.

### 4. Otomasyon

- `ProtocolCoverageTest.kt` içinde 13 JVM senaryosu bulunur. Unicode çerçeveleri, boyut sınırları, tamamlama aralıkları, ADB girişleri, ACP sayfalama, yükleme, işlem değişimi ve dallanma ele alınır.
- `PtyDeviceTest.kt` gerçek PTY, üç standart akış, terminal boyutlandırma, girdi, çıkış ve çevrimdışı kaynaklar için iki cihaz senaryosu ekler. `StudioInteractionTest.kt` üç arayüz senaryosu içerir.
- CI için ayrı x86_64 emülatör görevi tanımlandı. Bu görevde release devre dışıdır. Kullanıcının dağıtım mimarisi ARM64 olarak kalır. Emülatör yalnızca test ortamıdır. CI çalıştırılmadı.

### 5. Kablosuz ADB

Ayarlar içindeki Android izinleri sayfasından android-tools kurulabilir. Android'in kablosuz hata ayıklama ekranındaki eşleme portu ile altı haneli kod kullanılır. Bağlantı portu ayrıca girilir. Bu ikisi farklı olabilir. Başarıdan sonra son port hatırlanır. Kod, komut satırına veya tercihlere yazılmaz. ADB istemcisi kendi eşleme anahtarını saklar.

Bağlantı bu telefonun döngü adresiyle sınırlıdır. Kayıp bağlantıda bekleme süresi 2 saniyeden 60 saniyeye kadar artar. Yerel mDNS kaydı bulunursa değişen port denenir. Çalıştırılmış komutlar tekrar gönderilmez. Yetki sırası root, Shizuku, bağlı kablosuz ADB ve uygulama alanıdır. Bağlantıyı kesmek otomatik bağlantıyı temizler. Android'in sakladığı eşleme, geliştirici seçeneklerinden ayrıca kaldırılabilir.

### 6. Antigravity

Sohbet çekmecesi açıkken desteklenen ACP oturum listesi 30 saniyede bir yenilenir. Elle yenileme de vardır. Liste çalışma alanına göre filtrelenir. Sayfalama imleci tekrarlanırsa döngü durur. Aynı oturuma dönüş istekleri birleştirilir. Yüklenen geçmiş, canlı tur mesajlarından ayrı işlenir.

Sunucu destekliyorsa tam oturumdan aynı projeye dal açmak için session/fork kullanılır. Destek yoksa önceki bağlam taşıma akışı korunur. session/list veya session/load desteği olmayan sağlayıcılarda yerel kayıtların kapsamı belirleyicidir. Bu yol AntiGem'in özel Hub protokolünün tüm bulut işlevlerini uygulamaz.

Neon High incelemesi iki başlığa katkı verdi. ACP yetenek denetimi ve tekrarların ayrılması ilk incelemeden, PTY kapanış ve çıktı kuyruğu düzenlemeleri ikinci incelemeden geldi. Sonuçlar bağımsız ürün puanı değildir.

## Tek test turu için plan

Kullanıcı onayı bekleniyor. CI tetiklenmedi. Uygulama, motor ve cihaz testleri henüz çalıştırılmadı.

1. Tek turda mimari, depolama, sentetik ADB senaryoları, motor, uygulama birim testleri ve lint sonuçlarını kaydet.
2. Yetkilendirilen ARM64 cihazı ve iki inceleme paketinin önceden kurulu olmadığını kontrol et. Paket çakışması olursa mevcut uygulamanın üzerine yazma.
3. Yalnızca inceleme APK'larını kur. AndroidJUnitRunner ile Sora, geri gezinme, kısmi dosya, uyarlanabilir yerleşim ve PTY senaryolarını bir kez çalıştır. Sonuçları ve ilgili hata kayıtlarını sakla.
4. Yalnızca bu turda kurulan paketleri kaldır. Başarısız senaryoları otomatik tekrarlama. Doğrulanmamış özelliklere başarı puanı verme.

Bu plan gerçek hesaplarla ücretli sağlayıcı isteği, cihaz yetkisi değişikliği, sürüm yayını veya dışarıya yükleme içermez.

---

## 7.0.0-dev.7 (57) doğrulama ve kapanış kaydı

30 Aralık 2026 · ARM64, targetSdk 28

Cihaz/emülatör dışındaki tüm otomatik kontroller tek turda çevrimdışı (`--offline`) çalıştırıldı ve hatasız geçti:

| Kontrol | Sonuç | Kanıt |
| --- | --- | --- |
| `scripts/check-architecture.py` | Geçti | `0 !!`, `0 TODO/FIXME`, `0` ham `.jsonObject`/`.jsonPrimitive`/`.jsonArray`, `0` ham `.exitValue()`, sınırlar temiz |
| `scripts/check-i18n.py` | Geçti | `1.635` kaynak anahtarı `en.json` (`2.050`) ve `zh.json` (`2.050`) içinde eksiksiz doğrulandı |
| `scripts/test-conversation-sql.py` | Geçti | SQLite kurtarma, parçalı BLOB, geri alma, kuyruk tekilleştirme, kaskad, sayfalama ve dal kopyası |
| `scripts/test_verify_adb.py` | Geçti | `11/11` sentetik ADB doğrulama testi |
| `:detekt` (`1.23.8`) & `:spotlessCheck` (`7.0.2`) | Geçti | `0` bulgu (`TeamWorkspaces.kt:73` içindeki `finally` istisna yutma hatası giderildi) |
| `:engine:test` | Geçti | `25/25` saf JVM testi (Cron, eklenti manifesti ve SHA-256 oturum devri dahil) |
| `:app:testDebugUnitTest` | Geçti | `371/371` (9 canlı Robolectric Compose UI + gerçek SQLite AES-GCM + `Main.immediate` başlatma testi dahil) |
| `:app:testReleaseUnitTest` | Geçti | `362/362` (Robolectric gerçek SQLite AES-GCM + `Main.immediate` başlatma testi dahil) |
| `:app:lintDebug` & `:app:lintVitalRelease` | Geçti | `0` hata (`fragment-ktx:1.8.5` ve `MainActivity`/`StudioApp` `StateFlowValueCalledInComposition` hataları giderildi) |
| `:app:assembleDebugAndroidTest` | Geçti | `5` dosya, `20` `@Test` derlendi ve paketlendi (fiziksel cihaz/emülatör koşumu kullanıcı kapsamı dışında) |
| `:app:assembleRelease` (R8 + `shrinkResources`) | Geçti | `71.371.020` bayt (`68,06 MiB`), SHA-256 `6de637564472334c51ce40554d10711446662c0488a7a61eaba48c6f90c4dd7e`, kalıcı sertifika doğrulandı |
| 16 KB ELF hizalama (`llvm-readelf -l`) | Geçti | `libstudio_pty.so`, `libtermux_sh.so`, `libdevice_ctl.so`, `libxdg_open.so` tümü `Align = 0x4000` |

### Bağımsız Denetimde Yakalanıp Düzeltilen Ek Hatalar
1. `ConversationDatabase.read()` içindeki `json.encodeToString(old.toSortedMap())` ilk göçte `SerializationException` (`TreeMap`/`SortedMap`) fırlatıyordu → `json.encodeToString<Queues>(old.toSortedMap())` olarak düzeltildi ve Robolectric gerçek SQLite testiyle doğrulandı.
2. `TeamWorkspaces.kt:73` içinde `finally` bloğundaki temizlik ziyaretçisi `throw exc` ile asıl görev hatasını maskeliyordu → `runCatching` ile güvenli hale getirildi.
3. `WebPreviewPanel.kt` / `EmbeddedControlServer.kt` içinde `dumpDom()` parola alanı `.value` değerini sızdırıyor ve `eval` çerez/depolama erişimini engellemiyordu → `BrowserPrivacyGuard.kt` ile kapatıldı.
4. `MainActivity.kt` ve `StudioApp.kt` içindeki iki `StateFlowValueCalledInComposition` Lint hatası ve Türkçe yerel ayar (`tr-TR`) altında Robolectric Conscrypt JNI `wındows-x86_64` yükleme hatası giderildi.
5. `EditorTabBar` ve `OpenProjectTabsStrip` içindeki birleşik `mergeDescendants` dokunma çakışması ayrıştırılarak kapatma düğmelerinin erişilebilirlik ve UI testlerinde sorunsuz tıklanması sağlandı.
6. `IdeViewModel.kt` içinde `init { ... }` bloğu 37 özellik/`by lazy` tanımından önce yer aldığı için `Dispatchers.Main.immediate` altında `wireless.state.collect { checkPcAdb() }` henüz başlatılmamış `device` delegesine erişerek açılışta `NullPointerException` veriyordu → `init` bloğu sınıfın sonuna taşındı, `EmbeddedTermuxManager`/`PtySessions`/`StudioRuntime` `nativeLibraryDir` erişimleri null-güvenli yapıldı, `StudioStartupRobolectricTest` eklendi ve Huawei DBY-W09 üzerinde soğuk açılış (`1.366 ms`, `0` çökme) canlı doğrulandı.
