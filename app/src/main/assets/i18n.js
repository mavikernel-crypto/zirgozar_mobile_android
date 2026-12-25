(function () {
  const EN_MAP = {
    'اتصال': 'Connect',
    'قطع اتصال': 'Disconnect',
    'در حال اتصال...': 'Connecting...',
    'آماده اتصال به شبکه آزاد': 'Ready to connect',
    'اشتراک‌ها': 'Subscriptions',
    'ترافیک و اپ‌ها': 'Traffic & Apps',
    'هسته‌ها': 'Cores',
    'پینگ': 'Ping',
    '📷 QR': '📷 QR',
    '⚡ حرفه‌ای': '⚡ Pro',
    '✨ ساده': '✨ Simple',
    'ذخیره و اتصال': 'Save & Connect',
    '⚡ ذخیره و اتصال': '⚡ Save & Connect',
    'اسکن اندپوینت': 'Scan Endpoint',
    '🔍 اسکن اندپوینت': '🔍 Scan Endpoint',
    '⏸️ توقف موقت': '⏸️ Pause',
    '▶️ ادامه اتصال': '▶️ Resume',
    'تست سرعت': 'Speed Test',
    '🚀 تست سرعت': '🚀 Speed Test',
    'تنظیم هوشمند': 'Smart Tune',
    '🧠 تنظیم هوشمند': '🧠 Smart Tune',
    'سنجش هوش مصنوعی': 'AI Unlock Check',
    '🤖 سنجش هوش مصنوعی': '🤖 AI Unlock Check',
    'پروکسی تلگرام': 'Telegram Proxy',
    '✈️ پروکسی تلگرام': '✈️ Telegram Proxy',
    '🔄 تغییر کشور بعدی': '🔄 Next Country',
    '🎯 یافتن خودکار بهترین کشور AI': '🎯 Auto-Find Best AI Country',
    '🛡️ تست نشت DNS و IP (Leak Test)': '🛡️ DNS & IP Leak Test',
    '🎬 تست استریم و مالی': '🎬 Streaming & Finance',
    '🔐 بررسی SSL و Geo-IP': '🔐 SSL & Geo-IP Guard',
    '⚡ سوییچ فوری به اندپوینت رزرو (Warm Pool)': '⚡ Instant Warm Endpoint Switch',
    '🔄 چرخش هوشمند SNI': '🔄 Smart SNI Rotate',
    '🎛️ تنظیم خودکار Fragment': '🎛️ Adaptive Fragment Tuner',
    '🔒 میانبر Kill-Switch اندروید': '🔒 Android Kill-Switch',
    '📦 QR بسته یکپارچه': '📦 Bundle QR Share',
    '⚡ الگوهای آماده مسیریابی با یک کلیک (Routing Presets)': '⚡ One-Click Routing Presets',
    '🎮 گیمینگ': '🎮 Gaming',
    '🏦 بانکی تضمینی': '🏦 Banking Safe',
    '🚫 ضدتبلیغ سخت': '🚫 Strict AdBlock',
    '🛡️ آپدیت آنلاین لیست ضدتبلیغ و بدافزار (Rule-Set)': '🛡️ Update Online AdBlock & Malware List',
    '📵 مسدودسازی تله‌متری سیستمی (شیائومی/سامسونگ/هواوی)': '📵 Block System Telemetry (Xiaomi/Samsung/Huawei)',
    '🔬 آزمایشگاه عیب‌یابی شبکه داخلی (Network Lab)': '🔬 Built-in Network Diagnostics Lab',
    'اجرای تست': 'Run Test',
    '📊 آمار مصرف ترافیک (روزانه و ماهانه)': '📊 Traffic Usage Stats (Daily & Monthly)',
    'ریست آمار': 'Reset',
    'مصرف امروز': 'Today',
    'مصرف ۳۰ روز اخیر': 'Last 30 Days',
    'بررسی نسخه جدید': 'Check Update',
    'پروتکل تونل': 'Tunnel Protocol',
    'اندپوینت / درگاه کلودفلر (با اسکن خودکار پر می‌شود)': 'Cloudflare Endpoint / Gateway (Auto-filled by scan)',
    '🪫 حالت فوق‌کم‌مصرف خودکار (Ultra-Eco)': '🪫 Auto Ultra-Eco Battery Saver',
    '⚡ حالت تک‌هسته‌ای خالص (Zero-Xray Pure)': '⚡ Pure Single-Core Mode (Zero-Xray)',
    '👻 تشخیص هوشمند اتصال شبح (Ghost Detector)': '👻 Ghost Connection Detector',
    '🧹 پاک‌سازی خودکار کش هنگام قطع (Zero-Trace)': '🧹 Zero-Trace Cache Wipe on Disconnect',
    'تایید': 'Confirm',
    'انصراف': 'Cancel',
    'بستن': 'Close',
    'شما (IR)': 'You (IR)',
    'آزاد': 'Open Web',
    '✨ سنجش کیفیت واقعی': '✨ Real Quality Check',
    '🪄 اتصال هوشمند خودکار': '🪄 Smart Auto-Connect',
    '🆘 دریافت سرور اضطراری': '🆘 Emergency Mirrors',
    '💻 همگام‌سازی ویندوز (QR)': '💻 Windows Sync (QR)',
    '📡 QR هات‌اسپات': '📡 Hotspot QR',
    '🆘 شکارچی خودکار اینترنت آزاد (Auto-Rescue)': '🆘 Auto-Rescue Free Internet Hunter',
    '⚡ کانفیگ‌ساز هوشمند اتر (بهترین کانفیگ‌های همین اینترنت)': '⚡ Smart Aether Config Forge (Best for This ISP)',
    '📋 لیست ثابت IPهای تمیز (Warm Pool)': '📋 Persistent Clean IPs (Warm Pool)',
    '➕ افزودن': '➕ Add',
    '🧠 تست عمیق تمام ۵ پروتکل در تمام حالات (سرعت بالا)': '🧠 Deep 5-Protocol All-Modes Test (High Speed)',
    '🧅 شامل تست سایفون و تور روشن (Psiphon + Tor)': '🧅 Include Psiphon & Tor Modes',
    '🛡️ تست جامع WARP و WireGuard (شکار خودکار بهترین‌ها)': '🛡️ Full WARP & WireGuard Matrix (Auto-Find Best)',
    '⚡ حالت SOS فوق‌سریع (توقف با اولین مسیر سالم)': '⚡ Ultra-Fast SOS (Stop on First Working)',
    '📡 استخر UDP وایرگارد (WG Warm Pool)': '📡 WireGuard UDP Pool',
    '➕ افزودن UDP': '➕ Add UDP',
    '🔑 اکانت رایگان WARP (WireGuard + MASQUE)': '🔑 Free WARP Account (WireGuard + MASQUE)',
    '🔑 ساخت / بررسی اکانت': '🔑 Create / Check',
    '🔄 تمدید اکانت وایرگارد': '🔄 Renew WireGuard',
    '➕ وایرگارد به اشتراک': '➕ Add WG to Subs',
    '📤 کپی .conf وایرگارد': '📤 Copy WG .conf',
    '🔎 بروزرسانی': '🔎 Refresh',
    '🛡️ معماری ۴لایه اینترنت رایگان (شرایط اختلال شدید)': '🛡️ 4-Layer Free Internet Survival Architecture',
    '1️⃣ لایه ۱: Aether TCP/443 + ۵ IP تمیز آفلاین': '1️⃣ Layer 1: Aether TCP/443 + 5 Offline Clean IPs',
    '2️⃣ لایه ۲: نود رایگان شخصی Cloudflare Workers (XHTTP)': '2️⃣ Layer 2: Personal Cloudflare Worker (XHTTP)',
    '3️⃣ لایه ۳: آینه‌های CDN جایگزین (Fastly / Gcore)': '3️⃣ Layer 3: Alt-CDN Mirrors (Fastly / Gcore)',
    '4️⃣ لایه ۴: خط آخر بقاء — Tor WebTunnel / Snowflake': '4️⃣ Layer 4: Last-Resort Tor WebTunnel / Snowflake',
    '🧅 اتصال خط آخر (Tor WebTunnel / Snowflake)': '🧅 Connect Last-Resort Tor (WebTunnel/Snowflake)'
  };

  const PH_MAP = {
    'خالی = انتخاب خودکار درگاه کلودفلر': 'Empty = Auto Cloudflare gateway',
    'دامنه NS (مثلاً t.example.com)': 'NS Domain (e.g. t.example.com)',
    'Resolver (1.1.1.1:53)': 'Resolver (1.1.1.1:53)',
    'مثلاً: chatgpt.com یا 1.1.1.1': 'e.g. chatgpt.com or 1.1.1.1',
    'رمز عبور...': 'Password...'
  };

  let currentLang = 'fa';

  function translateText(text, lang) {
    if (!text) return text;
    const trimmed = text.trim();
    if (lang === 'en' && EN_MAP[trimmed]) {
      return text.replace(trimmed, EN_MAP[trimmed]);
    }
    return text;
  }

  function applyDomLanguage(lang) {
    currentLang = lang === 'en' ? 'en' : 'fa';
    document.documentElement.lang = currentLang;
    document.documentElement.dir = currentLang === 'en' ? 'ltr' : 'rtl';
    document.body.classList.toggle('lang-en', currentLang === 'en');

    const langBtn = document.getElementById('langToggleBtn');
    if (langBtn) langBtn.textContent = currentLang === 'en' ? '🌐 FA' : '🌐 EN';

    const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT, null);
    let node;
    while ((node = walker.nextNode())) {
      const parent = node.parentElement;
      if (!parent || parent.tagName === 'SCRIPT' || parent.tagName === 'STYLE' || parent.id === 'logBox' || parent.id === 'netLabOut') continue;
      const raw = node.nodeValue;
      if (!raw || !raw.trim()) continue;
      if (!parent.dataset.i18nFa && EN_MAP[raw.trim()]) {
        parent.dataset.i18nFa = raw;
      }
      if (parent.dataset.i18nFa) {
        node.nodeValue = currentLang === 'en' ? translateText(parent.dataset.i18nFa, 'en') : parent.dataset.i18nFa;
      }
    }

    document.querySelectorAll('input[placeholder], textarea[placeholder]').forEach(el => {
      if (!el.dataset.i18nPh && PH_MAP[el.placeholder]) {
        el.dataset.i18nPh = el.placeholder;
      }
      if (el.dataset.i18nPh) {
        el.placeholder = currentLang === 'en' ? (PH_MAP[el.dataset.i18nPh] || el.dataset.i18nPh) : el.dataset.i18nPh;
      }
    });
  }

  window.SoomaliI18n = {
    getLang: () => currentLang,
    apply: applyDomLanguage,
    t: (faStr) => (currentLang === 'en' && EN_MAP[faStr]) ? EN_MAP[faStr] : faStr
  };
})();
