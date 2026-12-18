TradingView alternatifi: Borsa İstanbul için canlı veri, gelişmiş grafikler ve indikatör tarayıcı. BIST hisselerini takip edin, indikatörlerinizi çalıştırın, tek tıkla tüm piyasayı tarayın.

# YeşilEkran-yFinance — Android APK (bilgisayar gerektirmez)

Veri çekme kaynağı: yfinance (https://github.com/ranaroussi/yfinance)
Yahoo Finance verileri bu açık kaynak proje esas alınarak çekilmektedir.

**Sorumluluk Reddi:** Bu uygulama yalnızca kişisel kullanım ve eğitim amaçlıdır. Yahoo, kripto borsaları veya Borsa İstanbul ile bir ilişkisi ya da onayı yoktur. Veriler ilgili borsa ve veri sağlayıcılarına aittir; ticari kullanım için izin gerekebilir. Uygulama yatırım tavsiyesi vermez.

Uygulamanın tamamı APK'nın içinde çalışır: arayüz, Pine Script ortamı ve veri köprüsü. Veri köprüsü
(`yesilekran_server.py`, `data_bridge.py`) [Chaquopy](https://chaquo.com/chaquopy/) ile telefonda çalışır; Windows sürümüyle
aynı koddur. Hesap, giriş veya ek Python paketi gerekmez. Veri çekme kaynağı [yfinance](https://github.com/ranaroussi/yfinance) projesidir;
Yahoo Finance (BIST ~15 dk gecikmeli, dünya piyasaları), Binance, Coinbase, Bybit, OKX (kripto, gerçek zamanlı). Ayrıntı için Windows README'sine bakın.

<img width="2400" height="3240" alt="Android" src="https://github.com/user-attachments/assets/75a38c8c-ece2-4577-baf1-05cc7b0fe02f" />

## APK'yı derleme
1. Bu klasörün **içeriğini** GitHub'da yeni bir depoya yükleyin (`.github`, `android`, `scripts`, `source` kökte olmalı).
2. Depoda **Actions → APK Derle → Run workflow** (veya `main` dalına push).
3. Bitince (≈10 dk) çalışmanın sayfasında **Artifacts → YesilEkran-yFinance-apk** içinden `YesilEkran-yFinance.apk`'yı indirin ve telefona kurun.
4. Etiket (`v1.0` gibi) atarsanız APK ayrıca **Releases** sayfasına eklenir.

Derleme hata verirse Actions sayfasındaki günlüğü (log) paylaşın.

## Uygulamayı güncelleme
`source/` klasöründeki dosyalar sizin kaynak dosyalarınızdır (`YesilEkran-yFinance.html`, `yesilekran_server.py`,
`data_bridge.py`, `bist_symbols.json`, `world_markets.json`). Bunları değiştirip push etmeniz yeterlidir; `scripts/prepare.py`
derleme sırasında Android projesine yerleştirir.

## Aynı imzayla güncelleme (önemli)
Anahtar deposu tanımlamazsanız APK **debug** olarak derlenir ve imza her derlemede değişir; yeni APK eskisinin
üstüne kurulamaz. Kalıcı imza için bir kez:

```
keytool -genkeypair -v -keystore release.jks -alias yesilekran -keyalg RSA -keysize 2048 -validity 10000
base64 -w0 release.jks
```
Depo → Settings → Secrets and variables → Actions: `KEYSTORE_BASE64`, `KEY_ALIAS`, `KEYSTORE_PASSWORD`, `KEY_PASSWORD`.
`release.jks` dosyasını saklayın, depoya yüklemeyin.

## Notlar
- Dışa aktarılan dosyalar (.pine, tarama .txt, grafik PNG) Android paylaşım menüsünü açar.
- Geri tuşu uygulamayı kapatmaz, arka plana alır. Uygulama arka planda uzun süre kalırsa Android canlı akışı
  durdurabilir; uygulamaya dönünce bağlantı yeniden kurulur.
- `bist_symbols.json` ve `world_markets.json` (sembol/seçme listeleri) APK'ya paketlenir ve ilk açılışta uygulama klasörüne kopyalanır.

## Arka plan alarmları ve mobil veri

Uygulama arka plana geçince veri kaynağına açık tüm abonelikler (izleme listesi, grafik, son semboller) bırakılır; alarm yoksa arka planda veri çekilmez.
Arka plan alarmı için **kalıcı servis, sabit bildirim ve "kısıtlanmamış pil" izni yoktur**. Uygulama arka plana geçince Android'in `AlarmManager`'ı
belirli aralıklarla uygulamayı kısa süre uyandırır: veri kaynağına bağlanır, yalnızca alarm sembollerinin fiyatını okur, bağlantıyı kapatır ve
alarm koşulu oluşmuşsa bildirim gönderir. Kontroller arasında hiçbir şey çalışmaz. Alarm durumu `alarm_state.json` dosyasında saklanır;
cihaz yeniden başlayınca ya da uygulama güncellenince plan otomatik kurulur.
Ayarlar (dişli): **Arka plan alarmı** (aç/kapat) ve **Arka plan kontrol sıklığı** (1 dk / 5 dk varsayılan / 15 dk).
**Pil koruması:** şarjda değilken pil %15 veya altındaysa ya da Pil Tasarrufu açıksa aralık otomatik en az 15 dk olur.
**Sınır:** Android, pil optimizasyonundan muaf olmayan uygulamalarda ekran uzun süre kapalı/cihaz hareketsizken (Doze) ve nadir kullanılan
uygulamalarda alarmları geciktirebilir (dakikalar, bazen daha fazla). Fiyat alarmları bu yüzden "en kısa sürede" çalışır, saniyesinde değil.
