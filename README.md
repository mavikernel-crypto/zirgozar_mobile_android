<div align="center">

<img src="app/src/main/assets/logo.png" width="136" height="136" alt="Soomali Icon" />

# 🛡️ Soomali — زیرگذر موبایل (v15.0 Full 5-Protocol Live Scan)

> **الهام گرفته از پروژه زیرگذر (Inspired by the Zirgozar project)**

[![Platform](https://img.shields.io/badge/Platform-Android%2010%2B%20(API%2029--35)-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://github.com/mavikernel-crypto/zirgozar_mobile_android/releases)
[![Cores](https://img.shields.io/badge/Engines-5%20Cores%20%2B%20Psiphon%20%2B%20Tor-2563EB?style=for-the-badge)](https://github.com/mavikernel-crypto/zirgozar_mobile_android)
[![Build](https://img.shields.io/badge/GitHub%20Actions-Auto%20Signed%20Release-10B981?style=for-the-badge&logo=githubactions&logoColor=white)](https://github.com/mavikernel-crypto/zirgozar_mobile_android/actions)
[![Security](https://img.shields.io/badge/Security-R8%20%7C%20Biometric%20%7C%20DoH-8B5CF6?style=for-the-badge)](https://github.com/mavikernel-crypto/zirgozar_mobile_android)
[![Developer](https://img.shields.io/badge/Developer-maviamin-F59E0B?style=for-the-badge)](https://github.com/mavikernel-crypto/zirgozar_mobile_android)

</div>

---

**Soomali** یک کلاینت اندروید چند‌هسته‌ای، متن‌باز و ضدفیلتر با معماری **بقا در ۴ لایه** و الهام‌گرفته از پروژه [Zirgozar](https://github.com/dreamboxone/zirgozar) است. این برنامه ۵ هسته قدرتمند شبکه‌ای را به‌صورت یکپارچه کنار هم قرار می‌دهد تا در هر نوع اینترنت (همراه اول، ایرانسل، رایتل، شاتل، مخابرات و وای‌فای) با **یک کلیک** سریع‌ترین و پایدارترین مسیر اتصال به اینترنت آزاد را پیدا و متصل کند.

---

## ✨ قابلیت‌های کلیدی نسخه v15.0

### 1. پنج هسته یکپارچه در یک اپلیکیشن
| هسته | فایل باینری | نقش و پروتکل‌ها |
| :--- | :--- | :--- |
| **Aether Core (v2.5+)** | `libaether.so` | تونل آزاد کلودفلر WARP در ۵ پروتکل (`MASQUE H2/H3`، `WireGuard`، `WG روی MASQUE`، `Gool کلاسیک` و `MASQUE دوبل MIM`) به همراه **Psiphon** (`libpsiphon.so`) و **Tor / Lyrebird PT** (`liblyrebird.so`) |
| **Xray-core (v26+ Auto-Compat)** | `libxray.so` | موتور مرکزی مسیریابی، تفکیک هوشمند ترافیک ایران (Split-DNS و GeoIP/GeoSite)، و پشتیبانی کامل از `VLESS`، `VMess`، `Trojan`، `Shadowsocks`، `Reality` و `XHTTP` |
| **Xray Patterniha** | `libxray_patterniha.so` | هسته اختصاصی پترنیها با پشتیبانی از `FinalMask` و اکانت‌های رایگان |
| **sing-box** | `libsingbox.so` | پشتیبانی بومی از `Hysteria2`، `TUIC`، `AnyTLS`، `ShadowTLS` و کانفیگ‌های استاندارد `WireGuard (.conf / wireguard://)` |
| **Mihomo (Clash Meta)** | `libmihomo.so` | اجرای مستقیم کانفیگ‌های `YAML` کلش متا |

---

### 2. سه موتور هوشمند کشف و اتصال در صفحه اصلی (بدون تداخل)
هر سه دکمه به‌صورت مستقل با **صف کاری پویا (`ExecutorCompletionService`)**، **پروب موازی SOCKS5 با Remote-DNS** و **جداسازی کامل پورت‌ها (Zero-Collision)** کار می‌کنند:

1. **🆘 شکارچی خودکار اینترنت آزاد (`Auto-Rescue` + حالت SOS فوق‌سریع):**
   * تمام مسیرهای موجود (سرورهای پین‌شده، اشتراک‌های برتر، Cloudflare Worker XHTTP، لایه ۱ کلودفلر TCP/443، `WG روی MASQUE`، `WireGuard Aggressive`، `Psiphon` و `Tor`) را بدون قطع‌ووصلی مداوم VPN تست می‌کند.
   * با فعال کردن تیک **«⚡ حالت SOS فوق‌سریع»** به محض پیدا شدن اولین مسیر سالم متوقف شده و نتیجه را آماده اتصال نمایش می‌دهد.
2. **🛡️ تست جامع WARP و WireGuard (شکار خودکار بهترین‌ها):**
   * پیش‌فیلتر دو مرحله‌ای **TCP + TLS/SNI** روی استخر IPهای تمیز کلودفلر، تفکیک کامل استخر TCP (`162.159.198.x / 199.x`) و استخر UDP وایرگارد (`162.159.192.x / 195.x` با پورت‌های `894، 2408، 500، 1701، 4500، 987`) و توقف هوشمند (`Early-Exit`).
   * دارای تیک اختیاری **«🧅 شامل تست سایفون و تور روشن (Psiphon + Tor)»** برای یافتن مسیرهای IP غیرابر.
3. **🧠 تست عمیق تمام ۵ پروتکل در تمام حالات (سرعت بالا):**
   * **تورنمنت کامل و پرسرعت** با همزمانی تطبیقی تا **۵ اسلات همزمان** (متناسب با رم و تعداد هسته‌های CPU گوشی).
   * هر **۵ پروتکل اتر** (`MASQUE H2/H3`، `WireGuard`، `WG-over-MASQUE H2/H3`، `Gool کلاسیک` و `MIM H2`) را همراه با ترکیب‌های معتبر `Noize` (`firewall / gfw / balanced / aggressive / light`)، اثر انگشت TLS (`chrome / firefox / go`)، `Fragment`، چرخش `SNI`، تمام حالت‌های **Psiphon** (`chain / reverse / only` و `DE Direct / NL CDN`)، تمام حالت‌های **Tor** (`chain / reverse / only`) و اسکن زنده (`--scan turbo`) بررسی می‌کند.
   * روی هر کارت نتیجه، ۳ دکمه **`⚡ اتصال`**، **`➕ اشتراک`** و **`📋 کپی`** در دسترس است و تا زمانی که روی اتصال نزنید، تنظیمات فعلی شما دستکاری نمی‌شود.

---

### 3. مدیریت و ساخت خودکار اکانت رایگان WARP (WireGuard + MASQUE)
* در بخش **«🔑 اکانت رایگان WARP»** وضعیت دو فایل هویت `aether-wg.toml` و `aether-masque.toml` بدون نمایش کلیدهای خصوصی نمایش داده می‌شود.
* دکمه‌های **«🔑 ساخت / بررسی اکانت»** و **«🔄 تمدید اکانت وایرگارد»** ابتدا با `--fragment` مستقیم، سپس از داخل تونل فعال و در صورت فیلترینگ شدید با پل موقت **Psiphon / Tor** اکانت جدید را در پوشه موقت می‌سازند و با حفظ نسخه پشتیبان `.bak` به‌صورت اتمی جایگزین می‌کنند.
* امکان افزودن یک‌کلیکی وایرگارد به اشتراک‌ها (`➕ وایرگارد به اشتراک`) و استخراج/کپی فرمت استاندارد `.conf` (`📤 کپی .conf وایرگارد`).

---

### 4. پایداری، امنیت و ابزارهای تشخیصی
* **سازگاری خودکار با Xray 26+:** تشخیص خودکار نسخه هسته Xray؛ پشتیبانی همزمان از فرمت جدید تخت `settings.address/port` (نسخه ۲۶ به بالا) و فرمت کلاسیک `settings.servers` (نسخه‌های قدیمی‌تر).
* **به‌روزرسانی هسته‌ها با Remote-DNS (`CoreManager`):** عبور درخواست‌های GitHub API و دانلود باینری‌ها از تونل SOCKS5 با Remote-DNS (`ATYP=0x03`) برای رفع کامل خطای `Unable to resolve host`، همراه با بررسی **SHA256** و هدر **ELF**.
* **حالت تک‌هسته‌ای خالص (`Zero-Xray Pure`):** حذف Xray میانی در حالت Aether / sing-box / Mihomo برای صرفه‌جویی ~۲۵ مگابایت رم.
* **امنیت رابط کاربری (Anti-XSS):** کل رابط وب بدون حتی یک مورد `innerHTML` و با DOM خالص (`mkEl` و `replaceChildren`)، `allowBackup="false"` و `usesCleartextTraffic="false"` پیاده‌سازی شده است.
* **ابزارهای کامل شبکه:** تست نشت IP/DNS (`LeakChecker`)، بررسی باز بودن سرویس‌های هوش مصنوعی (`AiUnlockChecker` برای ChatGPT / Gemini / Claude)، سنجش کیفیت واقعی، تفکیک اپ‌ها (`Split Tunneling`)، قفل بیومتریک، بکاپ رمزگذاری‌شده AES و اشتراک‌گذاری هات‌اسپات با احراز هویت.

---

## 🛠️ راهنمای بیلد و انتشار خودکار در GitHub Actions

پروژه دارای پایپ‌لاین کاملاً خودکار **Auto Core-Watcher** در `.github/workflows/build-apk.yml` است که به‌صورت روزانه آخرین نسخه هر ۵ هسته + `libpsiphon.so` + `liblyrebird.so` + `hev-socks5-tunnel.aar` و قوانین `geoip/geosite` ایران را دریافت کرده، تست‌های واحد (`testReleaseUnitTest`) را اجرا می‌کند، APKهای `arm64-v8a`، `armeabi-v7a` و `universal` را می‌سازد و با `apksigner verify` امضای آن‌ها را تایید می‌کند.

### پیش‌نیاز امضای APK (GitHub Repository Secrets)
برای جلوگیری از خطای نصب اندروید (`App not installed as package appears to be invalid`)، از اسکریپت `generate-keystore.ps1` برای ساخت `release.jks` استفاده کرده و این ۴ مقدار را در **Settings → Secrets and variables → Actions** ثبت کنید:
* `KEYSTORE_BASE64` — محتوای Base64 فایل `release.jks`
* `KEYSTORE_PASSWORD` *(یا `ZIRGOZAR_STORE_PASS`)*
* `KEY_ALIAS` *(یا `ZIRGOZAR_KEY_ALIAS`)*
* `KEY_PASSWORD` *(یا `ZIRGOZAR_KEY_PASS`)*

---

## ⚡ راهنمای سریع استفاده روی هر اینترنت
1. در صفحه اصلی روی **«🔑 ساخت / بررسی اکانت»** بزنید تا هر دو هویت رایگان `WireGuard` و `MASQUE` آماده شوند.
2. با هر اینترنت جدید، یک‌بار **«🧠 تست عمیق تمام ۵ پروتکل در تمام حالات (سرعت بالا)»** را بزنید.
3. از لیست نتایج (مرتب‌شده از کمترین پینگ)، روی **`⚡ اتصال`** سریع‌ترین مسیر بزنید و ۲ تا ۳ کانفیگ برتر را با **`➕ اشتراک`** ذخیره کنید تا دفعات بعد بدون نیاز به اسکن متصل شوید.
4. اگر در شرایط اختلال شدید هیچ مسیر مستقیمی جواب نداد، از نتایج **Psiphon** یا **Tor** در همان لیست یا دکمه **«🆘 شکارچی خودکار»** استفاده کنید.

---

## 📄 مجوز و اعتبار
* طراحی، توسعه و بهینه‌سازی اندروید: **maviamin**
* الهام‌گرفته از پروژه متن‌باز **Zirgozar** و متکی بر هسته‌های متن‌باز `Aether`، `Xray-core`، `sing-box`، `Mihomo` و `hev-socks5-tunnel`.
