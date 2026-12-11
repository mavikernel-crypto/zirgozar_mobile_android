<div align="center">

<img src="app/src/main/assets/logo.png" width="96" height="96" alt="Zirgozar Mobile Logo" />

# 🚀 زیرگذر موبایل — Zirgozar Mobile (v11.0 Apex)

**اپلیکیشن چندهسته‌ای، فوق‌سریع و متن‌باز اندروید برای دسترسی به اینترنت آزاد با تفکیک هوشمند ترافیک ایران**

[![Platform](https://img.shields.io/badge/Platform-Android%2010%2B%20(API%2029--34)-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://github.com/mavikernel-crypto/zirgozar_mobile_android)
[![Cores](https://img.shields.io/badge/Engines-5%20Cores%20(Aether%20%7C%20Xray%20%7C%20Patterniha%20%7C%20sing--box%20%7C%20Mihomo)-2563EB?style=for-the-badge)](https://github.com/mavikernel-crypto/zirgozar_mobile_android)
[![Build](https://img.shields.io/badge/GitHub%20Actions-Auto%20Release%20APK-10B981?style=for-the-badge&logo=githubactions&logoColor=white)](https://github.com/mavikernel-crypto/zirgozar_mobile_android/actions)
[![Developer](https://img.shields.io/badge/Developer-maviamin-F59E0B?style=for-the-badge)](https://github.com/mavikernel-crypto/zirgozar_mobile_android)

</div>

---

## 🌟 معرفی پروژه

**زیرگذر موبایل (Zirgozar Mobile)** نسخه بومی و مهندسی‌شده پروژه محبوب زیرگذر برای گوشی‌های اندروید است که توسط **`maviamin`** طراحی، توسعه و بهینه‌سازی شده است. این اپلیکیشن بدون نیاز به سرور شخصی (از طریق هسته آزاد **Aether WARP** و اکانت‌های رایگان ساعتی **Patterniha**) و همچنین با پشتیبانی کامل از سرورهای اختصاصی (**VLESS، VMess، Trojan، Shadowsocks، Hysteria2، TUIC، WireGuard `.conf` و Clash YAML**)، تجربه‌ای پایدار، سریع و بدون افت سرعت در سایت‌های ایرانی ارائه می‌دهد.

---

## 🔥 ویژگی‌های کلیدی (نسخه ۱۱.۰ Apex)

| بخش | امکانات پیاده‌سازی‌شده |
| :--- | :--- |
| **۵ هسته کامل در یک برنامه** | **Aether Core** (MASQUE H2/H3، WG، WG-over-MASQUE، Gool، MIM) • **Xray-core** • **Xray Patterniha** (پشتیبانی کامل از `FinalMask`، `cipherSuites` و `ECH`) • **sing-box** (`Hysteria2`، `TUIC`، `WireGuard .conf`) • **Mihomo** (Clash Meta YAML) |
| **تفکیک هوشمند ترافیک ایران** | موتور مرکزی Xray با پایگاه داده **Chocolate4U** (`GeoIP` / `Geosite`) + **Split-DNS واقعی** برای باز شدن مستقیم و سریع سایت‌ها، بانک‌ها و سرویس‌های ایرانی + مسدودسازی تبلیغات (`AdBlock`)، تورنت و کنترل هوشمند `QUIC` |
| **اسپلیت تونلینگ برنامه‌ها** | نمایش لیست کامل اپ‌های نصب‌شده گوشی با آیکون و جستجو • انتخاب خودکار یک‌کلیکی اپ‌های ایرانی و بانکی • حالت‌های «دور زدن VPN» و «فقط اپ‌های انتخاب‌شده» |
| **اتصال زنجیره‌ای (Chain Proxy)** | عبور دولایه ترافیک: **سرور Xray/پترنیها روی Aether** (رفع فیلتر IP سرور و بدون کپچا) یا **Aether روی سرور Xray** |
| **پروفایل هوشمند شبکه** | ذخیره تنظیمات جداگانه برای **Wi-Fi** و **دیتای موبایل (همراه اول / ایرانسل)** با سوئیچ خودکار هنگام تغییر شبکه |
| **آمار ترافیک و IP خروجی** | نمودار گرافیکی مصرف ۷ روز اخیر، مجموع مصرف روزانه و ماهانه + نمایش زنده **IP و پرچم کشور خروجی** |
| **ویجت و کاشی تنظیمات سریع** | **ویجت شیشه‌ای صفحه اصلی (Home Screen Widget)** + **کاشی نوار اعلان (Quick Settings Tile)** سازگار با اندروید ۱۴ و ۱۵ |
| **اشتراک‌ها و اکانت رایگان** | اشتراک‌های رایگان پیش‌فرض **Patterniha-F** و **Top 100** • افزودن لینک اشتراک نامحدود • تست پینگ هم‌زمان • انتخاب خودکار سریع‌ترین سرور • اسکنر و سازنده **QR Code** و ایمپورت فایل |
| **اشتراک روی هات‌اسپات (LAN)** | باز کردن پروکسی `HTTP (10809)` و `SOCKS5 (10810)` با قابلیت تنظیم **نام کاربری و رمز عبور** برای لپ‌تاپ، کنسول و تلویزیون |
| **بهینه‌سازی توربو (RAM / CPU)** | محدودسازی رم هسته‌های Go (`GOMEMLIMIT=38MiB`, `GOGC=30`) • پروفایل سبک `perf=low` برای Aether • توقف کامل تایمرهای رابط کاربری در پس‌زمینه |
| **امنیت و حریم خصوصی** | `allowBackup="false"` • WebView ایزوله با `WebViewAssetLoader` • پاک‌سازی خودکار فایل‌های موقت هنگام قطع اتصال • **سپر حریم خصوصی (`FLAG_SECURE`)** • سازگار با **Always-On VPN** |
| **آپدیت خودکار و بکاپ** | ساخت هفتگی **Release APK امضاشده** در GitHub Releases و نصب مستقیم از داخل برنامه + بکاپ و بازیابی کل تنظیمات در فایل `JSON` |

---

## 🏗️ معماری فنی سیستم

```text
[ Android Apps / Hotspot LAN ]
              │
     (VpnService TUN + Per-App Split Tunneling + IPv6 Protection)
              │
   [ hev-socks5-tunnel (JNI) ]
              │
              ▼
   [ Xray-core / Xray Patterniha ] ◄── Split-DNS + GeoIP/Geosite (IR) + AdBlock + Shunt Rules
        ├──► Direct (سایت‌ها و IPهای ایران + بازی‌ها)
        ├──► Block  (تبلیغات + تورنت + QUIC)
        └──► Proxy Outbound (یا اتصال زنجیره‌ای Chain Proxy)
                ├──► Aether Core (MASQUE H2/H3, WG, Gool, Endpoint Scanner)
                ├──► Xray Patterniha / Official (VLESS, VMess, Trojan, SS, FinalMask)
                ├──► sing-box (Hysteria2, TUIC, WireGuard .conf)
                └──► Mihomo (Clash Meta YAML)
```

---

## ⚙️ راهنمای ساخت خودکار APK در GitHub Actions

این مخزن به صورت کامل برای ساخت ابری و رایگان در **GitHub Actions** پیکربندی شده است:

1. مخزن را به صورت **Public** روی گیت‌هاب ایجاد کرده و فایل‌های پروژه را در ریشه مخزن قرار دهید.
2. وارد تب **Actions** شوید و روی **Build & Release Zirgozar Mobile v11.0 Apex (maviamin)** کلیک کرده و **Run workflow** را بزنید.
3. سرور گیت‌هاب به‌صورت خودکار جدیدترین نسخه‌های **Aether**، **Xray-core**، **Xray Patterniha**، **sing-box**، **Mihomo**، **hev-socks5-tunnel.aar** و فایل‌های **GeoIP/Geosite ایران** را دانلود کرده و فایل **Release APK امضاشده** را می‌سازد.
4. فایل نصبی هم در بخش **Artifacts** و هم در بخش **Releases** (برای آپدیت خودکار از داخل خود برنامه) منتشر می‌شود.

### 🔑 تنظیم امضای ثابت (اختیاری — برای آپدیت مستقیم روی نسخه قبلی)
برای اینکه آپدیت‌های هفتگی همیشه با یک کلید یکسان امضا شوند و بدون نیاز به حذف نسخه قبلی روی گوشی نصب شوند، در بخش `Settings → Secrets and variables → Actions` مخزن خود، ۴ مقدار زیر را اضافه کنید:
* `KEYSTORE_BASE64`: محتوای کدگذاری‌شده Base64 فایل `.jks` شما
* `KEYSTORE_PASSWORD`: رمز فایل Keystore
* `KEY_ALIAS`: نام مستعار کلید (مثلاً `zirgozar`)
* `KEY_PASSWORD`: رمز کلید

---

## ❓ سوالات متداول (FAQ)

* **چطور ویجت صفحه اصلی را اضافه کنم؟** روی فضای خالی صفحه اصلی گوشی انگشت خود را نگه دارید، وارد بخش **Widgets** شوید و **«زیرگذر موبایل (maviamin)»** را روی صفحه بکشید.
* **بهترین تنظیمات برای اینترنت همراه اول و ایرانسل چیست؟** در هسته **Aether** حالت `MASQUE` روی `HTTP/2` با SNI `openai.com` و اثر انگشت `firefox` (پروفایل پیش‌فرض)، یا استفاده یک‌کلیکی از هسته **🔥 پترنیها** با اکانت‌های رایگان ساعتی.
* **چطور از اتصال زنجیره‌ای (Chain Proxy) استفاده کنم؟** ابتدا یک سرور VLESS/Trojan را در تب «اشتراک‌ها» انتخاب کنید، سپس در تب اصلی گزینه **«اتصال زنجیره‌ای»** را روی **«سرور Xray/پترنیها روی Aether»** بگذارید و متصل شوید.

---

<div align="center">

**ساخته‌شده با ❤️ توسط `maviamin`**

</div>
