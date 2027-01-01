<p align="center">
  <img src="../assets/model-studio-logo.png" alt="Model Studio Logo" width="128" />
</p>

# Model Studio · Android ARM64

**7.0.0-dev.14** · [English](../README.md) · **Türkçe** · [简体中文](README.zh.md) · [Güncelleme Günlüğü](../CHANGELOG.md)

<p align="center">
  <img src="screenshots/hero-showcase.png" alt="Model Studio Android ARM64 Tanıtım Görseli" width="100%" />
</p>

## Uzun görevleri sürdürme

Sohbetin altındaki sayaç, ilk mesajdan önce de görünür. Uygulama üst sınırı 512.000 tokendir. Sağlayıcı daha küçük bir kapasite bildirdiğinde bu değer kullanılır. Sınıra yaklaşan yeni bir turdan önce veya `/compact` komutuyla model bir devam özeti hazırlar. Uzun geçmişlerde özetleme birden fazla model çağrısı gerektirebilir ve kotadan düşebilir.

**Ayarlar → Ortam** bölümünden Ubuntu motorunu seçebilirsiniz. Otomatik mod, root izni verildiyse Chroot dener. Hazırlık başarısız olursa PRoot kullanılır. CLI görevleri ayrı bir ön plan servisinde çalışır. Arayüz süreci yeniden açıldığında aynı sohbetten şifreli olay günlüğüne bağlanılır. Zorla durdurma veya cihazın yeniden başlatılması görevleri sonlandırabilir.

## Ekran Görüntüleri

<table>
  <tr>
    <td width="50%" align="center">
      <img src="screenshots/chat-split-browser.png" alt="Yapay Zekâ Sohbeti ve Yan Ekran Tarayıcı" /><br/>
      <sub><strong>Sohbet &amp; Yan Ekran Tarayıcı (<code>browser-ctl</code>)</strong><br/>Canlı araç çağrıları, tıklanabilir dosya kartları ve anlık yerel önizleme yan yana.</sub>
    </td>
    <td width="50%" align="center">
      <img src="screenshots/provider-effort-picker.png" alt="Birleşik Sağlayıcı ve Efor Seçici" /><br/>
      <sub><strong>Birleşik Sağlayıcı &amp; Efor Seçici</strong><br/>Codex, Claude, Antigravity, OpenCode ve Ortak Ekip arasında model bazlı efor seçimi.</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" align="center">
      <img src="screenshots/agent-office.png" alt="Canlı Ajan Ofisi" /><br/>
      <sub><strong>Canlı Ajan Ofisi</strong><br/>Yönetici ajan ve alt ajanların gerçek zamanlı görev durumlarını izleyin.</sub>
    </td>
    <td width="50%" align="center">
      <img src="screenshots/provider-connections.png" alt="Sağlayıcı Panoları ve İsteğe Bağlı CLI Kurucu" /><br/>
      <sub><strong>Sağlayıcı Panoları &amp; İsteğe Bağlı CLI Kurucu</strong><br/>Her sağlayıcıyı resmî kaynağından kurun, giriş yapın ve etkileşimli CLI açın.</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" align="center">
      <img src="screenshots/code-editor.png" alt="Proje Alanı ve Kod Düzenleyici" /><br/>
      <sub><strong>Çalışma Alanı, Dosyalar, Git &amp; Kod Düzenleyici</strong><br/>Çoklu proje sekmeleri, satır numaralı düzenleyici ve tek dokunuşla ajanla düzenleme.</sub>
    </td>
    <td width="50%" align="center">
      <img src="screenshots/device-control-hub.png" alt="Android Cihaz Kontrolü ve İzin Merkezi" /><br/>
      <sub><strong>İzinler, PC ADB &amp; Cihaz Kontrolü (<code>device-ctl</code>)</strong><br/>Root, Shizuku ve PC ADB merkezi; ekran görüntüsü, UI ağacı ve yetkili komutlar.</sub>
    </td>
  </tr>
</table>

## İlk kullanım

Uygulama ilk açılışta dar, dengeli ve geniş erişim seçeneklerini sunar. Geniş erişim önceden seçilidir. Seçiminizi onayladıktan sonra çalışma alanı açılır. Uygulama desteklenen cihaz dilini seçer. Diğer dillerde İngilizce açılır. İlk ekrandan veya Ayarlar bölümünden Türkçe, İngilizce, basitleştirilmiş Çince, Almanca ve İspanyolca arasında geçiş yapabilirsiniz. Dosya içerikleri, eski sohbetler ve sağlayıcı yanıtları özgün dilinde kalır.

**Yalnızca güvendiğiniz projeleri açın.** Geniş erişimde Antigravity düzenlemeleri ve araçları otomatik kabul edebilir, internete ve proje dışına erişebilir. Codex PRoot içinde tam erişimle, Claude izinleri atlayarak, OpenCode ise `build --auto` ile başlar. Yeni ekip odalarında otomatik görev devri açıktır. Yazma yetkisi olan ekip ajanları çakışmayan değişiklikleri proje içinde otomatik kaydeder. Bu işlem görev devri ayarından bağımsızdır. Çakışmaları sohbette inceleyebilir, son kaydı sohbetten veya görev panosundan geri alabilirsiniz. Ücretli API ve uzaktan erişim ayrıca etkinleştirilir. Güvenlik ayrıntıları için [SECURITY.md](../SECURITY.md) dosyasına bakın.

Önceden kaydedilen seçimler korunur. Mevcut kurulumlarda **Ayarlar → Çalışma modları → Erişim profili seç** seçeneğiyle bu ayarlara geçebilirsiniz. Sağlayıcı kısıtlamaları ve Android izinleri geçerlidir.

**PC ile ADB izni** isteğe bağlıdır. Güvendiğiniz PC’de Android Platform Tools ve cihazda USB hata ayıklama gerekir. İlk ekrandan komutları kopyalayın, hedef cihazı doğrulayın ve bilgisayarda çalıştırın. Uygulama güvenli ayarları değiştirme ve tanılama bilgilerini okuma izinlerini denetler. Ekran kontrolü (`device-ctl`) için ayrıca Root veya Shizuku gerekir.

**Model Studio** (`com.modelstudio.mobile`), harici masaüstü sunucusu veya ayrı bir Termux kurulumu gerektirmeden doğrudan **ARM64 Android** cihaz üzerinde çalışan çoklu sağlayıcılı mobil yapay zekâ kodlama IDE'sidir. **OpenAI Codex**, **Anthropic Claude**, **Google Antigravity**, **OpenCode** ve **Ortak Ekip** modlarını tek ortak arayüzde birleştirir.

## OpenCode, Efor Seçimi ve Sürüm Geçmişi

Üst çubuktaki hızlı sağlayıcı penceresinden, **Ajanlar → Limitler** ekranından veya **Ajanlar → Bağlantılar → OpenCode** bölümünden **OpenCode CLI** / **OpenCode API** geçişi yapabilir; Codex, Claude ve Antigravity ile birebir aynı genişletilebilir model kartlarından model ve efor seviyesini (`Otomatik`, `None`, `Minimal`, `Low`, `Medium`, `High`, `XHigh`, `Max`) seçip varsayılan ajan olarak kaydedebilirsiniz.

- `/opencode` aynı sohbette OpenCode’a geçer. `/opencode-cli` etkileşimli terminali açar.
- API bağlantısı OpenCode anahtarı ve desteklenen Chat Completions modellerinden birini gerektirir. Anahtar Android Keystore ile korunur. Ekipte API kullanımı ayrıca birim fiyatlar ve harcama izni gerektirir.
- Dar profilde `plan`, dengeli profilde `build`, geniş profilde `build --auto` kullanılır. Etkileşimli terminal kendi onaylarını yönetir.
- Ortak Ekip sekmesinde ana ajanı ve yardımcıları seçin. Örnek istek olarak `/teamwork OpenCode model=opencode/deepseek-v4.1-flash-free effort=high ile seçili dosyaları incele` yazabilirsiniz. Desteklenmeyen efor açıkça bildirilir.
- Kesilen görevden sonra aynı sohbette yeni mesaj gönderin veya ekip panosundan eksik adımları sürdürün.
- `/changelog` kurulu sürümü ve derleme numarasını otomatik gösterir. Uygulamayı güncelledikçe bu cihazda açılan sürümler listeye eklenir.

## Öne Çıkan Özellikler

- **Birleşik Çoklu Sağlayıcı IDE:** Üst çubuktan veya `/codex`, `/claude`, `/agy`, `/opencode`, `/team` komutlarıyla anında sağlayıcı değiştirme; zorunlu başlangıç girişi olmadan doğrudan açılış.
- **Birleşik Model & Efor Seçici:** Antigravity, Codex, Claude ve OpenCode için aynı genişletilebilir model kartı, model bazlı akıl yürütme eforları, canlı 5 saatlik/haftalık kota görünümü ve `Varsayılan Ajan Yap` desteği.
- **Ortak Ekip & Canlı Ajan Ofisi:** Bağlı ajanlar aynı proje bağlamı, görev devri, satır bazlı birleştirme/geri alma ve bütçe sınırı altında birlikte çalışır; hem ana ajan hem alt ajanlar aktif yetkileri kapsamında canlı araçları (`device-ctl`, `browser-ctl`, kabuk) kullanabilir. Normal bir sohbetten Ekip moduna geçildiğinde mevcut sohbet korunur ve yeni bir Ekip odası açılır.
- **Mesaj Saatleri & Yan Soru Paneli (`/btw`, Beta):** Kullanıcı ve ajan mesajlarında yerel gönderim saati (`HH:mm`) gösterilir; ana sohbeti bölmeden hızlı yan sorular sormak için izole `/btw` *(Beta)* penceresi bulunur.
- **Uygulama İçi Yan Ekran Tarayıcı (`browser-ctl`):** Sohbet yanında bölünmüş WebView önizlemesi; desteklenen yerel CLI ve ekip oturumları `browser-ctl` ile sayfayı açıp inceleyebilir.
- **Android Cihaz Kontrolü (`device-ctl`):** Root veya Shizuku yetkisi aktifken tüm yerel CLI ajanları (`Antigravity`, `Codex`, `Claude`, `OpenCode`) tekli sohbette ve Ortak Ekip içinde ekran görüntüsü, UI ağacı, dokunma/kaydırma ve yetkili kabuk komutları çalıştırabilir.
- **Sora Kod Düzenleyici, TextMate & LSP:** 12 çevrimdışı TextMate dil grameri, 4 tema (`studio-dark`, `studio-light`, `tokyo-night`, `dracula`), 12 sekmeye kadar çoklu sekme ve yakınlaştırma hafızası, şifreli çökme kurtarma, dosyalar arası LSP tanım atlaması ve tam Git akışı (`stage`/`unstage`/`discard`/`commit`/`push`/`pull`/`fetch`/`stash`/dal/geçmiş + ajan öncesi geri alma noktası).
- **Şifreli Veri Tabanı, Biyometrik Kapı & Gizlilik:** `conversations.db` Android Keystore AES-256-GCM ile satır düzeyinde şifrelenir; `device-ctl` ayrıcalıklı komutları isteğe bağlı biyometrik/cihaz kilidi onayı ve denetim günlüğüyle korunur; yan ekran tarayıcı parola ve oturum çerezlerini sızdırmaz.
- **Zamanlayıcı (`/schedule`, Beta) & Oturum Devri (Handoff):** Uygulama içi 5 alanlı Cron ve tek seferlik zamanlanmış görevler (`/schedule`, *Beta* — kullanıcı ve ajan tarafından sohbete bağlı otomasyon kurma desteğiyle), telefon ↔ PC/VPS arası SHA-256 bütünlük doğrulamalı oturum devri (`/handoff`) ve eklenti/kanca manifest doğrulaması.
- **Etkileşimli Yerel PTY, Kablosuz ADB & Çevrimdışı Araçlar:** 16 KB hizalı yerel PTY ve çevrimdışı `xterm.js` uyumlu çok sekmeli terminal, uygulama içi Kablosuz ADB eşleştirme, çevrimdışı KaTeX matematik görünümü, sesli okuma/dikte ve isteğe bağlı yerel çevrimdışı asistan.
- **İsteğe Bağlı CLI Kurucu (APK'da Kapalı İkili Yok):** **Antigravity**, **Codex**, **Claude Code** ve **OpenCode** CLI'ları doğrudan kendi resmî kaynaklarından SHA-512 doğrulamasıyla cihazda kurulur ve güncellenir. Açık kaynaklı Termux/Ubuntu/PRoot bildirimleri için [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md) dosyasına bakın.

## Çalışma Modları

**Ayarlar → Çalışma modları** bölümünde her sağlayıcının seçimini ayrı yapabilirsiniz. Hızlı ayarlar ve `/mode` aynı seçenekleri kullanır. Komut etkin sağlayıcıya uygulanır. API bağlantılarında yerel araç modu kapalıdır.

| Sağlayıcı | Seçenekler | Etkisi |
| --- | --- | --- |
| Antigravity | Otomatik, Standart, Düzenleme, Planlama | Oturumun desteklediği çalışma biçimini seçer. Otomatik kullanılamıyorsa mevcut mod korunur. |
| Codex | Salt okunur, Proje yazma, Tam erişim (PRoot) | Dosya ve kabuk erişiminin kapsamını belirler. Otomatik yetki yükseltme yapılmaz. |
| Claude | Standart, Düzenleme, Planlama, İzinleri atla | Claude CLI araç izinlerini belirler. İzinleri atlamak ayrı ve geniş yetkili bir seçimdir. |
| OpenCode | Otomatik, Düzenleme, Planlama | `build --auto`, `build` veya `plan` ajanı ile çalışma yetkisini belirler. |
| Ortak Ekip | Kapalı, Kontrollü, Onaylı, Otomatik | Projedeki alt görev dağıtımını yönetir. Ana ajan çalışmaya devam eder. |

## Ekler ve Sınırlar

- Mesaj başına en fazla 8 dosya ve 4 fotoğraf seçilebilir (fotoğrafların uzun kenarı en fazla 1536 piksele küçültülür).
- Ekipte paylaşılan metinlerin ve belge önizlemelerinin toplamı 64 KB, API sohbetinde 128 KB ile sınırlıdır.
- ZIP arşivleri dosya adları ve metin örnekleri; DOCX, XLSX, PPTX, ODT, ODS ve ODP kısmi metin önizlemesi paylaşır. PDF sayfaları ve fotoğraflar toplam dört görsel alanını paylaşır (ekip belleğinde en fazla 18 MB).

## Uyumluluk

- Android `minSdk 26` / `arm64-v8a` cihazlar tam yerel CLI ve terminal desteğine sahiptir.
- x86_64 ortamlarda yerel ARM64 ikilileri yerine OpenAI / Anthropic / OpenCode API bağlantıları kullanılabilir.

## Derleme

JDK 17, Android SDK 36, Build Tools 36.0.0 ve depodaki Gradle Wrapper gerekir. SDK yolunu `ANDROID_HOME` ile belirtin:

```sh
cd android
sh gradlew :app:testDebugUnitTest :app:assembleDebug
```

Windows PowerShell üzerinde:

```powershell
Set-Location android
java -classpath gradle/wrapper/gradle-wrapper.jar org.gradle.wrapper.GradleWrapperMain :app:testDebugUnitTest :app:assembleDebug
```

GitHub kaynak paketi üçüncü taraf çalışma ortamlarını içermez. Yerel CLI ve terminal için [çalışma zamanı dosyalarını](RUNTIMES.md) ayrıca hazırlayın. Ubuntu arşivi yoksa ona bağlı açma testi atlanır. Debug sürümü ayrı bir uygulama kimliğiyle kurulur.

İmzalı derleme için `AGY_KEYSTORE_FILE`, `AGY_KEYSTORE_PASS`, `AGY_KEY_ALIAS` ve `AGY_KEY_PASS` ortam değişkenlerini veya yerel `android/signing.properties` dosyasını kullanın. Anahtarı, parolaları, APK’yı veya cihaz günlüklerini depoya eklemeyin.

## Kaynak Paketi

Python 3.11 ile proje kökünde `python scripts/prepare-github.py` çalıştırın. Araç, seçili kaynakları ve belgeleri denetleyip `Model-Studio-source.zip` dosyasına yazar.

---

by Sencer Yalçıner
