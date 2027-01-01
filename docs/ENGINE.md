# Model Studio motoru ve Android bağlantısı

Bu çalışma [Model Studio Mobile 8637968](https://github.com/senceryl/model-studio-mobile/tree/863796889ff63c582aa9a33898364d465ecd9e05) üzerine kuruludur. And-Code'un [RuntimeCapabilities](https://github.com/yuga-hashimoto/and-code/blob/86e960a17a5870dc01606141df710ee47aa67210/app/src/main/java/com/yugahashimoto/andcode/runtime/RuntimeCapabilities.kt) modeli uyarlanmıştır. MIT bildirimi THIRD_PARTY_NOTICES.md içindedir. AntiGem'in [mesaj kuyruğu](https://github.com/antigem/antigem/blob/1de089c28782b9ef540c21890d8149dd1f26fc0a/app/src/main/java/ai/antigem/data/agent/queue/MessageQueueManager.kt) ve [görev yönetimi](https://github.com/antigem/antigem/blob/1de089c28782b9ef540c21890d8149dd1f26fc0a/app/src/main/java/ai/antigem/data/teams/tasks/TaskEngine.kt) tasarım referansıdır. Kuyruk ve görev grafiği bağımsız uygulamalardır.

## Modüller

| Bileşen | Sorumluluk |
| --- | --- |
| android/engine | Android bağımlılığı olmayan Kotlin/JVM modülü. Sağlayıcı yetenekleri, görev grafiği, kuyruk, bağlam, tur kayıtları ve yeniden deneme kararları. |
| studio/ChatRuntime | Codex, Claude ve OpenCode için doğrudan API ve yerel CLI çalışma yolları. |
| studio/TeamModelRouter | Takım turu başında alınan model listesini ve efor tercihlerini kullanır. Açık model talebi önceliklidir. |
| studio/Coordinator | Onay, kota, bütçe, bağımlılık ve sonuç birleştirme. Her görev dalgasından önce cihaz bütçesini okur. |
| viewmodel/QueueController | Ana iş parçacığındaki kuyruk işlemlerini sıralı disk yazımları ve ekranla bağlar. |
| viewmodel/WorkspaceStore | Etkin ve arka plandaki projelerin sohbet, kuyruk ve ek durumlarını saklar. |
| viewmodel/TurnRegistry | Çalışan turun sahibini ve kimliğini izler. ACP kapanınca yalnızca o sağlayıcının turları sonlandırılır. |
| viewmodel/ConversationTranscript | Yanıt parçalarını ve token sayaçlarını günceller. Son kullanım bilgisi önceki tahmini düzeltir. |
| viewmodel/AcpToolPresenter, ProviderStreamPresenter | Araç ve sağlayıcı olaylarını sohbet durumuna uygular. |
| viewmodel/TerminalTabs, ShellController, runtime/ShellProcess | Sekme başına komut, iptal, zaman aşımı ve çıktı sınırını yönetir. Son 1.048.576 karakter tutulur. |
| viewmodel/GitController | Git işlemlerini gömülü Termux içinde çalıştırır. Komut çıktısını başladığı proje ve oturumla eşleştirir. |
| viewmodel/AttachmentReader, PreviewController | Eklerin okunmasını ve önizleme bağlantılarının yönetimini üstlenir. |
| studio/StudioContext | Ekip için seçili model, proje ve sağlayıcı kotalarını taşır. |
| viewmodel/IdeViewModel | Android servisleri, ACP oturumu, takım bağlantısı ve ekran durumunu koordine eder. |

## Sağlayıcı sınırları

Model Studio, Android tarafında `com.modelstudio.mobile` ad alanını kullanır. Debug uygulama kimliği `com.modelstudio.mobile.debug` olarak kaldı. Uygulama ömrü boyunca ortak bir çalışma kapsamı vardır. `TurnEngine` tur sahipliğini ve geç olayları denetler. `TurnRequest` bir gönderimin girişlerini taşır. `AcpTurns` ve `ProviderTurns` gönderimi ilgili protokole bağlar. Antigravity oturumunun açılması ve Google bağlantısı `AntigravityClient` içinde yönetilir. Diğer sağlayıcılar için ACP oturumu gerekmez.

Ana ajanı kullanıcı seçer. Alt görev aynı sağlayıcıda ayrı oturum kullanabilir. Model adı ve sürüm bilgisi sağlayıcı kataloğuyla karşılaştırılır. Eşleşme belirsiz olduğunda model seçimi gerekir. İzin, kota ve sağlayıcı desteği ayrıca geçerlidir.

## Kuyruk ve kurtarma

Android yedeklemesinin dışında kalan uygulama dizininde aşağıdaki kayıtlar tutulur. Dosyalar uygulama düzeyinde ek şifreleme kullanmaz.

- `conversations.db` sohbetleri, mesaj parçalarını, kullanım bilgisini, denemeleri ve bekleyen iletileri içerir. SQLite işlemi başarılı bir denemeyi kaydederken ilgili kuyruk kaydını da kapatır. Önceki `pending-prompts-v1.json` kuyruğu tek seferlik aktarım için okunur.
- `studio/workspaces.json` proje ve oturum seçimini saklar. Eski çalışma alanı dosyası geçiş sırasında korunur.
- `turn-history-v1.json` son 100 turun özetidir. Ajan Ofisi geçerli proje için son 12 kaydı gösterir. Ekip kayıtları ve sağlayıcı arşivleri ayrıca okunabilir.

`TurnPersistence` ilk yazımı bekler, akıştaki değişiklikleri yaklaşık bir saniye arayla kaydeder ve son yazım öncesi devam eden yazarı bekler. İlk yazım başarısızsa sağlayıcıya gönderim yapılmaz. Son yazım başarısızsa kuyruk ilerlemez. Süreç kesilirse son kayıttan sonraki parçalar kaybolabilir. Sonucu belirsiz görevleri tekrar göndermeden önce sağlayıcı geçmişini kontrol edin. Yerel dosya taşındıysa yeniden ekleyin.

Doğrudan API yolunda bağlantı kurulamaması veya DNS çözümleme hatası iki ek denemeye izin verir. Yanıt zaman aşımı, HTTP hatası ve iptal yeniden gönderilmez. CLI komutları otomatik tekrarlanmaz.

Depo kökünde `python3 scripts/test-conversation-sql.py` ile SQLite şemasını, parçalı yazımı ve geri alma senaryolarını sınayabilirsiniz. Android depolama ve süreç sonlandırma davranışlarını cihazda ayrıca doğrulayın.

## Derleme

JDK 17, Android SDK 36 ve Build Tools 36.0.0 kullanın. JVM ve uygulama testlerini aynı komutta çalıştırabilirsiniz.

```sh
cd android
bash gradlew :engine:test :app:testDebugUnitTest :app:assembleDebug
```

ARM64 yerel çalışma bileşenleri için [Model Studio v6.7.2 resmî sürümü](https://github.com/senceryl/model-studio-mobile/releases/tag/v6.7.2) ile depo kökünde aşağıdaki komutu çalıştırın. Betik hem APK'nın hem de dokuz girdinin SHA-256 değerlerini denetler. Farklı yerel dosyaların üzerine yazmaz. Sağlayıcı CLI'ları uygulama içinden kurulur.

```sh
python3 scripts/import-runtime.py /path/to/Model-Studio-v6.7.2-arm64.apk
```

## Cihazda doğrulama

1. İki proje açın. Birinde uzun bir görev sürerken iki mesaj sıraya alın. Diğer projede yanlış gönderim olmadığını denetleyin.
2. Görevi durdurun ve uygulamayı kapatıp açın. İletilerin inceleme beklediğini ve iptal edilen iletinin geri gelmediğini denetleyin.
3. Sağlayıcıyı değiştirin. Önceki sağlayıcının kuyruğunun yeni sağlayıcıyla çalışmadığını doğrulayın.
4. Ekip görevini güç tasarrufunda çalıştırın. Ajan Ofisi'nde tek yardımcı görevin çalıştığını, bağımlılıkların sırayla açıldığını ve kayıtların doğru projeye ait olduğunu denetleyin.
5. Farklı satırlara gelen iki dosya önerisini birleştirin. Kaydettikten sonra elle değişiklik yapıp geri alma işleminin kullanıcı düzenlemesini koruduğunu denetleyin.

## Bağımlılık ve eşzamanlılık kontrolleri

Depo kökünden `python3 scripts/check-architecture.py` çalıştırın. CI aynı denetimi yapar. Bu betik Kotlin kaynaklarındaki belirli bağımlılıkları tarar. Motorun Android bağımlılığı edinmesini, ekip mantığının ekran katmanına bağlanmasını ve ayrılan denetleyicilerin doğrudan IdeViewModel kullanmasını kontrol eder. Studio altındaki üç Compose ekranı kapsam dışındadır.

`android` dizininde `./gradlew :engine:test :app:testDebugUnitTest :app:assembleDebug` çalıştırın. WorkspaceRegressionTest, sahte sağlayıcı olayları ve yerel kabuk süreçleri kullanır. Cihazda ayrıca şu davranışları doğrulayın.

1. İki projede farklı sağlayıcılarla çalışırken ACP motorunu yeniden başlatın. Diğer sağlayıcının işi sürmeli.
2. Git komutu ve dosya içe aktarma sırasında sohbeti değiştirin. Yeni sohbette önceki oturuma ait çıktı veya ek görünmemeli.
3. İki terminal sekmesinde komut çalıştırıp birini kapatın. Diğer sekmenin komutu kendi çıktısıyla tamamlanmalı.

## Kalan kapsam

IdeViewModel hâlâ bazı proje, ayar ve servis işlemlerini yönetiyor. Sağlayıcı arşivlerinin tamamını içe aktarma, hesap başına ayrı kalıcı veri alanı, çok uzun sohbetleri sayfalama ve ayrıntılı olayları yeniden oynatma bu sürümde tamamlanmadı.
