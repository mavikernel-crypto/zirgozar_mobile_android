/* ---------- Pure DOM Security Helpers (Anti-XSS) ---------- */
function mkEl(tag, props, ...children) {
  const el = document.createElement(tag);
  if (props) {
    for (const [k, v] of Object.entries(props)) {
      if (v === undefined || v === null) continue;
      if (k === 'cls') el.className = v;
      else if (k === 'css') el.style.cssText = v;
      else if (k === 'text') el.textContent = v;
      else if (k === 'type' || k === 'src' || k === 'alt' || k === 'title') el[k] = v;
      else if (k === 'checked' || k === 'disabled') el[k] = !!v;
      else el.setAttribute(k, String(v));
    }
  }
  for (const ch of children) {
    if (ch === undefined || ch === null || ch === false) continue;
    el.appendChild(typeof ch === 'string' ? document.createTextNode(ch) : ch);
  }
  return el;
}
function setBtnSpans(btn, icon, label) {
  if (!btn) return;
  btn.replaceChildren(mkEl('span', { text: icon }), mkEl('span', { text: label }));
}

let scanTimer = null;
let trafficState = null;
let currentEngine = 'aether';
let subState = { sources: [], nodes: [], activeLink: '' };
let allInstalledApps = [];
let pendingApkUrl = '';
let lastLogVer = -1;
let collapsedGroups = {};

/* FIX BUG #2: Strict HTML escaping to prevent broken UI or XSS from special chars in server/app names */
function esc(str) {
  return String(str == null ? '' : str)
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

/* FIX BUG #3: Async event receiver from Kotlin background ExecutorService */
window.__onAndroidEvent = function(event, data) {
  if (event === 'toast') {
    if (data && data.message) showToast(data.message);
  } else if (event === 'config_updated') {
    loadInitial();
    if (data && data.message) showToast(data.message);
  } else if (event === 'subs_updated') {
    const btn = document.getElementById('addSubBtn');
    if (btn) { btn.disabled = false; btn.textContent = '➕ افزودن و دریافت سرورها'; }
    if (data && data.message) showToast(data.message);
    if (data && data.ok) {
      document.getElementById('subName').value = '';
      document.getElementById('subUrl').value = '';
    }
    loadSubs();
  } else if (event === 'sift_done') {
    const b = document.getElementById('siftBtn');
    if (b) { b.disabled = false; b.textContent = '🎯 غربال واقعی'; }
    showToast(data.bestName ? ('غربال کامل شد • بهترین: ' + data.bestName + ' (' + data.bestPing + ' ms)') : ((data.okCount || 0) + ' سرور تایید شد'));
    loadInitial(); loadSubs();
  } else if (event === 'ai_unlock_done') {
    const b = document.getElementById('aiCheckBtn');
    if (b) { b.disabled = false; setBtnSpans(b, '🤖', 'سنجش هوش مصنوعی'); }
    const grid = document.getElementById('aiUnlockGrid');
    if (grid && data && Array.isArray(data.results)) {
      grid.style.display = 'grid';
      grid.replaceChildren();
      data.results.forEach(item => {
        const cell = document.createElement('div');
        cell.style.cssText = 'background:rgba(7,11,20,0.68);border:1px solid ' + (item.ok ? 'rgba(16,185,129,0.45)' : 'rgba(244,63,94,0.45)') + ';border-radius:12px;padding:6px 4px;text-align:center;';
        cell.replaceChildren(mkEl('div', { css: 'font-size:12px;font-weight:800;color:' + (item.ok ? '#6ee7b7' : '#fda4af') + ';', text: (item.ok ? '✅ ' : '❌ ') + (item.name || '') }), mkEl('div', { css: 'font-size:9.5px;color:var(--muted);margin-top:2px;direction:ltr;', text: item.detail || '' }));
        grid.appendChild(cell);
      });
      const hasFail = data.results.some(x => !x.ok);
      const rotRow = document.getElementById('aiRotateRow');
      if (rotRow) rotRow.style.display = 'flex';
      showToast(hasFail ? 'برخی سرویس‌های AI محدودند؛ از دکمه تغییر کشور سایفون استفاده کنید' : 'عالی! تمام سرویس‌های AI و یوتیوب کاملاً باز هستند');
    }
  } else if (event === 'single_ping_done') {
    const id = data && data.nodeId;
    const ms = data ? data.ms : -1;
    const n = (subState.nodes || []).find(x => x.id === id);
    if (n) n.pingMs = ms;
    renderNodes();
    showToast(ms > 0 ? ('پینگ واقعی سرور: ' + ms + ' ms') : 'سرور در تست واقعی پاسخ نداد');
  } else if (event === 'ai_autofind_progress') {
    const b = document.getElementById('aiAutoFindBtn');
    if (b && data) b.textContent = '⏹ لغو • تست ' + data.region + ' (' + data.step + '/' + data.total + ')';
  } else if (event === 'ai_autofind_done') {
    aiAutoFinding = false;
    const b = document.getElementById('aiAutoFindBtn');
    if (b) { b.disabled = false; b.textContent = '🎯 یافتن خودکار بهترین کشور AI'; }
    if (data && data.message) showToast(data.message);
    if (window.ZirgozarAndroid) {
      const cfg = JSON.parse(ZirgozarAndroid.getConfig());
      applyConfigToUi(cfg);
    }
  } else if (event === 'frag_tuner_done') {
    const b = document.getElementById('fragTunerBtn');
    if (b) { b.disabled = false; b.textContent = '🎛️ تنظیم خودکار Fragment'; }
    if (data && data.message) showToast(data.message);
    if (window.ZirgozarAndroid) applyConfigToUi(JSON.parse(ZirgozarAndroid.getConfig()));
  } else if (event === 'ssl_geo_done') {
    const b = document.getElementById('sslGeoBtn');
    if (b) { b.disabled = false; b.textContent = '🔐 بررسی SSL و Geo-IP'; }
    const box = document.getElementById('sslGeoBox');
    if (box && data) {
      box.style.display = 'block';
      const s = data.ssl || {};
      const g = data.geo || {};
      box.replaceChildren(
        mkEl('div', { css: 'color:' + (s.ok ? '#6ee7b7' : '#fda4af') + ';' }, (s.ok ? '✅ ' : '⚠️ ') + (s.label || '') + ' ', mkEl('small', { css: 'color:var(--muted);', text: '(' + (s.issuer || '') + ')' })),
        mkEl('div', { css: 'color:' + (g.ok ? '#6ee7b7' : '#fcd34d') + ';' }, (g.ok ? '✅ ' : '⚠️ ') + (g.label || '') + ' ', mkEl('small', { css: 'color:var(--muted);', text: g.isp || '' }))
      );
    }
  } else if (event === 'stream_check_done') {
    const b = document.getElementById('streamCheckBtn');
    if (b) { b.disabled = false; b.textContent = '🎬 تست استریم و مالی'; }
    const grid = document.getElementById('streamCheckGrid');
    if (grid && data && data.results) {
      grid.style.display = 'grid';
      grid.replaceChildren();
      data.results.forEach(r => {
        const cell = document.createElement('div');
        cell.style.cssText = 'background:rgba(7,11,20,0.68);border:1px solid ' + (r.ok ? 'rgba(16,185,129,0.45)' : 'rgba(244,63,94,0.45)') + ';border-radius:11px;padding:6px 4px;text-align:center;';
        cell.replaceChildren(mkEl('div', { css: 'font-size:11px;font-weight:800;color:' + (r.ok ? '#6ee7b7' : '#fda4af') + ';', text: (r.ok ? '✅ ' : '❌ ') + (r.name || '') }), mkEl('div', { css: 'font-size:9.5px;color:var(--muted);margin-top:2px;', text: r.detail || '' }));
        grid.appendChild(cell);
      });
    }
  } else if (event === 'net_lab_done') {
    const b = document.getElementById('netLabBtn');
    if (b) { b.disabled = false; b.textContent = 'اجرای تست'; }
    const out = document.getElementById('netLabOut');
    if (out && data) {
      out.style.display = 'block';
      out.textContent = data.report || '';
    }
  } else if (event === 'adblock_updated') {
    const b = document.getElementById('onlineAdBlockBtn');
    if (b) { b.disabled = false; b.textContent = '🛡️ آپدیت آنلاین لیست ضدتبلیغ و بدافزار (Rule-Set)'; }
    if (data && data.message) showToast(data.message);
    if (typeof loadTraffic === 'function') loadTraffic();
  } else if (event === 'leak_test_done') {
    const b = document.getElementById('leakTestBtn');
    if (b) { b.disabled = false; setBtnSpans(b, '🛡️', 'تست نشت DNS و IP (Leak Test)'); }
    const grid = document.getElementById('leakTestGrid');
    if (grid && data) {
      grid.style.display = 'grid';
      grid.replaceChildren();
      const items = [
        { title: 'IP خروجی', obj: data.ip || {} },
        { title: 'نشت DNS', obj: data.dns || {} },
        { title: 'سپر IPv6', obj: data.shield || {} }
      ];
      items.forEach(it => {
        const ok = !!it.obj.ok;
        const cell = document.createElement('div');
        cell.style.cssText = 'background:rgba(7,11,20,0.68);border:1px solid ' + (ok ? 'rgba(16,185,129,0.45)' : 'rgba(244,63,94,0.45)') + ';border-radius:12px;padding:6px 4px;text-align:center;';
        cell.replaceChildren(mkEl('div', { css: 'font-size:11.5px;font-weight:800;color:' + (ok ? '#6ee7b7' : '#fda4af') + ';', text: (ok ? '✅ ' : '⚠️ ') + (it.title || '') }), mkEl('div', { css: 'font-size:9.5px;color:#e2e8f0;margin-top:2px;direction:ltr;', text: it.obj.label || '' }), mkEl('div', { css: 'font-size:9px;color:var(--muted);margin-top:1px;', text: it.obj.detail || '' }));
        grid.appendChild(cell);
      });
      showToast('تست نشت DNS و IP انجام شد');
    }
  } else if (event === 'backup_need_password') {
    openPwdModal(
      '🔓 بازگشایی بکاپ رمزگذاری‌شده',
      'این فایل بکاپ با AES-256-GCM محافظت شده است. رمز عبور را وارد کنید:',
      (pwd) => { if (pwd && window.ZirgozarAndroid) ZirgozarAndroid.decryptAndImportBackup(pwd); }
    );
  } else if (event === 'auto_rescue_progress') {
    const stEl = document.getElementById('autoRescueStatus');
    if (stEl) {
      stEl.style.display = 'block';
      stEl.style.color = '#fcd34d';
      stEl.textContent = (data && data.message) ? data.message : '⏳ در حال تست روش‌ها...';
    }
    if (data && Array.isArray(data.working)) {
      renderAutoRescueResults(data.working);
    }
  } else if (event === 'auto_rescue_done') {
    window._autoRescueActive = false;
    const btn = document.getElementById('autoRescueBtn');
    if (btn) btn.textContent = '🆘 شکارچی خودکار اینترنت آزاد (Auto-Rescue)';
    const stEl = document.getElementById('autoRescueStatus');
    if (stEl) {
      stEl.style.display = 'block';
      stEl.style.color = (data && data.ok) ? '#6ee7b7' : '#fda4af';
      stEl.textContent = (data && data.message) ? data.message : 'تست پایان یافت.';
    }
    if (data && Array.isArray(data.working)) {
      renderAutoRescueResults(data.working);
    }
    if (data && data.config) {
      try { applyConfigToUi(JSON.parse(data.config)); } catch (e) {}
    }
    showToast((data && data.message) ? data.message : 'تست خودکار پایان یافت.');
  } else if (event === 'aether_forge_progress') {
    const stEl = document.getElementById('aetherForgeStatus');
    if (stEl) {
      stEl.style.display = 'block';
      stEl.style.color = '#7dd3fc';
      stEl.textContent = (data && data.message) ? data.message : '⏳ در حال ساخت و تست کانفیگ‌های اتر...';
    }
    if (data && Array.isArray(data.results)) {
      renderAetherForgeResults(data.results);
      renderWarmPoolList();
      renderWgWarmPoolList();
    }
  } else if (event === 'aether_forge_done') {
    window._aetherForgeActive = false;
    window._aetherFullMatrixActive = false;
    const btn = document.getElementById('aetherForgeBtn');
    if (btn) btn.textContent = '🛡️ تست جامع WARP و WireGuard (شکار خودکار بهترین‌ها)';
    const fullBtn = document.getElementById('aetherFullMatrixBtn');
    if (fullBtn) fullBtn.textContent = '🧠 تست عمیق تمام ۵ پروتکل در تمام حالات (سرعت بالا)';
    const stEl = document.getElementById('aetherForgeStatus');
    if (stEl) {
      stEl.style.display = 'block';
      stEl.style.color = (data && data.ok) ? '#6ee7b7' : '#fda4af';
      stEl.textContent = (data && data.message) ? data.message : 'ساخت کانفیگ پایان یافت.';
    }
    if (data && Array.isArray(data.results)) {
      renderAetherForgeResults(data.results);
      renderWarmPoolList();
      renderWgWarmPoolList();
    }
    showToast((data && data.message) ? data.message : 'کانفیگ‌ساز اتر پایان یافت.');
  } else if (event === 'warp_account_progress') {
    const st = document.getElementById('warpAccountStatus');
    if (st) { st.style.display = 'block'; st.style.color = '#fde68a'; st.textContent = (data && data.message) || ''; }
  } else if (event === 'warp_account_done') {
    window._warpAccActive = false;
    const st = document.getElementById('warpAccountStatus');
    if (st) { st.style.display = 'block'; st.style.color = (data && data.ok) ? '#6ee7b7' : '#fda4af'; st.textContent = (data && data.message) || ''; }
    if (data && data.status) renderWarpAccountStatus(data.status);
    showToast((data && data.message) || 'عملیات اکانت WARP پایان یافت.');
  } else if (event === 'emergency_mirrors_done') {
    const b = document.getElementById('emergencyMirrorBtn');
    if (b) { b.disabled = false; b.textContent = '🆘 دریافت سرور اضطراری'; }
    try {
      const r = (typeof data === 'string') ? JSON.parse(data || '{}') : (data || {});
      showToast(r.message || 'به‌روزرسانی آینه‌ها انجام شد.');
      if (r.ok && r.added > 0) loadSubs();
    } catch (e) {}
  } else if (event === 'quality_eval_done') {
    try {
      const q = (typeof data === 'string') ? JSON.parse(data || '{}') : (data || {});
      const qb = document.getElementById('qualityBadge');
      if (qb) {
        const msTxt = q.pingMs > 0 ? ' (' + q.pingMs + ' ms)' : '';
        qb.textContent = (q.label || 'سنجش انجام شد') + msTxt;
        qb.style.borderColor = q.tier === 'excellent' ? 'rgba(16,185,129,0.6)' : (q.tier === 'good' ? 'rgba(56,189,248,0.5)' : 'rgba(244,63,94,0.5)');
      }
    } catch (e) {}
  } else if (event === 'speed_done') {
    const b = document.getElementById('speedBtn');
    if (b) { b.disabled = false; setBtnSpans(b, '🚀', 'تست سرعت'); }
    if (data && data.message) showToast(data.message);
  } else if (event === 'ping_all_done') {
    const btn = document.getElementById('pingAllBtn');
    if (btn) { btn.disabled = false; btn.textContent = '📶 تست پینگ همه'; }
    showToast((data.okCount || 0) + ' سرور سالم پاسخ دادند');
    loadSubs();
  } else if (event === 'fastest_done') {
    const btn = document.getElementById('fastestBtn');
    if (btn) { btn.disabled = false; btn.textContent = '⚡ انتخاب سریع‌ترین'; }
    if (data && data.found && data.node) {
      loadInitial();
      loadSubs();
      showToast('سریع‌ترین سرور انتخاب شد: ' + data.node.name + ' (' + data.node.pingMs + ' ms)');
      switchTab('home');
    } else {
      showToast('سرور فعالی در لیست وجود ندارد');
    }
  } else if (event === 'ping_done') {
    const badge = document.getElementById('pingBadge');
    if (data && data.ms > 0) {
      badge.textContent = data.ms + ' ms';
      showToast('پینگ واقعی: ' + data.ms + ' میلی‌ثانیه');
    } else {
      badge.textContent = 'خطا';
      showToast('پاسخی دریافت نشد');
    }
  } else if (event === 'geo_updated') {
    const btn = document.getElementById('geoUpdateBtn');
    if (btn) { btn.disabled = false; btn.textContent = '⬇️ دانلود و به‌روزرسانی GeoIP و Geosite'; }
    if (data && data.message) showToast(data.message);
    refreshGeoStatus();
  } else if (event === 'app_update_checked') {
    const btn = document.getElementById('checkAppUpdBtn');
    const inst = document.getElementById('installAppUpdBtn');
    const box = document.getElementById('appUpdateBox');
    if (btn) { btn.disabled = false; btn.textContent = '🔍 بررسی نسخه جدید'; }
    if (box) box.textContent = data.message || '';
    if (data.hasUpdate && data.apkUrl) {
      pendingApkUrl = data.apkUrl;
      if (inst) inst.style.display = 'inline-block';
    } else {
      if (inst) inst.style.display = 'none';
    }
    if (data.message) showToast(data.message);
  } else if (event === 'app_update_progress') {
    const wrap = document.getElementById('appUpdateProgressWrap');
    const bar = document.getElementById('appUpdateBar');
    const pctLbl = document.getElementById('appUpdatePct');
    const inst = document.getElementById('installAppUpdBtn');
    if (wrap) wrap.style.display = 'block';
    const pct = data.percent >= 0 ? data.percent : 0;
    if (bar) bar.style.width = pct + '%';
    const dlTxt = formatBytes(data.downloaded || 0);
    const totTxt = data.total > 0 ? (' / ' + formatBytes(data.total)) : '';
    if (pctLbl) {
      pctLbl.textContent = pct >= 100
        ? '✅ دانلود کامل شد — در حال باز کردن نصب‌کننده اندروید...'
        : ('⏳ در حال دانلود و نصب مستقیم... ' + pct + '% (' + dlTxt + totTxt + ')');
    }
    if (inst) inst.textContent = pct >= 100 ? '📦 در حال نصب...' : ('⏳ در حال دانلود ' + pct + '%');
  } else if (event === 'app_update_install') {
    const inst = document.getElementById('installAppUpdBtn');
    const box = document.getElementById('appUpdateBox');
    if (inst) { inst.disabled = false; inst.textContent = '⬇️ دانلود و نصب مستقیم'; }
    if (box && data.message) box.textContent = data.message;
    if (data.message) showToast(data.message);
  } else if (event === 'patterniha_ready') {
    const b = document.getElementById('pattnFetchBtn');
    if (b) { b.disabled = false; b.textContent = '🔥 دریافت و انتخاب سریع‌ترین اکانت رایگان پترنیها'; }
    if (data && data.message) showToast(data.message);
    loadInitial();
    loadSubs();
  } else if (event === 'core_updated') {
    if (data && data.message) showToast(data.message);
    loadCores();
  } else if (event === 'apps_loaded') {
    document.getElementById('splitMode').value = data.mode || 'all';
    document.getElementById('splitCountBadge').textContent = (data.selectedCount || 0) + ' برنامه';
    document.getElementById('splitAppsContainer').style.display = (data.mode && data.mode !== 'all') ? 'block' : 'none';
    allInstalledApps = data.apps || [];
    filterApps();
  }
};

function switchTab(name) {
  ['home', 'subs', 'traffic', 'cores'].forEach(t => {
    document.getElementById('tab-' + t).classList.toggle('active', t === name);
    document.getElementById('nav-' + t).classList.toggle('active', t === name);
  });
  if (name === 'subs') loadSubs();
  else if (name === 'traffic') { loadTraffic(); refreshGeoStatus(); loadInstalledApps(); loadUsageChart(); refreshLiveConns(); }
  else if (name === 'cores') { loadCores(); if (window.ZirgozarAndroid) document.getElementById('appVerBadge').textContent = 'v' + ZirgozarAndroid.getAppVersion(); }
}

function showToast(msg) {
  const t = document.getElementById('toast');
  t.textContent = msg;
  t.classList.add('show');
  setTimeout(() => t.classList.remove('show'), 3200);
}

function formatBytes(bytes) {
  if (!bytes || bytes <= 0) return '0 B';
  const units = ['B', 'KB', 'MB', 'GB'];
  let i = 0, val = bytes;
  while (val >= 1024 && i < units.length - 1) { val /= 1024; i++; }
  return val.toFixed(i === 0 ? 0 : 1) + ' ' + units[i];
}

function formatDuration(sec) {
  const s = Math.max(0, sec || 0);
  return String(Math.floor(s / 3600)).padStart(2, '0') + ':' +
         String(Math.floor((s % 3600) / 60)).padStart(2, '0') + ':' +
         String(s % 60).padStart(2, '0');
}

function selectEngine(eng) {
  currentEngine = eng;
  ['aether', 'patterniha', 'xray', 'singbox', 'mihomo'].forEach(k => {
    document.getElementById('eng-' + k).classList.toggle('selected', k === eng);
    document.getElementById('panel-' + k).style.display = k === eng ? 'block' : 'none';
  });
  updateActiveBadge();
  saveForm();
}

function syncPattnInput() { document.getElementById('customNodeLink').value = document.getElementById('pattnNodeLink').value; saveForm(); }
function fetchPatternihaFree() { if (!window.ZirgozarAndroid) return; const b = document.getElementById('pattnFetchBtn'); b.disabled = true; b.textContent = '⏳ در حال دریافت و تست پینگ اکانت‌های پترنیها...'; ZirgozarAndroid.fetchPatternihaFreeAsync(); }
function syncSingboxInput() {
  document.getElementById('customNodeLink').value = document.getElementById('singboxInput').value;
  saveForm();
}

function updateActiveBadge() {
  const pill = document.getElementById('activePill');
  if (currentEngine === 'patterniha') pill.textContent = 'PATTERNIHA • FREE CORE';
  else if (currentEngine === 'xray') pill.textContent = 'XRAY-CORE • NODE';
  else if (currentEngine === 'singbox') pill.textContent = 'SING-BOX • HY2/TUIC/WG';
  else if (currentEngine === 'mihomo') pill.textContent = 'MIHOMO • YAML';
  else {
    const p = (document.getElementById('protocol').value || 'masque').toUpperCase();
    const t = (document.getElementById('transport').value || 'h2').toUpperCase();
    const psi = document.getElementById('psiphon').value;
    const reg = document.getElementById('region').value;
    pill.textContent = (psi && psi !== 'off') ? `AETHER • PSIPHON (${reg || 'AUTO'})` : `AETHER • ${p} ${t}`;
  }
}

function getFormPayload() {
  const nodeLink = currentEngine === 'singbox'
    ? document.getElementById('singboxInput').value.trim()
    : (currentEngine === 'patterniha' ? document.getElementById('pattnNodeLink').value.trim() : document.getElementById('customNodeLink').value.trim());
  return {
    activeEngine: currentEngine,
    customNodeLink: nodeLink,
    mihomoConfig: document.getElementById('mihomoConfig').value,
    protocol: document.getElementById('protocol').value,
    transport: document.getElementById('transport').value,
    scan: document.getElementById('scan').value,
    ip: document.getElementById('ipMode').value || 'both',
    psiphon: document.getElementById('psiphon').value || 'off',
    psiphonMode: document.getElementById('psiphonMode').value || 'direct',
    region: document.getElementById('region').value || '',
    tor: document.getElementById('torMode').value || 'off',
    remark: document.getElementById('remark').value.trim() || '111111',
    noize: document.getElementById('noize').value,
    fragment: document.getElementById('fragment').checked,
    quickReconnect: document.getElementById('quickReconnect').checked,
    ech: document.getElementById('ech').checked,
    fingerprint: document.getElementById('fingerprint').value,
    peer: document.getElementById('peer').value.trim(),
    innerPeer: '',
    sni: document.getElementById('sni').value.trim() || 'chatgpt.com',
    allowLan: document.getElementById('allowLan').checked,
    lanUser: document.getElementById('lanUser').value.trim(),
    lanPass: document.getElementById('lanPass').value.trim(),
    githubRepo: document.getElementById('githubRepo').value.trim() || 'mavikernel-crypto/zirgozar_mobile_android',
    perfProfile: document.getElementById('perfProfile').value || 'low',
    privacyShield: document.getElementById('privacyShield').checked,
    chainMode: document.getElementById('chainMode').value || 'off',
    torBridges: document.getElementById('torBridges').value || '',
    loadBalanceMode: document.getElementById('loadBalanceMode').value || 'off',
    themeMode: document.getElementById('themeMode').value || 'cinema',
    dnsMode: document.getElementById('dnsMode').value || 'doh',
    iranDns: document.getElementById('iranDns').value || 'localhost',
    globalFragment: document.getElementById('globalFragment').checked,
    globalMux: document.getElementById('globalMux').checked,
    proxyOnly: document.getElementById('proxyOnly').checked,
    startOnBoot: document.getElementById('startOnBoot').checked,
    biometricLock: document.getElementById('biometricLock').checked,
    subKeepFilter: document.getElementById('subKeepFilter').value.trim(),
    subDiscardFilter: document.getElementById('subDiscardFilter').value.trim(),
    aiMode: document.getElementById('aiMode').checked,
    liveInspector: document.getElementById('liveInspector').checked,
    smartSleep: document.getElementById('smartSleep').checked,
    ultraEcoAuto: document.getElementById('ultraEcoAuto').checked,
    pureSingleCore: document.getElementById('pureSingleCore').checked,
    smartWaterfall: document.getElementById('smartWaterfall').checked,
    ispAutoTune: document.getElementById('ispAutoTune').checked,
    layer1AetherTcpCleanIp: document.getElementById('layer1AetherTcpCleanIp').checked,
    layer2WorkerXhttp: document.getElementById('layer2WorkerXhttp').checked,
    workerXhttpLink: (document.getElementById('workerXhttpLink').value || '').trim(),
    layer3AltCdnMirror: document.getElementById('layer3AltCdnMirror').checked,
    layer4TorPtSurvival: document.getElementById('layer4TorPtSurvival').checked,
    uiMode: document.body.classList.contains('simple-mode') ? 'simple' : 'pro',
    appLang: (window.SoomaliI18n ? window.SoomaliI18n.getLang() : 'fa'),
    ghostDetector: document.getElementById('ghostDetector').checked,
    zeroTraceDisconnect: document.getElementById('zeroTraceDisconnect').checked,
    dailyDataCapMb: parseInt(document.getElementById('dailyDataCapMb').value || '0', 10) || 0,
    autoFailover: document.getElementById('autoFailover').checked,
    ipv6Protect: document.getElementById('ipv6Protect').checked,
    autoUpdate24h: document.getElementById('autoUpdate24h').checked
  };
}

function applyConfigToUi(cfg) {
  currentEngine = cfg.activeEngine || 'aether';
  document.getElementById('customNodeLink').value = cfg.customNodeLink || '';
  document.getElementById('singboxInput').value = cfg.customNodeLink || '';
  document.getElementById('pattnNodeLink').value = cfg.customNodeLink || '';
  document.getElementById('perfProfile').value = cfg.perfProfile || 'low';
  document.getElementById('privacyShield').checked = !!cfg.privacyShield;
  document.getElementById('chainMode').value = cfg.chainMode || 'off';
  document.getElementById('torBridges').value = cfg.torBridges || '';
  document.getElementById('torBridgesBox').style.display = (cfg.tor && cfg.tor !== 'off') ? 'block' : 'none';
  document.getElementById('loadBalanceMode').value = cfg.loadBalanceMode || 'off';
  document.getElementById('themeMode').value = cfg.themeMode || 'cinema';
  applyTheme(cfg.themeMode || 'cinema');
  document.getElementById('dnsMode').value = cfg.dnsMode || 'doh';
  document.getElementById('iranDns').value = cfg.iranDns || 'localhost';
  document.getElementById('globalFragment').checked = !!cfg.globalFragment;
  document.getElementById('globalMux').checked = !!cfg.globalMux;
  document.getElementById('proxyOnly').checked = !!cfg.proxyOnly;
  document.getElementById('startOnBoot').checked = !!cfg.startOnBoot;
  document.getElementById('biometricLock').checked = !!cfg.biometricLock;
  document.getElementById('subKeepFilter').value = cfg.subKeepFilter || '';
  document.getElementById('subDiscardFilter').value = cfg.subDiscardFilter || '';
  document.getElementById('aiMode').checked = cfg.aiMode !== false;
  document.getElementById('liveInspector').checked = !!cfg.liveInspector;
  document.getElementById('smartSleep').checked = cfg.smartSleep !== false;
  document.getElementById('ultraEcoAuto').checked = cfg.ultraEcoAuto !== false;
  document.getElementById('pureSingleCore').checked = !!cfg.pureSingleCore;
  document.getElementById('smartWaterfall').checked = cfg.smartWaterfall !== false;
  document.getElementById('ispAutoTune').checked = cfg.ispAutoTune !== false;
  document.getElementById('layer1AetherTcpCleanIp').checked = cfg.layer1AetherTcpCleanIp !== false;
  document.getElementById('layer2WorkerXhttp').checked = cfg.layer2WorkerXhttp !== false;
  document.getElementById('workerXhttpLink').value = cfg.workerXhttpLink || '';
  document.getElementById('layer3AltCdnMirror').checked = cfg.layer3AltCdnMirror !== false;
  document.getElementById('layer4TorPtSurvival').checked = cfg.layer4TorPtSurvival !== false;
  refreshIspHint();
  applyUiMode(cfg.uiMode === 'simple' ? 'simple' : 'pro');
  if (window.SoomaliI18n) window.SoomaliI18n.apply(cfg.appLang === 'en' ? 'en' : 'fa');
  document.getElementById('ghostDetector').checked = cfg.ghostDetector !== false;
  document.getElementById('zeroTraceDisconnect').checked = !!cfg.zeroTraceDisconnect;
  document.getElementById('dailyDataCapMb').value = String(cfg.dailyDataCapMb || 0);
  document.getElementById('mihomoConfig').value = cfg.mihomoConfig || '';
  document.getElementById('protocol').value = cfg.protocol || 'masque';
  document.getElementById('transport').value = cfg.transport || 'h2';
  document.getElementById('scan').value = cfg.scan || 'balanced';
  document.getElementById('fingerprint').value = cfg.fingerprint || 'firefox';
  document.getElementById('sni').value = cfg.sni || 'chatgpt.com';
  document.getElementById('ipMode').value = cfg.ip || 'both';
  document.getElementById('psiphon').value = cfg.psiphon || 'off';
  document.getElementById('psiphonMode').value = cfg.psiphonMode || 'direct';
  document.getElementById('region').value = cfg.region != null ? cfg.region : 'DE';
  document.getElementById('torMode').value = cfg.tor || 'off';
  document.getElementById('remark').value = cfg.remark || '111111';
  document.getElementById('noize').value = cfg.noize || 'firewall';
  document.getElementById('fragment').checked = !!cfg.fragment;
  document.getElementById('ech').checked = !!cfg.ech;
  document.getElementById('quickReconnect').checked = cfg.quickReconnect !== false;
  document.getElementById('peer').value = cfg.peer || '';
  renderWarmPoolList(cfg.peer || '');
  renderWgWarmPoolList(cfg.peer || '');
  refreshWarpAccountStatus();
  document.getElementById('allowLan').checked = !!cfg.allowLan;
  document.getElementById('lanUser').value = cfg.lanUser || '';
  document.getElementById('lanPass').value = cfg.lanPass || '';
  document.getElementById('githubRepo').value = cfg.githubRepo || 'mavikernel-crypto/zirgozar_mobile_android';
  document.getElementById('lanAuthBox').style.display = cfg.allowLan ? 'grid' : 'none';
  document.getElementById('autoFailover').checked = cfg.autoFailover !== false;
  document.getElementById('ipv6Protect').checked = cfg.ipv6Protect !== false;
  document.getElementById('autoUpdate24h').checked = cfg.autoUpdate24h !== false;
  if (cfg.shareLink) document.getElementById('linkInput').value = cfg.shareLink;

  ['aether', 'patterniha', 'xray', 'singbox', 'mihomo'].forEach(k => {
    document.getElementById('eng-' + k).classList.toggle('selected', k === currentEngine);
    document.getElementById('panel-' + k).style.display = k === currentEngine ? 'block' : 'none';
  });
  updateActiveBadge();
}

function loadInitial() {
  if (window.ZirgozarAndroid) {
    try { applyConfigToUi(JSON.parse(ZirgozarAndroid.getConfig())); } catch (e) {}
  }
}

function onProtoChange() {
  const p = document.getElementById('protocol').value;
  const nz = document.getElementById('noize');
  if (p === 'wg' || p === 'gool') { if (nz.value === 'firewall' || nz.value === 'gfw') nz.value = 'balanced'; }
  else { if (nz.value === 'balanced' || nz.value === 'aggressive') nz.value = 'firewall'; }
  updateActiveBadge();
  saveForm();
}

function saveForm(notify) {
  updateActiveBadge();
  const payload = getFormPayload();
  if (window.ZirgozarAndroid) {
    ZirgozarAndroid.saveConfig(JSON.stringify(payload));
    const updated = JSON.parse(ZirgozarAndroid.getConfig());
    if (updated.shareLink) document.getElementById('linkInput').value = updated.shareLink;
    if (notify) showToast('تنظیمات ذخیره شد');
  }
}

function resetDefault() {
  if (window.ZirgozarAndroid) {
    const res = ZirgozarAndroid.resetDefaultPreset();
    if (res) { applyConfigToUi(JSON.parse(res)); showToast('لینک پیش‌فرض Aether بارگذاری شد'); }
  }
}

function importLink() {
  const link = document.getElementById('linkInput').value.trim();
  if (!link) { showToast('لطفاً لینک را وارد کنید'); return; }
  if (window.ZirgozarAndroid) ZirgozarAndroid.importAetherLink(link);
}

function openQrScanner() { if (window.ZirgozarAndroid) ZirgozarAndroid.openQrScanner(); }
function openFileImporter() { if (window.ZirgozarAndroid) ZirgozarAndroid.openFileImporter(); }
function onLanToggle() {
  document.getElementById('lanAuthBox').style.display = document.getElementById('allowLan').checked ? 'grid' : 'none';
  saveForm(true);
}
function checkAppUpdate() {
  if (!window.ZirgozarAndroid) return;
  saveForm(false);
  const btn = document.getElementById('checkAppUpdBtn');
  btn.disabled = true;
  btn.textContent = '⏳ در حال بررسی گیت‌هاب...';
  ZirgozarAndroid.checkAppUpdateAsync();
}
function installAppUpdate() {
  if (!window.ZirgozarAndroid || !pendingApkUrl) return;
  const inst = document.getElementById('installAppUpdBtn');
  inst.disabled = true;
  inst.textContent = '⏳ در حال شروع دانلود...';
  const wrap = document.getElementById('appUpdateProgressWrap');
  if (wrap) wrap.style.display = 'block';
  const bar = document.getElementById('appUpdateBar');
  if (bar) bar.style.width = '2%';
  ZirgozarAndroid.installAppUpdateAsync(pendingApkUrl);
}

function applyTheme(mode) {
  document.body.classList.remove('theme-amoled', 'theme-emerald');
  if (mode === 'amoled') document.body.classList.add('theme-amoled');
  else if (mode === 'emerald') document.body.classList.add('theme-emerald');
}
function onThemeChange() { applyTheme(document.getElementById('themeMode').value); saveForm(true); }
function activateAiMode() { if (!window.ZirgozarAndroid) return; const res = ZirgozarAndroid.applyAiModePreset(); if (res) { applyConfigToUi(JSON.parse(res)); showToast('حالت ویژه هوش مصنوعی (Aether + Psiphon DE) فعال شد!'); } }
function rotateAiRegion() {
  if (!window.ZirgozarAndroid) return;
  const raw = ZirgozarAndroid.rotateAiPsiphonRegion();
  if (raw) {
    const cfg = JSON.parse(raw);
    applyConfigToUi(cfg);
    showToast('کشور سایفون به ' + (cfg.region || 'AUTO') + ' تغییر کرد و اتصال در حال تازه‌سازی است...');
  }
}
let aiAutoFinding = false;
function startAutoFindAi() {
  if (!window.ZirgozarAndroid) return;
  const b = document.getElementById('aiAutoFindBtn');
  if (aiAutoFinding) {
    ZirgozarAndroid.cancelAutoFindAi();
    if (b) b.textContent = '⏳ در حال لغو...';
    return;
  }
  aiAutoFinding = true;
  if (b) b.textContent = '⏹ لغو جستجو (در حال شروع...)';
  ZirgozarAndroid.autoFindCleanAiRegionAsync();
}
function applyTrafficPreset(preset) {
  if (!window.ZirgozarAndroid) return;
  const raw = ZirgozarAndroid.applyRoutingPreset(preset);
  if (raw) {
    const res = JSON.parse(raw);
    showToast(res.message || 'الگو اعمال شد');
    if (typeof loadTraffic === 'function') loadTraffic();
  }
}
function switchWarmEndpoint() {
  if (!window.ZirgozarAndroid) return;
  const raw = ZirgozarAndroid.rotateWarmEndpoint();
  if (raw) {
    const cfg = JSON.parse(raw);
    applyConfigToUi(cfg);
    showToast('اندپوینت رزرو اعمال شد: ' + (cfg.peer || ''));
  }
}
function openKillSwitch() {
  if (!window.ZirgozarAndroid) return;
  showToast('در صفحه بازشده، زیرگذر را انتخاب و Always-on VPN + Block connections without VPN را روشن کنید');
  ZirgozarAndroid.openSystemVpnSettings();
}
function updateOnlineAdBlock() {
  if (!window.ZirgozarAndroid) return;
  const b = document.getElementById('onlineAdBlockBtn');
  if (b) { b.disabled = true; b.textContent = '⏳ در حال دریافت لیست ضدتبلیغ...'; }
  ZirgozarAndroid.updateOnlineAdBlockAsync();
}
function shareBundleQr() {
  if (!window.ZirgozarAndroid) return;
  const bundle = ZirgozarAndroid.getBundleQrLink();
  if (bundle) {
    ZirgozarAndroid.copyText(bundle);
    showToast('لینک بسته یکپارچه (کانفیگ + قوانین) کپی شد! می‌توانید روی گوشی دوم ایمپورت کنید.');
  }
}
function rotateSmartSni() {
  if (!window.ZirgozarAndroid) return;
  const res = JSON.parse(ZirgozarAndroid.rotateSmartSni());
  if (res && res.sni) {
    document.getElementById('sni').value = res.sni;
    showToast(res.message || ('SNI به ' + res.sni + ' تغییر کرد'));
  }
}
function runFragTuner() {
  if (!window.ZirgozarAndroid) return;
  const b = document.getElementById('fragTunerBtn');
  if (b) { b.disabled = true; b.textContent = '⏳ در حال تست اپراتور...'; }
  ZirgozarAndroid.runFragmentTunerAsync();
}
function runSslGeoGuard() {
  if (!window.ZirgozarAndroid) return;
  const b = document.getElementById('sslGeoBtn');
  if (b) { b.disabled = true; b.textContent = '⏳ در حال بررسی...'; }
  ZirgozarAndroid.runSslAndGeoGuardAsync();
}
function runStreamCheck() {
  if (!window.ZirgozarAndroid) return;
  const b = document.getElementById('streamCheckBtn');
  if (b) { b.disabled = true; b.textContent = '⏳ در حال تست...'; }
  ZirgozarAndroid.runStreamingCheckAsync();
}
function runNetLab() {
  if (!window.ZirgozarAndroid) return;
  const host = (document.getElementById('netLabHost').value || 'chatgpt.com').trim();
  const b = document.getElementById('netLabBtn');
  if (b) { b.disabled = true; b.textContent = '⏳...'; }
  ZirgozarAndroid.runNetworkLabAsync(host);
}
function runLeakTest() {
  if (!window.ZirgozarAndroid) return;
  const b = document.getElementById('leakTestBtn');
  if (b) { b.disabled = true; setBtnSpans(b, '⏳', 'در حال تست نشت DNS و IP...'); }
  ZirgozarAndroid.runLeakTestAsync();
}
function runAiUnlockCheck() {
  if (!window.ZirgozarAndroid) return;
  const b = document.getElementById('aiCheckBtn');
  if (b) { b.disabled = true; setBtnSpans(b, '⏳', 'در حال تست...'); }
  ZirgozarAndroid.checkAiUnlockAsync();
}
function openTelegramProxy() {
  if (window.ZirgozarAndroid) ZirgozarAndroid.openTelegramProxy();
}
function pauseResume() { if (window.ZirgozarAndroid) ZirgozarAndroid.pauseResumeVpn(); }
function runSpeedTest() {
  if (!window.ZirgozarAndroid) return;
  const b = document.getElementById('speedBtn');
  if (b) { b.disabled = true; setBtnSpans(b, '⏳', 'در حال تست...'); }
  ZirgozarAndroid.runSpeedBenchmarkAsync();
}
function runIspTuner() {
  if (!window.ZirgozarAndroid) return;
  showToast('در حال تحلیل شبکه و اعمال تنظیمات بهینه...');
  ZirgozarAndroid.runIspAutoTunerAsync();
}
function runRealSift() {
  if (!window.ZirgozarAndroid) return;
  const b = document.getElementById('siftBtn');
  if (b) { b.disabled = true; b.textContent = '⏳ در حال غربال...'; }
  ZirgozarAndroid.realDelaySiftAsync();
}
function runGeoTest() {
  if (!window.ZirgozarAndroid) return;
  const q = document.getElementById('geoTestInput').value.trim();
  const res = JSON.parse(ZirgozarAndroid.testGeoRoute(q));
  const map = { DIRECT: '🟢 مستقیم (Direct)', PROXY: '🔵 تونل VPN (Proxy)', BLOCK: '🔴 مسدود (Block)' };
  document.getElementById('geoTestResult').textContent = (map[res.action] || res.action) + ' — ' + (res.reason || '');
}
function refreshLiveConns() {
  if (!window.ZirgozarAndroid) return;
  const list = JSON.parse(ZirgozarAndroid.getLiveConnections());
  const box = document.getElementById('liveConnsBox');
  box.replaceChildren();
  if (!list.length) {
    box.replaceChildren(mkEl('p', { css: 'font-size:11.5px;color:var(--muted);text-align:center;margin:6px 0;', text: 'هنوز اتصالی ثبت نشده است (پس از اتصال VPN دوباره بروزرسانی کنید).' }));
    return;
  }
  list.slice(0, 25).forEach(c => {
    const row = document.createElement('div');
    row.className = 'live-conn-row';
    const badgeCls = c.target === 'direct' ? 'tag-direct' : (c.target === 'block' ? 'tag-block' : 'tag-proxy');
    row.replaceChildren(
      mkEl('div', { css: 'min-width:0;flex:1;direction:ltr;text-align:left;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;' },
        mkEl('span', { css: 'color:#fff;font-weight:700;', text: c.host || '' }),
        mkEl('span', { css: 'color:var(--muted);font-size:9.5px;margin-left:5px;', text: c.time || '' })
      ),
      mkEl('span', { cls: 'rule-tag ' + badgeCls, text: c.target || '' }),
      mkEl('button', { cls: 'btn pill-nowrap btn-qd', css: 'padding:2px 6px !important;font-size:9.5px !important;', text: 'مستقیم' }),
      mkEl('button', { cls: 'btn pill-nowrap btn-qp', css: 'padding:2px 6px !important;font-size:9.5px !important;', text: 'تونل' })
    );
    row.querySelector('.btn-qd').onclick = () => { ZirgozarAndroid.quickRouteDomain(c.host, 'direct'); showToast(c.host + ' به مسیر مستقیم اضافه شد'); loadTraffic(); };
    row.querySelector('.btn-qp').onclick = () => { ZirgozarAndroid.quickRouteDomain(c.host, 'proxy'); showToast(c.host + ' به مسیر تونل اضافه شد'); loadTraffic(); };
    box.appendChild(row);
  });
}

let pwdModalAction = null;
function openPwdModal(title, desc, onConfirm) {
  pwdModalAction = onConfirm;
  document.getElementById('pwdModalTitle').textContent = title;
  document.getElementById('pwdModalDesc').textContent = desc;
  const inp = document.getElementById('pwdModalInput');
  inp.type = 'password';
  inp.value = '';
  document.getElementById('pwdModal').classList.add('open');
  setTimeout(() => inp.focus(), 50);
}
function closePwdModal() {
  pwdModalAction = null;
  document.getElementById('pwdModalInput').value = '';
  document.getElementById('pwdModal').classList.remove('open');
}
function togglePwdVisibility() {
  const inp = document.getElementById('pwdModalInput');
  inp.type = inp.type === 'password' ? 'text' : 'password';
}
function submitPwdModal() {
  const val = (document.getElementById('pwdModalInput').value || '').trim();
  const cb = pwdModalAction;
  closePwdModal();
  if (typeof cb === 'function') cb(val);
}
function applyUiMode(mode) {
  const isSimple = mode === 'simple';
  document.body.classList.toggle('simple-mode', isSimple);
  const b = document.getElementById('uiModeBtn');
  if (b) b.textContent = isSimple ? '✨ ساده' : '⚡ حرفه‌ای';
}
function toggleUiMode() {
  const next = document.body.classList.contains('simple-mode') ? 'pro' : 'simple';
  applyUiMode(next);
  saveForm(false);
  showToast(next === 'simple' ? 'حالت ساده و خلوت فعال شد ✨' : 'حالت حرفه‌ای با تمام ابزارها فعال شد ⚡');
}
function exportBackup() {
  if (!window.ZirgozarAndroid) return;
  openPwdModal(
    '🔒 رمزنگاری بکاپ (AES-256-GCM)',
    'برای رمزگذاری فایل بکاپ، رمز عبور وارد کنید (یا برای بکاپ معمولی خالی بگذارید و تایید بزنید):',
    (pwd) => { ZirgozarAndroid.exportBackupWithPassword(pwd); }
  );
}

function loadNetProfiles() {
  if (!window.ZirgozarAndroid) return;
  try {
    const p = JSON.parse(ZirgozarAndroid.getNetworkProfilesStatus());
    document.getElementById('curNetBadge').textContent = p.currentNetworkLabel || 'Wi-Fi';
    document.getElementById('autoNetSwitch').checked = !!p.autoSwitch;
    document.getElementById('wifiProfLbl').textContent = p.wifiProfile || 'ذخیره نشده';
    document.getElementById('mobProfLbl').textContent = p.mobileProfile || 'ذخیره نشده';
  } catch (e) {}
}
function toggleAutoNetSwitch() {
  if (!window.ZirgozarAndroid) return;
  ZirgozarAndroid.setAutoNetworkSwitch(document.getElementById('autoNetSwitch').checked);
  showToast('تنظیمات سوئیچ هوشمند شبکه ذخیره شد');
}
function saveNetProfile(netType) {
  saveForm(false);
  if (window.ZirgozarAndroid && ZirgozarAndroid.saveCurrentToNetworkProfile(netType)) {
    loadNetProfiles();
    showToast(netType === 'mobile' ? 'تنظیمات فعلی برای دیتای موبایل ذخیره شد' : 'تنظیمات فعلی برای Wi-Fi ذخیره شد');
  }
}

function loadUsageChart() {
  if (!window.ZirgozarAndroid) return;
  try {
    const d = JSON.parse(ZirgozarAndroid.getUsageAnalytics());
    document.getElementById('statToday').textContent = formatBytes(d.todayTotal || 0);
    document.getElementById('statMonth').textContent = formatBytes(d.monthTotal || 0);
    const days = d.last7Days || [];
    const maxVal = Math.max(1, ...days.map(x => x.total || 0));
    const chart = document.getElementById('usageChart');
    chart.replaceChildren();
    days.forEach(item => {
      const pct = Math.max(8, Math.round(((item.total || 0) / maxVal) * 100));
      const col = document.createElement('div');
      col.style.cssText = 'display:flex;flex-direction:column;align-items:center;gap:4px;height:100%;justify-content:flex-end;';
      col.replaceChildren(
        mkEl('div', { css: 'width:100%;max-width:26px;height:' + pct + '%;border-radius:7px 7px 3px 3px;background:linear-gradient(180deg,#38bdf8,#2563eb);', title: formatBytes(item.total || 0) }),
        mkEl('span', { css: 'font-size:9.5px;color:var(--muted);direction:ltr;', text: item.label || '' })
      );
      chart.appendChild(col);
    });
  } catch (e) {}
}
function clearUsageStats() {
  if (window.ZirgozarAndroid && ZirgozarAndroid.clearUsageAnalytics()) {
    loadUsageChart();
    showToast('آمار مصرف پاک شد');
  }
}

function showQrModal() {
  const link = document.getElementById('linkInput').value.trim();
  if (!link || !window.ZirgozarQR) return;
  const host = document.getElementById('qrSvgHost');
  host.replaceChildren();
  const svg = window.ZirgozarQR.svg(link, 230);
  if (svg) host.appendChild(svg);
  document.getElementById('qrModal').classList.add('open');
}

function copyShareLink() {
  const link = document.getElementById('linkInput').value.trim();
  if (navigator.clipboard) navigator.clipboard.writeText(link).then(() => showToast('لینک اشتراک کپی شد'));
}

function clearCache() { if (window.ZirgozarAndroid && ZirgozarAndroid.clearCache()) showToast('کش درگاه‌ها پاک شد'); }
function copyLogs() {
  const txt = document.getElementById('logBox').textContent;
  if (navigator.clipboard) navigator.clipboard.writeText(txt).then(() => showToast('متن کنسول کپی شد'));
}

function testPing() {
  if (!window.ZirgozarAndroid) return;
  document.getElementById('pingBadge').textContent = '...';
  ZirgozarAndroid.measurePingAsync();
}

function toggleConnect() {
  saveForm(false);
  if (window.ZirgozarAndroid) ZirgozarAndroid.toggleConnection();
}

function saveAndConnect() {
  saveForm(true);
  if (window.ZirgozarAndroid) {
    const st = JSON.parse(ZirgozarAndroid.getStatus(lastLogVer));
    if (st.status !== 'CONNECTED' && st.status !== 'CONNECTING') ZirgozarAndroid.toggleConnection();
  }
}

/* ---------- Endpoint Scan ---------- */
function openScanModal() {
  const payload = getFormPayload();
  document.getElementById('scanModal').classList.add('open');
  document.getElementById('scanEndpointResult').style.display = 'none';
  document.getElementById('scanConnectBtn').style.display = 'none';
  document.getElementById('scanStopBtn').disabled = false;
  document.getElementById('scanStatusMsg').textContent = 'در حال شروع اسکن اندپوینت...';
  document.getElementById('scanLogBox').textContent = 'Initializing Aether scanner...';

  if (window.ZirgozarAndroid) {
    ZirgozarAndroid.startEndpointScan(JSON.stringify(payload));
    if (scanTimer) clearInterval(scanTimer);
    scanTimer = setInterval(pollScan, 1000);
  }
}

function pollScan() {
  if (!window.ZirgozarAndroid) return;
  try {
    const s = JSON.parse(ZirgozarAndroid.getEndpointScanStatus());
    document.getElementById('scanStatusMsg').textContent = s.message || '';
    if (s.logs) { const box = document.getElementById('scanLogBox'); box.textContent = s.logs; box.scrollTop = box.scrollHeight; }
    if (s.state === 'found' && s.outer) {
      const ep = s.inner ? (s.outer + ' -> ' + s.inner) : s.outer;
      const pill = document.getElementById('scanEndpointResult');
      pill.textContent = 'Endpoint: ' + ep;
      pill.style.display = 'block';
      document.getElementById('peer').value = s.outer;
      document.getElementById('scanStopBtn').disabled = true;
      document.getElementById('scanConnectBtn').style.display = 'inline-block';
      loadInitial();
      clearInterval(scanTimer);
    } else if (s.state === 'error' || s.state === 'cancelled') {
      document.getElementById('scanStopBtn').disabled = true;
      clearInterval(scanTimer);
    }
  } catch (e) {}
}

function cancelScan() { if (window.ZirgozarAndroid) ZirgozarAndroid.cancelEndpointScan(); document.getElementById('scanStopBtn').disabled = true; }
function closeScanModal() { if (scanTimer) clearInterval(scanTimer); document.getElementById('scanModal').classList.remove('open'); }
function closeAndConnect() { closeScanModal(); saveAndConnect(); }

/* ---------- Subscriptions & Nodes ---------- */
function loadSubs() {
  if (!window.ZirgozarAndroid) return;
  subState = JSON.parse(ZirgozarAndroid.getSubscriptionsState());
  const srcBox = document.getElementById('subSourcesList');
  srcBox.replaceChildren();
  (subState.sources || []).forEach(s => {
    const isEn = s.enabled !== false;
    const card = document.createElement('div');
    card.className = 'sub-card';
    card.style.opacity = isEn ? '1' : '0.62';
    card.replaceChildren(
      mkEl('div', { cls: 'rule-head', css: 'align-items:center;' },
        mkEl('div', { css: 'display:flex;align-items:center;gap:8px;min-width:0;' },
          mkEl('strong', { css: 'font-size:13px;', text: s.name || '' }),
          mkEl('span', { cls: 'engine-badge', text: isEn ? (Number(s.nodeCount || 0) + ' سرور') : 'غیرفعال' })
        ),
        mkEl('label', { cls: 'switch', css: 'flex-shrink:0;' },
          mkEl('input', { type: 'checkbox', cls: 'sub-en-chk', checked: isEn }),
          mkEl('span', { cls: 'slider' })
        )
      ),
      mkEl('div', { css: 'font-size:10.5px;color:var(--muted);direction:ltr;text-align:left;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;margin-bottom:8px;', text: s.url || '' }),
      mkEl('div', { cls: 'btn-row' },
        mkEl('button', { cls: 'btn btn-primary btn-ref', disabled: !isEn, css: isEn ? '' : 'opacity:0.5;', text: '🔄 به‌روزرسانی' }),
        mkEl('button', { cls: 'btn btn-danger btn-del', css: 'flex:0 0 76px;', text: 'حذف' })
      )
    );
    card.querySelector('.sub-en-chk').onchange = (ev) => toggleSubEnabled(s.id, ev.target.checked);
    card.querySelector('.btn-ref').onclick = () => refreshSub(s.id);
    card.querySelector('.btn-del').onclick = () => deleteSub(s.id);
    srcBox.appendChild(card);
  });
  renderNodes();
}

function addSub() {
  const name = document.getElementById('subName').value.trim();
  const url = document.getElementById('subUrl').value.trim();
  if (!url) { showToast('لطفاً لینک اشتراک را وارد کنید'); return; }
  const btn = document.getElementById('addSubBtn');
  btn.disabled = true;
  btn.textContent = '⏳ در حال دریافت سرورها...';
  ZirgozarAndroid.addSubscriptionAsync(name, url);
}

function toggleSubEnabled(subId, enabled) {
  if (!window.ZirgozarAndroid) return;
  ZirgozarAndroid.toggleSubscription(subId, enabled);
  showToast(enabled ? 'اشتراک فعال شد (سرورها در لیست قرار گرفتند)' : 'اشتراک غیرفعال شد (سرورها از لیست مخفی شدند)');
  loadSubs();
}
function saveAetherToList() {
  if (!window.ZirgozarAndroid) return;
  saveForm(false);
  const raw = ZirgozarAndroid.saveCurrentAetherNode();
  if (raw) {
    const n = JSON.parse(raw);
    showToast('پروفایل Aether به لیست سرورها اضافه شد: ' + n.name);
    loadSubs();
  }
}
function refreshSub(subId) { showToast('در حال به‌روزرسانی اشتراک...'); ZirgozarAndroid.refreshSubscriptionAsync(subId); }
function deleteSub(subId) { ZirgozarAndroid.deleteSubscription(subId); showToast('اشتراک حذف شد'); loadSubs(); }
function clearNodes() { ZirgozarAndroid.clearAllNodes(); showToast('لیست سرورها پاک شد'); loadSubs(); }

function pingSingleNode(ev, nodeId, btn) {
  ev.stopPropagation();
  if (!window.ZirgozarAndroid) return;
  if (btn) { btn.disabled = true; btn.textContent = '⏳'; }
  ZirgozarAndroid.pingSingleNodeAsync(nodeId);
}
function togglePinNode(ev, nodeId) {
  ev.stopPropagation();
  if (!window.ZirgozarAndroid) return;
  const pinned = ZirgozarAndroid.toggleNodePin(nodeId);
  showToast(pinned ? 'سرور در بخش پین‌شده‌ها ذخیره شد ⭐' : 'سرور از پین‌شده‌ها خارج شد');
  loadSubs();
}

function buildNodeRow(n) {
  const isActive = subState.activeLink && subState.activeLink === n.link;
  const row = document.createElement('div');
  row.className = 'node-item' + (isActive ? ' active-node' : '');

  const pinBtn = document.createElement('button');
  pinBtn.type = 'button';
  pinBtn.className = 'pin-btn';
  pinBtn.style.cssText = 'background:none;border:none;font-size:16px;padding:2px 4px;cursor:pointer;line-height:1;color:' + (n.pinned ? '#fbbf24' : 'var(--muted)');
  pinBtn.title = 'پین کردن سرور';
  pinBtn.textContent = n.pinned ? '⭐' : '☆';
  pinBtn.onclick = (ev) => togglePinNode(ev, n.id);

  const meta = document.createElement('div');
  meta.className = 'node-meta';
  const nameDiv = document.createElement('div');
  nameDiv.className = 'node-name';
  nameDiv.textContent = (isActive ? '✅ ' : '') + (n.flag || '🌐') + ' ' + (n.name || '');
  const subDiv = document.createElement('div');
  subDiv.className = 'node-sub';
  subDiv.textContent = (n.host || '') + ':' + Number(n.port || 0);
  meta.appendChild(nameDiv);
  meta.appendChild(subDiv);

  const protoSpan = document.createElement('span');
  protoSpan.className = 'proto-tag';
  protoSpan.textContent = n.proto || '';

  const pingSpan = document.createElement('span');
  if (n.pingMs > 0) {
    const cls = n.pingMs < 450 ? 'ping-good' : (n.pingMs < 1100 ? 'ping-mid' : 'ping-bad');
    pingSpan.className = 'ping-tag ' + cls;
    pingSpan.textContent = Number(n.pingMs) + ' ms';
  } else {
    pingSpan.className = 'ping-tag';
    pingSpan.textContent = '—';
  }

  const spingBtn = document.createElement('button');
  spingBtn.type = 'button';
  spingBtn.className = 'sping-btn';
  spingBtn.style.cssText = 'background:rgba(56,189,248,0.12);border:1px solid rgba(56,189,248,0.3);border-radius:8px;padding:3px 6px;font-size:12px;cursor:pointer;color:#7dd3fc;line-height:1;';
  spingBtn.title = 'تست پینگ واقعی همین سرور';
  spingBtn.textContent = '📶';
  spingBtn.onclick = (ev) => pingSingleNode(ev, n.id, ev.currentTarget);

  row.appendChild(pinBtn);
  row.appendChild(meta);
  row.appendChild(protoSpan);
  row.appendChild(pingSpan);
  row.appendChild(spingBtn);
  row.onclick = () => chooseNode(n.id);
  return row;
}

function renderNodes() {
  const list = subState.nodes || [];
  document.getElementById('nodeCountBadge').textContent = list.length;
  const q = (document.getElementById('nodeSearch').value || '').toLowerCase();
  const filtered = q ? list.filter(n => (n.name || '').toLowerCase().includes(q) || (n.host || '').toLowerCase().includes(q)) : list;
  const box = document.getElementById('nodesList');
  box.replaceChildren();
  if (!filtered.length) {
    box.replaceChildren(mkEl('p', { css: 'font-size:12px;color:var(--muted);text-align:center;', text: 'سروری یافت نشد.' }));
    return;
  }

  const srcNameMap = {};
  (subState.sources || []).forEach(s => { srcNameMap[s.id] = s.name; });

  const groups = [];
  const pinnedNodes = filtered.filter(n => !!n.pinned);
  if (pinnedNodes.length) {
    groups.push({ key: '__pinned__', title: '⭐ سرورهای پین‌شده (محبوب)', items: pinnedNodes });
  }

  const bySub = {};
  const subOrder = [];
  filtered.forEach(n => {
    const sid = n.subId || 'manual';
    if (!bySub[sid]) { bySub[sid] = []; subOrder.push(sid); }
    bySub[sid].push(n);
  });

  subOrder.forEach(sid => {
    let title = srcNameMap[sid] || '📥 سرورهای دستی / سایر';
    if (sid === 'aether_builtin') title = '🛡️ پروفایل‌های داخلی Aether';
    else if (sid === 'patterniha_free') title = '🔥 اکانت‌های رایگان پترنیها';
    groups.push({ key: sid, title: title, items: bySub[sid] });
  });

  groups.forEach(g => {
    const isCollapsed = !!collapsedGroups[g.key] && !q;
    const hdr = document.createElement('div');
    hdr.style.cssText = 'display:flex;align-items:center;justify-content:space-between;padding:7px 10px;margin:8px 0 5px 0;background:rgba(30,41,59,0.72);border:1px solid var(--border);border-radius:11px;cursor:pointer;user-select:none;';
    hdr.replaceChildren(mkEl('span', { css: 'font-size:12px;font-weight:800;color:#e2e8f0;', text: (isCollapsed ? '▸ ' : '▾ ') + (g.title || '') }), mkEl('span', { cls: 'engine-badge', text: String(g.items.length) }));
    hdr.onclick = () => { collapsedGroups[g.key] = !collapsedGroups[g.key]; renderNodes(); };
    box.appendChild(hdr);
    if (!isCollapsed) {
      g.items.forEach(n => box.appendChild(buildNodeRow(n)));
    }
  });
}

function chooseNode(nodeId) {
  const raw = ZirgozarAndroid.activateNode(nodeId);
  if (raw) {
    const n = JSON.parse(raw);
    loadInitial();
    loadSubs();
    showToast('سرور انتخاب شد: ' + n.name);
    switchTab('home');
  }
}

function pingAllNodes() {
  const btn = document.getElementById('pingAllBtn');
  btn.disabled = true;
  btn.textContent = '⏳ در حال تست پینگ...';
  ZirgozarAndroid.pingAllNodesAsync();
}

function pickFastestNode() {
  const btn = document.getElementById('fastestBtn');
  btn.disabled = true;
  btn.textContent = '⏳ در حال یافتن سریع‌ترین...';
  ZirgozarAndroid.selectFastestNodeAsync();
}

/* ---------- Per-App Split Tunneling (Async) ---------- */
function loadInstalledApps() {
  if (!window.ZirgozarAndroid) return;
  const incSys = document.getElementById('showSysApps').checked;
  ZirgozarAndroid.getInstalledAppsAsync(incSys);
}

function onSplitModeChange() {
  const mode = document.getElementById('splitMode').value;
  ZirgozarAndroid.setSplitTunnelMode(mode);
  document.getElementById('splitAppsContainer').style.display = mode !== 'all' ? 'block' : 'none';
  if (mode !== 'all' && !allInstalledApps.length) loadInstalledApps();
  showToast('حالت اسپلیت تونلینگ ذخیره شد');
}

function filterApps() {
  const q = (document.getElementById('appSearchInput').value || '').toLowerCase();
  const list = q ? allInstalledApps.filter(a => (a.label || '').toLowerCase().includes(q) || (a.pkg || '').toLowerCase().includes(q)) : allInstalledApps;
  const box = document.getElementById('appsList');
  box.replaceChildren();
  if (!list.length) {
    box.replaceChildren(mkEl('p', { css: 'font-size:12px;color:var(--muted);text-align:center;', text: 'برنامه‌ای یافت نشد.' }));
    return;
  }
  list.forEach(a => {
    const row = document.createElement('label');
    row.className = 'app-row';
    row.replaceChildren(
      a.icon ? mkEl('img', { src: a.icon, alt: '' }) : null,
      mkEl('div', { cls: 'app-info' },
        mkEl('strong', { text: a.label || '' }),
        mkEl('small', { text: a.pkg || '' })
      ),
      mkEl('input', { type: 'checkbox', checked: !!a.selected })
    );
    row.querySelector('input').onchange = (ev) => onToggleApp(a.pkg, ev.target.checked);
    box.appendChild(row);
  });
}

function onToggleApp(pkg, checked) {
  const count = ZirgozarAndroid.toggleSplitApp(pkg, checked);
  document.getElementById('splitCountBadge').textContent = count + ' برنامه';
  const item = allInstalledApps.find(x => x.pkg === pkg);
  if (item) item.selected = checked;
}

function autoSelectIranApps() {
  const count = ZirgozarAndroid.autoSelectIranianApps();
  showToast(count + ' برنامه ایرانی و بانکی انتخاب شد');
  loadInstalledApps();
}

function clearSplitApps() {
  ZirgozarAndroid.clearSplitSelection();
  showToast('انتخاب برنامه‌ها پاک شد');
  loadInstalledApps();
}

/* ---------- Traffic Management ---------- */
function loadTraffic() {
  if (!window.ZirgozarAndroid) return;
  trafficState = JSON.parse(ZirgozarAndroid.getTrafficSettings());
  document.getElementById('routeIr').checked = !!trafficState.routeIr;
  document.getElementById('blockAds').checked = !!trafficState.blockAds;
  document.getElementById('blockTorrent').checked = !!trafficState.blockTorrent;
  document.getElementById('routeGames').checked = !!trafficState.routeGames;
  document.getElementById('blockQuic').value = trafficState.blockQuic || 'auto';
  document.getElementById('geoSource').value = trafficState.geoSource || 'chocolate4u_lite';
  renderTrafficLists();
}

function renderTrafficLists() {
  if (!trafficState) return;
  const domBox = document.getElementById('directDomChips');
  domBox.replaceChildren();
  (trafficState.directDomains || []).forEach((d, idx) => {
    const sp = document.createElement('span');
    sp.className = 'chip';
    sp.replaceChildren(document.createTextNode(d || ''), mkEl('button', { text: '×' }));
    sp.querySelector('button').onclick = () => removeDirectDom(idx);
    domBox.appendChild(sp);
  });

  const ipBox = document.getElementById('directIpChips');
  ipBox.replaceChildren();
  (trafficState.directIps || []).forEach((ip, idx) => {
    const sp = document.createElement('span');
    sp.className = 'chip';
    sp.replaceChildren(document.createTextNode(ip || ''), mkEl('button', { text: '×' }));
    sp.querySelector('button').onclick = () => removeDirectIp(idx);
    ipBox.appendChild(sp);
  });

  const srBox = document.getElementById('shuntList');
  srBox.replaceChildren();
  const actionLabels = { proxy: ['تونل (Proxy)', 'tag-proxy'], direct: ['مستقیم (Direct)', 'tag-direct'], block: ['مسدود (Block)', 'tag-block'] };
  (trafficState.shuntRules || []).forEach((r, idx) => {
    const lbl = actionLabels[r.action] || [r.action, 'tag-proxy'];
    const div = document.createElement('div');
    div.className = 'rule-item';
    div.replaceChildren(
      mkEl('div', { cls: 'rule-head' },
        mkEl('strong', { css: 'font-size:12.5px;', text: r.remarks || '' }),
        mkEl('div', null,
          mkEl('span', { cls: 'rule-tag ' + lbl[1], text: lbl[0] || '' }),
          mkEl('button', { cls: 'btn btn-danger btn-del-sr', css: 'padding:2px 8px;margin-right:4px;', text: 'حذف' })
        )
      ),
      mkEl('div', { css: 'font-size:11px;color:var(--muted);direction:ltr;text-align:left;', text: (r.domains || []).join(', ') })
    );
    div.querySelector('.btn-del-sr').onclick = () => removeShuntRule(idx);
    srBox.appendChild(div);
  });
}

function saveTraffic(silent) {
  if (!trafficState) trafficState = JSON.parse(ZirgozarAndroid.getTrafficSettings());
  trafficState.routeIr = document.getElementById('routeIr').checked;
  trafficState.blockAds = document.getElementById('blockAds').checked;
  trafficState.blockTorrent = document.getElementById('blockTorrent').checked;
  trafficState.routeGames = document.getElementById('routeGames').checked;
  trafficState.blockQuic = document.getElementById('blockQuic').value;
  trafficState.geoSource = document.getElementById('geoSource').value;
  ZirgozarAndroid.saveTrafficSettings(JSON.stringify(trafficState));
  if (!silent) showToast('تنظیمات ترافیک ذخیره شد');
}

function addDirectDom() {
  const inp = document.getElementById('newDirectDom');
  const v = inp.value.trim();
  if (!v) return;
  trafficState.directDomains = (trafficState.directDomains || []).concat([v]);
  inp.value = '';
  renderTrafficLists();
  saveTraffic();
}
function removeDirectDom(idx) { trafficState.directDomains.splice(idx, 1); renderTrafficLists(); saveTraffic(); }

function addDirectIp() {
  const inp = document.getElementById('newDirectIp');
  const v = inp.value.trim();
  if (!v) return;
  trafficState.directIps = (trafficState.directIps || []).concat([v]);
  inp.value = '';
  renderTrafficLists();
  saveTraffic();
}
function removeDirectIp(idx) { trafficState.directIps.splice(idx, 1); renderTrafficLists(); saveTraffic(); }

function addShuntRule() {
  const name = document.getElementById('srName').value.trim();
  const action = document.getElementById('srAction').value;
  const domRaw = document.getElementById('srDomains').value;
  if (!name || !domRaw.trim()) { showToast('نام قانون و حداقل یک دامنه را وارد کنید'); return; }
  const domains = domRaw.split(/[,\n]+/).map(s => s.trim()).filter(Boolean);
  trafficState.shuntRules = (trafficState.shuntRules || []).concat([{ id: 'sr_' + Date.now(), remarks: name, action: action, domains: domains, ips: [] }]);
  document.getElementById('srName').value = '';
  document.getElementById('srDomains').value = '';
  renderTrafficLists();
  saveTraffic();
}
function removeShuntRule(idx) { trafficState.shuntRules.splice(idx, 1); renderTrafficLists(); saveTraffic(); }

function refreshGeoStatus() {
  if (!window.ZirgozarAndroid) return;
  const g = JSON.parse(ZirgozarAndroid.getGeoStatus());
  const ipStr = g.geoipPresent ? `✅ GeoIP (${formatBytes(g.geoipSize)})` : '❌ GeoIP دانلود نشده';
  const siteStr = g.geositePresent ? `✅ Geosite ${esc(g.geositeEdition)} (${formatBytes(g.geositeSize)})` : '❌ Geosite دانلود نشده';
  document.getElementById('geoStatusBox').textContent = ipStr + '  |  ' + siteStr;
}

function updateGeo() {
  const btn = document.getElementById('geoUpdateBtn');
  btn.disabled = true;
  btn.textContent = '⏳ در حال دانلود از گیت‌هاب...';
  ZirgozarAndroid.updateGeoFilesAsync(document.getElementById('geoSource').value);
}

/* ---------- Core Manager (Async) ---------- */
function loadCores() {
  if (!window.ZirgozarAndroid) return;
  const list = JSON.parse(ZirgozarAndroid.getCoresStatus());
  const box = document.getElementById('coresList');
  box.replaceChildren();
  list.forEach(c => {
    const card = document.createElement('div');
    card.className = 'core-card';
    card.replaceChildren(
      mkEl('div', { cls: 'rule-head' },
        mkEl('div', null,
          mkEl('strong', { css: 'font-size:13.5px;', text: c.name || '' }),
          mkEl('span', { css: 'font-size:10px;color:var(--muted);margin-right:6px;', text: '(' + (c.arch || '') + ')' })
        ),
        mkEl('span', { cls: 'ver-pill', text: c.version || '' })
      ),
      mkEl('div', { css: 'font-size:11.5px;color:var(--muted);margin-bottom:9px;', text: c.role || '' }),
      mkEl('button', { cls: 'btn btn-primary btn-upd', css: 'width:100%;', text: '🔄 بررسی آخرین نسخه و آپدیت ' + (c.name || '') })
    );
    const btn = card.querySelector('.btn-upd');
    btn.onclick = () => {
      btn.disabled = true;
      btn.textContent = '⏳ در حال اتصال به گیت‌هاب...';
      ZirgozarAndroid.updateCoreAsync(c.id);
    };
    box.appendChild(card);
  });
}

/* ---------- Live Telemetry Polling ---------- */
function pollStatus() {
  if (!window.ZirgozarAndroid || document.hidden) return;
  try {
    const st = JSON.parse(ZirgozarAndroid.getStatus(lastLogVer));
    const lbl = document.getElementById('powerLabel');
    const txt = document.getElementById('statusText');

    document.body.classList.remove('is-connected', 'is-connecting');
    const pBtn = document.getElementById('pauseBtn');
    const pLbl = document.getElementById('pauseLbl');
    if (st.status === 'CONNECTED') {
      document.body.classList.add('is-connected');
      lbl.textContent = 'قطع اتصال';
      if (pBtn && !st.isProxyOnly) {
        pBtn.style.display = 'flex';
        if (pLbl) pLbl.textContent = st.isPaused ? 'ادامه فوری' : 'توقف موقت';
      }
    } else {
      if (pBtn) pBtn.style.display = 'none';
      if (st.status === 'CONNECTING') {
        document.body.classList.add('is-connecting');
        lbl.textContent = 'توقف';
      } else {
        lbl.textContent = 'اتصال';
      }
    }

    txt.textContent = st.message || 'آماده اتصال به شبکه آزاد';
    document.getElementById('uptimeText').textContent = formatDuration(st.uptimeSec);
  const hp = document.getElementById('healthScorePill');
  if (hp) {
    if (st.status === 'CONNECTED') {
      let score = 50;
      if (!st.isPaused) score += 10;
      if (st.exitIpInfo) score += 15;
      if (document.getElementById('dnsMode') && document.getElementById('dnsMode').value !== 'plain') score += 10;
      if (document.getElementById('ipv6Protect') && document.getElementById('ipv6Protect').checked) score += 10;
      if (st.lastPingMs > 0 && st.lastPingMs < 600) score += 5; else if (!st.isPaused) score += 3;
      score = Math.min(100, score);
      hp.style.display = 'inline-block';
      hp.textContent = (score >= 85 ? '💚 سلامت: ' : '💛 سلامت: ') + score + '/100';
      hp.style.color = score >= 85 ? '#6ee7b7' : '#fcd34d';
    } else {
      hp.style.display = 'none';
    }
  }
  const rv = document.getElementById('routeVisualizer');
  if (rv) {
    if (st.status === 'CONNECTED') {
      rv.style.display = 'block';
      const rc = document.getElementById('rvCore');
      const re = document.getElementById('rvExit');
      if (rc) rc.textContent = (st.activeEngine || 'Aether').toUpperCase();
      if (re) re.textContent = st.exitIpInfo ? st.exitIpInfo.split('•')[0].trim() : 'Tunnel';
    } else {
      rv.style.display = 'none';
    }
  }
    document.getElementById('rxSpeed').textContent = formatBytes(st.rxSpeedBps) + '/s';
    document.getElementById('txSpeed').textContent = formatBytes(st.txSpeedBps) + '/s';
    document.getElementById('rxTotal').textContent = 'کل: ' + formatBytes(st.rxBytes);
    document.getElementById('txTotal').textContent = 'کل: ' + formatBytes(st.txBytes);

    const exitBox = document.getElementById('exitIpBanner');
    if (st.exitIpInfo) {
      exitBox.style.display = 'block';
      exitBox.textContent = 'Exit -> ' + st.exitIpInfo;
    } else {
      exitBox.style.display = 'none';
    }
    const lanBox = document.getElementById('lanBanner');
    const lanWrap = document.getElementById('lanBoxWrap');
    if (st.lanProxyInfo) {
      if (lanWrap) lanWrap.style.display = 'flex';
      lanBox.style.display = 'block';
      lanBox.textContent = 'Hotspot Proxy -> ' + st.lanProxyInfo;
      window._lastLanProxy = st.lanProxyInfo;
    } else {
      if (lanWrap) lanWrap.style.display = 'none';
      lanBox.style.display = 'none';
      window._lastLanProxy = '';
    }

    if (st.lastPingMs && st.lastPingMs > 0) document.getElementById('pingBadge').textContent = st.lastPingMs + ' ms';
    if (typeof st.logVer === 'number') lastLogVer = st.logVer;
    if (st.logs !== undefined) {
      const box = document.getElementById('logBox');
      const atBottom = box.scrollHeight - box.scrollTop <= box.clientHeight + 30;
      const logLines = String(st.logs || '').split('\n');
      box.textContent = logLines.length > 100 ? logLines.slice(-100).join('\n') : st.logs;
      if (atBottom) box.scrollTop = box.scrollHeight;
    }
  } catch (e) {}
}

loadInitial();
loadNetProfiles();
let statusTimer = null;
function startStatusPolling() {
  if (statusTimer) return;
  pollStatus();
  let _lastPollTs = 0;
function adaptivePollTick() {
  if (document.hidden) return;
  const now = Date.now();
  const gap = (window._lastVpnStatus === 'CONNECTED' || window._lastVpnStatus === 'CONNECTING') ? 1500 : 4000;
  if (now - _lastPollTs < gap) return;
  _lastPollTs = now;
  pollStatus();
}
statusTimer = setInterval(adaptivePollTick, 1500);
document.addEventListener('visibilitychange', () => { if (!document.hidden) { _lastPollTs = 0; pollStatus(); } });
}
function stopStatusPolling() {
  if (statusTimer) {
    clearInterval(statusTimer);
    statusTimer = null;
  }
  if (scanTimer) {
    clearInterval(scanTimer);
    scanTimer = null;
  }
}
document.addEventListener('visibilitychange', () => {
  if (document.hidden) {
    stopStatusPolling();
  } else {
    startStatusPolling();
  }
});
startStatusPolling();


function toggleAppLang() {
  if (!window.SoomaliI18n) return;
  const next = window.SoomaliI18n.getLang() === 'en' ? 'fa' : 'en';
  window.SoomaliI18n.apply(next);
  saveForm(false);
  showToast(next === 'en' ? 'Language switched to English 🌐' : 'زبان برنامه به فارسی تغییر یافت 🌐');
}

function triggerSmartWaterfall() {
  if (!window.ZirgozarAndroid) return;
  const raw = ZirgozarAndroid.smartWaterfallConnect();
  if (raw) {
    try {
      const res = JSON.parse(raw);
      if (res.config) applyConfigToUi(JSON.parse(res.config));
      showToast('🪄 اتصال جادویی: ' + (res.stageName || '') + ' — ' + (res.detail || ''));
    } catch (e) {}
  }
}

function refreshIspHint() {
  if (!window.ZirgozarAndroid || !ZirgozarAndroid.getIspTuningInfo) return;
  try {
    const isp = JSON.parse(ZirgozarAndroid.getIspTuningInfo() || '{}');
    const el = document.getElementById('ispTuneHint');
    if (el && isp.displayName) {
      el.textContent = 'اپراتور فعلی: ' + isp.displayName + ' • Fragment ' + isp.fragmentLength + ' • MTU ' + isp.mtu;
    }
  } catch (e) {}
}

function runEmergencyMirrors() {
  if (!window.ZirgozarAndroid) return;
  const b = document.getElementById('emergencyMirrorBtn');
  if (b) { b.disabled = true; b.textContent = '⏳ در حال دریافت...'; }
  ZirgozarAndroid.fetchEmergencyMirrors();
}

function runRealQualityCheck() {
  if (!window.ZirgozarAndroid) return;
  const qb = document.getElementById('qualityBadge');
  if (qb) qb.textContent = '⏳ در حال سنجش AI و یوتیوب...';
  ZirgozarAndroid.evaluateRealQuality();
}

function openHotspotQr() {
  const info = window._lastLanProxy || '';
  if (!info) { showToast('ابتدا هات‌اسپات پروکسی را فعال و متصل کنید.'); return; }
  if (typeof showQrModal === 'function') {
    showQrModal('📡 اشتراک‌گذاری هات‌اسپات امن', info);
  } else {
    ZirgozarAndroid.copyText(info);
    showToast('آدرس پروکسی هات‌اسپات کپی شد: ' + info);
  }
}

function openWindowsSyncQr() {
  if (!window.ZirgozarAndroid) return;
  openPwdModal(
    '💻 همگام‌سازی آنی گوشی ↔ ویندوز (AES-256-GCM)',
    'یک رمز عبور برای بسته همگام‌سازی ویندوز وارد کنید (یا خالی بگذارید):',
    (pwd) => {
      const bundle = ZirgozarAndroid.generateWindowsSyncBundle(pwd || '');
      if (!bundle) { showToast('خطا در ساخت بسته همگام‌سازی.'); return; }
      ZirgozarAndroid.copyText(bundle);
      if (bundle.length <= 1600 && typeof showQrModal === 'function') {
        showQrModal('💻 QR همگام‌سازی ویندوز', bundle);
      } else {
        showToast('بسته همگام‌سازی رمزنگاری‌شده ویندوز در کلیپ‌بورد کپی شد ✅');
      }
    }
  );
}

function connectLayer2Worker() {
  if (!window.ZirgozarAndroid) return;
  saveForm(false);
  const raw = ZirgozarAndroid.connectWorkerXhttpLayer();
  if (raw) {
    try {
      const r = JSON.parse(raw);
      if (!r.ok) { showToast(r.message || 'خطا در اتصال لایه ۲'); return; }
      if (r.config) applyConfigToUi(JSON.parse(r.config));
      showToast('⚡ لایه ۲ فعال شد — IP تمیز ' + (r.cleanIp || '') + ' روی Worker شما ست شد.');
    } catch (e) {}
  }
}

function connectLayer4Tor() {
  if (!window.ZirgozarAndroid) return;
  saveForm(false);
  const raw = ZirgozarAndroid.connectTorSurvivalLayer();
  if (raw) {
    try {
      const r = JSON.parse(raw);
      if (!r.ok) { showToast(r.message || 'خطا در اتصال لایه ۴'); return; }
      if (r.config) applyConfigToUi(JSON.parse(r.config));
      showToast('🧅 لایه ۴ فعال شد — در حال اتصال از طریق Tor Snowflake / WebTunnel...');
    } catch (e) {}
  }
}

function renderAutoRescueResults(items) {
  const box = document.getElementById('autoRescueResults');
  if (!box) return;
  if (!items || !items.length) {
    box.style.display = 'none';
    box.replaceChildren();
    return;
  }
  box.style.display = 'flex';
  const nodes = items.map(it => {
    const pingTxt = it.pingMs > 0 ? (it.pingMs + ' ms') : 'فعال';
    const connBtn = mkEl('button', {
      type: 'button',
      cls: 'btn',
      css: 'padding:5px 9px;font-size:11px;font-weight:800;color:#fff;border-color:rgba(16,185,129,0.65);background:rgba(16,185,129,0.35);',
      text: '⚡ اتصال'
    });
    connBtn.onclick = () => selectAutoRescueOption(it.id);

    const subBtn = mkEl('button', {
      type: 'button',
      cls: 'btn',
      css: 'padding:5px 8px;font-size:10.5px;font-weight:700;color:#7dd3fc;border-color:rgba(56,189,248,0.45);background:rgba(56,189,248,0.14);',
      text: '➕ اشتراک'
    });
    subBtn.onclick = () => saveRescueToSubs(it.id, subBtn);

    return mkEl('div', {
      css: 'width:100%;display:flex;align-items:center;justify-content:space-between;gap:8px;padding:8px 10px;border-radius:12px;border:1px solid rgba(16,185,129,0.5);background:rgba(16,185,129,0.12);text-align:right;'
    },
      mkEl('div', { css: 'min-width:0;flex:1;' },
        mkEl('div', { css: 'font-size:12px;font-weight:800;color:#6ee7b7;', text: '✅ ' + (it.title || '') }),
        mkEl('div', { css: 'font-size:10px;color:#cbd5e1;direction:ltr;text-align:right;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;', text: it.detail || '' })
      ),
      mkEl('div', { css: 'display:flex;align-items:center;gap:5px;flex-shrink:0;' },
        mkEl('span', { css: 'font-size:10.5px;font-weight:700;color:#fcd34d;direction:ltr;', text: pingTxt }),
        subBtn,
        connBtn
      )
    );
  });
  box.replaceChildren(...nodes);
}

function selectAutoRescueOption(optId) {
  if (!window.ZirgozarAndroid) return;
  window._autoRescueActive = false;
  const btn = document.getElementById('autoRescueBtn');
  if (btn) btn.textContent = '🆘 شکارچی خودکار اینترنت آزاد (Auto-Rescue)';
  const raw = ZirgozarAndroid.connectAutoRescueOption(optId);
  if (raw) {
    try {
      const r = JSON.parse(raw);
      if (r.config) applyConfigToUi(JSON.parse(r.config));
      const stEl = document.getElementById('autoRescueStatus');
      if (stEl) {
        stEl.style.display = 'block';
        stEl.style.color = r.ok ? '#6ee7b7' : '#fda4af';
        stEl.textContent = r.message || '';
      }
      showToast(r.message || 'در حال اتصال...');
    } catch (e) {}
  }
}

function toggleAutoRescue() {
  if (!window.ZirgozarAndroid) return;
  const btn = document.getElementById('autoRescueBtn');
  const stEl = document.getElementById('autoRescueStatus');
  const resBox = document.getElementById('autoRescueResults');
  if (window._autoRescueActive) {
    window._autoRescueActive = false;
    ZirgozarAndroid.stopAutoRescue();
    if (btn) btn.textContent = '🆘 شکارچی خودکار اینترنت آزاد (Auto-Rescue)';
    return;
  }
  window._autoRescueActive = true;
  if (btn) btn.textContent = '⏹️ توقف تست خودکار...';
  if (resBox) { resBox.style.display = 'none'; resBox.replaceChildren(); }
  if (stEl) {
    stEl.style.display = 'block';
    stEl.style.color = '#fcd34d';
    stEl.textContent = '⏳ در حال تست تمام روش‌ها (با پروب واقعی Remote-DNS)...';
  }
  const firstWinEl = document.getElementById('sosFirstWinToggle');
  const stopOnFirst = !!(firstWinEl && firstWinEl.checked);
  if (typeof ZirgozarAndroid.startAutoRescueFast === 'function') ZirgozarAndroid.startAutoRescueFast(stopOnFirst);
  else ZirgozarAndroid.startAutoRescue();
}

function renderAetherForgeResults(items) {
  const box = document.getElementById('aetherForgeResults');
  if (!box) return;
  if (!items || !items.length) {
    box.style.display = 'none';
    box.replaceChildren();
    return;
  }
  box.style.display = 'flex';
  const cards = items.map((it, idx) => {
    const pingTxt = it.pingMs > 0 ? (it.pingMs + ' ms') : 'فعال';
    const rankBadge = idx === 0 ? '🏆 سریع‌ترین' : ('#' + (idx + 1));
    const connectBtn = mkEl('button', {
      type: 'button',
      cls: 'btn',
      css: 'padding:5px 10px;font-size:11px;font-weight:800;color:#fff;border-color:rgba(16,185,129,0.65);background:rgba(16,185,129,0.32);',
      text: '⚡ اتصال'
    });
    connectBtn.onclick = () => connectForgedAether(it.id);

    const copyBtn = mkEl('button', {
      type: 'button',
      cls: 'btn',
      css: 'padding:5px 8px;font-size:10.5px;color:#cbd5e1;border-color:rgba(148,163,184,0.35);background:rgba(15,23,42,0.55);',
      text: '📋 کپی'
    });
    copyBtn.onclick = () => {
      if (it.shareLink && window.ZirgozarAndroid) {
        ZirgozarAndroid.copyText(it.shareLink);
        showToast('لینک کانفیگ اتر کپی شد ✅');
      }
    };

    const saveSubBtn = mkEl('button', {
      type: 'button',
      cls: 'btn',
      css: 'padding:5px 8px;font-size:10.5px;font-weight:700;color:#7dd3fc;border-color:rgba(56,189,248,0.45);background:rgba(56,189,248,0.14);',
      text: '➕ اشتراک'
    });
    saveSubBtn.onclick = () => saveForgedToSubs(it.id, saveSubBtn);

    return mkEl('div', {
      css: 'display:flex;align-items:center;justify-content:space-between;gap:8px;padding:8px 10px;border-radius:12px;border:1px solid rgba(56,189,248,0.4);background:rgba(15,23,42,0.72);text-align:right;'
    },
      mkEl('div', { css: 'min-width:0;flex:1;' },
        mkEl('div', { css: 'display:flex;align-items:center;gap:6px;flex-wrap:wrap;' },
          mkEl('span', { css: 'font-size:10px;font-weight:800;color:#fde68a;background:rgba(245,158,11,0.2);padding:1px 6px;border-radius:6px;', text: rankBadge }),
          mkEl('span', { css: 'font-size:12px;font-weight:800;color:#6ee7b7;', text: it.title || '' })
        ),
        mkEl('div', { css: 'font-size:10px;color:#cbd5e1;margin-top:3px;direction:ltr;text-align:right;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;', text: it.subtitle || '' })
      ),
      mkEl('div', { css: 'display:flex;align-items:center;gap:4px;flex-shrink:0;flex-wrap:wrap;justify-content:flex-end;' },
        mkEl('span', { css: 'font-size:10.5px;font-weight:700;color:#fcd34d;direction:ltr;', text: pingTxt }),
        saveSubBtn,
        copyBtn,
        connectBtn
      )
    );
  });
  box.replaceChildren(...cards);
}

function connectForgedAether(forgeId) {
  if (!window.ZirgozarAndroid) return;
  window._aetherForgeActive = false;
  const btn = document.getElementById('aetherForgeBtn');
  if (btn) btn.textContent = '🛡️ تست جامع WARP و WireGuard (شکار خودکار بهترین‌ها)';
  const raw = ZirgozarAndroid.connectForgedAetherConfig(forgeId);
  if (raw) {
    try {
      const r = JSON.parse(raw);
      if (r.config) applyConfigToUi(JSON.parse(r.config));
      const stEl = document.getElementById('aetherForgeStatus');
      if (stEl) {
        stEl.style.display = 'block';
        stEl.style.color = r.ok ? '#6ee7b7' : '#fda4af';
        stEl.textContent = r.message || '';
      }
      showToast(r.message || 'در حال اتصال...');
    } catch (e) {}
  }
}

function toggleAetherForge() {
  if (!window.ZirgozarAndroid) return;
  const btn = document.getElementById('aetherForgeBtn');
  const stEl = document.getElementById('aetherForgeStatus');
  const resBox = document.getElementById('aetherForgeResults');
  if (window._aetherForgeActive) {
    window._aetherForgeActive = false;
    ZirgozarAndroid.stopAetherForge();
    if (btn) btn.textContent = '🛡️ تست جامع WARP و WireGuard (شکار خودکار بهترین‌ها)';
    return;
  }
  window._aetherForgeActive = true;
  if (btn) btn.textContent = '⏹️ توقف تست جامع WARP/WG...';
  if (resBox) { resBox.style.display = 'none'; resBox.replaceChildren(); }
  if (stEl) {
    stEl.style.display = 'block';
    stEl.style.color = '#7dd3fc';
    stEl.textContent = '⏳ در حال پیش‌فیلتر IPهای تمیز و تست جامع حالت‌های WARP و WireGuard...';
  }
  const psiTorEl = document.getElementById('forgeIncludePsiTorToggle');
  const includePsiTor = psiTorEl ? !!psiTorEl.checked : true;
  if (typeof ZirgozarAndroid.startAetherForgeWithOptions === 'function') {
    ZirgozarAndroid.startAetherForgeWithOptions(includePsiTor);
  } else {
    ZirgozarAndroid.startAetherForge();
  }
}

function renderWarmPoolList(activePeerOverride) {
  if (!window.ZirgozarAndroid) return;
  const listEl = document.getElementById('warmPoolList');
  const cntEl = document.getElementById('warmPoolCount');
  if (!listEl) return;
  try {
    const raw = ZirgozarAndroid.getWarmPoolList();
    const pool = JSON.parse(raw || '[]');
    const peerInp = document.getElementById('peer');
    const activePeer = (activePeerOverride !== undefined ? activePeerOverride : (peerInp ? peerInp.value : '')).trim();
    if (cntEl) cntEl.textContent = pool.length + ' مورد';
    if (!pool.length) {
      listEl.replaceChildren(mkEl('span', { css: 'font-size:10.5px;color:var(--muted);', text: 'لیست خالی است.' }));
      return;
    }
    const chips = pool.map(ep => {
      const isAct = activePeer && activePeer === ep;
      const pickBtn = mkEl('button', {
        type: 'button',
        css: 'border:none;background:transparent;color:' + (isAct ? '#6ee7b7' : '#e2e8f0') + ';font-size:10.5px;font-weight:' + (isAct ? '800' : '600') + ';direction:ltr;cursor:pointer;padding:0;',
        text: (isAct ? '● ' : '') + ep
      });
      pickBtn.onclick = () => pickWarmEndpoint(ep);

      const delBtn = mkEl('button', {
        type: 'button',
        css: 'border:none;background:transparent;color:#fda4af;font-size:12px;font-weight:800;cursor:pointer;padding:0 2px;line-height:1;',
        title: 'حذف از لیست',
        text: '×'
      });
      delBtn.onclick = () => deleteWarmEndpoint(ep);

      return mkEl('div', {
        css: 'display:inline-flex;align-items:center;gap:5px;padding:4px 8px;border-radius:9px;border:1px solid ' + (isAct ? 'rgba(16,185,129,0.65)' : 'rgba(148,163,184,0.28)') + ';background:' + (isAct ? 'rgba(16,185,129,0.16)' : 'rgba(15,23,42,0.72)') + ';'
      }, pickBtn, delBtn);
    });
    listEl.replaceChildren(...chips);
  } catch (e) {}
}

function pickWarmEndpoint(ep) {
  if (!window.ZirgozarAndroid) return;
  const raw = ZirgozarAndroid.selectWarmEndpoint(ep);
  if (raw) {
    try {
      const r = JSON.parse(raw);
      if (r.config) applyConfigToUi(JSON.parse(r.config));
      renderWarmPoolList(r.peer || ep);
      showToast(r.message || ('اندپوینت انتخاب شد: ' + ep));
    } catch (e) {}
  }
}

function addManualWarmIp() {
  if (!window.ZirgozarAndroid) return;
  const inp = document.getElementById('warmPoolAddInput');
  const val = inp ? inp.value.trim() : '';
  if (!val) { showToast('لطفاً یک IP تمیز وارد کنید (مثال: 162.159.198.231:443)'); return; }
  const raw = ZirgozarAndroid.addWarmEndpointManual(val);
  if (raw) {
    try {
      const r = JSON.parse(raw);
      if (r.ok && inp) inp.value = '';
      renderWarmPoolList();
      showToast(r.message || 'به لیست اضافه شد');
    } catch (e) {}
  }
}

function deleteWarmEndpoint(ep) {
  if (!window.ZirgozarAndroid) return;
  const raw = ZirgozarAndroid.removeWarmEndpoint(ep);
  if (raw) {
    try {
      const r = JSON.parse(raw);
      renderWarmPoolList();
      showToast(r.message || 'حذف شد');
    } catch (e) {}
  }
}

function saveForgedToSubs(forgeId, btnEl) {
  if (!window.ZirgozarAndroid) return;
  const raw = ZirgozarAndroid.saveForgedAetherToSubs(forgeId);
  if (raw) {
    try {
      const r = JSON.parse(raw);
      if (r.ok && btnEl) {
        btnEl.textContent = '✅ در اشتراک';
        btnEl.disabled = true;
      }
      if (typeof loadSubs === 'function') loadSubs();
      showToast(r.message || 'به لیست اشتراک‌ها اضافه شد');
    } catch (e) {}
  }
}

function saveRescueToSubs(optionId, btnEl) {
  if (!window.ZirgozarAndroid) return;
  const raw = ZirgozarAndroid.saveAutoRescueToSubs(optionId);
  if (raw) {
    try {
      const r = JSON.parse(raw);
      if (r.ok && btnEl) {
        btnEl.textContent = '✅ در اشتراک';
        btnEl.disabled = true;
      }
      if (typeof loadSubs === 'function') loadSubs();
      showToast(r.message || 'به لیست اشتراک‌ها اضافه شد');
    } catch (e) {}
  }
}

function renderWgWarmPoolList(activePeerOverride) {
  if (!window.ZirgozarAndroid) return;
  const listEl = document.getElementById('wgWarmPoolList');
  const cntEl = document.getElementById('wgWarmPoolCount');
  if (!listEl) return;
  try {
    const pool = JSON.parse(ZirgozarAndroid.getWgWarmPoolList() || '[]');
    const peerInp = document.getElementById('peer');
    const activePeer = (activePeerOverride !== undefined ? activePeerOverride : (peerInp ? peerInp.value : '')).trim();
    if (cntEl) cntEl.textContent = pool.length + ' مورد';
    if (!pool.length) { listEl.replaceChildren(mkEl('span', { css: 'font-size:10.5px;color:var(--muted);', text: 'خالی' })); return; }
    listEl.replaceChildren(...pool.map(ep => {
      const isAct = activePeer && activePeer === ep;
      const pickBtn = mkEl('button', {
        type: 'button',
        css: 'border:none;background:transparent;color:' + (isAct ? '#d8b4fe' : '#e2e8f0') + ';font-size:10.5px;font-weight:' + (isAct ? '800' : '600') + ';direction:ltr;cursor:pointer;padding:0;',
        text: (isAct ? '● ' : '') + ep
      });
      pickBtn.onclick = () => pickWgWarmEndpoint(ep);
      const delBtn = mkEl('button', {
        type: 'button',
        css: 'border:none;background:transparent;color:#fda4af;font-size:12px;font-weight:800;cursor:pointer;padding:0 2px;',
        text: '×'
      });
      delBtn.onclick = () => deleteWgWarmEndpoint(ep);
      return mkEl('div', {
        css: 'display:inline-flex;align-items:center;gap:5px;padding:4px 8px;border-radius:9px;border:1px solid ' + (isAct ? 'rgba(168,85,247,0.7)' : 'rgba(148,163,184,0.28)') + ';background:' + (isAct ? 'rgba(168,85,247,0.16)' : 'rgba(15,23,42,0.72)') + ';'
      }, pickBtn, delBtn);
    }));
  } catch (e) {}
}

function pickWgWarmEndpoint(ep) {
  if (!window.ZirgozarAndroid) return;
  try {
    const r = JSON.parse(ZirgozarAndroid.selectWgWarmEndpoint(ep) || '{}');
    if (r.config) applyConfigToUi(JSON.parse(r.config));
    renderWgWarmPoolList(r.peer || ep);
    showToast(r.message || ep);
  } catch (e) {}
}

function addManualWgWarmIp() {
  if (!window.ZirgozarAndroid) return;
  const inp = document.getElementById('wgWarmPoolAddInput');
  const v = inp ? inp.value.trim() : '';
  if (!v) { showToast('یک اندپوینت UDP وارد کنید (مثال: 162.159.192.11:894)'); return; }
  try {
    const r = JSON.parse(ZirgozarAndroid.addWgWarmEndpointManual(v) || '{}');
    if (r.ok && inp) inp.value = '';
    renderWgWarmPoolList();
    showToast(r.message || '');
  } catch (e) {}
}

function deleteWgWarmEndpoint(ep) {
  if (!window.ZirgozarAndroid) return;
  try {
    const r = JSON.parse(ZirgozarAndroid.removeWgWarmEndpoint(ep) || '{}');
    renderWgWarmPoolList();
    showToast(r.message || '');
  } catch (e) {}
}

function renderWarpAccountStatus(obj) {
  const wgEl = document.getElementById('warpAccountWgSummary');
  const mqEl = document.getElementById('warpAccountMasqueSummary');
  if (!obj) return;
  const fmtRow = (name, item) => {
    if (!item || !item.exists) return name + ': ❌ هنوز ساخته نشده';
    const meta = item.meta || {};
    const extra = meta.ipv4 ? (' • IP: ' + meta.ipv4) : (meta.device || meta.device_id ? (' • ID: ' + String(meta.device || meta.device_id).slice(0, 8)) : '');
    const bak = item.hasBackup ? ' • بکاپ .bak موجود' : '';
    return name + ': ✅ آماده (' + (item.updatedAt || 'ذخیره‌شده') + extra + bak + ')';
  };
  if (wgEl) wgEl.textContent = fmtRow('WireGuard (aether-wg.toml)', obj.wg);
  if (mqEl) mqEl.textContent = fmtRow('MASQUE (aether-masque.toml)', obj.masque);
}

function refreshWarpAccountStatus() {
  if (!window.ZirgozarAndroid) return;
  try { renderWarpAccountStatus(JSON.parse(ZirgozarAndroid.getWarpAccountStatus() || '{}')); } catch (e) {}
}

function runWarpAccountAction(mode) {
  if (!window.ZirgozarAndroid) return;
  if (window._warpAccActive) {
    ZirgozarAndroid.stopWarpAccountAction();
    window._warpAccActive = false;
    return;
  }
  window._warpAccActive = true;
  const st = document.getElementById('warpAccountStatus');
  if (st) { st.style.display = 'block'; st.style.color = '#fde68a'; st.textContent = '⏳ در حال آماده‌سازی عملیات اکانت رایگان WARP...'; }
  ZirgozarAndroid.startWarpAccountAction(mode);
}

function addWarpWgNodeToSubs() {
  if (!window.ZirgozarAndroid) return;
  try {
    const r = JSON.parse(ZirgozarAndroid.addWarpWgToSubs() || '{}');
    if (typeof loadSubs === 'function') loadSubs();
    showToast(r.message || '');
  } catch (e) {}
}

function exportWarpWgConf() {
  if (!window.ZirgozarAndroid) return;
  try {
    const r = JSON.parse(ZirgozarAndroid.exportWireGuardConf() || '{}');
    if (r.ok && r.conf) ZirgozarAndroid.copyText(r.conf);
    const st = document.getElementById('warpAccountStatus');
    if (st) { st.style.display = 'block'; st.style.color = r.ok ? '#6ee7b7' : '#fcd34d'; st.textContent = r.message || ''; }
    showToast(r.message || '');
  } catch (e) {}
}

function runAetherFullMatrix() {
  if (!window.ZirgozarAndroid) return;
  const fullBtn = document.getElementById('aetherFullMatrixBtn');
  const forgeBtn = document.getElementById('aetherForgeBtn');
  const stEl = document.getElementById('aetherForgeStatus');
  const resBox = document.getElementById('aetherForgeResults');
  if (window._aetherFullMatrixActive || window._aetherForgeActive) {
    window._aetherFullMatrixActive = false;
    window._aetherForgeActive = false;
    ZirgozarAndroid.stopAetherForge();
    if (fullBtn) fullBtn.textContent = '🧠 تست عمیق تمام ۵ پروتکل در تمام حالات (سرعت بالا)';
    if (forgeBtn) forgeBtn.textContent = '🛡️ تست جامع WARP و WireGuard (شکار خودکار بهترین‌ها)';
    return;
  }
  window._aetherFullMatrixActive = true;
  window._aetherForgeActive = true;
  if (fullBtn) fullBtn.textContent = '⏹️ توقف تست عمیق ۵ پروتکل...';
  if (resBox) { resBox.style.display = 'none'; resBox.replaceChildren(); }
  if (stEl) {
    stEl.style.display = 'block';
    stEl.style.color = '#e9d5ff';
    stEl.textContent = '🧠 تورنمنت پرسرعت ۵ پروتکل (MASQUE / WG / WG-over-MASQUE / Gool / MIM + Noize / SNI / FP + Psiphon / Tor)...';
  }
  ZirgozarAndroid.startAetherFullMatrix();
}
