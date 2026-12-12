<div align="center">

<img src="app/src/main/assets/logo.png" width="136" height="136" alt="Soomali Icon" />

# 🛡️ Soomali (v12.6 Sovereign)

> **الهام گرفته از پروژه زیرگذر (Inspired by the Zirgozar project)**

**کلاینت چندهسته‌ای، فوق‌سریع، کم‌مصرف و متن‌باز اندروید برای دسترسی به اینترنت آزاد با تفکیک هوشمند ترافیک ایران**

[![Platform](https://img.shields.io/badge/Platform-Android%2010%2B%20(API%2029--35)-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://github.com/mavikernel-crypto/zirgozar_mobile_android/releases)
[![Cores](https://img.shields.io/badge/Engines-5%20Cores%20%2B%20Psiphon%20%2B%20Tor-2563EB?style=for-the-badge)](https://github.com/mavikernel-crypto/zirgozar_mobile_android)
[![Build](https://img.shields.io/badge/GitHub%20Actions-Auto%20Signed%20Release-10B981?style=for-the-badge&logo=githubactions&logoColor=white)](https://github.com/mavikernel-crypto/zirgozar_mobile_android/actions)
[![Security](https://img.shields.io/badge/Security-R8%20%7C%20Biometric%20%7C%20DoH-8B5CF6?style=for-the-badge)](https://github.com/mavikernel-crypto/zirgozar_mobile_android)
[![Developer](https://img.shields.io/badge/Developer-maviamin-F59E0B?style=for-the-badge)](https://github.com/mavikernel-crypto/zirgozar_mobile_android)

</div>

---

## 🌟 معرفی پروژه

**Soomali (Soomali)** نسخه بومی، مهندسی‌شده و کاملاً مستقل اندروید با الهام از معماری **Zirgozar OpenWrt** است. این اپلیکیشن به‌جای تکیه بر یک پروتکل واحد، **۵ هسته قدرتمند شبکه‌ای** را همراه با باینری‌های **Psiphon** و **Tor (Lyrebird)** در یک رابط کاربری سینمایی، فوق‌سریع و بهینه‌شده برای مصرف ناچیز باتری و رم گرد هم آورده است.

---

## 🚀 معماری ۵ هسته‌ای + سایفون و تور

| هسته (Core) | پروتکل‌ها و قابلیت‌های کلیدی | کاربرد اصلی |
| :--- | :--- | :--- |
| **🛡️ Aether Core** | `MASQUE (HTTP/2 & HTTP/3)`، `WireGuard`، `Wg-over-MASQUE`، `MiM`، `Gool`، `ECH`، `Noize`، `Fragment` + **Psiphon Chain/Reverse/Only** و **Tor** | اتصال رایگان و پایدار با کلودفلر WARP + مخفی‌سازی کامل IP مبدا با خروجی آلمان/هلند/آمریکا (مناسب هوش مصنوعی) |
| **🔥 Patterniha (پترنیها)** | هسته اختصاصی Xray-Patterniha + دریافت و تست پینگ خودکار اکانت‌های رایگان ساعتی | دسترسی سریع و یک‌کلیکی به سرورهای رایگان آماده |
| **⚡ Xray-core** | `VLESS (Reality / Vision / XHTTP / WS / gRPC)`، `VMess`، `Trojan`، `Shadowsocks` + **توزیع بار (Load Balancing)** و **Fragment/Mux سراسری** | پایدارترین موتور برای کانفیگ‌های شخصی، اشتراک‌ها و تفکیک ترافیک ایران |
| **📦 sing-box** | `Hysteria2`، `TUIC`، `WireGuard` و شناسایی `AmneziaWG` | بالاترین سرعت در شبکه‌های دارای پکت‌لاس و اختلال UDP |
| **🌐 Mihomo (Clash Meta)** | پشتیبانی کامل از فایل‌های `YAML` کلش و Rule-Providerها | اجرای مستقیم پروفایل‌های حرفه‌ای Clash |

---

## ✨ قابلیت‌های کلیدی و متمایز (نسخه ۱۲.۵ Sovereign)

### 🤖 هوش مصنوعی و ابزارهای هوشمند
* **حالت ویژه هوش مصنوعی (AI Mode):** تنظیم یک‌کلیکی `Aether MASQUE H2 + Psiphon (DE)` به همراه مسیریابی اختصاصی برای **ChatGPT، Gemini، Claude، Grok، Perplexity، Copilot و AI Studio** جهت حذف خطاهای 403 و کپچا.
* **سنجش ۴تایی سلامت هوش مصنوعی (AI Unlock Checker):** تست موازی و ۳ ثانیه‌ای وضعیت باز بودن **ChatGPT، Gemini، Claude و YouTube** با نمایش تیک سبز/قرمز و پینگ دقیق.
* **دستیار هوشمند اپراتور (ISP Auto-Tuner):** تشخیص خودکار شبکه (Wi-Fi یا دیتای موبایل) و اعمال بهترین ترکیب ضد فیلتر.
* **تست سرعت واقعی (Speed Benchmark):** سنجش سرعت واقعی دانلود تونل (Mbps).

### 🧭 مدیریت ترافیک، اشتراک و شبکه
* **تفکیک هوشمند ترافیک ایران (Split-Routing + Split-DNS):** عبور مستقیم سایت‌ها و بانک‌های ایرانی (`geosite:ir` و `.ir`) و عبور امن سایت‌های خارجی از تونل، با پشتیبانی از **DoH / DoT** و DNSهای **شکن (Shecan)، ۴۰۳ و رادار گیم**.
* **تست‌کننده مسیر دامنه (GeoView):** بررسی آنی اینکه هر دامنه یا IP به `Direct`، `Proxy` یا `Block` هدایت می‌شود.
* **مانیتور زنده اتصالات (Live Connections Inspector):** مشاهده لحظه‌ای دامنه‌های در حال عبور با دکمه یک‌کلیکی تغییر مسیر به «مستقیم» یا «تونل».
* **اسپلیت تونلینگ برنامه‌ها (Per-App Split Tunneling):** انتخاب خودکار اپلیکیشن‌های ایرانی و بانکی برای دور زدن VPN.
* **مدیریت پیشرفته اشتراک‌ها:** فیلتر کلیدواژه‌ای (`Keep / Discard`)، غربال واقعی دو مرحله‌ای (`Real-Delay Sift`)، توزیع بار (`leastPing / leastLoad`) و سوئیچ خودکار در صورت قطعی (`Auto-Failover`).
* **اتصال زنجیره‌ای (Chain Proxy):** امکان اجرای سرور Xray روی Aether (یا برعکس) برای عبور از فیلترینگ شدید با IP ثابت.

### ⚡ تجربه کاربری، پایداری و ابزارهای سیستمی
* **توقف موقت و ادامه زیر ۱ ثانیه (Instant Pause / Resume):** آزاد کردن رابط VPN بدون خاموش کردن هسته Aether + Psiphon برای اتصال مجدد آنی.
* **پروکسی یک‌کلیکی تلگرام و حالت `Proxy-Only`:** اتصال مستقیم تلگرام به پروکسی محلی `127.0.0.1:10808` حتی بدون اشغال اسلات VPN گوشی.
* **اشتراک‌گذاری فیلترشکن روی هات‌اسپات (LAN Proxy):** اشتراک امن با نام کاربری و رمز عبور دلخواه برای لپ‌تاپ و کنسول.
* **آپدیت ۱۰۰٪ درون‌برنامه‌ای (In-App Updater):** دانلود مستقیم نسخه جدید با نوار پیشرفت زنده و نصب روی همان صفحه بدون خروج به مرورگر.
* **امکانات بومی اندروید:** ویجت صفحه اصلی، کاشی نوار اعلان (Quick Settings Tile)، میانبر آیکون (Long-Press Toggle)، شروع خودکار پس از ریستارت (`Start on Boot`)، بکاپ کامل JSON و اسکنر/سازنده کد QR.
* **رابط کاربری سینمایی (Bento Grid):** چیدمان دو ردیفه و منظم هسته‌ها، نمودار مصرف ۷ روزه و ۳ تم ظاهری (**Cinema Night**، **AMOLED Black** و **Emerald**).

---

## 🔋 مهندسی مصرف باتری، رم و کنترل حرارت (Eco Architecture)

Soomali به‌طور اختصاصی برای **خنک ماندن گوشی و کمترین مصرف باتری** در استفاده ۲۴ ساعته مهندسی شده است:
* **محدودسازی هسته‌های Go:** اجرای Xray، پترنیها، sing-box و Mihomo با `GOMAXPROCS=2`، `GOMEMLIMIT=32MiB` و `GOGC=25` برای جلوگیری از بیدار شدن هسته‌های پرحرارت پردازنده.
* **پروفایل کم‌مصرف Aether و tun2socks:** اجرای Aether با `--perf low`، نصف شدن استک `tun2socks` (`40960`) و پشتیبانی کامل از `UDP ASSOCIATE` بدون اسپم لاگ.
* **خواب هوشمند شبانه (Smart Sleep Timer):** اگر صفحه گوشی بیش از ۳۰ دقیقه خاموش باشد و دانلود فعالی در جریان نباشد، تونل به‌صورت خودکار وارد حالت `Pause` می‌شود و با روشن شدن صفحه در کمتر از ۱ ثانیه `Resume` می‌گردد.
* **پولینگ تطبیقی با وضعیت صفحه:** هنگام خاموش بودن صفحه، حلقه آمار از ۱ ثانیه به ۵ ثانیه کند شده و رندر ویجت و تست‌های Watchdog متوقف می‌شوند تا مودم 4G/5G وارد خواب عمیق (Deep Doze) شود.

---

## 🔒 امنیت و حریم خصوصی

* **مبهم‌سازی و بهینه‌سازی کد (R8 / ProGuard):** فعال در بیلد Release همراه با حذف منابع اضافی (`isShrinkResources = true`).
* **قفل بیومتریک (اثر انگشت / رمز گوشی):** محافظت از کانفیگ‌ها و اشتراک‌های شخصی هنگام ورود به برنامه.
* **سپر حریم خصوصی (`FLAG_SECURE`):** جلوگیری از اسکرین‌شات و مخفی‌سازی محتوای اپ در صفحه برنامه‌های اخیر.
* **ایزوله‌سازی کامل WebView و شبکه:** بارگذاری رابط کاربری از طریق `WebViewAssetLoader`، مسدودسازی کامل `allowFileAccess`، `allowBackup="false"` و `usesCleartextTraffic="false"`.
* **محافظت از نشت IPv6 و DNS:** مسیریابی کامل `::/0` و عبور امن `DoH` از داخل تونل.

---

## 📥 دانلود و نصب

1. به بخش **[Releases](https://github.com/mavikernel-crypto/zirgozar_mobile_android/releases)** همین مخزن بروید.
2. آخرین فایل APK منتشرشده (`Zirgozar-Mobile-Soomali-v12.6-Sovereign-APKs`) را دانلود و روی گوشی اندروید ۱۰ به بالا نصب کنید.
3. برای آپدیت‌های بعدی، کافی است از داخل خود برنامه وارد تب **هسته‌ها** شوید و روی **«بررسی نسخه جدید»** بزنید تا آپدیت به‌صورت خودکار داخل برنامه دانلود و نصب شود.

---

## 🛠️ راهنمای بیلد خودکار با امضای ثابت (GitHub Actions)

این پروژه با **GitHub Actions** به‌صورت خودکار جدیدترین نسخه تمام ۵ هسته (`Aether`، `Psiphon`، `Lyrebird`، `Xray`، `Patterniha`، `sing-box`، `Mihomo`) و فایل‌های `GeoIP / Geosite` را دانلود و APK نهایی را بیلد می‌کند.

برای حفظ امضای ثابت (جهت نصب آپدیت‌ها بدون نیاز به حذف نسخه قبلی)، ۴ کلید زیر را در مسیر `Settings → Secrets and variables → Actions` مخزن خود ثبت کنید:

| نام Secret | توضیحات |
| :--- | :--- |
| `KEYSTORE_BASE64` | خروجی Base64 فایل `release.jks` (قابل تولید با اسکریپت `generate-keystore.ps1`) |
| `KEYSTORE_PASSWORD` | رمز فایل Keystore |
| `KEY_ALIAS` | نام مستعار کلید (پیش‌فرض: `zirgozar`) |
| `KEY_PASSWORD` | رمز کلید خصوصی |

---

<div align="center">

ساخته و بهینه‌سازی‌شده با ❤️ توسط **maviamin**  
مخزن رسمی: [mavikernel-crypto/zirgozar_mobile_android](https://github.com/mavikernel-crypto/zirgozar_mobile_android)

</div>
