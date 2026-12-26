/* 开屏卫士 v8.2.3 · 7.15.14 UI 基座 × GKD 引擎融合版
 * UI/页面/交互/文案体系 = v7.15.14 WebView 体系（原资产迁移）
 * 功能内核 = GKD 高级选择器 + 订阅引擎（Kotlin Bridge 对接）
 * v8.2.3：用户三项实锤修复——底栏上移根治（fixed + 切页回顶）/ 界面冻死
 * 自愈（桥限时 + bootOk 持续心跳 + 周期看门狗）/ 自动上传预占防风暴 */
"use strict";

/* ══════════ 环境 ══════════ */
const HAS_BRIDGE = !!(window.AndroidApp && window.AndroidApp.kvGet);
const $ = (s) => document.querySelector(s);
const $$ = (s) => document.querySelectorAll(s);

const store = {
  get(k, d) {
    try {
      let v = HAS_BRIDGE ? AndroidApp.kvGet(k) : localStorage.getItem("adshield_" + k);
      return v ? JSON.parse(v) : d;
    } catch (e) { return d; }
  },
  set(k, v) {
    try {
      const s = JSON.stringify(v);
      if (HAS_BRIDGE) AndroidApp.kvSet(k, s);
      else localStorage.setItem("adshield_" + k, s);
    } catch (e) {}
  }
};

const esc = (s) => String(s == null ? "" : s).replace(/[&<>"']/g, c => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
/* v2.1.3 TDZ 根治：反馈页模块在文件尾（let 声明），而 init IIFE 在其前执行——
 * tab 记忆恢复到反馈页时 initFeedbackPage 先于 let fbInited 求值 -> ReferenceError
 * （v2.1.2 遗留：反馈页作为 lastPage 重进时首帧 chips 未渲染、提交按钮无绑定）。
 * 反馈页状态旗标前置声明（var 全局提升，init 早期即可安全访问）。 */
var fbInited = false;
var fbSubmitting = false;
var fbAppListDone = false;
function appVer() { if (HAS_BRIDGE) { try { return AndroidApp.versionName(); } catch (e) {} } return "2.1.77"; }
function appCode() { if (HAS_BRIDGE) { try { return String(AndroidApp.versionCode()); } catch (e) {} } return "100900"; }

/* ══════════ 吉祥物（v4.1.0 全新形象：白机器人小侠 + 绿披风跳跃） ══════════
 * 与启动器图标同源；state: on（跳跃浮动）/ off（灰度待命） */
function mascotImg(size, state, head) {
  const on = state !== "off";
  return `<img src="${head ? "mascot-head.png" : "mascot.png"}" width="${size}" height="${size}" alt="吉祥物" class="${on ? "on" : "off"}" draggable="false">`;
}

$("#brand-logo").innerHTML = mascotImg(30, "on", true);
/* v8.2.0：版本号最早落位（顶栏 v? 残留根治）——任何重活（白名单/state
 * 聚合/保活体检）之前先把 chip 钉上真版本，首帧即正确；即使后续初始化
 * 异常，顶栏也不再停留在「v?」。 */
try { $("#ver-chip").textContent = "v" + appVer(); } catch (e) {}
try { $("#ver-cur").textContent = "v" + appVer(); } catch (e) {}

/* ══════════ v2.1.21 显示设置（材质/深色/字体 · 用户指令「在卫士上实现
 * 液态玻璃的风格，功能新增一个显示列表……」）══════════
 * 位置铁律（§二十七.3）：本模块必须位于启动 IIFE 之前且早期应用——
 * tab 记忆恢复（restoreLastPage）在启动 IIFE 里同步 .click()，任何页签
 * 初始化函数会先于文件尾模块的 const/let 求值执行；本模块只用
 * function/var，零外部 const 依赖（TDZ 根治口径）。
 * 持久化键（store：有桥走 kv / 无桥走 localStorage）：
 *   uiGlass（"1"液态玻璃开/“0”关）· uiDark（"sun"|"custom"|"on"|""）
 *   uiDarkFrom/uiDarkTo（"HH:mm"）· uiFontId · uiFontScale · uiFontWeight
 * 早期应用 = 首帧即正确材质/主题/字号（避免浅色闪屏后跳深色）。 */

var DF_FONT_STACK = '-apple-system, "PingFang SC", "HarmonyOS Sans SC", "MiSans", "Noto Sans SC", "Source Han Sans SC", sans-serif';
var DF_WEIGHT_LABEL = { 300: "细体", 400: "标准", 500: "中黑", 600: "粗体", 700: "特粗" };
var dfFontItems = null;   // 字体清单缓存（fontListJson 结果）
var dfFontBusy = {};      // 行级在途锁（下载/导入中防连点）
var dfPollTimer = null;   // 下载进度轮询句柄

function dfReadPrefs() {
  return {
    glass: String(store.get("uiGlass", "1")) !== "0",
    /* v2.1.22 玻璃双滑杆（用户指令「可以自己调节通透度磨砂感」）：
     * tint 20~85（越高越实）· frost 4~30px（磨砂强度）；默认 55/16 =
     * v2.1.21 观感。 */
    glassTint: Math.max(20, Math.min(85, Math.round(Number(store.get("uiGlassTint", 55)) || 55))),
    glassFrost: Math.max(4, Math.min(30, Math.round(Number(store.get("uiGlassFrost", 16)) || 16))),
    /* v2.1.42：uiDark 存量 "sun"（日出日落）读侧归一为 "sys"（跟随系统）——
     * 用户指令「日出日落设置改为同GKD里的跟随系统」；不写回（下一次手动
     * 保存自然覆写，读侧归一幂等）。 */
    dark: (function (v) { return v === "sun" ? "sys" : v; })(String(store.get("uiDark", "") || "")),
    darkFrom: String(store.get("uiDarkFrom", "19:00") || "19:00"),
    darkTo: String(store.get("uiDarkTo", "07:00") || "07:00"),
    fontId: String(store.get("uiFontId", "") || ""),
    scale: Math.round(Number(store.get("uiFontScale", 1)) * 100) / 100 || 1,
    weight: Number(store.get("uiFontWeight", 400)) || 400,
  };
}

/* ── 材质：液态玻璃启停（html[data-glass]，默认开；关闭 = v2.1.20
 * 经典毛玻璃回退——非纯色实底，用户指令「关闭的话还是保留之前那个
 * 风格而不是纯色实底卡片样式」）── */
function dfApplyGlass(on) {
  document.documentElement.setAttribute("data-glass", on ? "on" : "off");
  dfApplyGlassTune();
}

/* ── 玻璃质感调节（v2.1.22）：通透度/磨砂感 → CSS 变量实时覆写。
 * 由 tint 基数 a 派生卡面渐变三停（字面量 rgba——零 color-mix 依赖，
 * 老 WebView 全兼容）；T=55 时与 v2.1.21 默认观感逐值一致。
 * 深色派生色同函数一次算齐——深色模式切換零重算。 */
function dfApplyGlassTune() {
  var p = dfReadPrefs();
  var a = p.glassTint / 100;
  var f = p.glassFrost;
  var r = document.documentElement;
  function rgba(rgb, alpha) {
    return "rgba(" + rgb + "," + (Math.round(alpha * 1000) / 1000) + ")";
  }
  /* 浅色卡面三停：.58/.30/.46 @T=55（v2.1.21 基准） */
  r.style.setProperty("--lg-blur", f + "px");
  r.style.setProperty("--lg-a", String(a));
  r.style.setProperty("--lg-c1", rgba("255,255,255", Math.min(.92, a + .03)));
  r.style.setProperty("--lg-c2", rgba("255,255,255", a * .55));
  r.style.setProperty("--lg-c3", rgba("255,255,255", a * .84));
  /* 暗色卡面三停：.62/.42/.52 @T=55 */
  r.style.setProperty("--lg-c1d", rgba("24,35,29", Math.min(.8, a + .07)));
  r.style.setProperty("--lg-c2d", rgba("16,24,20", a * .76));
  r.style.setProperty("--lg-c3d", rgba("22,32,27", a * .945));
  /* 顶栏/底栏/弹窗：随 tint 联动（暗色同步派生） */
  r.style.setProperty("--lg-top", rgba("242,247,243", Math.min(.95, a * 1.31)));
  r.style.setProperty("--lg-tab", rgba("255,255,255", Math.min(.95, a * 1.345)));
  r.style.setProperty("--lg-dlg", rgba("255,255,255", Math.min(.95, a * 1.42)));
  r.style.setProperty("--lg-topd", rgba("12,18,15", Math.min(.94, a * 1.42)));
  r.style.setProperty("--lg-tabd", rgba("14,21,17", Math.min(.94, a * 1.45)));
  r.style.setProperty("--lg-dlgd", rgba("40,56,47", Math.min(.95, a * 1.55)));
}

/* ── 深色模式（v2.1.42 跟随系统版）──
 * 三态互斥：sys（跟随系统）/ custom（自定义时段）/ on（直接开启）；空串 = 始终浅色。
 * v2.1.42（用户指令「深色模式设置里的日出日落设置改为同GKD里的跟随系统」）：
 * 旧「日出日落模式」整链退役（DF_TZ_ANCHORS 天文算法 / Open-Meteo 气象源 /
 * 系统定位 dfRequestLocationFlow / 手动刷新 dfSunRefreshFlow——v2.1.27/28/
 * 30/33 四轮迭代成果随行下架），换 GKD 同款「跟随系统」：matchMedia
 * prefers-color-scheme 实时监听，系统切深色即变暗、切浅色即恢复；
 * 旧存量 uiDark="sun" 读侧归一为 "sys"（免迁移，下一次保存自然覆写）。 */
function dfParseHm(s) {
  var m = /^(\d{1,2}):(\d{2})$/.exec(String(s || ""));
  if (!m) return null;
  var h = +m[1], mi = +m[2];
  if (h > 23 || mi > 59) return null;
  return h * 60 + mi;
}
/* ═══ v2.1.33 液态玻璃滚轮时间选择器（用户实锤「自定义时间的时间选择按钮
 * 超出界面宽度，并且弹出的时间选择器也是原生的不太好看」）═══
 * 弃 <input type="time">（原生 spinner 宽度不受控 → 窄屏溢出；系统
 * Material 选择器与卫士玻璃语言脱节）→ 自绘双列滚轮：时 00-23 / 分 00-59，
 * scroll-snap 吸附 + 中心品牌高亮带 + 上下渐隐蒙层 + 实时预览，确定/
 * 取消与 .dlg-card 弹窗体系同构。纯 H5 零原生依赖，深浅色自适应。 */
function dkTimePick(title, curVal, onDone) {
  var m = /^(\d{1,2}):(\d{2})$/.exec(String(curVal || ""));
  var h0 = m ? Math.min(23, Math.max(0, +m[1])) : 19;
  var mi0 = m ? Math.min(59, Math.max(0, +m[2])) : 0;
  var ITEM = 42;   /* 每项高度（与 CSS .tp-item height 严格一致） */
  var cur = { h: h0, m: mi0 };
  function wheelHtml(unit, sel, n) {
    var items = "";
    for (var i = 0; i < n; i++) {
      items += '<button type="button" class="tp-item" data-i="' + i + '">'
        + String(i).padStart(2, "0") + "</button>";
    }
    return '<div class="tp-col"><div class="tp-wheel" data-unit="' + unit + '">'
      + '<div class="tp-scroll" style="padding:' + (ITEM * 2) + 'px 0">' + items + "</div>"
      + '<span class="tp-band" aria-hidden="true"></span>'
      + '<span class="tp-fade tp-fade-top" aria-hidden="true"></span>'
      + '<span class="tp-fade tp-fade-bot" aria-hidden="true"></span>'
      + "</div>" + '<span class="tp-unit">' + (unit === "h" ? "时" : "分") + "</span></div>";
  }
  var wrap = dlgOpen("dk-time-dialog",
    '<div class="dlg-card dlg-tp" role="dialog" aria-label="' + esc(title) + '">'
      + '<div class="dlg-head">'
        + '<div class="dlg-title">' + esc(title) + "</div>"
        + '<div class="dlg-sub">滚动或点选 · <b id="tp-live">'
          + String(h0).padStart(2, "0") + ":" + String(mi0).padStart(2, "0") + "</b></div>"
      + "</div>"
      + '<div class="tp-body">' + wheelHtml("h", h0, 24) + wheelHtml("m", mi0, 60) + "</div>"
      + '<div class="dlg-foot">'
        + '<button type="button" class="btn btn-ghost" data-act="no">取消</button>'
        + '<button type="button" class="btn btn-primary" data-act="yes">确定</button>'
      + "</div>"
    + "</div>");
  /* 滚轮初始化：定位到当前值（instant）+ 吸附滚动后的选中态同步 */
  var live = wrap.querySelector("#tp-live");
  function syncSel(scroller, idx) {
    var prev = scroller.querySelector(".tp-item.sel");
    if (prev) prev.classList.remove("sel");
    var el = scroller.querySelector('.tp-item[data-i="' + idx + '"]');
    if (el) el.classList.add("sel");
  }
  function readIdx(scroller) {
    return Math.max(0, Math.min(
      scroller.querySelectorAll(".tp-item").length - 1,
      Math.round(scroller.scrollTop / ITEM)));
  }
  function updateLive() {
    if (live) live.textContent = String(cur.h).padStart(2, "0") + ":" + String(cur.m).padStart(2, "0");
  }
  var debounce = {};
  wrap.querySelectorAll(".tp-wheel").forEach(function (w) {
    var scroller = w.querySelector(".tp-scroll");
    var unit = w.getAttribute("data-unit");
    var start = unit === "h" ? h0 : mi0;
    scroller.scrollTop = start * ITEM;
    syncSel(scroller, start);
    scroller.addEventListener("scroll", function () {
      clearTimeout(debounce[unit]);
      debounce[unit] = setTimeout(function () {
        var idx = readIdx(scroller);
        if (unit === "h") cur.h = idx; else cur.m = idx;
        syncSel(scroller, idx);
        updateLive();
      }, 90);
    }, { passive: true });
    scroller.addEventListener("click", function (ev) {
      var t = ev.target.closest ? ev.target.closest(".tp-item") : null;
      if (!t) return;
      var idx = +t.getAttribute("data-i");
      try { scroller.scrollTo({ top: idx * ITEM, behavior: "smooth" }); }
      catch (e) { scroller.scrollTop = idx * ITEM; }
    });
  });
  wrap.addEventListener("click", function (ev) {
    if (ev.target === wrap) { dlgClose(); return; }
    var act = ev.target.getAttribute && ev.target.getAttribute("data-act");
    if (act === "no") { dlgClose(); return; }
    if (act === "yes") {
      /* 收尾前再读一次（吸附动画未完时 debounce 可能滞后） */
      wrap.querySelectorAll(".tp-wheel").forEach(function (w) {
        var unit = w.getAttribute("data-unit");
        var idx = readIdx(w.querySelector(".tp-scroll"));
        if (unit === "h") cur.h = idx; else cur.m = idx;
      });
      var hm = String(cur.h).padStart(2, "0") + ":" + String(cur.m).padStart(2, "0");
      dlgClose();
      /* 顺序：先 onDone（写 kv）再 syncDisplayToggles（读 kv 回显）——
       * 反序会读到旧值，胶囊就地亮牌不更新（E2E 实锤）。 */
      try { onDone && onDone(hm); } catch (e) {}
      try { syncDisplayToggles(); } catch (e) {}
    }
  });
}
function dfDarkNow(now) {
  var p = dfReadPrefs();
  if (p.dark === "on") return true;
  var mins = now.getHours() * 60 + now.getMinutes();
  if (p.dark === "custom") {
    var f = dfParseHm(p.darkFrom), t = dfParseHm(p.darkTo);
    if (f == null || t == null) return false;
    return f <= t ? (mins >= f && mins < t) : (mins >= f || mins < t);
  }
  if (p.dark === "sys") {
    /* v2.1.55 跟随系统的数据源 = 系统夜间模式（桥 systemNightMode，与原生
     * 规则 / 应用页同一口径）；桥不在场（纯浏览器预览）时回落
     * prefers-color-scheme；都不支持时保持浅色不误暗。 */
    try {
      if (HAS_BRIDGE && typeof AndroidApp.systemNightMode === "function") {
        return AndroidApp.systemNightMode() === true;
      }
    } catch (e) {}
    try {
      return !!(window.matchMedia && window.matchMedia("(prefers-color-scheme: dark)").matches);
    } catch (e) { return false; }
  }
  return false;
}
function dfApplyDark(now) {
  var dark = dfDarkNow(now || new Date());
  document.documentElement.setAttribute("data-theme", dark ? "dark" : "light");
  return dark;
}
function dfDarkTick() {
  try { dfApplyDark(new Date()); } catch (e) {}
}

/* ── 字体：字族 / 大小 / 粗细 ──
 * 字族：@font-face「AppFont_<id>」src = localfont/<file>（原生
 * shouldInterceptRequest 映射 filesDir/fonts；无桥预览环境不注入）；
 * body font-family 经 --dff 变量前置自定义字。大小：--dfz（#main zoom +
 * 顶底栏 calc）。粗细：--dfw（body 基准字重，无显式字重的正文继承）。 */
function dfFontFaceId(id) { return "AppFont_" + String(id).replace(/[^A-Za-z0-9_-]/g, ""); }
function dfFontFormat(file) {
  var ext = String(file || "").split(".").pop().toLowerCase();
  if (ext === "otf") return "opentype";
  if (ext === "woff") return "woff";
  if (ext === "woff2") return "woff2";
  return "truetype";
}
function dfEnsureFontFaces() {
  var el = document.getElementById("df-ff");
  if (!el) {
    el = document.createElement("style");
    el.id = "df-ff";
    document.head.appendChild(el);
  }
  if (!dfFontItems || !HAS_BRIDGE) { el.textContent = ""; return; }
  var css = "";
  (dfFontItems.items || []).forEach(function (it) {
    if (it && it.state === "ready" && it.id && it.file) {
      css += '@font-face{font-family:"' + dfFontFaceId(it.id) + '";'
        + 'src:url("localfont/' + encodeURIComponent(it.file) + '") format("' + dfFontFormat(it.file) + '");'
        + 'font-display:swap;}\n';
    }
  });
  el.textContent = css;
}
function dfApplyFont() {
  var p = dfReadPrefs();
  var root = document.documentElement;
  root.style.setProperty("--dfz", String(p.scale));
  root.style.setProperty("--dfw", String(p.weight));
  if (p.fontId) root.style.setProperty("--dff", '"' + dfFontFaceId(p.fontId) + '", ' + DF_FONT_STACK);
  else root.style.removeProperty("--dff");
}

/* ── 总应用（boot 早期 + 设置变化时）── */
function applyDisplayPrefs() {
  var p = dfReadPrefs();
  dfApplyGlass(p.glass);
  dfApplyDark(new Date());
  dfApplyFont();
}

/* 60 秒节拍：自定义时段边界的自动切换 + 跟随系统兜底重算（sys 模式另有
 * matchMedia 即时监听，此处仅兜底——后台暂停由 init 的 visibilitychange
 * 统一管理；仅前台轻量重算）。 */
setInterval(function () {
  try { if (!document.hidden) dfDarkTick(); } catch (e) {}
}, 60000);

/* v2.1.42 跟随系统·实时监听（GKD 同款体验核心）：系统深浅色切换瞬间
 * 即刻应用（下拉通知栏切深色 → 页面同帧变暗），不等 60s 兜底拍。 */
try {
  var dfSysMq = window.matchMedia && window.matchMedia("(prefers-color-scheme: dark)");
  if (dfSysMq) {
    var dfSysMqApply = function () {
      try {
        var p = dfReadPrefs();
        if (p.dark === "sys") dfApplyDark(new Date());
      } catch (e) {}
    };
    if (dfSysMq.addEventListener) dfSysMq.addEventListener("change", dfSysMqApply);
    else if (dfSysMq.addListener) dfSysMq.addListener(dfSysMqApply); /* 旧 WebView */
  }
} catch (e) {}
function syncDisplayToggles() {
  var p = dfReadPrefs();
  var g = document.getElementById("toggle-glass");
  if (g) g.checked = p.glass;
  /* v2.1.22：玻璃双滑杆同步（值 + 填充 + 徽标；调节卡仅玻璃开启时可见） */
  var tuneCard = document.getElementById("lg-tune-card");
  if (tuneCard) tuneCard.style.display = p.glass ? "" : "none";
  dfSyncTuneSliders(p);
  var c = document.getElementById("toggle-dark-custom");
  /* v2.1.55 外观三选一芯片：自定义时段开启时三颗都不亮（附加模式优先） */
  $$("#dk-chips .dk-chip").forEach(function (chip) {
    var on = p.dark !== "custom" && String(chip.getAttribute("data-dark-chip") || "") === p.dark;
    chip.classList.toggle("active", on);
    chip.setAttribute("aria-checked", on ? "true" : "false");
  });
  if (c) c.checked = p.dark === "custom";
  var times = document.getElementById("dk-times");
  if (times) times.style.display = p.dark === "custom" ? "" : "none";
  /* v2.1.33：胶囊按钮就地亮牌当前时段（滚轮选择器 dkTimePick 负责改值） */
  var fv = document.getElementById("dk-from-val"), tv = document.getElementById("dk-to-val");
  if (fv) fv.textContent = p.darkFrom;
  if (tv) tv.textContent = p.darkTo;
}

/* ── 字体页 ── */
function dfSampleMeta() {
  var p = dfReadPrefs();
  var w = DF_WEIGHT_LABEL[p.weight] || String(p.weight);
  var meta = document.getElementById("df-meta");
  if (meta) meta.textContent = w + " · " + Math.round(p.scale * 100) + "%";
}
function dfRenderChips() {
  var box = document.getElementById("df-chips");
  if (!box) return;
  var p = dfReadPrefs();
  var html = '<button type="button" class="df-chip' + (p.fontId ? "" : " active") + '" data-font="">默认</button>';
  (dfFontItems && dfFontItems.items || []).forEach(function (it) {
    if (!it || it.state !== "ready") return;
    var act = p.fontId === it.id ? " active" : "";
    html += '<button type="button" class="df-chip' + act + '" data-font="' + esc(it.id) + '"'
      + ' style="font-family:\'' + dfFontFaceId(it.id) + '\'"'
      + ' aria-label="使用字体 ' + esc(it.name) + '">' + esc(it.name) + "</button>";
  });
  box.innerHTML = html;
}
function dfSizeText(size) {
  var mb = size / 1048576;
  return mb >= 1 ? (Math.round(mb * 10) / 10) + " MB" : Math.max(1, Math.round(size / 1024)) + " KB";
}
/* v2.1.26 折叠分类字体列表（用户指令「列表可以折叠可以收起，每个字体有描述
 * 和展示」+ free-font 目录扩容 7→17 款）：目录字体按 FontStore 透传的
 * category 分组（黑体/圆体/宋体/楷体/手写/标题/特色），导入字体独立
 * 「导入字体」组；组头点击折叠/展开，状态 kv 持久化（dfFontCollapsed：
 * {分类:true}）；默认全部展开。 */
var DF_CAT_ORDER = ["黑体", "圆体", "宋体", "楷体", "手写", "标题", "特色", "导入字体"];
var DF_CAT_DESC = {
  "黑体": "现代无衬线 · 屏幕正文最清晰",
  "圆体": "圆头顺滑 · 亲和现代",
  "宋体": "衬线古韵 · 长文阅读舒适",
  "楷体": "手写笔意 · 温润亲切",
  "手写": "行云流水 · 个性表达",
  "标题": "展示型字重 · 海报气质",
  "特色": "风格鲜明 · 与众不同",
  "导入字体": "从本机文件导入（仅存本机）",
};
function dfFontCollapsedMap() {
  try { return store.get("dfFontCollapsed", {}) || {}; } catch (e) { return {}; }
}
function dfFontCatOf(it) {
  if (it.imported) return "导入字体";
  var c = String(it.category || "");
  return DF_CAT_ORDER.indexOf(c) >= 0 ? c : "黑体";
}
function dfFontRowHtml(it, p) {
  var busy = !!dfFontBusy[it.id];
  var using = p.fontId === it.id;
  var meta = "";
  var ops = "";
  /* v2.1.23 示例预览文本（已下载/已导入字体按自身字形渲染一行示例——
   * 下载前即可直观对比各字体气质；未下载字体本机无字体文件，不显示
   * 预览行——绝不假装预览）。 */
  var sample = "";
  if (it.state === "ready") {
    sample = '<div class="df-font-sample" style="font-family:\'' + dfFontFaceId(it.id) + '\'" aria-hidden="true">永 Aa 0123 · 开屏卫士，秒跳广告</div>';
  }
  if (it.state === "ready") {
    meta = dfSizeText(it.size) + (it.imported ? " · 已导入" : " · " + esc(it.license || "免费可商用"));
    ops = '<button type="button" class="df-use' + (using ? " active" : "") + '" data-df-use="' + esc(it.id) + '">'
      + (using ? "使用中" : "使用") + "</button>"
      + '<button type="button" class="df-use danger" data-df-del="' + esc(it.file) + '" aria-label="删除字体 ' + esc(it.name) + '">删除</button>';
  } else if (it.state === "downloading") {
    meta = '<span class="df-progress">下载中 ' + (it.progress || 0) + "%</span> · " + dfSizeText(it.size);
    ops = '<button type="button" class="df-use ghost" disabled>下载中…</button>';
  } else {
    meta = dfSizeText(it.size) + " · " + esc(it.license || "免费可商用");
    ops = '<button type="button" class="df-use" data-df-dl="' + esc(it.id) + '"' + (busy ? " disabled" : "") + ">下载</button>";
  }
  return '<div class="df-font-row">'
    + '<div class="df-font-info"><div class="df-font-name">' + esc(it.name)
    + (it.desc ? '<span class="df-font-prev">' + esc(it.desc) + "</span>" : "")
    + "</div>"
    + '<div class="df-font-meta">' + meta + "</div>" + sample + "</div>"
    + '<div class="df-font-ops">' + ops + "</div>"
    + "</div>";
}
function dfRenderFontList() {
  var box = document.getElementById("df-font-list");
  if (!box) return;
  var p = dfReadPrefs();
  if (!HAS_BRIDGE) {
    box.innerHTML = '<div class="empty">仅 APK 内可下载与管理字体——当前为浏览器预览</div>';
    return;
  }
  if (!dfFontItems || !dfFontItems.ok) {
    box.innerHTML = '<div class="empty">' + esc((dfFontItems && dfFontItems.error) || "字体清单加载中…") + "</div>";
    return;
  }
  var items = dfFontItems.items || [];
  if (!items.length) {
    box.innerHTML = '<div class="empty">暂无可用字体</div>';
    return;
  }
  /* 按分类分组（保持目录顺序；未知分类回退黑体组） */
  var groups = {};
  var seen = [];
  items.forEach(function (it) {
    if (!it) return;
    var cat = dfFontCatOf(it);
    if (!groups[cat]) { groups[cat] = []; seen.push(cat); }
    groups[cat].push(it);
  });
  /* 渲染序：DF_CAT_ORDER 固定序在前，目录可能出现的其他分类排后 */
  var order = DF_CAT_ORDER.filter(function (c) { return groups[c]; });
  seen.forEach(function (c) { if (order.indexOf(c) < 0) order.push(c); });
  var collapsed = dfFontCollapsedMap();
  var html = "";
  order.forEach(function (cat) {
    var list = groups[cat];
    var isCol = !!collapsed[cat];
    var readyCount = list.filter(function (x) { return x.state === "ready"; }).length;
    html += '<button type="button" class="df-cat' + (isCol ? " collapsed" : "") + '" data-df-cat="' + esc(cat) + '"'
      + ' aria-expanded="' + (isCol ? "false" : "true") + '">'
      + '<svg class="df-cat-chev" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><polyline points="6 9 12 15 18 9"/></svg>'
      + '<span class="df-cat-name">' + esc(cat) + "</span>"
      + '<span class="df-cat-desc">' + esc(DF_CAT_DESC[cat] || "") + "</span>"
      + '<span class="df-cat-count">' + (readyCount ? readyCount + "/" : "") + list.length + " 款</span>"
      + "</button>";
    if (!isCol) {
      html += '<div class="df-cat-body">' + list.map(function (it) { return dfFontRowHtml(it, p); }).join("") + "</div>";
    }
  });
  box.innerHTML = html;
}
function dfRefreshFontList(cb) {
  if (!HAS_BRIDGE || !AndroidApp.fontListJson) {
    dfFontItems = { ok: false, items: [], error: "仅 APK 内可用" };
    dfRenderChips(); dfRenderFontList();
    if (cb) cb();
    return;
  }
  try {
    dfFontItems = JSON.parse(AndroidApp.fontListJson());
  } catch (e) { dfFontItems = { ok: false, items: [], error: "读取失败" }; }
  dfEnsureFontFaces();
  dfRenderChips();
  dfRenderFontList();
  if (cb) cb();
}
function dfStartPoll() {
  if (dfPollTimer || !HAS_BRIDGE || !AndroidApp.fontProgressJson) return;
  dfPollTimer = setInterval(function () {
    try {
      var st = JSON.parse(AndroidApp.fontProgressJson());
      if (!st || !st.active) { dfStopPoll(); dfRefreshFontList(); return; }
      var row = document.querySelector('[data-df-dl="' + st.id + '"]');
      if (row) { dfRefreshFontList(); return; }
      /* 就地更新进度（避免整表重绘打断视觉） */
      var items = (dfFontItems && dfFontItems.items) || [];
      var hit = false;
      items.forEach(function (it) { if (it.id === st.id) { it.state = "downloading"; it.progress = st.progress; hit = true; } });
      if (hit) dfRenderFontList();
    } catch (e) {}
  }, 700);
}
function dfStopPoll() {
  if (dfPollTimer) { clearInterval(dfPollTimer); dfPollTimer = null; }
}
function dfInitFontPage() {
  syncDisplayToggles();
  var p = dfReadPrefs();
  var size = document.getElementById("df-size");
  var weight = document.getElementById("df-weight");
  if (size) size.value = String(Math.round(p.scale * 100));
  if (weight) weight.value = String(p.weight);
  var sv = document.getElementById("df-size-val");
  var wv = document.getElementById("df-weight-val");
  if (sv) sv.textContent = Math.round(p.scale * 100) + "%";
  if (wv) wv.textContent = DF_WEIGHT_LABEL[p.weight] || String(p.weight);
  dfSliderFill(size); dfSliderFill(weight);
  dfSampleMeta();
  dfRefreshFontList(function () {
    var st = null;
    try { st = HAS_BRIDGE && AndroidApp.fontProgressJson ? JSON.parse(AndroidApp.fontProgressJson()) : null; } catch (e) {}
    if (st && st.active) dfStartPoll();
  });
}

/* ── v2.1.22 滑杆升级（用户指令「字体大小和字体粗细的调节按钮要优化一下」
 * +「可以自己调节通透度磨砂感」——通用组件，字体双滑杆/玻璃双滑杆共用）：
 *  · 轨道填充：input 上更新 --fill（CSS 渐变停到当前值——刻度位置一眼可见）；
 *  · 步进按钮 ±：单击 ±1 步，按住 380ms 后每 110ms 连发（精确调节免对不准）；
 *  · 触达边界时对应侧按钮置灰（disabled 语义反馈）。 ── */
function dfSliderFill(input) {
  if (!input) return;
  var min = Number(input.min) || 0, max = Number(input.max) || 100;
  var v = Number(input.value) || min;
  var pct = max > min ? Math.round((v - min) / (max - min) * 100) : 0;
  input.style.setProperty("--fill", pct + "%");
  /* v2.1.26 note-07 双向刻度（用户指令「字体大小/粗细调节条采用
   * xiaxia-motion-library 样式」）：data-zero 滑杆从零点基准线（--za）
   * 向当前读数（--zb）拉出金线——零点左 = 负向、右 = 正向；
   * 玻璃页单向滑杆（无 data-zero）不设两变量，走旧 --fill 单向填充。 */
  var z = input.getAttribute("data-zero");
  if (z !== null && z !== "") {
    var zv = Number(z);
    if (isFinite(zv) && max > min) {
      var zc = Math.min(100, Math.max(0, (zv - min) / (max - min) * 100));
      input.style.setProperty("--za", zc + "%");
      input.style.setProperty("--zb", pct + "%");
    }
  }
}
function dfSliderLabel(input, minusId, plusId) {
  var minus = document.getElementById(minusId);
  var plus = document.getElementById(plusId);
  var min = Number(input.min) || 0, max = Number(input.max) || 100;
  var v = Number(input.value) || min;
  if (minus) minus.disabled = v <= min;
  if (plus) plus.disabled = v >= max;
}
function dfBindStepSlider(inputId, minusId, plusId, onApply) {
  var input = document.getElementById(inputId);
  var minus = document.getElementById(minusId);
  var plus = document.getElementById(plusId);
  if (!input) return;
  function apply() {
    var min = Number(input.min) || 0, max = Number(input.max) || 100, step = Number(input.step) || 1;
    var v = Math.max(min, Math.min(max, +input.value || min));
    input.value = String(v);
    dfSliderFill(input);
    dfSliderLabel(input, minusId, plusId);
    onApply(v);
  }
  input.addEventListener("input", apply);
  dfSliderFill(input);
  dfSliderLabel(input, minusId, plusId);
  /* 长按连发：pointerdown 起，380ms 后每 110ms 一步；pointerup/leave/cancel 停 */
  function bindHold(btn, dir) {
    if (!btn) return;
    var t1 = null, t2 = null;
    function stop() {
      if (t1) { clearTimeout(t1); t1 = null; }
      if (t2) { clearInterval(t2); t2 = null; }
    }
    function step() {
      var min = Number(input.min) || 0, max = Number(input.max) || 100, st = Number(input.step) || 1;
      var v = Math.max(min, Math.min(max, (+input.value || min) + dir * st));
      input.value = String(v);
      apply();
    }
    btn.addEventListener("pointerdown", function (ev) {
      ev.preventDefault();
      step();
      t1 = setTimeout(function () { t2 = setInterval(step, 110); }, 380);
    });
    ["pointerup", "pointerleave", "pointercancel"].forEach(function (nm) {
      btn.addEventListener(nm, stop);
    });
  }
  bindHold(minus, -1);
  bindHold(plus, 1);
}

/* 玻璃双滑杆同步（syncDisplayToggles 调用——值/填充/徽标/边界态） */
function dfSyncTuneSliders(p) {
  var tint = document.getElementById("lg-tint");
  var frost = document.getElementById("lg-frost");
  var tv = document.getElementById("lg-tint-val");
  var fv = document.getElementById("lg-frost-val");
  if (tint) tint.value = String(p.glassTint);
  if (frost) frost.value = String(p.glassFrost);
  dfSliderFill(tint); dfSliderFill(frost);
  dfSliderLabel(tint, "lg-tint-minus", "lg-tint-plus");
  dfSliderLabel(frost, "lg-frost-minus", "lg-frost-plus");
  if (tv) tv.textContent = dfTintLabel(p.glassTint);
  if (fv) fv.textContent = p.glassFrost + "px";
}
function dfTintLabel(t) {
  if (t <= 35) return "清透";
  if (t <= 60) return "适中";
  if (t <= 75) return "厚实";
  return "瓷实";
}

/* v2.1.22 一键还原默认（用户指令「还增加一键还原默认按钮」）：
 * 字体三件（字族/大小/粗细）一键回默认值——零确认直达（用户直捷偏好），
 * 滑杆/芯片/示例/全界面即时同步。 */
function dfResetFontPrefs() {
  store.set("uiFontId", "");
  store.set("uiFontScale", 1);
  store.set("uiFontWeight", 400);
  dfApplyFont();
  dfRenderChips();
  dfRenderFontList();
  var size = document.getElementById("df-size");
  var weight = document.getElementById("df-weight");
  if (size) size.value = "100";
  if (weight) weight.value = "400";
  dfSliderFill(size); dfSliderFill(weight);
  dfSliderLabel(size, "df-size-minus", "df-size-plus");
  dfSliderLabel(weight, "df-weight-minus", "df-weight-plus");
  var sv = document.getElementById("df-size-val");
  var wv = document.getElementById("df-weight-val");
  if (sv) sv.textContent = "100%";
  if (wv) wv.textContent = DF_WEIGHT_LABEL[400] || "400";
  dfSampleMeta();
}

/* 滑杆：拖动/步进即时生效（input 事件 + kv 持久化） */
(function () {
  dfBindStepSlider("df-size", "df-size-minus", "df-size-plus", function (v) {
    v = Math.max(85, Math.min(130, v || 100));
    store.set("uiFontScale", v / 100);
    dfApplyFont(); dfSampleMeta();
    var sv = document.getElementById("df-size-val");
    if (sv) sv.textContent = v + "%";
  });
  dfBindStepSlider("df-weight", "df-weight-minus", "df-weight-plus", function (v) {
    v = Math.max(300, Math.min(700, v || 400));
    store.set("uiFontWeight", v);
    dfApplyFont(); dfSampleMeta();
    var wv = document.getElementById("df-weight-val");
    if (wv) wv.textContent = DF_WEIGHT_LABEL[v] || String(v);
  });
  /* v2.1.22 玻璃双滑杆：通透度/磨砂感——即时生效 + kv 持久化 */
  dfBindStepSlider("lg-tint", "lg-tint-minus", "lg-tint-plus", function (v) {
    v = Math.max(20, Math.min(85, v || 55));
    store.set("uiGlassTint", v);
    dfApplyGlassTune();
    var tv = document.getElementById("lg-tint-val");
    if (tv) tv.textContent = dfTintLabel(v);
  });
  dfBindStepSlider("lg-frost", "lg-frost-minus", "lg-frost-plus", function (v) {
    v = Math.max(4, Math.min(30, v || 16));
    store.set("uiGlassFrost", v);
    dfApplyGlassTune();
    var fv = document.getElementById("lg-frost-val");
    if (fv) fv.textContent = v + "px";
  });
  /* 一键还原默认（字体三件） */
  var rst = document.getElementById("df-reset");
  if (rst) rst.addEventListener("click", function () {
    dfResetFontPrefs();
    toast("已恢复默认字体设置");
  });
})();
/* 材质/深色开关（互斥三态 + 液态玻璃单开关） */
(function () {
  var g = document.getElementById("toggle-glass");
  if (g) g.addEventListener("change", function () {
    store.set("uiGlass", g.checked ? "1" : "0");
    dfApplyGlass(g.checked);
    /* v2.1.22：关闭 = 经典毛玻璃回退（用户指令「保留之前那个风格而不是
     * 纯色实底卡片样式」）——文案同步改口，调节卡随开关显隐 */
    var tuneCard = document.getElementById("lg-tune-card");
    if (tuneCard) tuneCard.style.display = g.checked ? "" : "none";
    toast(g.checked ? "液态玻璃已开启" : "已切换经典毛玻璃风格");
  });
  function darkSwitch(key, el) {
    if (!el) return;
    el.addEventListener("change", function () {
      if (el.checked) {
        store.set("uiDark", key);
        toast(key === "custom" ? "自定义时段已开启（按设定时间自动切换）" : "已开启");
      } else {
        /* 关掉自定义时段 = 回到白天（始终浅色） */
        if (String(store.get("uiDark", "")) === key) store.set("uiDark", "");
      }
      dfApplyDark(new Date());
      syncDisplayToggles();
    });
  }
  /* v2.1.55 外观三选一：点芯片即生效（单选，无需先关别的） */
  $$("#dk-chips .dk-chip").forEach(function (chip) {
    chip.addEventListener("click", function () {
      var v = String(chip.getAttribute("data-dark-chip") || "");
      if (String(store.get("uiDark", "")) === v) return;
      store.set("uiDark", v);
      toast(v === "sys" ? "已跟随系统——随系统深浅色自动切换"
        : v === "on" ? "已切换为夜晚（始终深色）" : "已切换为白天（始终浅色）");
      dfApplyDark(new Date());
      syncDisplayToggles();
    });
  });
  darkSwitch("custom", document.getElementById("toggle-dark-custom"));
  /* v2.1.33 自定义时间选择：弃 <input type="time">（宽度溢出 + 原生选择器
   * 丑）→ 胶囊按钮 + 液态玻璃滚轮选择器（dkTimePick）。 */
  var fromBtn = document.getElementById("dk-from-btn"), toBtn = document.getElementById("dk-to-btn");
  if (fromBtn) fromBtn.addEventListener("click", function () {
    dkTimePick("深色开始时间", String(store.get("uiDarkFrom", "19:00") || "19:00"), function (hm) {
      store.set("uiDarkFrom", hm);
      dfApplyDark(new Date());
    });
  });
  if (toBtn) toBtn.addEventListener("click", function () {
    dkTimePick("深色结束时间", String(store.get("uiDarkTo", "07:00") || "07:00"), function (hm) {
      store.set("uiDarkTo", hm);
      dfApplyDark(new Date());
    });
  });
})();
/* 字体清单事件委托：分类折叠 / 下载 / 使用 / 删除 / 导入 */
(function () {
  var list = document.getElementById("df-font-list");
  if (list) list.addEventListener("click", function (ev) {
    var t = ev.target.closest ? ev.target.closest("button") : null;
    if (!t) return;
    /* v2.1.26 分类折叠/展开（用户指令「列表可以折叠可以收起」）——
     * 只改 kv + 重绘列表（列表短小，整表重绘无感知开销）。 */
    var cat = t.getAttribute("data-df-cat");
    if (cat) {
      var m = dfFontCollapsedMap();
      if (m[cat]) delete m[cat]; else m[cat] = true;
      store.set("dfFontCollapsed", m);
      dfRenderFontList();
      return;
    }
    var dl = t.getAttribute("data-df-dl");
    var use = t.getAttribute("data-df-use");
    var del = t.getAttribute("data-df-del");
    if (dl) {
      if (dfFontBusy[dl]) return;
      dfFontBusy[dl] = true;
      t.disabled = true; t.textContent = "连接中…";
      netCall("fontDownloadAsync", JSON.stringify({ id: dl })).then(function (r) {
        dfFontBusy[dl] = false;
        if (r && r.ok) {
          toast("开始下载——字体走国内 Gitee 源");
          dfStartPoll();
        } else {
          toast((r && r.error) || "下载启动失败");
          dfRefreshFontList();
        }
      }).catch(function () {
        dfFontBusy[dl] = false;
        toast("网络异常，稍后重试");
        dfRefreshFontList();
      });
      return;
    }
    if (use) {
      store.set("uiFontId", use);
      dfApplyFont();
      dfRenderChips();
      dfRenderFontList();
      var it = (dfFontItems && dfFontItems.items || []).find(function (x) { return x.id === use; });
      toast("已使用「" + ((it && it.name) || "字体") + "」");
      return;
    }
    if (del) {
      var using = (dfFontItems && dfFontItems.items || []).find(function (x) {
        return x.file === del && x.id && String(store.get("uiFontId", "")) === x.id;
      });
      netCall("fontDeleteAsync", JSON.stringify({ file: del })).then(function (r) {
        if (r && r.ok) {
          if (using) { store.set("uiFontId", ""); dfApplyFont(); }
          toast("已删除");
          dfRefreshFontList();
        } else toast((r && r.error) || "删除失败");
      }).catch(function () { toast("网络异常，稍后重试"); });
      return;
    }
  });
  var imp = document.getElementById("df-import");
  if (imp) imp.addEventListener("click", function () {
    if (!HAS_BRIDGE || !AndroidApp.fontImportAsync) { toast("仅 APK 内可导入字体"); return; }
    if (imp.disabled) return;
    imp.disabled = true; imp.textContent = "选择文件…";
    netCall("fontImportAsync").then(function (r) {
      imp.disabled = false; imp.textContent = "导入字体";
      if (r && r.ok) {
        toast("已导入「" + (r.name || "字体") + "」");
        dfRefreshFontList();
      } else toast((r && r.error) || "导入取消或失败");
    }).catch(function () {
      imp.disabled = false; imp.textContent = "导入字体";
      toast("网络异常，稍后重试");
    });
  });
})();
/* v2.1.26 字体样式芯片点击修复（用户实锤「字体样式里面的按钮点击没反应，
 * 例如默认按钮，其他字体按钮点了没反应」）：dfRenderChips 渲染的
 * data-font 芯片自 v2.1.21 上线以来从未绑定点击事件——芯片只换样式不
 * 切字体。本处补上事件委托：默认芯片 = 清除 uiFontId 回默认字族；
 * 字体芯片 = 设置 uiFontId（与字体管理列表「使用」按钮同一语义同一链路）。 */
(function () {
  var box = document.getElementById("df-chips");
  if (box) box.addEventListener("click", function (ev) {
    var t = ev.target.closest ? ev.target.closest("button.df-chip") : null;
    if (!t) return;
    var id = t.getAttribute("data-font") || "";
    if (id && !(dfFontItems && dfFontItems.items || []).some(function (x) { return x && x.id === id && x.state === "ready"; })) {
      return; /* 已就绪字体才可从芯片直接切换（与列表「使用」闸一致） */
    }
    store.set("uiFontId", id);
    dfApplyFont();
    dfRenderChips();
    dfRenderFontList();
    if (id) {
      var it = (dfFontItems && dfFontItems.items || []).find(function (x) { return x.id === id; });
      toast("已使用「" + ((it && it.name) || "字体") + "」");
    } else {
      toast("已恢复默认字体");
    }
  });
})();

/* ═══ v2.1.27 开关动态层注入器 → v2.1.28 昼夜穹顶 100% 源码级重制 ═══
 * 用户指令（v2.1.27）「苹果按钮和白昼按钮都需要继续优化，要 100% 复刻其
 * 效果；昼夜穹顶切换夜间会有流星划过和星星闪闪的」+（v2.1.28 实锤）
 * 「把按钮上的显示细节都做出来，现在都堆在一起了」——v2.1.27 病灶：三团
 * 云全挤在左下球钮位（left 6~24px × bottom 3~11px 与太阳完全重叠）、
 * 7 颗圆点星无四角辉光、流星 42px 超出轨道 75%。
 *
 * note-25 sw-sky.js drawSw_sky() 布局全量移植（原片 600×286 → 开关
 * 56×30，x 缩放 .0933 / y 缩放 .1049；星与流星按 2.2× 明细放大系数
 * 保证小尺寸可见，位置与相对大小严格同源）：
 *  · 星×14（原片 14 颗四角辉光星——非 7 颗圆点）：位置/大小逐一对应，
 *    各自相位 twk=.55+.45·sin(t·4.5+i·1.7)（周期 1.4s、相位 i·1.7s
 *    折算 CSS 延迟）、入夜自 -3.8px 垂落（原片 dropY lerp(-36,0)）；
 *  · 云×10（原片双层各 5 团圆——远层 .48 / 近层 .95，沿轨道底缘散布
 *    全宽——非三团挤一角）：入夜整体沉降 18/22px 淡出（cloudSink
 *    210px·.85/1.0），另有 7s 慢漂移（cloudDrift sin(t·.9)·14px）；
 *  · 流星：一次性（原片仅切换瞬间 mDt 0.14~0.72s 触发）——从左上
 *    (6.5,4) 划向右下 (28.9,16.9)，9px 尾迹 27.6° 倾角 + 头部亮点，
 *    .58s ease-out；此后每 6.5s 环境复划一轮；
 *  · 晨昏光：切换瞬间对角橙粉紫渐变闪现（原片 sunset=sin(night·π)
 *    过程中点峰值——两个方向切换都有）；
 *  · 月球陨石坑×5（原片 5 处双圈暗斑——非 3 处）：暗圈 + 右下错位
 *    亮圈（rgba(132,145,174,.46)/(182,192,214,.28)），随月滚入
 *    （rollShift lerp(110,0)→11px 平移）；
 *  · 日月球钮：三层径向（#FFF6B2→#FFCE3E→#F29818 日 / #F8FAFF→
 *    #DAE0EE→#9AA6C0 月，高光心 36%/36%）+ 三层同心环境光圈
 *    （原片 orbR+42k 三圈）+ 主辉光（32px blur 等比）。
 * 静态 DOM（index.html 声明）→ 启动一次即可；动态插入的开关无（当前
 * 全部开关为静态声明）。 */
function injectSwitchFx() {
  /* 穹顶两处：全层注入（夜基底/晨昏光/星空/云层/球钮——CSS 已含无 JS
   * 降级基础态，本注入只追加细节动画层，零布局、全合成器属性） */
  var SKY_STARS = [
    /* [x%, y%, 辉光外径 px, 闪烁延迟 s]——原片 14 星位 (sx+300)/600·100、
     * (sy+143)/286·100；spike=r·1.4·.0933·2.2（2.2× 明细放大） */
    [15.0, 22.7, 2.0, 0], [25.0, 38.1, 1.4, .3], [34.7, 19.2, 2.3, .6],
    [44.7, 33.9, 1.4, .9], [20.8, 64.8, 1.7, 1.2], [30.8, 73.8, 1.3, .1],
    [42.3, 57.5, 1.9, .8], [52.3, 23.5, 1.6, .5], [10.8, 53.5, 1.2, .2],
    [38.7, 45.8, 1.2, 1.3], [56.7, 69.6, 1.3, .2], [28.0, 54.2, 1.6, .5],
    [53.7, 42.3, 1.2, .8], [47.0, 77.6, 1.4, 1.1],
  ];
  var SKY_CLOUDS_BACK = [
    /* 原片 backClouds [[20,105,86]…] → x=(cx+300)/600·56px, y=(cy+143)/286·30px, d=cr·.1049·2px */
    [29.9, 26.1, 18], [38.8, 24.6, 20.6], [48.4, 21.8, 21.8],
    [21.0, 27.4, 16], [54.6, 16.6, 18.8],
  ];
  var SKY_CLOUDS_FRONT = [
    /* 原片 frontClouds [[-40,138,78]…] 同上折算 */
    [24.3, 29.5, 16.4], [33.1, 28.4, 18], [42.4, 27.4, 19.3],
    [51.1, 23.6, 20.1], [55.5, 19.0, 16.4],
  ];
  function skyClouds(list) {
    return list.map(function (c) {
      return '<i class="scl" style="left:' + (c[0] - c[2] / 2) + 'px;top:' + (c[1] - c[2] / 2)
        + 'px;width:' + c[2] + 'px;height:' + c[2] + 'px"></i>';
    }).join("");
  }
  var starHtml = SKY_STARS.map(function (s) {
    return '<i class="sky-star" style="--x:' + s[0] + '%;--y:' + s[1] + '%;--s:' + s[2]
      + 'px;--d:' + s[3] + 's"><i></i></i>';
  }).join("");
  document.querySelectorAll(".switch.sky .slider").forEach(function (sl) {
    if (sl.querySelector(".sky-orbwrap")) return;
    sl.insertAdjacentHTML("beforeend",
      '<i class="sky-base" aria-hidden="true"></i>'
      + '<i class="sky-sunset" aria-hidden="true"></i>'
      + '<i class="sky-nightfx" aria-hidden="true">' + starHtml + '<i class="sky-meteor"></i></i>'
      + '<i class="sky-clouds" aria-hidden="true">'
      + '<i class="sclayer back"><i class="scdrift">' + skyClouds(SKY_CLOUDS_BACK) + "</i></i>"
      + '<i class="sclayer front"><i class="scdrift">' + skyClouds(SKY_CLOUDS_FRONT) + "</i></i>"
      + "</i>"
      + '<i class="sky-orbwrap" aria-hidden="true"><i class="orb-sun"></i><i class="orb-moon"></i><i class="sky-orbcraters"></i></i>');
  });
  /* v2.1.28 一次性动画重触发：切换瞬间（两方向）重放晨昏光；切入夜间
   * 加映一次性流星（原片 isFinalSkyNight 语义——CSS 选择器挂在
   * :checked 上，白天方向自动不触发）。classList 移除→强制 reflow→
   * 加回 = 标准 CSS 动画重启手法。 */
  document.querySelectorAll(".switch.sky input").forEach(function (inp) {
    inp.addEventListener("change", function () {
      var sw = inp.closest(".switch.sky");
      if (!sw) return;
      sw.classList.remove("sky-play");
      void sw.offsetWidth;
      sw.classList.add("sky-play");
    });
  });
  /* 极简苹果触点涟漪（非穹顶的全部开关） */
  document.querySelectorAll(".switch:not(.sky) .slider").forEach(function (sl) {
    if (!sl.querySelector(".sw-fx")) {
      sl.insertAdjacentHTML("beforeend", '<i class="sw-fx" aria-hidden="true"></i>');
    }
  });
}

/* 早期应用（首帧即正确材质/主题/字号/字族） */
applyDisplayPrefs();
/* v2.1.27 开关动态层注入（穹顶星/流星/云 + 苹果涟漪——静态 DOM 一次） */
injectSwitchFx();
/* 引动期字体清单一次同步短查（仅当选中了自定义字体时——@font-face 需要
 * 就绪字体清单才能注入；无选中 = 默认字族零开销跳过。fontListJson 是
 * fonts/ 目录 listing + 内存目录合并，微秒级，不违桥线程纪律） */
(function () {
  try {
    var fid = String(store.get("uiFontId", "") || "");
    if (fid && HAS_BRIDGE && AndroidApp.fontListJson) {
      dfFontItems = JSON.parse(AndroidApp.fontListJson());
      dfEnsureFontFaces();
      dfApplyFont();
    }
  } catch (e) {}
})();


/* ═══ v8.0.7 版本记录（7.15.14 UI × GKD 内核融合版）═══
 * versionCode 87100：跨 86400 段递增（8.0.4-8.0.6 与旧版 7.15.x 存量都收到更新提示）
 *
 * v8.1.5 记录同源修复：v8.1.3/v8.1.4 两版发布时本对象未随版本迭代（版本号取
 * appVer() 实时值、记录却停留 v8.1.2 文案——用户实锤「版本记录明显不对」）。
 * 本版起两道机械闸：①发布闸 scripts/check-version-record.py（构建版本·
 * 更新清单·页面记录三方核对，时间戳与版本不对应即拒发布）；②运行时自愈
 * （检查更新确认「已是最新」时以本版清单重绘记录，见 manifestRecord）。
 *
 * v8.1.6 记录简约化（用户指令「每次版本迭代的功能都清楚简约的写明哪些地方
 * 更新，不要嘟嘟拉拉一大串字显示在记录里」）：功能条目改为一句话短条目
 * （每条 ≤ 20 字）；详细证据与发布核验一律不入记录（在 docs/release-evidence-v816.md）。 */
const CURRENT_RELEASE = {
  version: "2.1.77",
  versionCode: 100900,
  date: "2026-12-26",
  title: "无障碍开启与重绑修复版",
  /* v2.1.77（100900 · 正式版）：针对 #3793/#3801「更新后无障碍开启不了」——
  *  ① 受控重启竞态根治：移除→延时→补回期间断开不再关总闸/不再中止留下空登记；
  *  ② 系统回收（登记仍在）不误判用户关闭：不关总闸 + 限频自动重绑；
  *  ③ 覆盖安装后按用户意图恢复无障碍登记（MY_PACKAGE_REPLACED，需写安全设置权限）；
  *  ④ 触摸优化/伴生服务默认隐藏，系统列表只留「开屏卫士」入口；
  *  ⑤ 服务连上同时恢复总闸与匹配，开启即守护；H5 帮助补系统安装器覆盖安装提示。 */
  features: [
    "无障碍开启重绑竞态修复",
    "系统回收不再误关总闸",
    "覆盖安装后自动恢复无障碍",
    "内部无障碍入口默认隐藏",
    "开启后立即恢复防护状态",
  ],
  summary: "v2.1.77 正式版：修复更新后无障碍开启不了——受控重启竞态根治、系统回收不再误关总闸并限频自动重绑、覆盖安装后按用户意图恢复登记、内部无障碍入口默认隐藏、开启即恢复防护。",
  notes: "【无障碍】修复更新后开启不了：受控重启（移除→延时→补回）期间断开不再关闭总闸、不再中止留下空登记；系统回收（登记仍在）不再误判为用户关闭，保持总闸并按 10 秒限频自动重绑；覆盖安装（MY_PACKAGE_REPLACED）后此前开过且非显式关闭的设备有写安全设置权限时自动写回登记；服务连上同时恢复总闸与匹配开关，开启即守护（不再 5 秒假暂停）；触摸优化/伴生服务默认隐藏，系统无障碍列表只显示「开屏卫士」一个入口；H5 帮助补充「开关能点但马上弹回时用文件管理器走系统安装器覆盖安装」。",
};


/* v8.1.5：版本记录自愈——从更新清单（本版）提取记录三要素。
 * 背景：v8.1.3/v8.1.4 内置 CURRENT_RELEASE 未随版本选代，版本页出现
 * 「新版本号 + 旧版本文案/日期」混版。自愈链：检查更新确认「已是最新」
 * 且清单 versionName == 本机版本时，以清单重绘记录（发布日期 publishedAt /
 * 标题（首个 # 标题行）/ 功能）。即使内置记录意外过期也会自动纠正。
 * v8.1.6 简约化（用户指令：不要一大串字）：优先取「更新内容」小节下的
 * 短条目（每条 ≤ 30 字，最多 5 条）；旧格式清单（无该小节）回落节标题。 */
function manifestRecord(d) {
  const lines = String((d && d.notes) || "").split("\n");
  let title = "";
  const feats = [];
  let inUpdateSection = false;
  const clean = (s) => s
    .replace(/\[([^\]]*)\]\([^)]*\)/g, "$1").replace(/[*`>]/g, "").trim();
  for (let i = 0; i < lines.length; i++) {
    const t = lines[i].trim();
    if (/^#\s+/.test(t) && !/^##/.test(t) && !title) {
      title = t.replace(/^#\s+/, "")
        .replace(/^开屏卫士\s*v[\d.]+\s*[·]\s*/, "")
        .replace(/\[([^\]]*)\]\([^)]*\)/g, "$1").replace(/[*`>]/g, "").trim();
    } else if (/^##+\s+/.test(t)) {
      const s = clean(t.replace(/^#+\s*/, ""));
      /* 「更新内容」小节：进入短条目模式（v8.1.6 简约化记录的规范格式） */
      if (/^(?:[一二三四五六七八九十]+、)?(更新内容|更新记录|功能更新)/.test(s)) {
        inUpdateSection = true;
        continue;
      }
      inUpdateSection = false;
      /* 发布过程元数据节不入版本记录（用户面向的是功能，不是发布核验——
       * 兼容「五、发布核验」带中文序号前缀的节标题形态）；v2.1.35 同步
       * 放宽：条数 5→8（#2668 显示不全的条目维度） */
      if (s && s.length >= 2 && feats.length < 8 &&
          !/^(?:[一二三四五六七八九十]+、)?(下载|版本信息|发布核验|SHA-256)/.test(s)) {
        feats.push(s.length > 60 ? s.slice(0, 58) + "…" : s);
      }
    } else if (inUpdateSection && feats.length < 8) {
      /* 短条目行：- / * / ①-⑳ / 1. 形态——v2.1.35（#2668「更新日志显示
       * 不全」）：上限 30→60 字 + 条数 5→8（v8.1.6 简约化把每条便笈硬截
       * 在 30 字，实际发布条目 60-80 字——用户看到的是被拦腰斩断的
       * 半句话；60 字兼顾简约与完整句意，超长仍截断但保留主体语义）。 */
      let s = null;
      const num = t.match(/^(\d{1,2})[.、)）]\s*(.+)$/);
      if (t.startsWith("- ") || t.startsWith("* ")) s = t.slice(2);
      else if (num) s = num[2];
      else if (/^[①-⑳]/.test(t)) s = t.slice(1);
      if (!s) continue;
      s = clean(s);
      if (s.length < 2) continue;
      feats.push(s.length > 60 ? s.slice(0, 59) + "…" : s);
    }
  }
  const dt = String((d && d.publishedAt) || "").slice(0, 10);
  return {
    date: /^\d{4}-\d{2}-\d{2}$/.test(dt) ? dt : "",
    title: title || "",
    features: feats,
  };
}

/* v8.1.5：版本记录统一渲染（初始内置记录 / 检查更新自愈重绘共用） */
function renderChangelog(rec) {
  const r = rec || {};
  const feats = (r.features && r.features.length) ? r.features : (CURRENT_RELEASE.features || []);
  $("#changelog").innerHTML =
    '<div class="log-item"><div class="log-v">v' + esc(appVer())
    + (r.date ? ' · ' + esc(r.date) : '')
    + '</div>'
    + '<div class="log-d"><b>' + esc(r.title || CURRENT_RELEASE.title) + '</b></div>'
    + feats.map((f, i) =>
        '<div class="log-d">' + (i + 1) + ". " + esc(f) + '</div>').join("")
    + '</div>';
}

/* v7.0.0 新版功能描述（规范：≤5 个标题、带序号；检查更新发现新版本时就地渲染
 * ——v7.15.7 起检查更新在「版本」页）。
 * 优先用 Java 桥预解析的 headlines[]（Net.parseRelease → core.ReleaseNotes
 * 纯函数，格式四代兼容：1. 序号 / ① / #- / - *）；桥字段缺失时回落 JS 解析。 */
function notesToHeadlines(d, maxN) {
  const cap = maxN || 5;
  let heads = [];
  try {
    if (d && Array.isArray(d.headlines)) heads = d.headlines.filter(h => h && h.length >= 2);
  } catch (e) {}
  if (!heads.length) {
    const out = [];
    const lines = String((d && d.notes) || "").split("\n");
    for (let i = 0; i < lines.length; i++) {
      let t = lines[i].trim();
      if (!t) continue;
      let s = null;
      const num = t.match(/^(\d{1,2})[.、)）]\s*(.+)$/);
      if (num) s = num[2];
      else if (t.charAt(0) === "#") s = t.replace(/^#+\s*/, "");
      else if (t.startsWith("- ") || t.startsWith("* ")) s = t.slice(2).trim();
      else if (/^[①-⑳]/.test(t)) s = t.slice(1).trim();
      if (!s || s.length < 2) continue;
      s = s.replace(/\[([^\]]*)\]\([^)]*\)/g, "$1").replace(/[*`>]/g, "").trim();
      if (s.length > 44) s = s.slice(0, 42) + "…";
      if (out.indexOf(s) < 0) out.push(s);
      if (out.length >= cap) break;
    }
    heads = out;
  }
  return heads.slice(0, cap);
}

/* v7.0.0：新版本功能描述渲染（我的页检查更新就地显示，≤5 条带序号）。
 * 顶部更新横幅已整体移除（用户实锤：每次检查更新出两个提示——只保留
 * 手动检查更新这一条路径，下载也只能从这里发起）。 */
function renderReleaseNotes(d) {
  const box = $("#page-notes");
  if (!box) return;
  const heads = notesToHeadlines(d, 5);
  box.innerHTML = heads.length
    ? '<div class="pn-title">新版本功能</div>'
      + heads.map((h, i) => '<div class="pn-item">' + (i + 1) + ". " + esc(h) + "</div>").join("")
    : "";
  box.style.display = heads.length ? "" : "none";
}

/* v5.8.0：权限使用审计卡已移除（用户实测：我的模块不需要展示权限审计——
 * 零权限声明已在 GitHub README 与系统设置里可查，App 内不再堆叠信息）。 */

/* ══════════ 路由（v2.1.15 四 Tab + 功能子页导航栈）══════════
 * 底栏四 Tab：home / features / version / me（用户指令「底栏只保留
 * 首页、功能、版本、我的」）；规则与反馈不再是 Tab——由「功能」垂直列
 * 下钻进入（可多层：功能 → 规则 → 订阅规则分类）。
 * · featStack：功能子页栈，返回头逐层回退，回到栈底即回功能列表；
 * · tab 记忆只记 Tab 级页（子页不记忆——重进回到功能列表，层级清晰）；
 * · 历史 lastPage=rules/feedback 映射到 features（两模块均已迁入功能）；
 * · 切页一律回顶（v8.2.3 语义不变）。 */
let featStack = [];
function showPageRaw(id) {
  $$(".page").forEach(p => p.classList.remove("active"));
  const pg = document.getElementById(id);
  if (pg) pg.classList.add("active");
  try { window.scrollTo(0, 0); } catch (e) {}
}
/* v2.1.72 切页顺滑：重渲染型页面（日志 / 反馈 / 快照学习 / 字体）推迟到首帧绘制后
 * 再填充——先让新页以现有内容瞬时上屏，避免「点 Tab → 主线程重排整页 → 白帧滞留」。
 * 无 rAF 的环境（旧 WebView / 纯预览）同步回退，行为与旧版一致。 */
function afterPaint(fn) {
  if (window.requestAnimationFrame) {
    requestAnimationFrame(function () {
      requestAnimationFrame(function () {
        try { fn(); } catch (e) {}
      });
    });
  } else {
    try { fn(); } catch (e) {}
  }
}
function onPageShow(id) {
  if (id === "page-home") refreshHome();
  if (id === "page-me") { renderHelpDynamic(); afterPaint(function () { renderLog(); renderReport(); }); }
  /* v2.1.15：进入功能页同步行内开关键勾选态（弹窗广告屏蔽——state.popupShield；
   * applyHomeState 内含全部开关同步，元素不在当前页时无害） */
  /* v2.1.30：触摸优化（特权服务）行已按用户指令取消——syncPrivilegeCard 随行退役 */
  if (id === "page-features") applyHomeState(getRealState());
  if (id === "page-feat-whitelist") renderWhitelist(true);
  /* v2.1.35 弹窗防护页已移除（按需订阅定案：分类开关入口 = 原生规则页）。 */
  if (id === "page-feat-toast") syncToastFeaturePage();
  if (id === "page-feat-crules") afterPaint(function () { renderLearningPage(); }); // v2.1.57 快照学习新链路（旧拍屏/表单整体退役）
  if (id === "page-feedback") afterPaint(function () { initFeedbackPage(); });
  /* v2.1.20：反馈回复页——进页拉取（含本地已发合并），手动刷新可强制 */
  if (id === "page-feedback-replies") afterPaint(function () { initFeedbackReplies(); });
  /* v2.1.21：显示模块三子页——材质/深色开关同步 + 字体页初始化
   * （示例文本/滑杆/字体清单/进度轮询接续）。 */
  if (id === "page-display-material") syncDisplayToggles();
  if (id === "page-display-dark") syncDisplayToggles();
  if (id === "page-display-font") afterPaint(function () { dfInitFontPage(); });
  /* v2.1.41 特权服务/常驻通知模块页——进页即同步状态（用户指令「把GKD
   * 的特权服务模块、常驻通知模块拿来放在功能模块里」）。 */
  if (id === "page-features") syncPrivilegeRow();
  if (id === "page-feat-notify") syncNotifyPage();
}
function showTab(pg) {
  featStack = [];
  $$(".tabbtn").forEach(x => x.classList.remove("active"));
  const btn = document.querySelector('.tabbtn[data-page="' + pg + '"]');
  if (btn) btn.classList.add("active");
  showPageRaw("page-" + pg);
  /* v2.1.2 tab 记忆（看门狗 reload / 退出重进后回到最后所在 Tab） */
  try { store.set("lastPage", pg); } catch (e) {}
  onPageShow("page-" + pg);
}
$$(".tabbtn").forEach(b => b.addEventListener("click", () => showTab(b.dataset.page)));
/* v2.1.55 规则 / 应用两个模块改为原生页（用户指令：规则模块整体替换、应用白
 * 名单模块换成应用模块）：这两行不再进 H5 子页栈，改为经桥拉起原生页。
 * 桥不在场（纯浏览器预览 / 旧桥）或拉起失败时给出可行动提示。
 * v2.1.67 起白名单应用同走这条链（openWhitelist）。 */
function openNativeModule(method, label) {
  try {
    var bridge = window.AndroidApp;
    if (bridge && typeof bridge[method] === "function") {
      var r = bridge[method]();
      var ok = true;
      if (typeof r === "string") { try { ok = JSON.parse(r).ok !== false; } catch (e) {} }
      if (ok) return;
    }
  } catch (e) {}
  toast("当前环境无法打开「" + label + "」页，请更新卫士后重试");
}
function navFeat(pageId) {
  if (pageId === "page-feat-rules") return openNativeModule("openRules", "规则");
  if (pageId === "page-feat-apps") return openNativeModule("openApps", "应用");
  /* v2.1.67 白名单应用（原生页，位于「应用」行下方） */
  if (pageId === "page-feat-whitelist") return openNativeModule("openWhitelist", "白名单应用");
  featStack.push(pageId);
  showPageRaw(pageId);
  onPageShow(pageId);
}
function featBack() {
  featStack.pop();
  const prev = featStack[featStack.length - 1];
  if (prev) { showPageRaw(prev); onPageShow(prev); }
  else showTab("features");
}
$$(".feat-row").forEach(b => {
  /* v2.1.15：行内开关键行（弹窗广告屏蔽）无 data-feat——不进导航栈 */
  if (!b.dataset.feat) return;
  b.addEventListener("click", () => navFeat(b.dataset.feat));
});
$$(".feat-back").forEach(b => b.addEventListener("click", featBack));
/* v2.1.35 弹窗防护页整体移除（用户指令「去除弹窗防护模块，还是让用户
 * 按需去订阅规则里自己开启」）：POPUP_CORE_CATS / renderPopupHub /
 * popupCatSet / bindPopupBatch / syncPopupDesc / popup-goto-home 全链下架。
 * 分类开关入口 = 原生规则页（v2.1.55 起，H5 page-rules 已下架）；
 * 规则匹配总开关本体 = 首页「暂停防护」（setMasterOn 双写，不变）。 */

/* ══════════ v2.1.42 特权服务行直达 + 常驻通知（GKD 模块移植）══════════
 * 用户指令（2026-12-15）：「特权模式有很大问题，要像GKD那样进行分类
 * ROOT,ADB,手动，外部这样进行分类，现在我们这里纯属四不像……最重要的
 * 是把功能拿过来能用，你懂吗？UI符合我们主题就行」。
 * v2.1.41 的 H5 中转状态页（营销卡+连接/停止钮）被点名四不像——本版
 * 整页下架，功能页「特权服务」行点按直接拉起原生 PrivilegeScaffold
 * （GKD 官方「特权服务」页同一组件：ROOT/ADB（无线配对）/手动/外部
 * 四通道分类 + 设备指纹 + 本地网络/电池优化引导），品牌绿主题由
 * PrivilegeServiceActivity 承担；行描述就地亮牌三态（已连接/恢复中/
 * 未连接）。停止/管理在原生页内完成（GKD 同款），H5 不再重复。 */
function syncPrivilegeRow() {
  const descEl = $("#feat-priv-desc");
  if (!descEl) return;
  if (!HAS_BRIDGE || !AndroidApp.privilegeStatusAsync) {
    descEl.textContent = "ROOT/ADB/手动/外部 四通道 · 仅 APK 内可用";
    return;
  }
  netCall("privilegeStatusAsync").then(d => {
    if (!d || !d.ok) return; /* 读取失败保持现文案（下次进页重试） */
    const s = d.status;
    if (s === "connected") {
      descEl.textContent = "已连接 · 点击走特权通道（更快更稳）";
    } else if (s === "desired") {
      descEl.textContent = "恢复中 · 自动重连（断开自动回退无障碍）";
    } else {
      descEl.textContent = "未连接 · ROOT/ADB/手动/外部 四通道";
    }
  });
}
function syncNotifyPage() {
  applyHomeState(getRealState()); // toggle-status-service 勾选态同步
  if (!HAS_BRIDGE || !AndroidApp.notifInfoAsync) return;
  netCall("notifInfoAsync").then(d => {
    if (!d || !d.ok) return;
    const permRow = $("#notif-perm-row");
    if (permRow) permRow.hidden = d.perm !== false;
    const tEl = $("#notif-title"), xEl = $("#notif-text");
    if (tEl && d.useCustom) tEl.value = d.title || "";
    if (xEl && d.useCustom) xEl.value = d.text || "";
    const descEl = $("#feat-notify-desc");
    if (descEl) descEl.textContent = d.enabled ? "已开启 · 通知栏常驻守护状态" : "通知栏常驻守护状态 · 防杀后台 · 可自定义";
  });
}
function initPrivNotifyPages() {
  /* 特权服务行直达（v2.1.42）：点行拉起原生 GKD 连接页；结果 JSON 化
   * （v2.1.41 召回根因①：旧 try/catch 只能拦同步异常，桥内 tryStartActivity
   * 的失败只能靠原生 toast——现桥返回 ok/fail，H5 给可行动提示）。 */
  const privRow = $("#feat-priv-row");
  if (privRow) privRow.addEventListener("click", () => {
    if (!HAS_BRIDGE || !AndroidApp.privilegeOpen) { toast("仅 APK 内可用"); return; }
    let r = null;
    try { r = JSON.parse(AndroidApp.privilegeOpen() || "{}"); } catch (e) {}
    if (!r || !r.ok) toast((r && r.error) || "拉起连接页失败——重试一次");
  });
  /* 常驻通知页：开关走 bindToggle（statusService 已入原生 H5_STATE_KEYS）、
   * 权限跳转、文案保存/恢复。 */
  bindToggle("toggle-status-service", "statusService", "常驻通知已开启——通知栏实时显示守护状态", "常驻通知已关闭（跳广告照常，仅少了防杀后台保险）");
  const permBtn = document.querySelector('#page-feat-notify [data-act="notif-perm"]');
  if (permBtn) permBtn.addEventListener("click", () => {
    if (HAS_BRIDGE && AndroidApp.openNotifSettings) { try { AndroidApp.openNotifSettings(); } catch (e) {} }
  });
  const saveBtn = $("#notif-save-btn");
  if (saveBtn) saveBtn.addEventListener("click", () => {
    const t = ($("#notif-title") || {}).value || "";
    const x = ($("#notif-text") || {}).value || "";
    netCall("setNotifCustomAsync", t.trim(), x.trim()).then(r => {
      if (r && r.ok) { toast(x.trim() ? "通知文案已保存并生效" : "已恢复默认文案（实时守护状态）"); syncNotifyPage(); }
      else toast((r && r.error) || "保存失败，请重试");
    });
  });
  const clearBtn = document.querySelector('#page-feat-notify [data-act="notif-clear"]');
  if (clearBtn) clearBtn.addEventListener("click", () => {
    const tEl = $("#notif-title"), xEl = $("#notif-text");
    if (tEl) tEl.value = "";
    if (xEl) xEl.value = "";
    netCall("setNotifCustomAsync", "", "").then(r => {
      if (r && r.ok) { toast("已恢复默认文案（实时守护状态）"); syncNotifyPage(); }
      else toast((r && r.error) || "操作失败，请重试");
    });
  });
}
initPrivNotifyPages();

/* ══════════ v2.1.16 侧边返回手势（全面屏习惯迁移）══════════
 * 用户指令：全面屏手机都习惯侧边返回——此前侧滑/返回键直接退出卫士，
 * 必须点左上角 < 才能逐层返回。现协议：功能子页栈有层 / 任一弹窗在场
 * 时，侧滑返回 = 逐层返回（与 < 同效）；仅在根页（四 Tab + 无弹窗）
 * 时侧滑才是默认行为（退出）。
 * 机制：H5 每次导航/弹窗状态变化后 h5BackSync() 把 canBack 旗标推给
 * 原生（AndroidApp.setH5CanBack）；原生 OnBackPressedCallback（MainActivity
 * 单例注册，跨 WebView 重建存续）按旗标拦截系统返回（手势/按键同源），
 * 拦截时回调 window.__h5Back() 执行逐层返回。无桥环境（浏览器预览）
 * 旗标推送静默跳过，不影响任何既有行为。 */
function h5BackSync() {
  try {
    const can = featStack.length > 0
      || !!document.querySelector(".dlg-mask")
      || !!document.getElementById("splash-tip-modal")
      || !!document.getElementById("upload-done-modal");
    if (HAS_BRIDGE && AndroidApp.setH5CanBack) AndroidApp.setH5CanBack(can);
  } catch (e) {}
}
window.__h5Back = function () {
  try {
    if (document.querySelector(".dlg-mask")) {
      /* v2.1.57：旧选择器/表单弹窗已退役，统一 dlgClose */
      dlgClose();
    } else if (document.getElementById("splash-tip-modal")) {
      closeSplashTip();
    } else if (document.getElementById("upload-done-modal")) {
      closeModal();
    } else if (featStack.length > 0) {
      featBack();
    }
  } catch (e) {}
  h5BackSync();
};
/* 导航/弹窗生命周期挂钩（幂等——多推无害，漏推由下一状态变化自愈；
 * 全部为顶层函数声明，重赋值后既有调用点经绑定晚绑定自然走包裹版） */
(function () {
  const _showTab = showTab, _navFeat = navFeat, _featBack = featBack;
  showTab = function (pg) { _showTab(pg); h5BackSync(); };
  navFeat = function (pid) { _navFeat(pid); h5BackSync(); };
  featBack = function () { _featBack(); h5BackSync(); };
  const _dlgOpen = dlgOpen, _dlgClose = dlgClose;
  dlgOpen = function (id, html) { const w = _dlgOpen(id, html); h5BackSync(); return w; };
  dlgClose = function () { _dlgClose(); h5BackSync(); };
  const _closeSplash = closeSplashTip, _closeModal = closeModal;
  closeSplashTip = function () { _closeSplash(); h5BackSync(); };
  closeModal = function () { _closeModal(); h5BackSync(); };
})();

/* v2.1.2：恢复上次所在页（tab 记忆读侧）——合法页名白名单校验，
 * 坏值/空值回落默认首页态（HTML 初始即 home active，无需操作）。
 * v2.1.15：四 Tab 迁移——历史记忆 rules/feedback 映射 features
 * （两模块已迁入功能）；help 等白名单外值落回首页（白名单外即忽略）。 */
function restoreLastPage() {
  let pg = "home";
  try { pg = String(store.get("lastPage", "home") || "home"); } catch (e) {}
  if (pg === "rules" || pg === "feedback") pg = "features";
  if (["home", "features", "version", "me"].indexOf(pg) < 0) return;
  if (pg === "home") return;
  const btn = document.querySelector('.tabbtn[data-page="' + pg + '"]');
  if (btn && !btn.classList.contains("active")) btn.click();
}

/* ══════════ 首页：守护状态 ══════════ */
/* ═══ v8.2.8 三层同步（「点了不变/要切页才变/经常卡死」根治）═══
 * 病理：hero 按钮只能靠 5s 轮询拉取——点击后的 150ms 回读若被桥线程瞬时不畅
 * 拖住（或撞上 minimal 兑底），hero 就停在旧态，直到切页/重进才由下一次轮询
 * 纠正；重度时整个 JS 线程被同步桥调用拖死 = 「卫士卡死」（根因已在原生侧
 * 根治：state 冷路径 runBlocking、a11yEnabled 无界 binder 全部移下桥线程）。
 * 对策三层：①乐观渲染（点击瞬间先行呈现目标态，零等待）；②原生推送
 * （__srvStateCb：running/masterOn 任一变化即时到达重渲染）；③拉取兑底
 * （轮询/点击后回读，桥侧已全部非阻塞）。 */
let heroLast = { running: false, enabled: false, masterOn: true };
let heroRendered = false; // v2.1.25 脏检查：首帧渲染后稳态零写入
let lastRealState = null; // 最近一次非 minimal 真实 state（minimal 占位时沿用）

function getRealState() {
  const raw = store.get("state", null);
  if (raw && raw.minimal) return lastRealState || {}; // 占位态：沿用上次真实态，不当归零
  if (raw) lastRealState = raw;
  return lastRealState || {};
}

/* v8.2.8 原生服务状态推送（Kotlin WebUiSrvState：isRunning × enableAutomator
 * 任一变化 150ms 防抖合流后到达）——hero 即时纠偏，不再依赖轮询时序。 */
window.__srvStateCb = (s) => {
  try {
    const running = !!s.running;
    const masterOn = !!s.masterOn;
    const home = $("#page-home");
    if (home && home.classList.contains("active")) {
      renderHero(running, heroLast.enabled, masterOn);
      refreshBattery(running);
    } else {
      heroLast = { running: running, enabled: heroLast.enabled, masterOn: masterOn };
      heroRendered = false; /* v2.1.25 脏检查配套：离页推送只改内存不渲染——
       回页后首拍必须真渲染（否则三元组与 heroLast 相同被误跳过，DOM 陈旧） */
    }
  } catch (e) {}
};

/* v8.2.8 state 全量推送（Kotlin kvGet 冷路径后台补算完成时到达）——
 * stats/开关/日志即时补齐，不再等下轮轮询。 */
window.__stateCb = (raw) => {
  try {
    const d = (typeof raw === "string") ? JSON.parse(raw) : raw;
    if (d && !d.minimal) {
      lastRealState = d;
      /* v2.1.16 开关回弹修复第三层：无条件应用（旧版仅首页 active 才
       * 应用）——功能页行内开关（弹窗广告屏蔽/精简小气泡）与首页开关
       * 同源同步，推送到达即收敛（页面均常驻 DOM，隐藏页写入无害）。 */
      applyHomeState(d);
    }
  } catch (e) {}
};

/* ═══ v4.5.0 开关专用通道（状态竞态根治）═══
 * 「开启弹窗广告屏蔽之后又被 App 自动关闭」根因：UI 直接写 state 只落
 * prefs，服务内存旧副本落盘时整体覆盖回去 → 开关自动弹回。
 * 开关一律走 AndroidApp.setStateBool（改服务内存本体，唯一数据源）；
 * 浏览器演示环境（无桥）回退旧写入。 */
function bindToggle(id, key, onMsg, offMsg) {
  const el = $("#" + id);
  /* v2.1.55：白名单页下架后其两个开关键（toggle-wl-allow / toggle-a11y-wl）
   * 不在 DOM——能力迁入原生应用页，这里直接跳过绑定，不得抛错中断初始化 */
  if (!el) return;
  el.addEventListener("change", () => {
    /* v2.1.16 开关自动关闭根治（用户实锤「功能里的多个按钮开启了有时候会
     * 自动关闭」）：旧路径桥在场时只写原生设置、不更新 H5 本地 state 缓存
     * （lastRealState）——切页/页面重进的 applyHomeState(getRealState())
     * 会用切换前的陈旧 state 把勾选态翻回去（设置本体已生效，纯 UI 回弹；
     * 用户看到「自动关闭」再点一次 = 真关了）。三层修复：①本地缓存即时
     * 合并（此处，与无桥路径同款）；②原生 setStateBool 写后强制刷新 memo
     * 并推送新鲜 state（__stateCb）；③__stateCb 无条件应用（见上）。 */
    const st = getRealState();
    st[key] = el.checked;
    setRealState(st);
    if (HAS_BRIDGE && AndroidApp.setStateBool) {
      try { AndroidApp.setStateBool(key, el.checked); } catch (e) {}
    }
    toast(el.checked ? onMsg : offMsg);
  });
}

function setRealState(st) { store.set("state", st); }

function refreshHome() {
  const st = getRealState();
  applyHomeState(st);

  let running = false;
  let enabledInSettings = false;
  let masterOn = true;
  if (HAS_BRIDGE) {
    try { running = !!AndroidApp.isServiceRunning(); } catch (e) {}
    try { enabledInSettings = !!AndroidApp.a11yEnabledInSettings(); } catch (e) {}
    try { masterOn = AndroidApp.isMasterOn() !== false; } catch (e) {}
  }
  renderHero(running, enabledInSettings, masterOn);
  refreshBattery(running);
}

/* v8.2.8：首页 state 应用收口（轮询路径与 __stateCb 推送路径共用） */
/* v2.1.25 性能（用户指令「优化提速和功耗」）：元素级脏检查——值未变不写
 * DOM（textContent/checked 同值重写也走样式失效链；5s 一拍 × 10 处目标
 * 稳态下全是白付，写前比对让稳态归零）。 */
function setTxtIf(el, v) { if (el && el.textContent !== v) el.textContent = v; }
function setChkIf(el, v) { const c = v === true; if (el && el.checked !== c) el.checked = c; }
function applyHomeState(st) {
  const s = st.stats || {};
  setTxtIf($("#st-auto"), String(s.auto || 0));
  setTxtIf($("#st-popup"), String(s.popup || 0));
  setTxtIf($("#st-manual"), String(s.byApp ? Object.keys(s.byApp).length : 0));
  /* v2.1.34 公开版：popupShield 独立开关已退役（总开关=首页暂停防护按钮）。
 * 此处不再同步 #toggle-popup（元素已移除）；state.popupShield 仅由
 * heroNormalizeOnce 消费（历史错位态收敛）。 */
  /* v2.1.34 局部关闭开关勾选态同步（state.a11yWhitelist 随 buildStateJson 下发） */
  setChkIf($("#toggle-a11y-wl"), st.a11yWhitelist === true);
  setChkIf($("#toggle-learning"), st.learning !== false);
  /* v8.2.7 后台隐藏：与真实设置同步（state 快照来自 SettingsRepository——
   * 唯一数据源，H5 永不自行缓存防回弹）。 */
  setChkIf($("#toggle-hide-recent"), st.hideRecents === true);
  /* v2.1.1 跳过触发提示（toastWhenClick）：与真实设置同步；
   * 旧版 state 无此键时默认开（设置本体默认即 true）。 */
  setChkIf($("#toggle-action-toast"), st.actionToast !== false);
  /* v2.1.41 常驻通知开关勾选态（state.statusService 由原生 buildStateJson 下发） */
  setChkIf($("#toggle-status-service"), st.statusService === true);
  /* v2.1.15 精简小气泡（反馈 #2195 后续）：默认关（保持默认触发提示
   * 样式）；state 下发字段 actionToastCompact 由原生侧并行实现，
   * 缺失时恒为关。 */
  setChkIf($("#toggle-toast-compact"), st.actionToastCompact === true);
  /* v2.1.23 经典提示样式（反馈 #2365「跳过弹窗没以前好看，能不能加个开关
   * 自主选择」）：开启后触发提示弃用液态玻璃材质、回经典纯色底——默认关
   * （保持玻璃观感）；state 下发字段 actionToastClassic，缺失时恒为关。 */
  setChkIf($("#toggle-toast-classic"), st.actionToastClassic === true);
  /* v2.1.19 仅名单内生效（反馈 #2242）：白名单页开关勾选态 + 三处文案
   * 随 state 同步（旧版 state 无此键时默认关——设置本体默认即 false）。 */
  setChkIf($("#toggle-wl-allow"), st.matchAllowMode === true);
  applyWlModeCopy();
}

function renderHero(running, enabledInSettings, masterOn) {
  /* v2.1.25 性能（用户指令「优化提速和功耗」）：5s 轮询脏检查——三元组
   * （服务态/系统登记/总开关）未变时零 DOM 写入。旧版每拍无条件重写
   * mascot.innerHTML（<img> 重建=图片重解码）+ 8 处文本/显隐——首页是
   * 停留最久的页面，稳态下这笔开销每 5 秒白付一次。乐观渲染路径
   * （暂停/恢复点击）先改 heroLast 再等推送纠偏：原生未生效时下一拍
   * 三元组回摆 → changed → 重渲染纠偏，语义不变。 */
  const changed = (running !== heroLast.running || enabledInSettings !== heroLast.enabled
    || masterOn !== heroLast.masterOn);
  heroLast = { running: running, enabled: enabledInSettings, masterOn: masterOn };
  if (!changed && heroRendered) return;
  heroRendered = true;
  const card = $("#hero-card");
  const mascot = $("#hero-mascot");
  const title = $("#hero-title");
  const sub = $("#hero-sub");
  const btn = $("#btn-enable");
  const revive = $("#btn-revive");
  const resume = $("#btn-resume");
  const pause = $("#btn-pause");
  const tip = $("#hero-tip");
  const a11yHelp = $("#btn-a11y-help");
  btn.style.display = "none";
  revive.style.display = "none";
  resume.style.display = "none";
  pause.style.display = "none";
  if (a11yHelp) a11yHelp.style.display = "none";
  if (running && !masterOn) {
    card.classList.remove("on");
    card.classList.add("paused");
    mascot.innerHTML = mascotImg(88, "off");
    title.textContent = "已暂停";
    /* v2.1.34 公开版：总闸语义已升级（enableMatch 同写）——暂停即全部
     * 规则停用：不匹配、不点击、不评估（近零耗）。 */
    sub.textContent = "暂停期间不匹配不点击（全部规则停用）";
    resume.style.display = "";
    /* v2.1.44 #2936 暂停态自检：暂停中广告不跳是未开枪不是失灵——同屏
     * 给自检引导（恢复即回岗），不再只有一句停用说明 */
    tip.textContent = "广告没跳？因为卫士在暂停（不匹配不点击）——点「恢复守护」即回岗；系统开关一直开着，恢复无需重投权限";
  } else if (running) {
    card.classList.add("on");
    card.classList.remove("paused");
    mascot.innerHTML = mascotImg(88, "on");
    title.textContent = "守护中";
    sub.textContent = "广告露头就秒跳";
    pause.style.display = "";
    tip.textContent = "关闭防护请用此开关/通知栏按钮（别去系统设置关，重开要看 10 秒警告）";
  } else if (enabledInSettings) {
    card.classList.remove("on", "paused");
    mascot.innerHTML = mascotImg(88, "off");
    title.textContent = "服务待恢复";
    sub.textContent = "系统仍登记，正在/可一键重拉";
    revive.style.display = "";
    /* v2.1.49（#3394 后续·部分厂商深杀补强）：待恢复态多发生在清理后台后
     * ——同屏给防杀两步（最近任务锁定 + 电池无限制），治本不治标。 */
    tip.textContent = "点「一键恢复」重新拉起（不碰系统设置，无需 10 秒等待）；反复被杀请在最近任务里锁定卫士 + 电池设为无限制";
  } else {
    card.classList.remove("on", "paused");
    mascot.innerHTML = mascotImg(88, "off");
    title.textContent = "未开启";
    sub.textContent = "无障碍跳过服务";
    btn.style.display = "";
    /* v2.1.43（#2917 小米 14 重启后勾选无效实锤）：未开启态同屏给解法入口
     * ——受限设置/自启动被杀两大高频卡点就地可查，不再只能干瞪眼 */
    if (a11yHelp) a11yHelp.style.display = "";
    tip.textContent = "开启时会弹 10 秒安全确认（系统防诈设计），等待后确认即可；打不开看下方解法";
  }
}

/* ══ v2.1.43 无障碍打不开解法弹窗（#2917 实锤驱动）═══
 * 小米 14（Android 17）用户原话「重启之后点击无障碍，即使点勾选了也没有
 * 办法打开」——两大高频卡点：
 * · HyperOS/MIUI「受限的设置」：非应用商店安装的应用默认禁止开启
 *   无障碍，勾选即被系统弹回——需先在应用详情 ⋮ 菜单「允许受限的设置」；
 * · 重启后自启动被杀：系统重启时无障碍服务被回收且不自动恢复——
 *   自启动授权 + 电池元限制是根治面。
 * 弹窗按品牌分组给路径，与 GKD 帮助文档同源口径，贴合本项目文案风格。 */
function openA11yHelpDialog() {
  const existed = document.getElementById("a11y-help-dialog");
  if (existed) { existed.remove(); }
  dlgOpen("a11y-help-dialog",
    '<div class="dlg-card" aria-label="无障碍开启解法">' +
      '<div class="dlg-head">' +
        '<div class="dlg-title">无障碍打不开？按机型对号入座</div>' +
        '<div class="dlg-sub">勾选被弹回/重启后失效都是系统限制，不是坏了——按下面做一次就好</div>' +
      "</div>" +
      '<div class="dlg-body">' +
        '<div class="a11y-help-sec">小米 / 红米（MIUI · HyperOS）</div>' +
        '<div class="a11y-help-step">① 系统设置 → 应用 → 应用管理 → <b>开屏卫士</b> → 右上角「⋮」→ <b>允许受限的设置</b>（非商店安装的应用默认禁无障碍，勾选会被弹回——这就是「点了没反应」的根因）</div>' +
        '<div class="a11y-help-step">② 回到 设置 → 更多设置（或「辅助功能」）→ 无障碍 → 开屏卫士 → 开启</div>' +
        '<div class="a11y-help-step">③ 重启后失效：应用详情 → 省电策略 → <b>无限制</b>，并在手机管家→自启动管理里允许开屏卫士</div>' +
        '<div class="a11y-help-sec">荣耀 / 华为（MagicOS · HarmonyOS）</div>' +
        '<div class="a11y-help-step">设置 → 辅助功能（或「无障碍」）→ 已下载的应用 → 开屏卫士 → 开启；重启后失效同样改省电策略为「允许后台活动」</div>' +
        '<div class="a11y-help-sec">OPPO / 一加（ColorOS）</div>' +
        '<div class="a11y-help-step">设置 → 其他设置（或「系统设置」）→ 无障碍 → 开屏卫士；若列表为空：先到应用详情开启「自启动」再回来看</div>' +
        /* v2.1.44 #2936：vivo/iQOO 独立分组（OriginOS 同样有「受限的设置」
         * 闸——与小米同形，非商店安装默认禁无障碍，勾选被弹回） */
        '<div class="a11y-help-sec">vivo / iQOO（OriginOS）</div>' +
        '<div class="a11y-help-step">① 设置 → 应用与权限（或「应用」）→ 应用管理 → <b>开屏卫士</b> → 右上角「⋮」（或「更多」）→ <b>允许受限的设置</b>（非商店安装的应用默认禁无障碍，勾选被弹回的根因——与小米同形）</div>' +
        '<div class="a11y-help-step">② 回到 设置 → 快捷与辅助（或「更多设置」）→ 无障碍 → 开屏卫士 → 开启</div>' +
        '<div class="a11y-help-step">③ 重启后失效：应用详情 → 电池 → <b>允许后台高耗电</b>，并在 i 管家 → 应用管理 → 自启动里允许开屏卫士</div>' +
        '<div class="a11y-help-sec">通用排查</div>' +
        '<div class="a11y-help-step">· 开启时弹的「10 秒安全确认」是系统防诈设计，等它读完再点确定</div>' +
        '<div class="a11y-help-step">· 开关能点但马上弹回、反复如此：把安装包保存到文件管理器里点开，走系统安装器覆盖安装一次（部分系统会拦截经应用内更新/第三方安装器来源的无障碍授权）</div>' +
        '<div class="a11y-help-step">· 点本页「开启服务」会直达系统开关页，不用自己找</div>' +
        /* v2.1.44 #2936：暂停态自检——总闸暂停 = 全部规则停用，广告不跳
         * 先看首页是否「已暂停」 */
        '<div class="a11y-help-step">· 广告没被跳过？先看首页是否显示<b>「已暂停」</b>——暂停即全部规则停用（不匹配不点击），点「恢复守护」即回岗</div>' +
        '<div class="a11y-help-step">· 都不行就到「意见反馈」发一条（自动带日志），我们对着机型补引导</div>' +
      "</div>" +
      '<div class="dlg-foot">' +
        '<button type="button" class="btn btn-primary" data-act="close">我知道了</button>' +
      "</div>" +
    "</div>");
  const w = document.getElementById("a11y-help-dialog");
  if (w) {
    w.addEventListener("click", ev => {
      /* 点遮罩空白处同等于关闭（与快照弹窗同交互）；v2.1.73 关闭走对称收起动画 */
      const a = ev.target.closest ? ev.target.closest("[data-act]") : null;
      if ((a && a.getAttribute("data-act") === "close") || ev.target === w) {
        if (dlgGuardVV && dlgGuardVV.wrap === w) dlgClose(); else dismissDlgEl(w);
      }
    });
  }
}
const a11yHelpBtn = $("#btn-a11y-help");
if (a11yHelpBtn) a11yHelpBtn.addEventListener("click", openA11yHelpDialog);

/* v4.1.0 App 内主开关：暂停/恢复均不碰系统设置（免 10 秒警告）
 * v4.4.0：恢复后核实服务真活着（防「暂停期间服务被杀」→ 假恢复）
 * v8.2.8 乐观渲染：点击瞬间 hero 即呈目标态（按钮/标题/文案同步到位），
 * 原生 setMasterOn + __srvStateCb 推送 + 回读三层纠偏——「点了没反应/
 * 要切页才变」根治（用户实锤长期未解的病灶）。 */
$("#btn-pause").addEventListener("click", () => {
  if (!HAS_BRIDGE) return;
  renderHero(heroLast.running, heroLast.enabled, false); // 乐观：立即呈已暂停
  try { AndroidApp.setMasterOn(false); toast("已暂停 · 不匹配不点击，恢复时一键即回"); } catch (e) {}
  setTimeout(refreshHome, 150);
});

$("#btn-resume").addEventListener("click", () => {
  if (!HAS_BRIDGE) return;
  renderHero(heroLast.running, heroLast.enabled, true); // 乐观：立即呈守护中
  try { AndroidApp.setMasterOn(true); } catch (e) {}
  setTimeout(() => {
    // v4.4.0：恢复后核实服务真在运行（暂停期间被系统杀掉 = 假恢复）
    let alive = true;
    try { alive = !!AndroidApp.isServiceRunning(); } catch (e) {}
    if (!alive) { toast("服务已掉线，正在深度拉活…"); doRevive(); return; }
    toast("防护已恢复");
    refreshHome();
  }, 200);
});

/* v5.2.0 深度拉活（后台 15s 自适应 + 每轮复查登记；成功后暂停自动解除）
 * 绝不自动跳系统设置——10 秒强制警告只剩「开关真被吊销」时才需要
 * （issue#56：Redmi 25060RK16C 冷启动重绑慢，旧版 6s 窗口误判）
 * v8.2.4 回调超时兜底（12h 反馈 #1126「点一键恢复没反应、一直在恢复中」）：
 * 旧版 reviving=true 后唯一解除路径是原生回调——netCb 送达链上任何一环
 * 丢失（Activity 重建/WebView 换实例/协程异常）回调就永不到达，reviving
 * 永久卡 true：按钮/看门狗此后全部静默吞掉，「点了没反应」铁实锤。
 * 现在 20s 硬上限（原生最长 15s + 5s 余量）自动复位并提示重试——
 * 宁可让用户多点一次，绝不让他点不动。 */
let reviving = false;
let reviveFailCount = 0;
let reviveDeadline = 0;
function doRevive() {
  if (!HAS_BRIDGE) return;
  if (reviving) {
    /* v8.2.4：卡死自愈——超窗仍在恢复中说明回调已丢，立即复位放行重试 */
    if (Date.now() - reviveDeadline > 5000) {
      reviving = false;
    } else {
      return;
    }
  }
  reviving = true;
  reviveDeadline = Date.now() + 20000;
  toast("正在恢复…（最长 15 秒，不用去系统设置）");
  setTimeout(() => {
    /* 20s 回调未达 = 送达链丢失：复位 + 明示可重试（不再沉默吞点击） */
    if (reviving) {
      reviving = false;
      toast("恢复响应超时（回调未达）：请再点一次「一键恢复」");
      refreshHome();
    }
  }, 20000);
  try {
    AndroidApp.tryAutoReviveDeep("__reviveCb");
  } catch (e) {
    // 旧版同步兑底（理论上不会走到）
    try {
      const r = JSON.parse(AndroidApp.tryAutoRevive());
      if (window.__reviveCb) window.__reviveCb(null, r);
      return;
    } catch (e2) {}
    reviving = false;
    toast("恢复失败，请重试");
  }
}
window.__reviveCb = (name, r) => {
  reviving = false;
  try {
    if (r.ok) {
      reviveFailCount = 0;
      const ms = r.reviveMs ? ("（耗时 " + Math.round(r.reviveMs / 100) / 10 + "s）") : "";
      toast((r.resumed ? "已恢复守护（暂停已自动解除）" : "已恢复守护") + ms);
    } else if (r.reason === "need_toggle") {
      /* v2.1.48（#3394 OPPO 实锤「自动绑定恢复没有反应」）：系统绑定慢与
       * OEM 深杀（登记在但进程亡、系统永不重绑）同落此分支——旧文案让
       * 用户「再点一次」，深杀设备点几次都 15s 超时 =「没有反应」。改为
       * 失败计数：首次引导重试；连续第 2 次失败直接拉系统无障碍设置页
       *（a11yOpenSettings 已带 still_registered 守卫——登记真在且服务
       * 将起时不会乱跳）。 */
      reviveFailCount = (reviveFailCount || 0) + 1;
      if (reviveFailCount >= 2) {
        toast("系统未能自动重绑（深度清理所致）——已打开无障碍设置，找到「开屏卫士」关掉再开即可");
        try { AndroidApp.a11yOpenSettings(); } catch (e) {}
      } else {
        toast("系统绑定较慢：再点一次「一键恢复」；若多次无效将自动打开设置页");
      }
    } else if (r.reason === "disabled") {
      toast("服务开关被系统关闭（清理后台/升级所致）：点「开启服务」直达，10 秒安全确认属正常");
    } else {
      toast("恢复失败，请重试");
    }
  } catch (e) {}
  setTimeout(refreshHome, 400);
};

/* ═══ v5.2.0 通知入口自动恢复（issue#56 核心修复）═══
 * 待恢复通知点按 → MainActivity jump_restore/jump_a11y → 本函数：
 *  · 登记仍在（多数场景）→ 自动深挖拉活，全程不去系统设置；
 *  · 登记被吊销 → 直达服务开关页（预期管理：明示 10 秒安全确认属正常）。
 * 旧版 jump_a11y 无条件 500ms 直跳设置，把登记仍在的用户也白送去
 * 看 10 秒警告——已在入口上消灭。 */
window.__autoRestore = function (fromNotification) {
  try { AndroidApp.autoRestoreHandled(); } catch (e) {}
  let running = false, enabled = false;
  try { running = !!AndroidApp.isServiceRunning(); } catch (e) {}
  try { enabled = !!AndroidApp.a11yEnabledInSettings(); } catch (e) {}
  refreshHome();
  if (running) { toast("防护守护中"); return; }
  if (enabled) { doRevive(); return; }
  // 登记被系统吊销：去设置是唯一出路（预期管理 + 直达开关详情页）
  toast("服务开关被系统关闭：即将直达开关页，10 秒安全确认后开启即可");
  setTimeout(() => {
    try {
      // v5.5.0 竞态兜底：预判与跳转之间登记若恢复（AMS 迟到重绑），
      // Java 守卫会返回 still_registered——回落应用内自愈而非无反馈
      const r = JSON.parse(AndroidApp.openA11yDetail() || "{}");
      if (!r.ok && r.reason === "still_registered") doRevive();
    } catch (e) {}
  }, 700);
};

/* v5.5.0 红线补齐：「开启服务」先状态校验再动——
 * ① 服务在跑 → 提示守护中（按钮本不该出现，防御性）；
 * ② 登记仍在 → 应用内自愈 doRevive（绝不送用户去系统设置看 10 秒警告）；
 * ③ 登记真被吊销 → openA11yDetail 直达开关页 + 预期管理文案；
 * ④ Java 守卫若仍拦（still_registered，预判后登记恢复的竞态）→ 回落自愈。
 * 任何路径都不会「点了没反应」。
 * v2.1.18 抽名函数：自定义规则页服务未运行警示横幅（#2234 根因——
 * 无障碍服务关着规则全不执行，页面却无提示被误报「自定义规则无效」）
 * 的「去开启」按钮与首页同一条动作链复用。 */
function enableServiceAction() {
  if (HAS_BRIDGE) {
    let running = false, enabled = false;
    try { running = !!AndroidApp.isServiceRunning(); } catch (e) {}
    try { enabled = !!AndroidApp.a11yEnabledInSettings(); } catch (e) {}
    if (running) { toast("防护守护中"); return; }
    if (enabled) { toast("系统仍登记：应用内自愈中（不用去系统设置）"); doRevive(); return; }
    try {
      const r = JSON.parse(AndroidApp.openA11yDetail() || "{}");
      if (r.ok) { toast("即将直达服务开关页：10 秒安全确认属正常，等待后开启即可"); return; }
      if (r.reason === "still_registered") { doRevive(); return; }
      toast("无法打开系统设置，请重试");
      return;
    } catch (e) {}
  }
  toast("请在系统设置中开启无障碍服务");
}
$("#btn-enable").addEventListener("click", enableServiceAction);

$("#btn-revive").addEventListener("click", () => {
  doRevive();
});

/* ═══ v5.6.0 自动拉活看门狗（issue 终局：退后台再进绝不该看到「未开启」）═══
 * 旧版：服务死了但登记仍在时，页面只显示「服务待恢复」等用户点按钮——
 * 部分用户以为要重新开启（甚至去系统设置）。现在前台期间每 3s 自查：
 * 登记仍在 + 服务未跑 + 未在恢复中 → 自动静默深挖拉活（15s 自适应），
 * 恢复成功 UI 自动切「守护中」。全程无需用户任何操作。
 * ────────────────────────────────────────────────────────────────
 * v2.1.15 可见性生命周期门控（性能功耗）：本看门狗由「常驻 interval +
 * tick 内 document.hidden 早退」升级为「隐藏即 clearInterval 拆除、
 * 可见即恢复」。依据：v2.1.8 起原生已移除 pauseTimers()（MainActivity
 * onPause 只调 per-WebView onPause，不冻结 JS 定时器），隐藏期间旧实现
 * 每 3s 仍唤醒一次 JS 引擎（tick 首行即 return，零桥调用，但定时器照醒，
 * 空转唤醒阻止 CPU 深睡）——现隐藏期间零定时器唤醒。语义零变化：
 * 旧 tick 隐藏时本就一事无成，仅去掉「空唤醒」；可见期 3s 节奏与 tick
 * 体逐行保留。start 幂等（重复 visible 事件不重复注册）。
 * 注意：文件尾 5s 轮询（bootOk 心跳 + refreshHome）【刻意不门控】——
 * 心跳是 MainActivity 周期看门狗（仅前台执法 + 25s 新鲜窗）的续命通道，
 * 后台断流会让回前台 +300ms 快检误判「曾活过后冻死」而整建 WebView
 * （v2.1.8 设计决策：后台 JS 存活 = 心跳持续 = healthy() 判定准确）。 */
let lastAutoReviveKick = 0;
let autoReviveTimer = 0;
function autoReviveTick() {
  if (document.hidden) return; // 防御性保留（生命周期门控下通常不可达：装载即隐藏等边角由 tick 内兜底）
  if (!HAS_BRIDGE || reviving) return;
  try {
    const running = !!AndroidApp.isServiceRunning();
    if (running) return;
    const enabled = !!AndroidApp.a11yEnabledInSettings();
    if (!enabled) return; // 真吊销：交给持久模式自愈或开启引导
    const now = Date.now();
    if (now - lastAutoReviveKick < 3000) return;
    lastAutoReviveKick = now;
    doRevive(); // 静默深挖（toast 只在完成/失败时出现）
  } catch (e) {}
}
function autoReviveWatchStart() {
  if (autoReviveTimer) return; // 幂等：已在岗直接返回（重复 visible 事件零重复注册）
  autoReviveTimer = setInterval(autoReviveTick, 3000);
}
function autoReviveWatchStop() {
  if (autoReviveTimer) { clearInterval(autoReviveTimer); autoReviveTimer = 0; }
}
/* 顶层脚本每页面装载恰好执行一次 → 本监听器注册恰一次（无重复注册面） */
document.addEventListener("visibilitychange", () => {
  if (document.visibilityState === "visible") autoReviveWatchStart();
  else autoReviveWatchStop();
});
if (!document.hidden) autoReviveWatchStart(); // 装载时已可见（隐藏装载则等首个 visible 事件再上岗）

/* ═══ v6.1.0 免打扰持久模式已取消 ═══
 * 用户实锤：「高级免打扰持久模式不能直接在安装的时候实现，一定要在
 * 电脑上执行的话就取消吧，这样很麻烦」——ADB WRITE_SECURE_SETTINGS
 * 授权必须连电脑，与「零电脑」体验目标冲突，整卡移除。普通用户路径
 * （一键恢复 + 前台看门狗 + 零触摸自愈）覆盖全部免电脑场景。 */

function refreshBattery(running) {
  const banner = $("#battery-banner");
  /* v2.1.25 性能：display 写前比对（同值重写也触发样式失效）——
   * dataset.b 记忆上次态，稳态零写入。 */
  const apply = (show) => {
    const want = show ? "show" : "hide";
    if (banner.dataset.b !== want) {
      banner.style.display = show ? "" : "none";
      banner.dataset.b = want;
    }
  };
  if (!HAS_BRIDGE || !running) { apply(false); return; }
  let ok = false;
  try { ok = !!AndroidApp.isBatteryWhitelisted(); } catch (e) {}
  apply(!ok);
}

$("#btn-battery").addEventListener("click", () => {
  if (HAS_BRIDGE) {
    try { AndroidApp.requestBatteryWhitelist(); return; } catch (e) {}
  }
  toast("请在系统设置中操作");
});

/* ══════════ v5.8.0 保活体检（防呆简化版）══════════
 * 用户实锤：「保活体验太多描述一大串，优化怎么简单怎么来」——
 * 一行状态 + 只列待处理项（每项一键直达）：
 *  · 全部通过 → 一行绿字「✓ 全部通过，防护稳了」，零列表零描述；
 *  · 有待处理 → 只列待处理项，标签+一个「去设置」按钮，别的什么都不说。
 * v8.1.6 已处理记忆（用户实锤 #407「所有权限开启了，还是出现自启动啥的」）：
 *  · 自启动/省电策略等厂商项系统无法自动检测——旧版永远显示「去设置」，
 *    用户设完了还提示，看起来像设置没生效。
 *  · 现在点过「去设置」直达即视为已处理（kv 持久化，重启不丢），不再列为
 *    待处理；全部通过时附「重新体检」小按钮一键复位（想再核对/再直达时用）。 */
let kaItemsCache = null;
let kaSigLast = ""; // v2.1.25 脏检查：保活体检签名（未变零重建）
function kaOemAckMap() {
  const m = store.get("kaOemAck", {});
  return (m && typeof m === "object") ? m : {};
}
function renderKeepAlive() {
  if (!HAS_BRIDGE) return;
  const card = $("#ka-card");
  if (!card) return;
  let running = false, notif = true, batt = false;
  try { running = !!AndroidApp.isServiceRunning(); } catch (e) {}
  try { notif = !!AndroidApp.notifPermGranted(); } catch (e) {}
  try { batt = !!AndroidApp.isBatteryWhitelisted(); } catch (e) {}
  let d = kaItemsCache;
  if (!d) {
    try { d = JSON.parse(AndroidApp.keepAliveItems()); kaItemsCache = d; } catch (e) { d = null; }
  }
  const ack = kaOemAckMap();
  /* v2.1.25 性能（用户指令「优化提速和功耗」）：签名脏检查——旧版每 5s
   * 无条件重建列表 innerHTML + 重挂事件（稳态下纯属 DOM 抖动/GC 压力）；
   * 签名 = 三项体检实况 + 厂商项已处理映射（ack 变化即「重新体检」路径，
   * 直调本函数也能正确重渲染）。签名未变 → 零 DOM 写入。 */
  const sig = (running ? 1 : 0) + "" + (notif ? 1 : 0) + "" + (batt ? 1 : 0)
    + "|" + JSON.stringify(ack)
    + "|" + (d && d.items ? d.items.map((it) => it.id).join(",") : "");
  if (sig === kaSigLast) return;
  kaSigLast = sig;
  const pend = [];
  if (!running) pend.push({ label: "服务绑定", desc: "点「一键恢复」即可", action: null });
  if (!notif) pend.push({ label: "通知权限", desc: "恢复提醒收不到", action: "notif" });
  if (!batt) pend.push({ label: "电池白名单", desc: "省电策略可能杀服务", action: "battery" });
  let oemTotal = 0, oemAcked = 0;
  if (d && d.items && d.items.length) {
    d.items.forEach((it) => {
      oemTotal++;
      if (ack[it.id]) { oemAcked++; return; } /* 已处理过：不再列为待处理 */
      pend.push({ label: it.label, desc: "厂商设置，去确认一下", action: "oem:" + it.id, manual: true });
    });
  }
  const list = $("#ka-list");
  const chip = $("#ka-chip");
  if (!pend.length) {
    let ok = '<div class="ka-ok-line">✓ 全部通过，防护稳了</div>';
    if (oemTotal && oemAcked) {
      ok += '<div style="margin-top:6px"><button class="link-btn" id="ka-recheck">重新体检</button></div>';
    }
    list.innerHTML = ok;
    if (chip) { chip.textContent = "全部通过"; chip.className = "chip ka-chip-ok"; }
    const rb = document.getElementById("ka-recheck");
    if (rb) rb.addEventListener("click", () => {
      store.set("kaOemAck", {});
      toast("已重置厂商项，重新核对一遍吧");
      renderKeepAlive();
    });
  } else {
    if (chip) { chip.textContent = pend.length + " 项可加固"; chip.className = "chip ka-chip-warn"; }
    list.innerHTML = "";
    pend.forEach((r) => {
      const row = document.createElement("div");
      row.className = "ka-row";
      const info = document.createElement("div");
      info.className = "ka-info";
      const name = document.createElement("div");
      name.className = "ka-name";
      name.textContent = r.label;
      const desc = document.createElement("div");
      desc.className = "ka-desc";
      desc.textContent = r.desc;
      info.appendChild(name);
      info.appendChild(desc);
      row.appendChild(info);
      if (r.action) {
        const btn = document.createElement("button");
        btn.className = "link-btn";
        btn.textContent = "去设置";
        btn.addEventListener("click", () => {
          if (r.action === "notif") { try { AndroidApp.openNotifSettings(); } catch (e) {} }
          else if (r.action === "battery") { try { AndroidApp.requestBatteryWhitelist(); } catch (e) {} }
          else if (r.action && r.action.indexOf("oem:") === 0) {
            const id = r.action.slice(4);
            try { AndroidApp.openKeepAliveTarget(id); } catch (e) {}
            /* 已处理记忆：直达成功即记，完成设置后此项不再提示 */
            const m = kaOemAckMap();
            m[id] = Date.now();
            store.set("kaOemAck", m);
            toast("已直达设置页：完成设置后此项不再提示");
          }
        });
        row.appendChild(btn);
      } else {
        row.appendChild(document.createElement("span"));
      }
      list.appendChild(row);
    });
  }
  card.style.display = "";
}

/* v2.1.34 公开版定案（用户指令）：原弹窗防护页「高级 · 规则匹配总开关」
 * 入口退役——总开关本体移至首页「暂停防护」按钮（logo 下）：
 * · Kotlin setMasterOn 同写 enableMatch+enableAutomator 双设置（暂停 =
 *   不匹配不点击近零耗，根治「点了暂停还是跳广告」）；
 * · H5 不再有独立 popupShield 开关入口（bindToggle 退役）——仅保留
 *   subState 下发（hero/首页态联读）与启动一次性 normalize
 *   （heroNormalizeOnce：enableMatch := masterOn，收敛历史错位态）；
 * · 弹窗防护页「高级」卡改为首页按钮指引文案。 */
/* v2.1.34 局部关闭（GKD 上游核心功能简化引入）：白名单应用前台时无障碍服务
 * 整体下线、离开自动恢复（引擎链 v1.13.x 全备，桥 setStateBool 新 key）。
 * 解决游戏掉帧、界面异常、银行 App 无障碍检测三大实锤场景 */
bindToggle("toggle-a11y-wl", "a11yWhitelist",
  "已开启无障碍也让路：名单内应用前台时服务自动暂停，离开后自动恢复",
  "已关闭无障碍也让路：服务恢复全程在场");
bindToggle("toggle-learning", "learning", "订阅自动同步已开启", "订阅自动同步已暂停");
/* v2.1.73 首页手动同步模块移除（用户指令）：只删除首页的「手动同步」行 + 立即同步按钮 +
 * 结果提示条及其页面事件绑定；自动同步（toggle-learning）、原生订阅刷新能力
 * （Bridge subscriptionRefreshAsync / SubscriptionRepository.refresh）、后台调度与
 * 规则更新链路全部保留，未改任何同步策略。 */
/* v8.2.7 后台隐藏（excludeFromRecents——GKD 原生能力接线到 H5 开关）：
 * 12h 反馈 #1346/#1329/#1256 三位用户同名请求「像李跳跳/GKD 一样
 * 后台隐藏」——最近任务不再显示卫士卡片，防手滑清后台；服务照常
 * 常驻（无障碍服务不受影响）。 */
bindToggle("toggle-hide-recent", "hideRecents", "后台隐藏已开启（最近任务不再显示卡片）", "后台隐藏已关闭");
/* v2.1.1 跳过触发提示开关（toastWhenClick）：12h 反馈 #2092 实锤「如何
 * 关闭已跳过广告的底部弹窗提示」——底部提示是卫士的触发 Toast（默认开），
 * 此前 WebView UI 无入口可关。v2.1.15 迁入功能子页一键开关，即时生效。 */
bindToggle("toggle-action-toast", "actionToast", "跳过广告触发提示已开启", "跳过广告触发提示已关闭（跳过照常，只是不再弹提示）");
/* v2.1.15 精简小气泡（反馈 #2195 后续「做小一点」）：开启后触发提示变为
 * 小号单行气泡，更省眼、适合格言显示；默认关——保留默认触发提示样式。
 * 桥 setStateBool("actionToastCompact", v)，原生侧并行实现中。 */
bindToggle("toggle-toast-compact", "actionToastCompact", "已切换为精简小气泡", "已恢复默认提示样式");
/* v2.1.23 经典提示样式（反馈 #2365）：独立开关——开启后触发提示（大卡与
 * 小气泡同步）弃用玻璃材质回经典纯色底；与精简小气泡/自定义文案互不联动 */
bindToggle("toggle-toast-classic", "actionToastClassic", "已切换经典提示样式（纯色底）", "已恢复玻璃提示样式");
/* v2.1.19 仅名单内生效（反馈 #2242「能否支持黑名单模式？因为有广告的软件
 * 很少，所以我想只针对特定的软件跳过广告」）：同一份名单语义反转——默认
 * 名单内让路（不扫描不打扰）；开启后名单内才参与跳过、名单外一律忽略
 * （consumeEvent 闸早退零树读零评估，更省电）。切模式不清名单；文案随
 * state.matchAllowMode 动态切换（applyWlModeCopy）。 */
bindToggle("toggle-wl-allow", "matchAllowMode",
  "已开启仅名单内生效：只有名单内应用参与跳过广告",
  "已恢复默认：名单内应用不扫描、不点击、不打扰");
/* v2.1.19 文案即时收口：bindToggle 的 change 链先合并本地 state（三层修复
 * 第一层）再触发本监听——文案零延迟跟随；原生 __stateCb 推送到达时
 * applyHomeState→applyWlModeCopy 幂等再应用（权威态收口，两路同源）。 */
(function () {
  const el = $("#toggle-wl-allow");
  if (el) el.addEventListener("change", () => applyWlModeCopy());
})();

/* v2.1.19 名单模式文案收口：白名单卡标题/副注、功能页入口描述、应用行
 * 开关 toast 三处随 matchAllowMode 同步（state 到达/切换即刷新——页面
 * 常驻 DOM，隐藏页写入无害）。 */
function wlAllowMode() {
  try { return (getRealState() || {}).matchAllowMode === true; } catch (e) { return false; }
}
function applyWlModeCopy() {
  const on = wlAllowMode();
  const t = $("#wl-card-title"), n = $("#wl-card-note"), d = $("#feat-wl-desc");
  if (t) t.textContent = on ? "应用生效名单" : "应用白名单";
  if (n) n.textContent = on
    ? "只有名单内应用参与跳过广告，名单外一律忽略（更省电）"
    : "白名单内应用不扫描、不点击、不打扰";
  if (d) d.textContent = on
    ? "开启「仅名单内生效」：名单内才跳过，名单外忽略"
    : "白名单内应用不扫描、不点击、不打扰";
  updateWlEmptyWarn();
}

/* ══════════ v2.1.34 空名单护栏 + 智能省电名单一键生成 ══════════
 * 护栏（研究实证 matchAllowMode 陷阱）：开启「仅名单内生效」但名单为空
 * = 全部应用零匹配（allow 模式语义使然）——用户以为什么都没发生，
 * 实际卫士全面静默。琥珀警示行实况显隐（allow 模式 + 名单空）。
 * 智能生成（性能主抓手，30% 目标核心项）：取 state.byApp 近期有跳过
 * 记录的应用批量 whitelistAdd + 自动开启 allow 模式——名单外应用
 * consumeEvent 闸早退（零树读零评估），典型用户实测扫描量降 15-25%；
 * 与弹窗分类引导组合对冲开弹窗类后的规则面扩大。 */
function updateWlEmptyWarn() {
  const warn = $("#wl-allow-empty-warn");
  if (!warn) return;
  let empty = false;
  if (wlAllowMode()) {
    const wl = wlCache && wlCache.list ? wlCache.list : null;
    empty = !wl || wl.size === 0;
  }
  warn.style.display = empty ? "flex" : "none";
}
/* v2.1.38（用户指令）：「按跳过记录生成名单」一键生成功能整体移除。
 * 用户实锤缺陷：生成后关闭「仅名单内生效」，名单内应用在默认模式下
 * 语义反转为「白名单让路（不扫描不打扰）」——批量入单的应用全部静默
 * 失去防护（广告不能跳过），且用户无从察觉归因。名单的入口回归手动
 * 勾选（所见即所选）；「仅名单内生效」开关与空名单护栏语义不变。 */

/* ══════════ v2.1.15 自定义提示内容（反馈 #2195「可以让跳过通知变成可
 * 自定义吗 做小一点 这样可以改成格言之类的」）══════════
 * · 保留默认触发提示：留空 = 默认卫士玻璃卡片（logo + 开屏卫士 + 正在守护）；
 * · 自定义文字：填写后以更小的单行气泡显示（AndroidToastUtils 自定义
 *   文案小号玻璃）；
 * · 变量：${1}=规则名 ${2}=分组名 ${3}=累计跳过次数（ActionToastTemplate
 *   原生渲染，与系统 Toast 路径同源）；
 * · 桥：setActionToastText（写设置本体）/ actionToastPreview（真实预览）；
 *   state.actionToastText 随 state JSON 下发同步输入框。 */
const TOAST_DEFAULT_TEXT = "开屏卫士";
/* v2.1.17 多条归一化上限：每条 ≤ 20 字（精简气泡单行 12.5sp、宽度封顶
 * 屏宽 82%——20 字内不触尾部省略，显示最美观）、最多 10 条；与原生
 * normalizeActionToastText（WebUiBridge）同规则（双侧幂等）。 */
const TOAST_LINE_MAX = 20, TOAST_LINES_MAX = 10;
function toastNormalize(v) {
  const lines = String(v || "").split("\n")
    .map(x => x.trim().slice(0, TOAST_LINE_MAX))
    .filter(x => x.length > 0)
    .slice(0, TOAST_LINES_MAX);
  return lines.join("\n");
}
function toastCustomText() {
  const st = getRealState();
  const v = st && typeof st.actionToastText === "string" ? st.actionToastText : "";
  return v === TOAST_DEFAULT_TEXT ? "" : v;
}
function syncToastFeaturePage() {
  const inp = $("#toast-custom-text");
  if (!inp) return;
  inp.value = toastCustomText();
  applyHomeState(getRealState()); // 开关勾选态同步（toggle-action-toast / toggle-toast-compact）
}
/* v2.1.17 保存后自动开启精简小气泡（用户实锤「自定义提示内容保存后就
 * 自动开启精简小气泡按钮，不然保存了也还是跳默认内容」）：自定义文字
 * 的展示形态就是精简小气泡——默认大卡固定显示卫士品牌内容（开屏卫士/
 * 正在守护），自定义文字只有小气泡才承载。保存非空内容时若开关未开，
 * 程序化置勾 + 派发 change——走 bindToggle 完整链（本地缓存合并 +
 * setStateBool 写原生 + 提示语），与用户手动开启完全同路径。
 * v2.1.18 恢复默认对称关闭（用户实锤「点击恢复默认就关闭精简小气泡，
 * 现在关不掉」）：留空保存/点「恢复默认」时若开关开着，程序化取消勾选
 * + 派发 change——与自动开启完全镜像，恢复默认 = 回到卫士大卡片原样。 */
function toastEnsureCompactOn() {
  const tgl = $("#toggle-toast-compact");
  if (!tgl || tgl.checked) return false;
  tgl.checked = true;
  try { tgl.dispatchEvent(new Event("change")); } catch (e) {}
  return true;
}
function toastEnsureCompactOff() {
  const tgl = $("#toggle-toast-compact");
  if (!tgl || !tgl.checked) return false;
  tgl.checked = false;
  try { tgl.dispatchEvent(new Event("change")); } catch (e) {}
  return true;
}
function toastCustomSave(v) {
  v = toastNormalize(v);
  if (HAS_BRIDGE && AndroidApp.setActionToastText) {
    try { AndroidApp.setActionToastText(v); } catch (e) {}
  } else {
    const st = getRealState();
    st.actionToastText = v;
    setRealState(st);
  }
  const lines = v ? v.split("\n").length : 0;
  const autoCompact = v ? toastEnsureCompactOn() : false;
  const autoOff = v ? false : toastEnsureCompactOff();
  const box = $("#toast-custom-result");
  if (box) {
    box.className = "fb-result ok";
    box.style.display = "";
    box.textContent = !v
      ? "已恢复默认——下次跳过广告时显示卫士提示卡片" +
        (autoOff ? "（精简小气泡已同步关闭）" : "")
      : "已保存 " + lines + " 条——每次跳过广告随机显示一条" +
        (autoCompact ? "（精简小气泡已自动开启）" : "");
  }
  toast(v ? "已保存 " + lines + " 条自定义提示" : "已恢复默认提示");
}
if ($("#toast-custom-save")) {
  $("#toast-custom-save").addEventListener("click", () => {
    toastCustomSave(($("#toast-custom-text") || {}).value);
  });
  $("#toast-custom-reset").addEventListener("click", () => {
    const inp = $("#toast-custom-text");
    if (inp) inp.value = "";
    toastCustomSave("");
  });
  $("#toast-custom-preview").addEventListener("click", () => {
    /* v2.1.16 预览草稿（用户实锤「点击试一试弹出的还是默认的」）：把输入框
     * 当前值传给原生预览——所见即所试；留空则原生回落已保存/默认文案。
     * v2.1.17 多条随机：多行草稿由原生 pick 随机选一条再渲染——连续点
     * 「试一试」能看到不同条目，与真实触发完全同源。 */
    const v = (($("#toast-custom-text") || {}).value || "").trim();
    if (HAS_BRIDGE && AndroidApp.actionToastPreview) {
      try { AndroidApp.actionToastPreview(v); return; } catch (e) {}
    }
    toast(v ? "预览：" + v : "预览：默认卫士提示卡片（留空时）");
  });
}

/* ══════════ v4.3.0 应用白名单 · v8.0.6 名称/图标/搜索/就绪态 ══════════ */
let wlCache = null; // {list:Set, known:[{pkg,label}], ready:bool}
let wlExpanded = false;  // v7.15.6：白名单列表展开态（默认收起只显示 5 款）
let wlTotalEl = null;     // v7.2.0：列表上方「共 N 款应用」统计行（动态创建）
let wlSearchEl = null;    // v8.0.6：搜索框（动态创建，过滤 known 列表）
let wlQuery = "";
let wlRetryTimer = null;  // v8.0.6：snapshot 未就绪时的 1.5s 轮询重试
let wlRetryCount = 0;
/* v8.0.7 重渲染守卫：签名 = 款数 + 白名单集合(有序) + 展开态 + 搜索词；
 * 签名与上次相同且列表已有渲染行 → 不动 DOM（滚动/焦点/复选状态与已懒加载
 * 图标天然保留），周期/重复刷新不再破坏交互 */
let lastWlSignature = null;
let lastWlSigQ = "";           // 上次整表渲染时的搜索词（聚焦中仅搜索词变化才重渲染）
let lastWlSigExpanded = false;  // 上次整表渲染时的展开态（scrollTop 恢复的例外判定）
let wlPendingRender = false;   // 聚焦期间被延后的重渲染（失焦时补一次）

function loadWhitelist() {
  if (!HAS_BRIDGE) {
    wlCache = { list: new Set(), known: [], ready: true };
    return wlCache;
  }
  try {
    const d = JSON.parse(AndroidApp.whitelistJson());
    /* v8.2.0：桥冷启动时瞬时返 computing:true（Kotlin 后台算好后经
     * window.__wlCb 推送）——桥线程零秒级占用（进卫士卡顿主病灶根治）。
     * known 为空 + ready:false 走既有「加载中」重试链，__wlCb 到达即整表到位。 */
    wlCache = { list: new Set(d.list || []), known: d.known || [], ready: d.computing === true ? false : d.snapshotReady !== false, computing: d.computing === true };
  } catch (e) {
    /* v8.0.7：瞬时读桥失败不再清空 wl.list/known（否则已勾选状态会被整表清掉）——
     * 保留上一份缓存继续展示；仅首读失败才回落空态走「加载中」重试 */
    wlCache = (wlCache && wlCache.known && wlCache.known.length)
      ? wlCache
      : { list: new Set(), known: [], ready: false };
  }
  return wlCache;
}

/* v8.2.0：Kotlin 后台算完推送入口——白名单全量列表到达即重渲染（
 * 用户感知：先看到当前白名单与「应用列表加载中」占位，几百毫秒后
 * 完整列表滑入；期间页面全程可点，绝不卡死）。 */
window.__wlCb = (d) => {
  try {
    if (!d) return;
    wlCache = { list: new Set(d.list || []), known: d.known || [], ready: d.snapshotReady !== false };
    /* v2.1.15 功耗/性能：白名单页不可见时只更新缓存不渲染 DOM
     * （隐藏页整表重建纯浪费——进页时 renderWhitelist(true) 兑底） */
    const pg = document.getElementById("page-feat-whitelist");
    /* v2.1.55 白名单页已下架：页面不在 DOM 时只更新缓存，不渲染 */
    if (pg && pg.classList.contains("active")) renderWhitelist(false);
  } catch (e) {}
};

function wlTotalRow() {
  if (wlTotalEl && wlTotalEl.parentNode) return wlTotalEl;
  const box = $("#wl-list");
  if (!box || !box.parentNode) return null;
  wlTotalEl = document.createElement("div");
  wlTotalEl.className = "wl-total";
  box.parentNode.insertBefore(wlTotalEl, box);
  return wlTotalEl;
}

/* ══════════ v2.1.54 统一交互组件（SearchField / CollapseGroup）══════════
 * 此前三处搜索各写一套（白名单：同步过滤；订阅规则按应用：桥侧异步 400ms；
 * 自定义规则：没有搜索），展开/收起七处五种机制——同一个 App 里连续遇到
 * 几种手感。收编为两个组件：新交互只允许在这里出现一次。
 * SearchField.mount(input, { source, debounce, onQuery })
 *   · debounce：本地源 0ms / 异步源统一 300ms
 *   · match：默认归一化匹配（全半角、大小写、首尾空格），可覆盖
 *   · 统一清除按钮、aria-label；空态文案由调用方按场景给出（必填，不许静默空白）
 * CollapseGroup：统一 aria-expanded + .collapsed 语义（箭头旋转只动 transform） */
var SearchField = {
  normalize: function (q) {
    var s = String(q == null ? "" : q).replace(/[\uff01-\uff5e]/g, function (ch) {
      return String.fromCharCode(ch.charCodeAt(0) - 0xFEE0);
    }).replace(/\u3000/g, " ");
    return s.trim().toLowerCase();
  },
  match: function (text, normalizedQuery) {
    if (!normalizedQuery) return true;
    return SearchField.normalize(text).indexOf(normalizedQuery) >= 0;
  },
  mount: function (input, opts) {
    if (!input || input.dataset.sfBound === "1") return input;
    input.dataset.sfBound = "1";
    opts = opts || {};
    var debounce = opts.debounce || 0;
    if (!input.getAttribute("aria-label")) input.setAttribute("aria-label", "搜索");
    var timer = null;
    var clear = null;
    var row = input.parentElement;
    if (row) {
      clear = document.createElement("button");
      clear.type = "button";
      clear.className = "sf-clear";
      clear.setAttribute("aria-label", "清除搜索");
      clear.textContent = "\u00d7";
      clear.hidden = true;
      row.appendChild(clear);
      clear.addEventListener("click", function () {
        input.value = "";
        fire();
        try { input.focus(); } catch (e) {}
      });
    }
    function syncClear() { if (clear) clear.hidden = !String(input.value || "").trim(); }
    function fire() {
      var q = String(input.value || "").trim();
      syncClear();
      opts.onQuery(q);
    }
    input.addEventListener("input", function () {
      if (timer) clearTimeout(timer);
      if (debounce > 0) timer = setTimeout(function () { timer = null; fire(); }, debounce);
      else fire();
    });
    syncClear();
    return input;
  }
};
var CollapseGroup = {
  setState: function (head, expanded) {
    if (!head) return;
    head.setAttribute("aria-expanded", expanded ? "true" : "false");
    head.classList.toggle("collapsed", !expanded);
  },
  /* 文本折叠（clamp 模式）：就地切换不整表重渲染 */
  toggleClamp: function (btn, body) {
    var clamped = body.classList.toggle("fbr-clamp");
    btn.textContent = clamped ? "展开全文" : "收起";
    CollapseGroup.setState(btn, !clamped);
  }
};

/* v8.0.6 搜索框：动态创建（index.html 有静态行时只绑事件），回车/输入即时过滤
 * v8.0.7：聚焦期间仅搜索词变化才整表重渲染，其余签名变化延后到失焦补渲染
 * v2.1.54：改走 SearchField（本地源 0ms 防抖 + 统一清除按钮/aria） */
function bindWlSearch() {
  const el = document.getElementById("wl-search");
  if (!el) return;
  wlSearchEl = el;
  if (el.dataset.bound === "1") return;
  el.dataset.bound = "1";
  SearchField.mount(el, { debounce: 0, onQuery: q => { wlQuery = q; renderWhitelist(false); } });
  el.addEventListener("blur", () => {
    if (wlPendingRender) { wlPendingRender = false; renderWhitelist(false); }
  });
}

const WL_PREVIEW_COUNT = 5; // v7.15.6：默认显示的应用数（用户指令：3-5 款）

function scheduleWlRetry() {
  if (wlRetryTimer || !HAS_BRIDGE) return;
  if (wlRetryCount >= 14) return; // ~21s 后交还手动刷新
  wlRetryCount++;
  wlRetryTimer = setTimeout(() => {
    wlRetryTimer = null;
    loadWhitelist(); // 桥侧 snapshot 未就绪时不落 30s 缓存，可立即拿到最新
    renderWhitelist(false);
  }, 1500);
}

/* v8.0.6 图标批量懒加载：每批 ≤30 个，120ms 间隔；未返回的保持首字母占位块 */
function loadWlIcons(box) {
  if (!HAS_BRIDGE || !AndroidApp.appIconDataUrls) return;
  const nodes = box.querySelectorAll("[data-wli]");
  if (!nodes.length) return;
  const list = Array.prototype.slice.call(nodes);
  const BATCH = 30;
  let idx = 0;
  function nextBatch() {
    if (idx >= list.length) return;
    const slice = list.slice(idx, idx + BATCH);
    idx += BATCH;
    const pkgs = slice.map(n => n.getAttribute("data-wli"));
    let map = {};
    try { map = JSON.parse(AndroidApp.appIconDataUrls(JSON.stringify(pkgs))) || {}; } catch (e) { return; }
    slice.forEach(n => {
      const url = map[n.getAttribute("data-wli")];
      if (url && String(url).indexOf("data:image/") === 0) {
        n.innerHTML = '<img src="' + url + '" alt="" draggable="false">';
      }
    });
    if (idx < list.length) setTimeout(nextBatch, 120);
  }
  nextBatch();
}

function renderWhitelist(force) {
  const box = $("#wl-list");
  if (!box) return;
  bindWlSearch();
  if (!wlCache || force) loadWhitelist();
  const wl = wlCache;
  $("#wl-count").textContent = String(wl.list.size);
  /* v2.1.34 名单数量变化联动空名单警示（allow 模式 + 空 → 琥珀行） */
  updateWlEmptyWarn();
  const ready = wl.ready !== false;
  const knownAll = wl.known || [];
  const totalRow = wlTotalRow();
  if (totalRow) totalRow.textContent = ready ? "共 " + knownAll.length + " 款应用" : (wl.computing ? "正在读取全部应用…（后台计算，页面不卡）" : "应用列表加载中…");
  // 白名单里的排前面，其余中文序（v7.15.6：搜索过滤已随搜索框移除→v8.0.6 恢复搜索）
  const known = knownAll.slice().sort((a, b) => {
    const wa = wl.list.has(a.pkg) ? 0 : 1, wb = wl.list.has(b.pkg) ? 0 : 1;
    if (wa !== wb) return wa - wb;
    return String(a.label).localeCompare(String(b.label), "zh");
  });
  const q = wlQuery.trim().toLowerCase();

  /* v8.0.7 重渲染守卫：
   * ① 签名相同且列表已有渲染行 → 数据没变，整表不动 DOM（滚动位置/搜索焦点/
   *    复选状态与已懒加载图标全部保留；loadWlIcons 也不重复触发）——计数 chip
   *    与「共 N 款」统计行仍在本函数上方照常刷新；
   * ② 搜索框聚焦中：仅搜索词变化才整表重渲染，其余签名变化延后到失焦补渲染 */
  const sig = known.length + "|" + JSON.stringify(Array.from(wl.list).sort()) + "|" + (wlExpanded ? 1 : 0) + "|" + q;
  const hasRows = !!box.querySelector(".wl-row");
  if (hasRows && lastWlSignature === sig) return; // 数据没变：跳过重渲染（含图标懒加载）
  if (hasRows && !force && lastWlSigQ === q
    && wlSearchEl && document.activeElement === wlSearchEl) {
    wlPendingRender = true; // 聚焦中且非搜索词变化：延后到失焦再动 DOM
    return;
  }

  /* v8.3.0 搜索归一化（用户实锤「经常在搜索中找不到应用」）：
   * ① 去空格——「QQ 浏览器」输「qq浏览器」、「小红 书」输「小红书」均命中
   *    （厂商应用名常带空格/全角空格，逐字输入时极易打错位）；
   * ② 包名子串保持——输「tencent」「weibo」等包名片段照常命中。 */
  const norm = (s) => String(s || "").toLowerCase().replace(/\s+/g, "");
  const qNorm = norm(q);
  const filtered = q
    ? known.filter(x => norm(x.label).indexOf(qNorm) >= 0 || String(x.pkg).toLowerCase().indexOf(q) >= 0)
    : known;
  if (!ready && !knownAll.length) {
    box.innerHTML = '<div class="empty">应用列表加载中…（首次打开需数秒）</div>';
    scheduleWlRetry();
    return;
  }
  if (!filtered.length) {
    box.innerHTML = '<div class="empty">' + (q
      ? "没找到「" + esc(q) + "」——试试只输应用名的一部分（如「浏览器」）；系统应用现已全部可搜"
      : "未能读取应用列表") + "</div>";
    if (!q) scheduleWlRetry();
    return;
  }
  // v7.15.6：默认收起只显示前 5 款；展开或搜索中显示全量（滚动容器收纳）
  const shown = (!q && !wlExpanded) ? filtered.slice(0, WL_PREVIEW_COUNT) : filtered;
  let html = shown.map(x => {
    const on = wl.list.has(x.pkg);
    const initial = String(x.label || "?").charAt(0).toUpperCase();
    return '<div class="wl-row">'
      + '<div class="wl-icon" data-wli="' + esc(x.pkg) + '">' + esc(initial) + "</div>"
      + '<div class="wl-label"><span class="wl-name">' + esc(x.label) + "</span>"
      + '<span class="wl-pkg">' + esc(x.pkg) + "</span></div>"
      + '<label class="switch"><input type="checkbox" data-wl="' + esc(x.pkg) + '"'
      + (on ? " checked" : "") + '><span class="slider"></span></label>'
      + "</div>";
  }).join("");
  /* v8.0.7 展开态置顶 sticky 收起条：展开且非搜索过滤时插在第一个 wl-row 之前——
   * 长列表滚到任何位置都能一键收起，不必再滚到底找 #wl-toggle（底部按钮保留不动） */
  if (wlExpanded && !q) {
    html = '<div class="wl-sticky-collapse" role="button" tabindex="0" aria-label="收起应用列表">'
      + '<span class="wl-sticky-label">已展开 ' + known.length + " 款应用</span>"
      + '<span class="wl-sticky-btn">收起 ▴</span>'
      + "</div>" + html;
  }
  if (!q && known.length > WL_PREVIEW_COUNT) {
    html += '<div class="wl-toggle" id="wl-toggle" role="button" tabindex="0" aria-expanded="' + (wlExpanded ? "true" : "false") + '">'
      + (wlExpanded ? "收起 ▴" : "展开全部 " + known.length + " 款 ▾")
      + "</div>";
  }
  /* v8.0.7 重渲染保滚动：innerHTML 替换前存 scrollTop，内容高度一致且非搜索/
   * 展开态变化时恢复（搜索/展开切换会改变内容高度，属预期跳变，不恢复） */
  const keepScrollTop = box.scrollTop;
  const prevScrollHeight = box.scrollHeight;
  const ctxSame = lastWlSignature !== null && lastWlSigQ === q && lastWlSigExpanded === wlExpanded;
  box.innerHTML = html;
  if (ctxSame && box.scrollHeight === prevScrollHeight) box.scrollTop = keepScrollTop;
  lastWlSignature = sig;
  lastWlSigQ = q;
  lastWlSigExpanded = wlExpanded;
  wlPendingRender = false;
  const sticky = box.querySelector(".wl-sticky-collapse");
  if (sticky) {
    const collapse = () => { wlExpanded = false; renderWhitelist(false); };
    sticky.addEventListener("click", collapse);
    sticky.addEventListener("keydown", e => {
      if (e.key === "Enter" || e.key === " ") { e.preventDefault(); collapse(); }
    });
  }
  const toggle = $("#wl-toggle");
  if (toggle) {
    toggle.addEventListener("click", () => {
      wlExpanded = !wlExpanded;
      renderWhitelist(false);
    });
    toggle.addEventListener("keydown", e => {
      if (e.key === "Enter" || e.key === " ") { e.preventDefault(); toggle.click(); }
    });
  }
  box.querySelectorAll('input[data-wl]').forEach(t => {
    t.addEventListener("change", () => {
      const pkg = t.dataset.wl;
      let ok = true;
      try {
        if (t.checked) AndroidApp.whitelistAdd(pkg);
        else AndroidApp.whitelistRemove(pkg);
      } catch (e) { ok = false; }
      /* v2.1.19：toast 文案随模式（仅名单内生效时勾选=加入生效范围） */
      toast(t.checked
        ? (wlAllowMode() ? "已加入名单：此应用参与跳过广告" : "已加入白名单：卫士在该应用内完全让路")
        : (wlAllowMode() ? "已移出名单：此应用不再参与跳过广告" : "已移出白名单：恢复守护"));
      /* v2.1.21（#2305「打开或关闭每个要刷新一次，好麻烦呀」）：开关即改即显，
       * 不再 renderWhitelist(true) 整表重渲染。原路径每次开关都强制
       * loadWhitelist + innerHTML 整表重建：行序按「名单优先」重排跳动、
       * 图标全部回退首字母占位再批量重取（120ms/批闪一遍）、展开态几百行
       * 时肉眼可见的整页刷新。现在本地同步 wlCache.list 与计数 chip，
       * DOM 一根手指都不动（行不跳、图标不闪、滚动不失）；行序保持原地
       * （下次整表渲染自然归位）。lastWlSignature 同步为「当前 DOM 已呈现」
       * 的新签名——后续无关 renderWhitelist(false)（如 __wlCb 推送）不会
       * 误判数据变化再整表重建。桥调用抛错时回落旧整表路径自愈回原生
       * 真实态（勾选回弹 = 如实反馈失败，不静默漂移）。 */
      if (ok && wlCache && wlCache.list) {
        if (t.checked) wlCache.list.add(pkg); else wlCache.list.delete(pkg);
        const cnt = document.getElementById("wl-count");
        if (cnt) cnt.textContent = String(wlCache.list.size);
        lastWlSignature = (wlCache.known || []).length + "|"
          + JSON.stringify(Array.from(wlCache.list).sort()) + "|"
          + (wlExpanded ? 1 : 0) + "|" + wlQuery.trim().toLowerCase();
      } else {
        renderWhitelist(true);
      }
    });
  });
  loadWlIcons(box);
}

/* ══════════ v2.1.57 自定义规则 · 快照学习（新链路，整体替换旧拍屏/表单）══════════
 * 流程：功能 → 规则 → 自定义规则 → 开「快照学习」（左上角「快照」悬浮球，
 * LearningOverlay）→ 目标页面点球 → 定格存档自动跳回（__openSnapshot）→
 * 快照选点页：定格画面上点目标按钮（learningDraftAsync 智能生成：选择器
 * 唯一性收敛 + 页面标识 + 延迟/次数默认值）→ 表单微调 → 确认保存
 * （customRuleUpsertAsync 入 #−2 本地订阅，GKD 引擎统一执行）。
 * 旧链路（音量下键拍屏 / 文字清单 / 手动五要素表单 / 试一试）整体退役。 */
let learnActive = false;      // 悬浮球是否在屏（进页时同步一次）
let seCtx = null;             // 快照选点/编辑会话上下文
const SE_SKIP_TYPES = ["开屏广告", "弹窗广告", "应用内广告"];
const SE_ACTIONS = [["click", "点击"], ["clickCenter", "中心点击"], ["clickNode", "节点点击"], ["longClick", "长按"], ["longClickCenter", "中心长按"], ["back", "返回"], ["swipe", "滑动"]];
const SE_SWIPE_DIRS = [["up", "上滑"], ["down", "下滑"], ["left", "左滑"], ["right", "右滑"]];
const SE_RESETS = [["activity", "页面切换"], ["app", "应用重开"], ["match", "重新匹配"]];
const SE_SWIPE_ARGS = {
  up: { start: { x: "width / 2", y: "height * 0.8" }, end: { x: "width / 2", y: "height * 0.2" }, duration: 200 },
  down: { start: { x: "width / 2", y: "height * 0.2" }, end: { x: "width / 2", y: "height * 0.8" }, duration: 200 },
  left: { start: { x: "width * 0.8", y: "height / 2" }, end: { x: "width * 0.2", y: "height / 2" }, duration: 200 },
  right: { start: { x: "width * 0.2", y: "height / 2" }, end: { x: "width * 0.8", y: "height / 2" }, duration: 200 },
};

function learningReadState() {
  if (!HAS_BRIDGE) return false;
  try { return !!AndroidApp.learningState(); } catch (e) { return false; }
}

/* 服务未运行警示 + 状态行：无障碍关闭时开不了悬浮球，规则也全不执行 */
function renderLearningGate() {
  const el = $("#cr-svc-warn");
  if (!el) return;
  let running = true; // 无桥（浏览器预览）不警示——仅 APK 内实况判定
  if (HAS_BRIDGE) {
    try { running = !!AndroidApp.isServiceRunning(); } catch (e) { running = true; }
  }
  el.style.display = running ? "none" : "";
}

function syncLearningStateLine() {
  const line = $("#cr-learning-state");
  if (!line) return;
  line.style.display = learnActive ? "" : "none";
  line.textContent = "悬浮球已开启——去目标应用，在广告页或弹窗上点「快照」，画面原地定格；长按悬浮球退出";
}

/* 自定义规则页渲染（onPageShow 入口） */
function renderLearningPage() {
  learnActive = learningReadState();
  const t = $("#cr-learning-toggle");
  if (t) t.checked = learnActive;
  renderLearningGate();
  syncLearningStateLine();
  loadSnapListV2();
}

/* ═══ 快照学习开关 ═══ */
function learningToggle(on) {
  if (!HAS_BRIDGE) { toast("仅 APK 内可开启快照学习"); return; }
  if (on) {
    const err = AndroidApp.learningStart();
    if (err) {
      const t = $("#cr-learning-toggle");
      if (t) t.checked = false;
      dlgOpen("learn-gate-dlg", '<div class="dlg-card" aria-label="无法开启快照学习">' +
        '<div class="dlg-title">无法开启快照学习</div>' +
        '<div class="fb-text" style="margin:10px 0 4px">' + esc(err) + '</div>' +
        '<div class="btn-row" style="margin-top:12px">' +
        '<button type="button" class="btn btn-ghost btn-sm" data-dlg-close>知道了</button>' +
        '<button type="button" class="btn btn-primary btn-sm" id="learn-gate-go">去开启</button>' +
        '</div></div>');
      setTimeout(() => {
        const go = $("#learn-gate-go");
        if (go) go.addEventListener("click", () => {
          dlgClose();
          enableServiceAction();
          setTimeout(renderLearningGate, 1200);
        });
        const know = document.querySelector("#learn-gate-dlg [data-dlg-close]");
        if (know) know.addEventListener("click", dlgClose);
      }, 30);
      return;
    }
    learnActive = true;
    syncLearningStateLine();
    toast("目标页面或弹窗出现时点「快照」，长按退出");
  } else {
    try { AndroidApp.learningStop(); } catch (e) {}
    /* 回读实际状态（v2.1.58 幂等强制清理后回读，开关与悬浮球严格一致） */
    learnActive = learningReadState();
    syncLearningStateLine();
    toast("快照学习已退出，悬浮球已移除");
  }
}

/* ═══ 本机快照列表（含规则联动徽标）═══ */
function snapBadgeOf(id, rulesJson) {
  try {
    const token = "快照#" + id;
    const hit = (rulesJson.rules || []).find(r => (r.groupName || "").indexOf(token) >= 0);
    if (!hit) return "";
    return hit.enabled ? '<span class="snap-badge b-active">已生效</span>' : '<span class="snap-badge b-saved">已保存</span>';
  } catch (e) { return ""; }
}

function loadSnapListV2() {
  const box = $("#cr-snap-list");
  if (!box) return;
  if (!HAS_BRIDGE) { box.innerHTML = '<div class="empty">仅 APK 内可查看快照</div>'; return; }
  box.innerHTML = '<div class="empty">读取快照中…</div>';
  /* customRulesJson 是同步桥方法（runBridge 直读），走 netCall 回调通道
   * 会永远挂起（v2.1.57 实测）——规则联动徽标改同步取一次。 */
  let rules = null;
  try { rules = JSON.parse(AndroidApp.customRulesJson()); } catch (e) {}
  netCall("snapshotListAsync").then(d => {
    const el = $("#cr-snap-list");
    if (!el) return;
    if (!d || !d.ok) { el.innerHTML = '<div class="empty">' + esc((d && d.error) || "读取失败") + "</div>"; return; }
    const items = d.items || [];
    const count = $("#cr-snap-count");
    if (count) count.textContent = String(items.length);
    if (!items.length) {
      el.innerHTML = '<div class="empty">还没有快照——开启上方「快照学习」，去目标页面点一下「快照」</div>';
      return;
    }
    el.innerHTML = items.map(s => {
      const t = s.id > 1e12 ? seFmtTime(s.id) : "#" + String(s.id).slice(-6);
      return '<div class="cr-item snap-item" data-id="' + s.id + '" data-app="' + esc(s.appId) + '">' +
        '<div class="cr-card"><div class="cr-snap-row">' +
        '<div class="cr-snap-main" role="button" tabindex="0" data-snap-open>' +
        '<div class="cr-snap-name">' + esc(s.appLabel || s.appId) + " · " + esc(t) + "</div>" +
        '<div class="cr-snap-meta">点开选按钮建规则 · 删除不影响已生成的规则</div>' +
        "</div>" +
        snapBadgeOf(s.id, rules || {}) +
        '<button type="button" class="cr-snap-del" data-snap-del aria-label="删除这张快照">✕</button>' +
        "</div></div></div>";
    }).join("");
  });
}

function seFmtTime(ms) {
  const d = new Date(ms);
  const p = n => (n < 10 ? "0" + n : "" + n);
  return (d.getMonth() + 1) + "-" + p(d.getDate()) + " " + p(d.getHours()) + ":" + p(d.getMinutes());
}

/* 快照列表事件（打开 / 删除确认）——进页一次挂载 */
if ($("#cr-snap-list")) {
  $("#cr-snap-list").addEventListener("click", e => {
    const open = e.target.closest("[data-snap-open]");
    if (open) {
      const row = open.closest(".snap-item");
      const id = parseInt(row.getAttribute("data-id"), 10);
      openSnapEdit({ mode: "snap", snapshotId: id, appIdOfSnap: row.getAttribute("data-app") || "" });
      return;
    }
    const del = e.target.closest("[data-snap-del]");
    if (del) {
      const row = del.closest(".snap-item");
      const id = parseInt(row.getAttribute("data-id"), 10);
      uiConfirm("删除本机快照？", "删除后无法恢复；已生成的自定义规则不受影响。", () => {
        netCall("snapshotDeleteAsync", id).then(r => {
          if (r && r.ok) { toast("已删除"); loadSnapListV2(); }
          else toast((r && r.error) || "删除失败");
        }).catch(() => toast("网络异常，稍后重试"));
      }, "删除");
    }
  });
}
if ($("#cr-learning-toggle")) {
  $("#cr-learning-toggle").addEventListener("change", function () { learningToggle(this.checked); });
}
if ($("#cr-svc-enable")) {
  $("#cr-svc-enable").addEventListener("click", () => {
    enableServiceAction();
    setTimeout(renderLearningGate, 1200);
  });
}
if ($("#cr-info")) {
  $("#cr-info").addEventListener("click", () => navFeat("page-feat-crguide"));
}

/* ═══ 快照选点 / 规则编辑页 ═══ */
function seDefaultForm(draft) {
  return {
    skipType: (draft && draft.skipType) || "弹窗广告",
    action: (draft && draft.action) || "click",
    swipeDir: "up",
    matchWindowMs: draft && draft.skipType === "开屏广告" ? 10000 : 0,
    matchDelayMs: 0,
    actionDelayMs: 0,
    maxN: draft && draft.isRegion ? 1 : 6,
    cdMs: draft && draft.isRegion ? 1000 : 2000,
    resetMatch: draft && draft.isRegion ? "app" : "activity",
    remark: (draft && draft.targetText) || "",
  };
}

function openSnapEdit(ctx) {
  seCtx = Object.assign({ draft: null, anchorArmed: false, anchorLabel: "", imgW: 0, imgH: 0, editing: null, layout: null, noImage: false, blankShot: false }, ctx);
  navFeat("page-feat-snapedit");
  const title = $("#se-title");
  if (title) title.textContent = seCtx.mode === "edit" ? "编辑规则" : "快照选点";
  const canvasCard = $("#se-canvas-card");
  const status = $("#se-status");
  const anchorRow = $("#se-anchor-row");
  if (seCtx.mode === "edit") {
    if (canvasCard) canvasCard.style.display = "none";
    if (anchorRow) anchorRow.style.display = "none";
    if (status) status.textContent = "修改规则内容，保存后立即生效";
    seLoadEditEntry();
    return;
  }
  if (canvasCard) canvasCard.style.display = "";
  if (anchorRow) anchorRow.style.display = "";
  if (status) status.textContent = "正在读取快照…";
  const shot = $("#se-shot");
  if (shot) shot.removeAttribute("src");
  seCtx.draft = null;
  seCtx.anchorArmed = false;
  seCtx.anchorLabel = "";
  seRenderDraft();
  /* v2.1.59 双通道：截图 + 节点布局并行取。截图缺失/空白（应用禁止
   * 截屏、系统无回执——旧版表现为「没有图片、不能点选」）时自动切
   * 控件布局模式（参考实现 controls-only 同款）：无图也能点选。 */
  netCall("learningNodesAsync", seCtx.snapshotId).then(nd => {
    if (seCtx && seCtx.mode === "snap") seCtx.layout = nd && nd.ok ? nd : null;
    sePaintLayout();
  }).catch(() => {});
  netCall("snapshotImageAsync", seCtx.snapshotId).then(d => {
    const img = $("#se-shot");
    if (!img || !seCtx || seCtx.mode !== "snap") return;
    if (!d || !d.ok) {
      /* 布局模式：灰底画布 + 节点矩形（sePaintLayout 渲染），
       * 元数据用节点清单的屏幕尺寸——点选照常。 */
      seCtx.imgW = seCtx.layout ? seCtx.layout.screenW : 0;
      seCtx.imgH = seCtx.layout ? seCtx.layout.screenH : 0;
      seCtx.noImage = true;
      img.removeAttribute("src");
      img.style.background = "#202824";
      if (status) status.textContent = (d && d.fallback === "layout")
        ? "控件已定格（该应用禁止截屏）——直接在布局上点目标按钮"
        : "截图读取失败：" + esc((d && d.error) || "未知错误") + "——已切换为控件布局选点";
      sePaintLayout();
      return;
    }
    seCtx.noImage = false;
    seCtx.blankShot = d.blank === true;
    img.style.background = "";
    /* 元数据（d.w/d.h）随桥应答即到——不等 onload（大图解码数秒，
     * 期间点击静默无响应的旧根因）。点击换算用显示盒，与解码无关。 */
    seCtx.imgW = d.w;
    seCtx.imgH = d.h;
    if (status) status.textContent = seCtx.blankShot
      ? "截图疑似空白（应用限制或瞬间未合成）——可按框线直接点选，或重拍一张"
      : "已定格，轻点目标按钮";
    img.onload = () => { sePaintLayout(); };
    img.onerror = () => {
      seCtx.imgW = 0;
      if (status) status.textContent = "截图解码失败——布局模式仍可点选";
      seCtx.noImage = true;
      img.removeAttribute("src");
      sePaintLayout();
    };
    img.src = d.img;
    sePaintLayout();
  }).catch(() => { if (status) status.textContent = "快照读取失败，稍后重试"; });
}

/* 定格画面点选 → 智能生成（learningDraftAsync / learningAnchorAsync） */
if (document.querySelector(".se-shot-box")) {
  /* v2.1.59 点击挂在容器上：有图点图、无图点布局（同一坐标系） */
  document.querySelector(".se-shot-box").addEventListener("click", e => {
    if (!seCtx || seCtx.mode !== "snap") return;
    if (!seCtx.imgW) {
      const st = document.getElementById("se-status");
      if (st) st.textContent = "画面还没就绪——稍候或重拍一张";
      return;
    }
    const r = e.target.getBoundingClientRect();
    const relX = (e.clientX - r.left) / r.width;
    const relY = (e.clientY - r.top) / r.height;
    const status = $("#se-status");
    if (seCtx.anchorArmed) {
      if (status) status.textContent = "正在核对标识…";
      netCall("learningAnchorAsync", JSON.stringify({ snapshotId: seCtx.snapshotId, relX: relX, relY: relY, targetId: seCtx.draft ? seCtx.draft.targetId : -1 }))
        .then(d => {
          if (!seCtx) return;
          if (!d || !d.ok) { if (status) status.textContent = esc((d && d.error) || "标识不可用"); return; }
          seCtx.draft.evidence = d.selector;
          seCtx.draft.verify = null;
          seCtx.anchorArmed = false;
          seCtx.anchorLabel = d.label;
          seRenderDraft();
          if (status) status.textContent = "已添加页面标识：" + d.label;
        }).catch(() => { if (status) status.textContent = "标识查询失败，稍后重试"; });
      return;
    }
    if (status) status.textContent = "正在生成规则…";
    netCall("learningDraftAsync", JSON.stringify({ snapshotId: seCtx.snapshotId, relX: relX, relY: relY }))
      .then(d => {
        if (!seCtx) return;
        if (!d || !d.ok) {
          seCtx.draft = null;
          seRenderDraft();
          if (status) status.textContent = esc((d && d.error) || "这里没有可选的控件");
          return;
        }
        const prevForm = seCtx.draft ? seCtx.form : null;
        seCtx.draft = d;
        seCtx.form = prevForm || seDefaultForm(d);
        /* 分类/动作跟随新草稿；用户改过的数值字段保留 */
        if (prevForm) {
          seCtx.form.skipType = d.skipType;
          seCtx.form.action = d.action;
          seCtx.form.maxN = d.isRegion ? 1 : prevForm.maxN;
          seCtx.form.remark = d.targetText;
        }
        seCtx.anchorArmed = false;
        seCtx.anchorLabel = "";
        seRenderDraft();
        if (status) status.textContent = d.isRegion
          ? "已按区域定位：" + d.label + "（区域规则需补选页面标识）"
          : "已选：" + d.label + (d.verify ? "（" + d.verify + "）" : "");
      }).catch(() => { if (status) status.textContent = "生成失败，稍后重试"; });
  });
}
if ($("#se-anchor-btn")) {
  $("#se-anchor-btn").addEventListener("click", () => {
    if (!seCtx || !seCtx.draft) { toast("先在画面上点目标按钮"); return; }
    seCtx.anchorArmed = true;
    $("#se-anchor-btn").style.display = "none";
    $("#se-anchor-cancel").style.display = "";
    const status = $("#se-status");
    if (status) status.textContent = "请点弹窗或页面内独有的标题或标识（不要选操作目标本身）";
  });
}
if ($("#se-anchor-cancel")) {
  $("#se-anchor-cancel").addEventListener("click", () => {
    if (seCtx) seCtx.anchorArmed = false;
    $("#se-anchor-btn").style.display = "";
    $("#se-anchor-cancel").style.display = "none";
    const status = $("#se-status");
    if (status && seCtx && seCtx.draft) status.textContent = "已选：" + seCtx.draft.label;
  });
}

/* 草稿/表单渲染（生成规则内容 + 自定义延迟等配置——对齐 CustomRuleFields 结构）*/
function seChipRow(list, cur, attr) {
  return list.map(x => '<button type="button" class="se-chip' + (x[0] === cur ? " on" : "") + '" data-' + attr + '="' + x[0] + '">' + x[1] + "</button>").join("");
}

function seRenderDraft() {
  const formCard = $("#se-form-card");
  if (!formCard || !seCtx) return;
  const d = seCtx.draft;
  const f = seCtx.form || seDefaultForm(d);
  seCtx.form = f;
  const isEdit = seCtx.mode === "edit";
  const sel = d ? d.targetSelector : (isEdit ? (seCtx.editing && seCtx.editing.selector) || "" : "");
  const ev = d ? d.evidence : null;
  let html = "";
  if (!isEdit) {
    html += '<div class="se-sel-line">规则内容已自动生成' + (d ? '：<b>' + esc(d.label) + "</b>" + (d.isRegion ? " · 区域" : "") : "") + "</div>";
    if (ev) html += '<div class="se-evidence-line">页面标识：' + esc(ev) + (seCtx.anchorLabel ? "（" + esc(seCtx.anchorLabel) + "）" : "") + "</div>";
    else if (d && d.isRegion) html += '<div class="se-evidence-line" style="color:#C2410C">区域规则需「补选标识」后才能保存</div>';
    html += '<div class="se-preview" id="se-preview">matches: [' + (sel ? "\n  " + esc(sel) : "…") + (ev ? ",\n  " + esc(ev) : "") + "\n]</div>";
  }
  html += '<div class="se-form-title">规则信息</div>' +
    '<div class="se-sel"><label style="display:block;font-size:11.5px;font-weight:700;color:var(--sub);margin-bottom:4px">备注（显示在规则列表里）</label>' +
    '<input id="se-f-remark" type="text" maxlength="40" autocomplete="off" value="' + esc(f.remark) + '"></div>';
  html += '<div class="se-form-title">分类</div><div class="se-chip-row" id="se-f-type">' + seChipRow(SE_SKIP_TYPES.map(t => [t, t]), f.skipType, "type") + "</div>";
  html += '<div class="se-form-title">执行动作</div><div class="se-chip-row" id="se-f-action">' + seChipRow(SE_ACTIONS, f.action, "act") + "</div>" +
    '<div class="se-chip-row" id="se-f-swipe" style="margin-top:7px' + (f.action === "swipe" ? "" : ";display:none") + '">' + seChipRow(SE_SWIPE_DIRS, f.swipeDir, "dir") + "</div>";
  html += '<div class="se-form-title">生效条件与次数</div>' +
    '<div class="se-num-row">' +
    '<div class="se-num"><label>匹配窗口（毫秒）</label><input id="se-f-mwin" type="number" min="0" max="86400000" value="' + f.matchWindowMs + '"></div>' +
    '<div class="se-num"><label>匹配延迟（毫秒）</label><input id="se-f-mdelay" type="number" min="0" max="600000" value="' + f.matchDelayMs + '"></div>' +
    '<div class="se-num"><label>动作延迟（毫秒）</label><input id="se-f-adelay" type="number" min="0" max="600000" value="' + f.actionDelayMs + '"></div>' +
    "</div>" +
    '<div class="se-num-row">' +
    '<div class="se-num"><label>最多次数（单次唤醒）</label><input id="se-f-max" type="number" min="1" max="50" value="' + f.maxN + '"></div>' +
    '<div class="se-num"><label>动作冷却（毫秒）</label><input id="se-f-cd" type="number" min="500" max="60000" value="' + f.cdMs + '"></div>' +
    "</div>" +
    '<div class="se-chip-row" id="se-f-reset" style="margin-top:9px">' + seChipRow(SE_RESETS, f.resetMatch, "rs") + "</div>";
  if (isEdit) {
    html += '<div class="se-form-title">匹配条件</div>' +
      '<div class="se-sel"><label style="display:block;font-size:11.5px;font-weight:700;color:var(--sub);margin-bottom:4px">匹配目标（GKD 选择器）</label>' +
      '<input id="se-f-sel" type="text" maxlength="600" autocomplete="off" value="' + esc(sel) + '"></div>';
  }
  formCard.innerHTML = html;
  seBindForm();
  sePaintRect();
}

/* v2.1.59 节点布局渲染：有图时叠加节点框线（所见即所得）；无图时
 * 纯布局回退（灰底 + 节点矩形 + 小控件标签）——点选照常进行。 */
function sePaintLayout() {
  const mark = document.getElementById("se-shot-mark");
  const box = document.querySelector(".se-shot-box");
  if (!mark || !box || !seCtx || seCtx.mode !== "snap") return;
  if (seCtx.draft) return; // 已有目标时由 sePaintRect 画选中框
  const nd = seCtx.layout;
  if (!nd || !nd.nodes || !nd.nodes.length) return;
  const img = document.getElementById("se-shot");
  const w = seCtx.noImage ? (box.clientWidth || 320) : (img && img.getBoundingClientRect().width || box.clientWidth || 320);
  if (w <= 0) return;
  const scale = w / (nd.screenW || seCtx.imgW || w);
  const frag = document.createDocumentFragment();
  nd.nodes.forEach(n => {
    if (!n.r || n.r[2] <= n.r[0] || n.r[3] <= n.r[1]) return;
    const d = document.createElement("div");
    d.className = "se-node-rect" + (seCtx.noImage ? " se-layout-rect" : "");
    d.style.left = n.r[0] * scale + "px";
    d.style.top = n.r[1] * scale + "px";
    d.style.width = (n.r[2] - n.r[0]) * scale + "px";
    d.style.height = (n.r[3] - n.r[1]) * scale + "px";
    const label = n.t || n.d || n.v || "";
    if (label && (n.r[2] - n.r[0]) * scale > 46 && (n.r[3] - n.r[1]) * scale > 18) {
      const s = document.createElement("span");
      s.className = "se-rect-label";
      s.textContent = String(label).slice(0, 14);
      d.appendChild(s);
    }
    frag.appendChild(d);
  });
  mark.innerHTML = "";
  mark.appendChild(frag);
}

/* 高亮框（定格画面上的目标矩形——区域规则用虚线）*/
function sePaintRect() {
  const mark = $("#se-shot-mark");
  if (!mark || !seCtx || seCtx.mode !== "snap") return;
  mark.innerHTML = "";
  const d = seCtx.draft;
  const img = $("#se-shot");
  if (!d || !d.rect || !img || !seCtx.imgW) return;
  const scale = img.getBoundingClientRect().width / seCtx.imgW;
  const box = document.createElement("div");
  box.className = "se-node-rect" + (d.isRegion ? " se-region-rect" : "");
  box.style.left = d.rect.l * scale + "px";
  box.style.top = d.rect.t * scale + "px";
  box.style.width = (d.rect.r - d.rect.l) * scale + "px";
  box.style.height = (d.rect.b - d.rect.t) * scale + "px";
  mark.appendChild(box);
}

/* 表单事件（chips + 数值输入实时回写 seCtx.form）*/
function seBindForm() {
  const root = $("#se-form-card");
  if (!root) return;
  root.addEventListener("click", e => {
    const chip = e.target.closest(".se-chip");
    if (!chip || !seCtx || !seCtx.form) return;
    if (chip.dataset.type) seCtx.form.skipType = chip.dataset.type;
    else if (chip.dataset.act) {
      seCtx.form.action = chip.dataset.act;
      const sw = $("#se-f-swipe");
      if (sw) sw.style.display = seCtx.form.action === "swipe" ? "" : "none";
    } else if (chip.dataset.dir) seCtx.form.swipeDir = chip.dataset.dir;
    else if (chip.dataset.rs) seCtx.form.resetMatch = chip.dataset.rs;
    else return;
    root.querySelectorAll(".se-chip").forEach(c => {
      const on = (c.dataset.type && c.dataset.type === seCtx.form.skipType) ||
        (c.dataset.act && c.dataset.act === seCtx.form.action) ||
        (c.dataset.dir && c.dataset.dir === seCtx.form.swipeDir) ||
        (c.dataset.rs && c.dataset.rs === seCtx.form.resetMatch);
      c.classList.toggle("on", !!on);
    });
  });
}

function seReadForm() {
  if (!seCtx || !seCtx.form) return;
  const f = seCtx.form;
  const g = id => { const el = $(id); return el ? el.value : null; };
  const v = (id, d) => { const x = parseInt(g(id), 10); return isNaN(x) ? d : x; };
  const r = g("se-f-remark");
  if (r != null) f.remark = r.trim();
  f.matchWindowMs = Math.max(0, v("se-f-mwin", f.matchWindowMs));
  f.matchDelayMs = Math.max(0, v("se-f-mdelay", f.matchDelayMs));
  f.actionDelayMs = Math.max(0, v("se-f-adelay", f.actionDelayMs));
  f.maxN = Math.min(50, Math.max(1, v("se-f-max", f.maxN)));
  f.cdMs = Math.min(60000, Math.max(500, v("se-f-cd", f.cdMs)));
  const selEl = $("#se-f-sel");
  if (selEl && seCtx.editing) seCtx.editing.selector = selEl.value.trim();
}

/* 组 JSON5（表单 + 草稿 → GKD 组；保存走 customRuleUpsertAsync）*/
function seBuildGroupJson5() {
  const f = seCtx.form;
  const d = seCtx.draft;
  const isEdit = seCtx.mode === "edit";
  /* 组名不带前缀（CustomRules 自动加 GROUP_PREFIX 并做避让）；
   * 快照 token 供列表徽标识别（快照#id）。 */
  const name = (f.remark || "未命名") + (isEdit ? "" : "·快照#" + seCtx.snapshotId);
  const matches = [];
  const targetSel = isEdit ? (seCtx.editing.selector || "") : d.targetSelector;
  if (targetSel) matches.push(targetSel);
  if (d && d.evidence) matches.push(d.evidence);
  const rule = {
    key: 0,
    name: f.remark || "点击",
    action: f.action,
    matches: matches,
    actionDelay: f.actionDelayMs,
    matchDelay: f.matchDelayMs,
    matchTime: f.matchWindowMs,
    resetMatch: f.resetMatch,
  };
  if (!isEdit && d.isRegion && d.point && d.point.x != null) {
    rule.position = { left: "width * " + d.point.x + " / 100000", top: "height * " + d.point.y + " / 100000" };
  }
  if (f.action === "swipe") rule.swipeArg = SE_SWIPE_ARGS[f.swipeDir] || SE_SWIPE_ARGS.up;
  return JSON.stringify({
    name: name,
    enable: true,
    actionCd: f.cdMs,
    actionMaximum: f.maxN,
    fastQuery: false,
    rules: [rule],
  }, null, 2);
}

/* 编辑模式：从 customRulesJson 取该组回填 */
function seLoadEditEntry() {
  /* customRulesJson 是同步桥方法（与列表徽标同口径直读）——netCall 回调
   * 通道会挂起（v2.1.57 实测）。 */
  let d = null;
  try { d = JSON.parse(AndroidApp.customRulesJson()); } catch (e) {}
  Promise.resolve().then(() => {
    if (!seCtx || seCtx.mode !== "edit") return;
    if (!d || !d.ok) { toast((d && d.error) || "规则读取失败"); featBack(); return; }
    const e = (d.rules || []).find(x => x.scope === seCtx.editing.scope && x.appId === seCtx.editing.appId && x.groupKey === seCtx.editing.groupKey);
    if (!e) { toast("规则不存在或已删除"); featBack(); return; }
    const r = (e.rules || [])[0] || {};
    const pos = r.position || null;
    let point = null;
    if (pos && pos.left && /width \* (\d+)/.test(pos.left)) {
      const mx = /width \* (\d+)/.exec(pos.left);
      let my = null;
      if (pos.top && /height \* (\d+)/.test(pos.top)) my = /height \* (\d+)/.exec(pos.top);
      if (my) point = { x: parseInt(mx[1], 10), y: parseInt(my[1], 10) };
    }
    seCtx.draft = {
      targetId: -1,
      label: e.name,
      targetSelector: (r.matches || [])[0] || "",
      evidence: ((r.matches || []).length > 1 ? r.matches[1] : null),
      strategy: "edit",
      point: point,
      isRegion: !!point,
      skipType: "弹窗广告",
      action: r.action || "click",
      targetText: e.name,
      rect: null,
      verify: null,
    };
    seCtx.form = {
      skipType: "弹窗广告",
      action: r.action || "click",
      swipeDir: "up",
      matchWindowMs: r.matchTime || 0,
      matchDelayMs: r.matchDelay || 0,
      actionDelayMs: r.actionDelay || 0,
      maxN: e.actionMaximum || 6,
      cdMs: e.actionCd || 2000,
      resetMatch: r.resetMatch || e.resetMatch || "activity",
      remark: (e.name || "").replace(/^自定义·/, ""),
    };
    seCtx.editing.selector = seCtx.draft.targetSelector;
    seRenderDraft();
    const save = $("#se-save");
    if (save) save.textContent = "保存修改";
  });
}

/* 确认保存：终校验（learningVerifyAsync）→ 入库（customRuleUpsertAsync）*/
if ($("#se-save")) {
  $("#se-save").addEventListener("click", () => {
    if (!seCtx) return;
    seReadForm();
    const err = $("#se-err");
    if (err) { err.style.display = "none"; }
    if (seCtx.mode === "snap") {
      if (!seCtx.draft) { toast("先在画面上点目标按钮"); return; }
      if (seCtx.draft.isRegion && !seCtx.draft.evidence) {
        if (err) { err.style.display = ""; err.textContent = "区域规则须先「补选标识」——选弹窗或页面内独有的标题或控件"; }
        return;
      }
      const payload = {
        snapshotId: seCtx.snapshotId,
        targetId: seCtx.draft.targetId,
        label: seCtx.draft.label,
        targetSelector: seCtx.draft.targetSelector,
        evidence: seCtx.draft.evidence || "",
        strategy: seCtx.draft.strategy,
        point: seCtx.draft.point,
        isRegion: seCtx.draft.isRegion,
        skipType: seCtx.draft.skipType,
        action: seCtx.draft.action,
        targetText: seCtx.draft.targetText,
      };
      netCall("learningVerifyAsync", JSON.stringify(payload)).then(v => {
        if (!v || !v.ok) {
          if (err) { err.style.display = ""; err.textContent = (v && v.error) || "校验未通过"; }
          return;
        }
        seUpsert();
      }).catch(() => { toast("校验请求失败，稍后重试"); });
      return;
    }
    seUpsert(null);
  });
}

function seUpsert() {
  const json5 = seBuildGroupJson5();
  const isEdit = seCtx.mode === "edit";
  const appId = isEdit ? seCtx.editing.appId : seCtx.appIdOfSnap;
  const payload = {
    scope: "app",
    appId: appId,
    groupKey: isEdit ? seCtx.editing.groupKey : null,
    json5: json5,
  };
  netCall("customRuleUpsertAsync", JSON.stringify(payload)).then(r => {
    if (!r || !r.ok) {
      const err = $("#se-err");
      if (err) { err.style.display = ""; err.textContent = (r && r.error) || "保存失败"; }
      return;
    }
    toast(isEdit ? "已保存，立即生效" : "规则已生效，现在去试试效果吧！");
    featBack();
    if (!isEdit) loadSnapListV2();
  }).catch(() => toast("网络异常，稍后重试"));
}

/* ═══ 原生 → H5 钩子 ═══ */
/* 快照学习拍后回流：LearningOverlay 采集成功 → MainActivity 推本函数
 * （幂等：已在选点页不重入；下载让路）。 */
window.__openSnapshot = function (id) {
  try {
    if (typeof updDlActive !== "undefined" && updDlActive) return;
    var sid = parseInt(id, 10);
    if (!(sid > 0)) return;
    if (featStack[featStack.length - 1] !== "page-feat-crules") navFeat("page-feat-crules");
    netCall("snapshotListAsync").then(function (d) {
      try {
        if (!d || !d.ok) return;
        var s = (d.items || []).find(function (x) { return x.id === sid; }) || (d.items || [])[0];
        if (!s) return;
        openSnapEdit({ mode: "snap", snapshotId: s.id, appIdOfSnap: s.appId });
        toast("快照已定格——在画面上点要自动处理的按钮");
      } catch (e) {}
    });
  } catch (e) {}
};

/* 原生页 → H5 子页直达（v2.1.55 语义保留：幂等 + 下载让路） */
window.__openPage = function (pageId) {
  try {
    if (typeof updDlActive !== "undefined" && updDlActive) return;
    if (typeof pageId !== "string" || !pageId) return;
    if (featStack[featStack.length - 1] === pageId) return;
    navFeat(pageId);
  } catch (e) {}
};

/* 原生页 → 某一条自定义规则的编辑器（自定义名单 / 应用详情入口） */
window.__editCustomRule = function (scope, appId, groupKey) {
  try {
    if (typeof updDlActive !== "undefined" && updDlActive) return;
    if (document.querySelector(".dlg-mask")) return;
    var key = parseInt(groupKey, 10);
    if (!(key >= 0)) {
      /* 新建：原生页已提供「自定义规则 → 手动创建规则」入口；H5 旧入口仍引导快照学习 */
      if (featStack[featStack.length - 1] !== "page-feat-crules") navFeat("page-feat-crules");
      toast("请在「自定义规则」里开启「快照学习」拍屏选点，或用「手动创建规则」自己写选择器 / 强制坐标");
      return;
    }
    openSnapEdit({ mode: "edit", editing: { scope: scope, appId: appId, groupKey: key, selector: "" } });
  } catch (e) {}
};

/* ═══ v2.1.6 居中对话框体系（用户实锤 v2.1.5「拍照选按钮看不见也不能用、
 * 手动填写也不能用」——两病灶：①快照面板 CSS 按 #cr-dialog .cr-sheet 作用域
 * 书写，#snap-dialog 未命中 → 面板无背景透底叠页；②底部抽屉 + 键盘弹出时
 * WebView 不缩（edge-to-edge）→ 抽屉被键盘/底栏整块盖住。重做：居中卡片
 * （参考用户晒图 FuckAds「新增自定义规则」对话框形态）+ 类选择器共用样式 +
 * visualViewport 键盘守卫；原生侧配套 adjustResize + imePadding 双保险）═══ */
let dlgGuardVV = null;
/* v2.1.30 键盘/底栏掉帧根治（用户实锤「部分输入框点击后从底部弹出键盘和
 * 底栏会掉帧」）——两处结构性修复：
 * ① rAF 批处理 + 变更检测：vv resize/scroll 在键盘动画期每帧连发，旧实现
 *   同步读 offsetTop/offsetLeft（强制布局）+ 写四条样式 = 每帧布局抖动。
 *   现在同一帧内多次事件合并为一次 rAF 写入，且四值与上次相同则零写入。
 * ② html.kb 类联动（配合 style.css）：键盘在场时顶/底栏与弹窗卡暂时以
 *   实底替代 backdrop-filter 模糊——模糊在 WebView 内按帧重算 backdrop，
 *   是键盘动画与打字滚动掉帧的最大 GPU 开销源。 */
function dlgFitToViewport(wrap) {
  /* 键盘守卫：mask 的 top/left/width/height 显式对齐 visualViewport（键盘弹出
   * 时 Chromium 的 vv 高度即时收缩，而 vh/fixed 元素可能不重排——v2.1.5 病灶②
   * 的 H5 侧兜底；原生 imePadding 生效时二者相等，本函数为空操作） */
  const vv = window.visualViewport;
  const w = Math.round(vv && vv.width ? vv.width : window.innerWidth);
  const h = Math.round(vv && vv.height ? vv.height : window.innerHeight);
  const t = Math.round(vv && vv.offsetTop ? vv.offsetTop : 0);
  const l = Math.round(vv && vv.offsetLeft ? vv.offsetLeft : 0);
  const key = t + "|" + l + "|" + w + "|" + h;
  if (wrap.dataset.vvFit === key) return;
  wrap.dataset.vvFit = key;
  wrap.style.top = t + "px";
  wrap.style.left = l + "px";
  wrap.style.width = w + "px";
  wrap.style.height = h + "px";
}
function dlgFitToViewportRaf(wrap) {
  if (wrap.dataset.vvRaf) return;
  wrap.dataset.vvRaf = "1";
  (window.requestAnimationFrame || setTimeout)(function () {
    try { delete wrap.dataset.vvRaf; } catch (e) { wrap.dataset.vvRaf = ""; }
    try { dlgFitToViewport(wrap); } catch (e) {}
  });
}
/* v2.1.30 html.kb 类管理：输入焦点在场 → html.kb（style.css 把顶/底栏与
 * 弹窗卡的 backdrop-filter 临时换实底）；焦点离开且无其他输入聚焦即移除。
 * 视口兜底：vv 高度显著小于布局视口（键盘在场但焦点事件丢失的奇异 ROM）
 * 同样挂类；键盘收起后由 vv 恢复事件摘除。 */
/* ═══ v2.1.33 白底大 bug 根治（用户实锤「所有的按钮都有 bug，无论点击
 * 哪一个按钮，都会导致 ui 显示退出液态玻璃的效果变成纯白底显示」）═══
 * 病灶：kbAnyInputFocused 对任意 <input> 一律算「键盘在场」——而全 app
 * 的开关是 input[type=checkbox]、滑杆是 input[type=range]：点开关/拖
 * 滑杆（根本不弹键盘）也被挂 html.kb，v2.1.31 起 kb 实底背景带
 * !important（#fdfefd 近纯白）→ 整个界面瞬间退出液态玻璃变纯白实底，
 * 且 checkbox/range 点完保持焦点、不触发 focusout → 白底钉死不恢复。
 * 修复：只认真正会拉起 IME 的文本类控件（text/search/tel/url/email/
 * password/number + textarea + contenteditable）；checkbox/radio/range/
 * button/select（弹原生选择器不弹键盘）一律不算。真实键盘场景由
 * kbVvSqueezed 视口兜底双保险（键盘真弹起时 vv 收缩 >120px 仍会挂类）。 */
var DF_KB_INPUT_TYPES = {
  text: 1, search: 1, tel: 1, url: 1, email: 1, password: 1, number: 1
};
function kbAnyInputFocused() {
  var a = document.activeElement;
  if (!a) return false;
  if (a.isContentEditable) return true;
  var tag = a.tagName;
  if (tag === "TEXTAREA") return true;
  if (tag !== "INPUT") return false;
  var ty = (a.getAttribute("type") || "text").toLowerCase();
  return !!DF_KB_INPUT_TYPES[ty];
}
function kbSyncClass() {
  const on = kbAnyInputFocused();
  const root = document.documentElement;
  if (on) root.classList.add("kb");
  else if (root.classList.contains("kb") && !kbVvSqueezed()) root.classList.remove("kb");
}
function kbVvSqueezed() {
  const vv = window.visualViewport;
  if (!vv) return false;
  return (window.innerHeight - (vv.height + vv.offsetTop)) > 120;
}
function kbInstallGlobalWatch() {
  document.addEventListener("focusin", kbSyncClass, true);
  document.addEventListener("focusout", function () {
    /* focusout 先于新目标的 focusin——下一拍复核（焦点转移场景不闪断） */
    setTimeout(kbSyncClass, 60);
  }, true);
  if (window.visualViewport) {
    window.visualViewport.addEventListener("resize", function () {
      if (!kbAnyInputFocused()) kbSyncClass();
    });
  }
}
kbInstallGlobalWatch();
function dlgOpen(id, cardHtml) {
  dlgClose(true);
  // 收起中的旧弹窗立即清掉，避免新弹窗打开期间 querySelector(".dlg-mask") 命中旧节点
  const stale = document.querySelectorAll(".dlg-mask.dlg-closing");
  for (let i = 0; i < stale.length; i++) stale[i].remove();
  const wrap = document.createElement("div");
  wrap.id = id;
  wrap.className = "dlg-mask";
  wrap.setAttribute("role", "dialog");
  wrap.setAttribute("aria-modal", "true");
  wrap.innerHTML = cardHtml;
  document.body.appendChild(wrap);
  /* 键盘弹出/收起 → mask 即刻贴合可视区；输入框始终滚动到可视中心
   * v2.1.30：守卫回调改 rAF 批处理（键盘动画期每帧连发 → 合并 + 变更检测） */
  dlgFitToViewport(wrap);
  const onVvResize = () => dlgFitToViewportRaf(wrap);
  if (window.visualViewport) {
    window.visualViewport.addEventListener("resize", onVvResize);
    window.visualViewport.addEventListener("scroll", onVvResize);
  }
  window.addEventListener("resize", onVvResize);
  dlgGuardVV = { wrap: wrap, fn: onVvResize };
  wrap.addEventListener("focusin", ev => {
    setTimeout(() => {
      try { ev.target.scrollIntoView({ block: "center" }); } catch (e) {}
    }, 260);
  });
  return wrap;
}
/* v2.1.73（ui-motion 弹窗与菜单）：关闭走与打开对称的 170ms 淡出+缩回，结束后再移除节点；
 * 减少动态效果时 20ms 内直接移除。immediate=true 用于 dlgOpen 顶替旧弹窗（不重叠动画）。 */
function dismissDlgEl(el) {
  if (!el || el.classList.contains("dlg-closing")) return;
  const reduce = !!(window.matchMedia && window.matchMedia("(prefers-reduced-motion: reduce)").matches);
  el.classList.add("dlg-closing");
  setTimeout(function () { el.remove(); }, reduce ? 20 : 170);
}
function dlgClose(immediate) {
  if (dlgGuardVV) {
    try {
      if (window.visualViewport) {
        window.visualViewport.removeEventListener("resize", dlgGuardVV.fn);
        window.visualViewport.removeEventListener("scroll", dlgGuardVV.fn);
      }
      window.removeEventListener("resize", dlgGuardVV.fn);
    } catch (e) {}
    dlgGuardVV = null;
  }
  const list = document.querySelectorAll(".dlg-mask:not(.dlg-closing)");
  for (let i = 0; i < list.length; i++) {
    if (immediate) list[i].remove();
    else dismissDlgEl(list[i]);
  }
}

/* v2.1.8 页内确认弹窗（删除按钮修复的根
 * 病灶（用户实锤 v2.1.7「新增的规则那个删除按钮点了没用」）：删除走
 * window.confirm()——Android WebView 的 JS 对话框（alert/confirm/prompt）
 * 必须由 WebChromeClient 的 onJsAlert/onJsConfirm/onJsPrompt 实现才会显示，
 * 本应用主界面从未设置 WebChromeClient → confirm() 静默返回 false →
 * 删除分支第一行就 return，点击毫无反应。
 * 规约（永久记录 CLAUDE.md §三十三）：H5 一律用页内弹窗表达确认/提示，
 * 禁用 window.confirm/alert/prompt——不依赖 WebChromeClient，样式与
 * .dlg-mask/.dlg-card 弹窗体系一致（类选择器共用，§三十一.1）。
 * v2.1.18 新增可选 onCancel：对话框体系单槽（dlgOpen 先 dlgClose 顶掉在
 * 前的弹窗）——被顶掉的弹窗（如快照列表）需要在取消/遮罩点击时重建，
 * onDelete 快照场景「删一张弹窗全没了」的既有疣由此根治。 */
function uiConfirm(title, message, onYes, yesLabel, onCancel) {
  dlgClose();
  const wrap = dlgOpen("confirm-dialog",
    '<div class="dlg-card dlg-confirm" role="alertdialog" aria-label="' + esc(title) + '">' +
      '<div class="dlg-head">' +
        '<div class="dlg-title">' + esc(title) + "</div>" +
        (message ? '<div class="dlg-sub">' + esc(message) + "</div>" : "") +
      "</div>" +
      '<div class="dlg-foot">' +
        '<button type="button" class="btn btn-ghost" data-act="no">取消</button>' +
        '<button type="button" class="btn btn-danger" data-act="yes">' + esc(yesLabel || "确认") + "</button>" +
      "</div>" +
    "</div>");
  wrap.addEventListener("click", ev => {
    if (ev.target === wrap) { dlgClose(); try { onCancel && onCancel(); } catch (e) {} return; }
    const act = ev.target.getAttribute && ev.target.getAttribute("data-act");
    if (act === "no") { dlgClose(); try { onCancel && onCancel(); } catch (e) {} return; }
    if (act === "yes") { dlgClose(); try { onYes && onYes(); } catch (e) {} }
  });
}


/* ══════════ v2.1.3 反馈附带信息亮牌（用户指令「反馈日志模块提交的内容带版本信息和设备信息」）══════════
 * 提交正文由原生侧固定附带（UserFeedback：版本/设备/系统/上传设备号/订阅来源）——
 * 此处进反馈页时把「将附带什么」亮给用户，所见即所发。 */
function renderFbEnv() {
  const box = $("#fb-env");
  if (!box) return;
  if (!HAS_BRIDGE) { box.style.display = "none"; return; }
  try {
    const d = JSON.parse(AndroidApp.deviceInfo());
    const ver = "v" + appVer() + " (" + appCode() + ")";
    const dev = ((d.brand || "") + " " + (d.model || "")).trim();
    box.innerHTML =
      '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><rect x="4" y="4" width="16" height="16" rx="2"/><path d="M9 9h.01M15 9h.01M9 12c0 2 1.3 3 3 3s3-1 3-3"/></svg>' +
      "<span>本条反馈将自动附带：版本 <b>" + esc(ver) + "</b> · 设备 <b>" + esc(dev || "未知") + "</b> · <b>" + esc(d.os || "Android") + "</b>（SDK " + esc(String(d.sdk || "?")) + "）——帮我们精确定位你的环境</span>";
    box.style.display = "";
  } catch (e) { box.style.display = "none"; }
}


/* ══════════ v7.15.0 异步桥调用（卫士卡死根治的 JS 侧）═════════
 * Java 桥长 IO 一律后台线程执行 + window.__netCb(name, json) 回调
 * （JavaBridge 线程瞬时返回——同步长 IO 堵塞桥线程把界面「卡死」的
 *  类别已从 Java 侧根除，这里配套 Promise 包装）。 */
let netCbSeq = 0;
function netCall(method, ...args) {
  return new Promise(resolve => {
    if (!HAS_BRIDGE) { resolve({ ok: false, error: "仅 APK 内可用" }); return; }
    const cbName = "__netCb" + (++netCbSeq);
    window[cbName] = (name, result) => { try { delete window[name]; } catch (e) {} resolve(result); };
    window.__netCb = (name, result) => {
      const fn = window[name];
      if (fn) fn(name, result);
    };
    try {
      AndroidApp[method](...args, cbName);
    } catch (e) {
      resolve({ ok: false, error: "调用失败" });
    }
  });
}

/* ══════════ v7.15.0 卫士状态卡（v2.1.14 自帮助页迁入我的页顶部）══════════
 * 帮助页整体移除（用户指令），仅保留本卡；id 不变零桥改动——
 * 一行「当前守护状态 + 订阅自动导入状态」实时行，我的页一眼知岗哨。 */
function renderHelpDynamic() {
  const box = $("#help-status");
  if (!box) return;
  let running = false, masterOn = true;
  if (HAS_BRIDGE) {
    try { running = !!AndroidApp.isServiceRunning(); } catch (e) {}
    try { masterOn = AndroidApp.isMasterOn() !== false; } catch (e) {}
  }
  let subLine = "";
  if (HAS_BRIDGE) {
    try {
      const sub = JSON.parse(AndroidApp.subState());
      if (sub.remoteOk) subLine = "订阅自动导入中：" + (sub.remoteName || "社区订阅")
        + "（每日后台自动，" + (sub.snapshot ? "当前离线快照兜底" : "在线最新版") + "）";
      else subLine = "订阅自动导入：尚未完成首次导入（后台自动重试，内置快照兜底）";
    } catch (e) {}
  } else {
    subLine = "订阅自动导入：每日后台自动（演示环境）";
  }
  const state = running && masterOn ? '<b class="hs-ok">守护中</b>'
    : running ? '<b class="hs-warn">已暂停</b>（首页可一键恢复）'
    : '<b class="hs-warn">服务待恢复</b>（打开卫士首页自动恢复）';
  box.innerHTML = '<div class="hs-row">当前状态：' + state + '</div>'
    + '<div class="hs-row">' + esc(subLine) + '</div>';
}

/* ══════════ v7.15.0 进入 App 开屏提示弹窗（三按钮）═════════
 * 用户指令：开屏提示内容不放帮助里，每次进入 App 时弹出提示；
 * v7.15.4 用户指令：「不再提示」窗口 24 小时 → 12 小时；
 * v2.1.23 用户指令：免打扰窗口 12 小时 → 24 小时；
 * 升级新版本后重新提醒一次（版本钉 tipPinVer——升级后新能力告知，
 * 与 v7.6.1 时代「页面资产符号闸」同思路的防呆：提示永不过期、
 * 也永不骚扰）。
 * 三按钮：知道了（本次关闭）/ 24 小时不再提示 / 去上传日志（直达
 * 我的页引擎日志并自动发起上传）。
 * v2.1.23 开屏优先（用户指令「版本更新提示与开屏提示冲突，开屏优先，
 * 开屏关闭后立即弹版本提醒」）：两提示同时到期时开屏提示先出场，版本
 * 弹窗排队（updPendingAfterTip），closeSplashTip 收尾时立即弹——
 * 双弹窗叠加冲突根治（见 updShowOrDefer）。
 * v7.15.7 用户指令双落地：
 *  · 亮字承诺（v8.2.7 按用户指令改写——去除「每周至少迭代一次」承诺，
 *   只强调日志与反馈直接驱动下一版——迭代节奏由上传的真实数据决定，
 *   不预设周期）；
 *  · 观闸（v8.2.7 用户指令：强制观看 5 秒 → 3 秒）——至少观看
 *   3 秒才可操作三按钮（按钮禁用 + 倒计时行，遮罩点击同期让路；
 *   到点自动解锁，绝不永久卡死）。 */
const TIP_24H_MS = 24 * 60 * 60 * 1000; // v2.1.23（用户指令）：免打扰窗口 12h → 24h
const TIP_HOLD_MS = 3000; // v8.2.7（用户指令）：强制观看 3 秒才可操作（v7.15.8~8.2.6 为 5 秒）
/* ═══ v8.0.9 观闸计时纯函数（绝对时间基准，与 DOM/定时器解耦）═══
 * 根因：原实现 interval 递减计数——MainActivity.onPause →
 * pauseTimers() 冻结页面全部 JS 定时器，用户在观闸期内退出 App
 * 时倒计时冻结、三按钮永滞禁用 → 再进入时「旧遮罩叠加」。改为
 * Date.now() 绝对时刻基准：interval 只负责刷新显示，任何一次重算
 * （tick / visibilitychange）都用真实时钟收敛，冻结期照样流逝。 */
function tipUnlockAt(now) { return now + TIP_HOLD_MS; }
function tipHoldLeftMs(unlockAt, now) { return Math.max(0, unlockAt - now); }
/* v8.0.9：弹窗关闭即拆除观闸计时器与监听（防 interval/listener 滞留） */
let splashTipCleanup = null;
function tipDismissUntil() { return +store.get("tipDismissUntil", 0) || 0; }
function tipPinVer() { return String(store.get("tipPinVer", "")); }
function tipDue() {
  if (tipPinVer() !== appVer()) return true; // 升级到新版本 → 重新提醒一次
  return Date.now() >= tipDismissUntil();
}
function closeSplashTip() {
  const m = $("#splash-tip-modal");
  if (m) m.remove();
  /* v8.0.9：同步拆掉观闸 interval 与 visibilitychange 监听（防滞留；
   * 解锁后 interval 已自清，重复 clear/remove 均无害） */
  if (splashTipCleanup) { splashTipCleanup(); splashTipCleanup = null; }
  /* v2.1.23 开屏优先收尾（用户指令「开屏关闭后立即弹版本提醒」）：排队的
   * 版本弹窗立即出场。重过 updAutoAllowed 四闸防时序变化（下载中/版本页
   * 前台/处置钉变化时如实让路；「去上传日志」路径切到我的页不拦弹窗——
   * 上传与版本提醒两不误）。updPendingAfterTip 在 upd 状态区声明
   * （运行期才读——TDZ 零风险，§二十七.3 口径）。 */
  var pend = null;
  try { pend = updPendingAfterTip; updPendingAfterTip = null; } catch (e) {}
  if (pend) {
    /* v2.1.38：释放路径统一走 updNotifyFound（四闸命中就地渲染/排队，不丢弃） */
    try { updNotifyFound(pend.d, pend.latest); } catch (e) {}
  }
}
function showSplashTip() {
  if ($("#splash-tip-modal")) return;
  splashTipShown = true; /* v2.1.38：实弹标记（splashTipOccupying 搐浅修复） */
  const wrap = document.createElement("div");
  wrap.id = "splash-tip-modal";
  wrap.style.cssText = "position:fixed;inset:0;z-index:120;background:rgba(4,12,8,.62);"
    + "display:flex;align-items:center;justify-content:center;padding:24px;";
  wrap.innerHTML =
    '<div role="dialog" aria-modal="true" aria-label="开屏广告拦截提示" class="tip-card">'
    + '<div class="tip-badge">开屏广告拦截提示</div>'
    + '<ul class="tip-list">'
    + '<li>开屏广告<b>露头即点</b>、软件内弹窗/插屏自动关闭——日常零操作。</li>'
    + '<li>把卫士<b>固定在后台</b>（最近任务加锁 + 电池白名单）：后台被清理会导致息屏或切应用回来时第一条广告漏拦（帮助页有指引）。</li>'
    + '<li>引擎日志每 72 小时自动提交一次（三天一次），也可点下方「去上传日志」立即上传。</li>'
    + '</ul>'
    /* v2.1.26 醒目提示（用户指令「开屏提示内容增加：默认只开启跳过 app
     * 开屏广告，其他针对性问题去订阅规则分类自行开启，提示文字用醒目
     * 颜色」）：琥珀金醒目条——默认订阅只开「开屏广告」组，弹窗/信息流
     * 等针对性规则组按需自行开启（误触面最小化默认态）。
     * v2.1.47 文案纠偏：v2.1.34 曾随 popupDefaultOnboard（升级/新装一次性
     * 自动开七大弹窗分类）把本行写成「默认已开启」——v2.1.35 按用户指令
     * 移除 onboard（按需订阅定案）后该口径即失实（新装/2.1.35+ 升级设备
     * 实际只有开屏广告分类开启，667 作者默认其余全关），用户读旧文案以为
     * 弹窗已防护、实际没有——「打开没有用」感知的预期错位源头之一。本行
     * 回归 v2.1.26 指令语义（默认只开屏，其余到订阅规则分类按需开）。 */
    + '<div class="tip-scope">默认只自动跳过<b>开屏广告</b>——应用内弹窗/信息流/权限提示等分类规则到 功能 → 规则 的<b>规则分类</b>按需开启；临时停用全部防护请用首页「暂停防护」</div>'
    /* v8.2.7（用户指令）：去除「每周至少迭代一次」承诺——只强调上传的
     * 日志与反馈直接驱动下一次版本迭代与修复（节奏由真实数据决定） */
    + '<div class="tip-weekly">你上传的<b>日志和反馈</b>直接驱动下一次版本迭代与修复</div>'
    + '<div class="tip-hold" id="tip-hold" aria-live="polite">请阅读提示（3s）</div>'
    + '<div class="tip-btns">'
    + '<button data-act="ok" class="tip-btn" disabled>知道了</button>'
    + '<button data-act="mute" class="tip-btn tip-btn-mute" disabled>24 小时不再提示</button>'
    + '<button data-act="upload" class="tip-btn tip-btn-go" disabled>去上传日志</button>'
    + '</div></div>';
  document.body.appendChild(wrap);
  h5BackSync(); /* v2.1.16 侧滑返回：直挂弹窗（不经 dlgOpen）到场即推旗标 */
  /* ═══ v7.15.7 观闸 / v8.2.7 强制 3 秒：三按钮禁用 + 倒计时行，到点解锁 ═══
   * v8.0.9：计时改绝对时间基准（见 tipUnlockAt/tipHoldLeftMs 注释）——
   * interval 只负责刷新显示，倒计时不再随 pauseTimers 冻结；
   * visibilitychange 回前台立即重算（已到 0 则立即解锁）；
   * 节点移除后回调零副作用（detached 节点上 remove/disable 均无害）；
   * 观闸期内遮罩点击同样让路（所有关闭通道封 3 秒——「强制观看」语义）。 */
  const holdEl = wrap.querySelector("#tip-hold");
  const btns = wrap.querySelectorAll(".tip-btn");
  let holdDone = false;
  const unlockAt = tipUnlockAt(Date.now());
  const unlockHold = () => {
    if (holdDone) return;
    holdDone = true;
    clearInterval(holdTimer);
    if (holdEl) holdEl.remove();
    btns.forEach(b => { b.disabled = false; });
  };
  const refreshHold = () => {
    const leftMs = tipHoldLeftMs(unlockAt, Date.now());
    if (leftMs <= 0) { unlockHold(); return; }
    if (holdEl) holdEl.textContent = "请阅读提示（" + Math.ceil(leftMs / 1000) + "s）";
  };
  const holdTimer = setInterval(refreshHold, 1000);
  refreshHold(); // v8.2.7：立即刷一次——初始静态文案与真实剩余秒数零窗口同步
  /* v8.0.9：回前台立即重算剩余并刷新按钮态（观闸期内退 App 再回来，
   * 不再依赖被冻结的 interval——若已到 0 立即解锁） */
  const onVisChange = () => {
    if (document.visibilityState === "visible") refreshHold();
  };
  document.addEventListener("visibilitychange", onVisChange);
  splashTipCleanup = () => {
    clearInterval(holdTimer);
    document.removeEventListener("visibilitychange", onVisChange);
  };
  wrap.addEventListener("click", (ev) => {
    if (!holdDone) return; // 观闸期（原生 disabled 已挡按钮，此为遮罩/双保险）
    const act = ev.target.getAttribute && ev.target.getAttribute("data-act");
    if (!act) { if (ev.target === wrap) closeSplashTip(); return; }
    if (act === "ok") {
      store.set("tipPinVer", appVer()); // 仅本次关闭，下次进入仍提示
      closeSplashTip();
    } else if (act === "mute") {
      store.set("tipPinVer", appVer());
      store.set("tipDismissUntil", Date.now() + TIP_24H_MS);
      toast("24 小时内进入不再提示（升级新版后会再提醒一次）");
      closeSplashTip();
    } else if (act === "upload") {
      store.set("tipPinVer", appVer());
      closeSplashTip();
      gotoPage("me");
      setTimeout(() => { void doUploadLog(); }, 350);
    }
  });
}

/* 切换底栏页（供弹窗「去上传日志」直达我的页） */
function gotoPage(pg) {
  const btn = document.querySelector('.tabbtn[data-page="' + pg + '"]');
  if (btn) btn.click();
}

/* ══════════ 版本页（v7.15.7：底栏新增——当前版本/版本记录从我的页抽出）══════════ */
/* v8.2.0：ver-cur/ver-chip 已提前到脚本头部首帧落位（v? 根治）；此处不再重复绑定。 */

/* v7.2.0：版本记录按序号 1. 2. 3. 4. 描述功能（用户实锤）——1 个标题 +
 * 序号功能行逐条渲染（features 数组）；样式复用 log-v/log-d，历史版本归档
 * GitHub Releases。
 * v8.1.5：渲染收口到 renderChangelog（内置记录初始渲染 + 检查更新自愈重绘
 * 共用同一实现——杜绝「版本号一处源、记录另一处源」的分叉形态）。 */
renderChangelog(CURRENT_RELEASE);

const GH_API = "https://api.github.com/repos/xiaobaiba999/Skip-Ad";
const UM_RAW = "https://raw.githubusercontent.com/xiaobaiba999/Skip-Ad/main/update/latest.json";
const UM_JSD = "https://cdn.jsdelivr.net/gh/xiaobaiba999/Skip-Ad@main/update/latest.json";
const UM_TAG = (t) => "https://cdn.jsdelivr.net/gh/xiaobaiba999/Skip-Ad@" + t + "/update/latest.json";
let ubTimer = null;
let latestRelease = null;
let dl = { channels: [], idx: 0, fileName: "", digest: "", size: 0, lastBytes: -1, lastMoveAt: 0 };

function cmpVer(a, b) {
  const pa = String(a).replace(/^v/, "").split("."), pb = String(b).replace(/^v/, "").split(".");
  for (let i = 0; i < 3; i++) {
    const x = +pa[i] || 0, y = +pb[i] || 0;
    if (x !== y) return x - y;
  }
  return 0;
}

/* ═══ v8.3.0 版本比较双轨制（版本号重启配套·永久规则）═══
 * versionName 自 v2.1.0 起重启（8.2.10 → 2.1.0 是升级不是降级：
 * versionCode 89300 → 89500 持续递增，Android 只认码）。字符串比较
 * （cmpVer）在重启线两侧会得出错误结论（"2.1.0" < "8.2.10"），
 * 因此任何「是否更新 / 谁更新」判定一律走本组码优先助手；
 * cmpVer 仅保留给无码清单（古旧兼容）与无版本场景。新代码禁止
 * 直接 cmpVer 比版本新旧（版本号重启后即埋雷）。 */
function updCodeOf(d) { return (d && +d.versionCode > 0) ? +d.versionCode : 0; }
/* v2.1.54：清单是否比本机新（版本行状态机用；与「检查更新」按钮同口径） */
function isNewerVersion(d) { return updCodeOf(d) > 0 ? updCodeOf(d) > +appCode() : cmpVer(String((d && d.tag) || "").replace(/^v/, ""), appVer()) > 0; }
function appCodeNum() { const c = +appCode(); return c > 0 ? c : 0; }
/* 清单 d 是否比本机严格更新（码优先；无码回落 cmpVer） */
function updNewerThanApp(d) {
  const c = updCodeOf(d);
  if (c > 0) return c > appCodeNum();
  return cmpVer(String((d && d.tag) || "").replace(/^v/, ""), appVer()) > 0;
}
/* 清单 a 是否比清单 b 严格更新（横幅换新/钉比较用；任一侧有码即码比较） */
function updNewerManifest(a, b) {
  const ca = updCodeOf(a), cb = updCodeOf(b);
  if (ca > 0 || cb > 0) return ca > cb;
  return cmpVer(String((a && a.tag) || "").replace(/^v/, ""),
    String((b && b.tag) || "").replace(/^v/, "")) > 0;
}

/* v7.15.0：静态清单 → 页面结构（与 Java UpdateManifest.pageJson 同形；
 * headlines 走既有 notesToHeadlines 解析）
 * v7.15.5：清单 cdnApkUrl 已撤（旧版客户端白名单拒 gcore → 渠道链首位
 * 死局根治）；CDN 兜底直链由 apkFileName 现场合成（仓库 dist 归档直出，
 * 与 Release 资产同字节同源——与 Java 侧 UpdateHosts.cdnApkUrl 同语义）。
 * v2.1.9：镜像链与清单侧（scripts/update_manifest.py apkMirrors）对齐——
 * 大陆免 VPN 下载（用户实锤「国内必须开vpn才可以正常下载」）：代理五连
 * （gh-proxy/ghfast/gh.ddlc.top）在前 + @cdn 孤儿分支
 * CDN 三线殿后；官方 apkUrl 恒殿后由 startPageDownload 拼接。
 * v2.1.18 镜像链治理（用户实锤「下载 3 次才成功」）：实测沙箱探活
 * ghproxy.vip（连接 12s 超时零字节）与 github.moeyu.xyz（连接即拒）已死——
 * 死道在探测池白耗 5s 预算、在单流兜底链白耗 30s 看门狗，整链剪除；
 * 首选从 ghfast 换 gh-proxy.com（实测 256KB 首块 1.36s vs ghfast 1.62s，
 * 且 ghfast 高峰期限流 429 频发——用户 3 次下载失败的窗口正是它掉链子）；
 * ghfast 降为第二道（大陆免 VPN 主力，恢复时记分卡自动抬回）。清单侧
 * apkMirrors 与本地拼装双源同步（scripts/update_manifest.py 生成后场端
 * 注入同序）。
 * v2.1.21 Gitee 官方镜像首道（用户指令 2026-12-08「下载一直很慢然后失败，
 * 不断循环失败重试，能不能把下载放到我的gitee上」）：GitHub 六通道全
 * 境外中转，高峰期集体劣化。Gitee 镜像仓（gitee.com/zhao-zhao-lu123/
 * skid-ad · 公开）raw @cdn 直出——实测 206 Range + ETag + 2.2MB/s +
 * SHA-256 与 Release 资产逐字节全等，断点续传/并行分段全兼容；大陆
 * 直连首选。与清单侧 scripts/update_manifest.py 同序同步。
 * v2.1.43b 下载链路根治（2026-12-16 通道实测·用户实锤「下载不了」）：
 *  · raw @cdn（branch ref）在 cdn 分支 force-push 后有 ~10 分钟 CDN
 *    缓存窗——窗口内 404（缓存仍指向旧 commit，旧 commit 无当版 APK），
 *    且窗口恰逢升级高峰；Gitee Release 附件直链（releases/download/
 *    <tag>/<file>）无缓存问题，实测 1.9MB/s 全速。
 *  · 镜像链改【清单声明优先】（与桥侧 v8.1.1 同款模式）：清单
 *    apkMirrors 非空时直接采用（服务端可控——通道排序/增删镜像不必发
 *    新版客户端）；无镜像时本地拼装以 Gitee Release 直链（tag 现场合成）
 *    首道，raw @cdn 降为备线。
 * v2.1.44 死道剪除（用户实锤「下载不了 43 版本」·卡 8/8 通道 github.com）：
 *  · ghfast.top 整域 000 + gh.ddlc.top 恒 429——双死道全部通道面剪除
 *    （拼装链/GH-API 兜底/浏览器代理源），镜像链收敛 6 镜像+官方殿后，
 *    与清单侧 update_manifest.py / Kotlin UpdateClient 同序同步。 */
function manifestToPage(m) {
  const apkUrl = m.apkUrl || "";
  const apkFileName = m.apkFileName || "adshield.apk";
  /* v2.1.43b 清单声明优先：https 过滤 + 上限 12 条 + 去重 */
  const manifestMirrors = Array.isArray(m.apkMirrors)
    ? m.apkMirrors.filter(u => typeof u === "string" && u.startsWith("https://")).slice(0, 12)
    : [];
  if (manifestMirrors.length) {
    const seen = [];
    for (const u of manifestMirrors) if (!seen.includes(u)) seen.push(u);
    return {
      ok: true, hasRelease: true,
      tag: m.releaseTag || "", notes: m.releaseNotes || "",
      publishedAt: m.publishedAt || "", url: "https://github.com/xiaobaiba999/Skip-Ad/releases/tag/" + (m.releaseTag || ""),
      versionName: m.versionName || "", versionCode: m.versionCode || 0,
      apkUrl: apkUrl,
      apkMirrors: seen,
      apkFileName: m.apkFileName || "adshield.apk",
      apkMB: Math.round((m.apkSize || 0) / 1048576 * 100) / 100,
      apkSize: m.apkSize || 0,
      apkDigest: (m.apkSha256 || "") ? ("sha256:" + m.apkSha256) : "",
    };
  }
  /* v7.15.5 审核对齐：与 Java 侧 UpdateHosts.cdnApkUrl 同款路径穿越收敛
   * （只收纯 .apk 文件名——含 /\\ 的构造值不合成直链） */
  const cdnOk = String(apkFileName).endsWith(".apk") && !/[\\/]/.test(apkFileName);
  const tagOk = /^(v\d+\.\d+\.\d+)$/.test(String(m.releaseTag || "")) ? m.releaseTag : "";
  const mirrors = [];
  /* v2.1.43b：Gitee Release 附件直链首道（tag 门控合成——发布即可用
   * 无缓存窗；清单镜像缺席的旧版清单回退路径） */
  if (cdnOk && tagOk) {
    mirrors.push("https://gitee.com/zhao-zhao-lu123/skid-ad/releases/download/" + tagOk + "/" + apkFileName);
  }
  /* v2.1.21：Gitee raw @cdn 备线（缓存窗外 206+ETag 续传；仅纯文件名合成） */
  if (cdnOk) {
    mirrors.push("https://gitee.com/zhao-zhao-lu123/skid-ad/raw/cdn/" + apkFileName);
  }
  if (apkUrl) {
    mirrors.push("https://gh-proxy.com/" + apkUrl);
  }
  if (cdnOk) {
    mirrors.push("https://gcore.jsdelivr.net/gh/xiaobaiba999/Skip-Ad@cdn/" + apkFileName);
    mirrors.push("https://testingcf.jsdelivr.net/gh/xiaobaiba999/Skip-Ad@cdn/" + apkFileName);
    mirrors.push("https://cdn.jsdelivr.net/gh/xiaobaiba999/Skip-Ad@cdn/" + apkFileName);
  }
  /* 浏览器预览链（无原生引擎）：官方直链殿后兑底 */
  if (apkUrl) mirrors.push(apkUrl);
  return {
    ok: true, hasRelease: true,
    tag: m.releaseTag || "", notes: m.releaseNotes || "",
    publishedAt: m.publishedAt || "", url: "https://github.com/xiaobaiba999/Skip-Ad/releases/tag/" + (m.releaseTag || ""),
    versionName: m.versionName || "", versionCode: m.versionCode || 0,
    apkUrl: apkUrl,
    apkMirrors: mirrors,
    apkFileName: m.apkFileName || "adshield.apk",
    apkMB: Math.round((m.apkSize || 0) / 1048576 * 100) / 100,
    apkSize: m.apkSize || 0,
    apkDigest: (m.apkSha256 || "") ? ("sha256:" + m.apkSha256) : "",
  };
}

/* 浏览器预览多源链（与 APK 内 UpdateManifest 同源同形：raw@main →
 * jsdelivr@main → @tag 探测链（下一补丁 + 下两个 minor）→ GitHub API）*/
async function fetchJsonTimed(url, ms) {
  const ctl = new AbortController();
  const t = setTimeout(() => ctl.abort(), ms);
  try {
    const r = await fetch(url, { cache: "no-store", signal: ctl.signal });
    if (!r.ok) return null;
    return await r.json();
  } catch (e) { return null; } finally { clearTimeout(t); }
}
function tagCandidatesOf(v) {
  const p = String(v).replace(/^v/, "").split(".");
  const M = +p[0] || 8, m = +p[1] || 0, q = +p[2] || 0;
  const cands = ["v" + M + "." + m + "." + (q + 1), "v" + M + "." + (m + 1) + ".0",
    "v" + M + "." + (m + 1) + ".1", "v" + M + "." + (m + 2) + ".0"];
  /* v8.3.0 重启阶梯（永久）：versionName 自 8.x 重启为 v2.1.0（码持续
   * 89xxx 递增）。旧步长阶梯从 8.x 推不出 v2.x——不补位则 @tag 前置链
   * 永远探不到重启版本（§5.5.4 发布步长连续铁律）。v1.0.0-v1.3.0/
   * v2.0.0 为项目首批历史 tag（已删 Release 但 tag 名不可复用——
   * §5.5 同名替换禁令），放 v2.1.0 起步。已在新系列（v2.1+）的客户端
   * 正常步长天然覆盖，无需补位（与 Kotlin RESTART_LADDER 同语义；
   * 注意不能写 M >= 2——8.x 同样 ≥2 会漏补）。 */
  const onNewSeries = M === 2 && m >= 1;
  if (!onNewSeries) {
    /* v2.1.4：阶梯补 v2.1.4 档；v2.1.5：补 v2.1.5 档（召回版后的落点，
     * 与 Kotlin RESTART_LADDER 同步）——旧系列客户端直接落到新系列最新版，
     * 收敛跳版次数（#2122）。v2.1.12：补 v2.1.12 档（跳过中间档——落点
     * 只保留最新稳定版，与 Kotlin 同步）。 */
    for (const t of ["v2.1.0", "v2.1.1", "v2.1.2", "v2.1.3", "v2.1.4", "v2.1.5", "v2.1.8", "v2.1.12", "v2.2.0"]) if (cands.indexOf(t) < 0) cands.push(t);
  }
  return cands;
}
async function fetchLatestBrowser() {
  let best = null;
  const tryManifest = async (url, ms) => {
    const m = await fetchJsonTimed(url, ms);
    if (m && m.versionCode > 0 && (m.versionName || "").length && (m.releaseTag || "").length
        && (!m.apkUrl || String(m.apkUrl).startsWith("https://"))
        && (!m.packageName || m.packageName === "com.zai.adshield")) {
      if (!best || m.versionCode > best.versionCode) best = m;
    }
  };
  await tryManifest(UM_RAW, 6000);
  await tryManifest(UM_JSD, 6000);
  /* v2.1.9：代理 raw 源（大陆浏览器预览可达性——与 Kotlin AppLinks
   * StableUpdateGhProxy 同语义；raw/jsdelivr 均被墙时仍有可靠源）。
   * v2.1.44：ghfast.top 死道剪除（整域 000——实测连接层全灭） */
  await tryManifest("https://gh-proxy.com/" + UM_RAW, 6000);
  if (!best || best.versionCode <= +appCode()) {
    for (const t of tagCandidatesOf(appVer())) {
      await tryManifest(UM_TAG(t), 4000);
    }
  }
  if (best) return manifestToPage(best);
  // GitHub API 兜底
  try {
    const r = await fetchJsonTimed(GH_API + "/releases/latest", 8000);
    if (r && r.tag_name) {
      const apk = (r.assets || []).filter(a => a && a.name && a.name.endsWith(".apk"))[0];
      return {
        ok: true, hasRelease: true, tag: r.tag_name, notes: r.body || "",
        publishedAt: r.published_at || "", url: r.html_url || "",
        apkUrl: apk ? apk.browser_download_url : "",
        /* v2.1.43b：GH-API 兜底镜像序——Gitee Release 直链首道（tag+资产名
         * 现场合成，发布即可用无缓存窗）→ raw @cdn 备线 → gh-proxy 代理
         * → CDN 三线殿后（v2.1.44：ghfast/gh.ddlc 死道剪除——整域 000/恒 429） */
        apkMirrors: apk ? [
          "https://gitee.com/zhao-zhao-lu123/skid-ad/releases/download/" + r.tag_name + "/" + apk.name,
          "https://gitee.com/zhao-zhao-lu123/skid-ad/raw/cdn/" + apk.name,
          "https://gh-proxy.com/" + apk.browser_download_url,
          "https://gcore.jsdelivr.net/gh/xiaobaiba999/Skip-Ad@cdn/" + apk.name,
          "https://testingcf.jsdelivr.net/gh/xiaobaiba999/Skip-Ad@cdn/" + apk.name,
          "https://cdn.jsdelivr.net/gh/xiaobaiba999/Skip-Ad@cdn/" + apk.name,
        ] : [],
        apkFileName: apk ? apk.name : "adshield.apk",
        apkMB: apk ? Math.round(apk.size / 1048576 * 100) / 100 : 0,
        apkSize: apk ? (apk.size || 0) : 0,
        apkDigest: apk ? (apk.digest || "") : "",
      };
    }
  } catch (e) {}
  return { ok: false, error: "多源均不可达——请稍后重试，也可到 GitHub Releases 页手动查看" };
}

/* 检查更新统一入口：APK 走异步桥（Java 多源链），浏览器走 fetch 链 */
async function fetchLatest() {
  if (HAS_BRIDGE) {
    try { return await netCall("netGetUpdateAsync"); } catch (e) { return { ok: false, error: "解析失败" }; }
  }
  return fetchLatestBrowser();
}

function beginChannel() {
  /* v8.1.1：多源断点续传引擎（原生侧一次接收全部通道：Range 续传 + ETag
   * 一致性 + 停滞闸 + 失败自动切换 + SHA-256/大小完整性闸；取消/中断保留
   * 断点，重试从断点继续）。JS 侧不再逐通道启动/换道（原生引擎内完成）。
   * digest/size（GitHub API HTTPS 元数据）随任务交给原生侧——安装前
   * 原生引擎流式比对 SHA-256；镜像通道投毒/共享盘换包在下载完成时被拦。
   * v2.1.2：下载中按钮统一「取消下载」逃生通道（用户实锤 2.1.0 下载永滞
   * 「正在连接下载源」且无任何退出手段——现在连接有秒数/通道位置/30s
   * 看门狗上限 + 随时可取消，断点保留）。 */
  const urls = (dl.channels || []).filter(u => /^https:/.test(u));
  if (!urls.length) { toast("没有可用下载通道"); updDlActive = false; return; }
  try {
    const r = JSON.parse(AndroidApp.startUpdateDownload(JSON.stringify(urls), dl.digest, dl.size));
    if (r.ok) {
      const btn = $("#page-dl-btn");
      if (btn) { btn.textContent = "取消下载"; btn.disabled = false; btn.dataset.phase = "cancel"; }
      const wrap = $("#page-progress-wrap");
      if (wrap) wrap.style.display = "";
      const bar = $("#page-bar"), txt = $("#page-progress-text");
      setProgress(bar, 0);
      if (txt) {
        txt.style.whiteSpace = "pre-line";
        txt.textContent = "正在连接下载源（1/" + urls.length + "）…";
      }
      dl.lastBytes = -1;
      startProgressPoll();
    } else {
      /* v2.1.2：「已有下载任务进行中」采纳为在途接续（旧版只 toast——按钮
       * 永滞「下载中」禁用）；其余启动失败如实报错并恢复按钮。 */
      const busy = String(r.error || "").indexOf("进行中") >= 0;
      if (busy) {
        updDlActive = true;
        const btn = $("#page-dl-btn");
        if (btn) { btn.textContent = "取消下载"; btn.disabled = false; btn.dataset.phase = "cancel"; }
        const wrap = $("#page-progress-wrap");
        if (wrap) wrap.style.display = "";
        startProgressPoll();
        toast("下载已在进行中——下方实时进度");
      } else {
        updDlActive = false;
        toast(r.error || "启动下载失败");
        const btn = $("#page-dl-btn");
        if (btn) { btn.textContent = "重新下载"; btn.disabled = false; btn.dataset.phase = "download"; }
      }
    }
  } catch (e) {
    updDlActive = false;
    toast("启动下载失败");
    const btn = $("#page-dl-btn");
    if (btn) { btn.textContent = "重新下载"; btn.disabled = false; btn.dataset.phase = "download"; }
  }
}

function switchChannel(reason) {
  if (dl.idx + 1 < dl.channels.length) {
    dl.idx++;
    toast(reason + "，已切换备用通道");
    beginChannel();
    return true;
  }
  return false;
}

/* v7.15.6 冗余清理：prefix 参数移除（v7.0.0 顶部更新横幅删除后只剩
 * "page" 一个下载位，双下载位遗迹收编为硬编码 id）。 */
function startPageDownload(d) {
  if (!d.apkUrl) { toast("该版本没有 APK 附件"); return; }
  if (!HAS_BRIDGE) { window.open(d.apkUrl, "_blank"); return; }
  /* v8.2.8：下载进行中标记——横幅/开屏提示一律让路（用户实锤「检测下载
   * 过程中又出现，打断下载」）；完成/失败时复位。 */
  updDlActive = true;
  /* v8.2.1：镜像链去重去官方重复——桥侧 apkMirrors 已按「镜像在前、
   * 官方殿后」拼好完整链（v8.2.1 前官方链首位+末位双占位，黑洞链
   * 吃满两个连接超时窗）。JS 侧不再 concat 追加 apkUrl（重复项原生
   * 侧 dedupe 也会去掉，但顺序语义以桥侧为准——镜像优先直达）。 */
  const mirrors = (d.apkMirrors && d.apkMirrors.length)
    ? d.apkMirrors.slice()
    : [d.apkUrl];
  dl = { channels: mirrors, idx: 0, fileName: d.apkFileName || "adshield.apk", digest: d.apkDigest || "", size: d.apkSize || 0, lastBytes: -1, lastMoveAt: Date.now() };
  beginChannel();
}

/* v2.1.54 合成器纪律：进度条进度写 transform:scaleX（不再改 width） */
function setProgress(el, pct) {
  if (el) el.style.transform = "scaleX(" + (Math.max(0, Math.min(100, pct)) / 100) + ")";
}
function startProgressPoll() {
  if (ubTimer) clearInterval(ubTimer);
  /* v2.1.2 轮询防死（「一直显示下载中/准备中」根治之一）：旧版 catch 一次
   * 桥调用异常即 clearInterval——原生侧其实已完成/已失败，UI 永滞最后文案
   * 且按钮永禁用。现在：瞬时异常跳过本拍继续轮询（连续 10 拍全失败才放弃
   * 并恢复按钮——桥真死了也有出口，绝不出现「永滞」）；新增 idle 兜底
   * （无任务在途时终止轮询并复位按钮）。 */
  let pollFails = 0;
  let connectSince = 0;
  ubTimer = setInterval(() => {
    let d = null;
    try { d = JSON.parse(AndroidApp.updateProgress()); } catch (e) { d = null; }
    if (!d) {
      pollFails++;
      if (pollFails >= 10) {
        clearInterval(ubTimer); ubTimer = null;
        updDlActive = false;
        const btn = $("#page-dl-btn"), txt = $("#page-progress-text");
        if (btn && btn.dataset.phase !== "install") { btn.textContent = "重新下载"; btn.disabled = false; btn.dataset.phase = "download"; }
        if (txt) { txt.style.whiteSpace = "pre-line"; txt.textContent = "下载状态暂时读取不到——点「重新下载」可继续（断点已保留）"; }
      }
      return;
    }
    pollFails = 0;
    const bar = $("#page-bar"), txt = $("#page-progress-text");
    const btn = $("#page-dl-btn");
    /* v2.1.2：下载/连接/校验期间按钮一律「取消下载」（逃生通道——任何卡顿
     * 场景一键退出，断点保留；原生侧连接看门狗 30s 无响应自动失败兜底）。 */
    const armCancel = () => {
      if (btn && btn.dataset.phase !== "cancel") { btn.textContent = "取消下载"; btn.disabled = false; btn.dataset.phase = "cancel"; }
    };
    /* v8.1.1：富进度——百分比/大小/速度/当前源/续传/换源/校验中
     * v2.1.2：connecting 态带源位置/标识/已等待秒数（原生每源尝试前发
     * connecting 事件——连接期从黑盒变为「第 i/N 源 · 域名 · 秒数」）。 */
    if (d.state === "connecting") {
      if (!connectSince) connectSince = Date.now();
      setProgress(bar, 0);
      setVerState("downloading", d.switching ? "自动重试中" : "连接下载源");
      if (txt) {
        txt.style.whiteSpace = "pre-line";
        if (d.switching) {
          txt.textContent = d.switching;
        } else {
          const idx = d.sourceCount > 1 ? "（" + (d.sourceIndex + 1) + "/" + d.sourceCount + "）" : "";
          const src = d.source ? " · " + d.source : "";
          const sec = Math.max(0, Math.round((Date.now() - connectSince) / 1000));
          txt.textContent = "正在连接下载源" + idx + src + " · " + sec + "s"
            + (sec >= 10 ? "\n连接较慢会自动换通道；30s 无响应自动停止（断点保留），也可点「取消下载」" : "");
        }
      }
      armCancel();
    } else if (d.state === "running") {
      connectSince = 0;
      setProgress(bar, d.percent);
      setVerState("downloading", "下载 " + d.percent + "%");
      let line = d.percent + "% · " + (d.bytes / 1048576).toFixed(1) + " / " + (d.total / 1048576).toFixed(1) + " MB";
      if (d.speed > 1024) line += " · " + (d.speed / 1048576).toFixed(2) + " MB/s";
      if (d.resuming) line += " · 断点续传";
      if (txt) {
        /* v8.2.1：换道期间优先显示换道原因（此窗口内速度/源信息已过时） */
        if (d.switching) {
          txt.style.whiteSpace = "pre-line";
          txt.textContent = d.switching;
          armCancel();
          return;
        }
        if (d.source) line += "\n当前源：" + d.source + (d.sourceCount > 1 ? "（" + (d.sourceIndex + 1) + "/" + d.sourceCount + "）" : "");
        txt.style.whiteSpace = "pre-line";
        txt.textContent = line;
      }
      armCancel();
    } else if (d.state === "verifying") {
      connectSince = 0;
      setProgress(bar, 100);
      setVerState("downloading", "校验安装包");
      /* v2.1.54：安装前四重校验（大小 / SHA-256 / 包名与版本 / 官方签名） */
      if (txt) txt.textContent = "正在校验安装包（大小 · SHA-256 · 包名与版本 · 官方签名）…";
      if (btn) { btn.textContent = "校验中…"; btn.disabled = true; }
    } else if (d.done || d.state === "done") {
      clearInterval(ubTimer); ubTimer = null;
      updDlActive = false; // v8.2.8：下载完成——弹窗闸解除
      updReleasePendingDl(); // v2.1.38：下载中排队的更新提醒补弹（比刚下版更新才弹）
      setProgress(bar, 100);
      setVerState("available", "已下载 · 待安装");
      if (txt) txt.textContent = "下载完成（已通过完整性与官方签名校验），点击安装即覆盖升级";
      if (btn) { btn.textContent = "立即安装"; btn.disabled = false; btn.dataset.phase = "install"; }
      /* v2.1.54：安装闸补校验（进程重启后遗留的已下载包无校验戳）——
       * 校验通过后自动续装，用户不必再点一次 */
      if (pendingInstallAfterVerify) {
        pendingInstallAfterVerify = false;
        installDownloadedApk();
      }
    } else if (d.state === "failed") {
      clearInterval(ubTimer); ubTimer = null;
      pendingInstallAfterVerify = false;
      updDlActive = false; // v8.2.8：下载失败——弹窗闸解除
      updReleasePendingDl(); // v2.1.38：下载中排队的更新提醒补弹（下载未成，更应提醒）
      const canceled = String(d.err || "").indexOf("取消") >= 0;
      setVerState(latestRelease && isNewerVersion(latestRelease) ? "available" : null, "新版本 v" + String((latestRelease && latestRelease.tag) || "").replace(/^v/, ""));
      if (txt) {
        txt.style.whiteSpace = "pre-line";
        /* v2.1.54：fatal = 完整性/身份/签名校验未通过（安装包已删除，断点作废）
         * ——不再提示「断点已保留」 */
        txt.textContent = canceled
          ? "已取消下载（断点已保留）——点「重新下载」从断点继续"
          : (d.fatal
            ? "安装包校验未通过：" + (d.err || "未知原因") + "\n不可信的安装包已删除——请点「重新下载」；反复出现请到 GitHub Releases 页手动下载"
            : "下载失败：" + (d.err || "未知原因") + "\n已保留断点，点「重新下载」从断点继续（不从头来）");
      }
      if (btn) { btn.textContent = "重新下载"; btn.disabled = false; btn.dataset.phase = "download"; }
    } else {
      /* v2.1.2 idle 兜底：原生侧无任务在途（异常复位/被外部清理）——终止
       * 轮询并复位按钮，绝不让「下载中」假态永挂。 */
      clearInterval(ubTimer); ubTimer = null;
      updDlActive = false;
      if (btn && btn.dataset.phase !== "install") { btn.textContent = "重新下载"; btn.disabled = false; btn.dataset.phase = "download"; }
    }
  }, 800);
}

/* v7.0.0：顶部更新横幅已整体移除（用户实锤：每次检查更新出现两个提示——
 * 只留手动「检查更新」路径，下载也只能从它发起）。ub-* 事件链随之删除。 */

$("#btn-check-update").addEventListener("click", async () => {
  const btn = $("#btn-check-update");
  const dlBtn = $("#page-dl-btn");
  const note = $("#page-dl-note");
  const notesBox = $("#page-notes");
  btn.disabled = true;
  dlBtn.style.display = "none";
  note.style.display = "none";
  if (notesBox) { notesBox.style.display = "none"; notesBox.innerHTML = ""; }
  btn.textContent = "检查中…";
  setVerState("checking", "检查中…");
  const d = await fetchLatest();
  btn.disabled = false;
  btn.textContent = "检查更新";
  if (!d.ok) {
    setVerState(null);
    /* v8.1.2：诚实失败（不再误导性建议加速器）——桥层已分类（DNS/超时/重置/
     * TLS/HTTP/解析失败），全部源失败时如实告知稍后重试，绝不伪装「已是最新」。 */
    note.className = "fb-result err"; note.style.display = "";
    note.textContent = "暂时无法获取最新版本，请稍后重试" + (d.error ? "（" + d.error + "）" : "");
    return;
  }
  if (!d.hasRelease) { note.className = "fb-result"; note.style.display = ""; note.textContent = "尚未发布版本"; setVerState(null); return; }
  latestRelease = d;
  const latest = String(d.tag || "").replace(/^v/, "");
  setVerState(isNewerVersion(d) ? "available" : "idle", isNewerVersion(d) ? "新版本 v" + latest : "已是最新");
  /* v8.1.2：与原生/浏览器链同口径——versionCode 比较（latestVersionCode >
   * currentVersionCode 即提示更新；versionName 仅显示用）。桥无 versionCode
   * 字段时回退版本名语义比较（兼容旧桥返回）。 */
  const isNewer = d.versionCode > 0 ? d.versionCode > +appCode() : cmpVer(latest, appVer()) > 0;
  /* v7.0.0：检查更新当场显示新版本 ≤5 条带序号功能描述（就地渲染——
   * 就在点按钮的地方；不只弹版本号） */
  if (isNewer) renderReleaseNotes(d);
  /* v8.1.5：版本记录自愈——清单就是本机版本（已是最新）时，以本版清单
   * 重绘版本记录（发布日期/标题/功能全部来自本版清单；内置记录意外过期
   * 也会在此自动纠正）。清单与本机版本不一致时不动本地记录（本地记录
   * 描述的是本机已装版本）。 */
  let healed = null;
  if (!isNewer && String(d.versionName || "") === appVer()) {
    healed = manifestRecord(d);
    if (healed.title || healed.date || healed.features.length) renderChangelog(healed);
  }
  if (d.apkUrl) {
    dlBtn.textContent = isNewer ? "下载 v" + latest : "重新下载 APK";
    dlBtn.dataset.phase = "download";
    dlBtn.disabled = false;
    dlBtn.style.display = "";
    /* v2.1.22：通知栏进度提示随下载按钮一同亮出（AutoUpdateProject 式
     * 版本通知提醒——下载时系统通知栏同步进度） */
    const tipEl = document.getElementById("page-dl-tip");
    if (tipEl) tipEl.style.display = "";
    note.className = "fb-result";
    note.style.display = "";
    note.textContent = isNewer
      ? "发现新版本 v" + latest + "（功能描述如上，下载后覆盖安装即升级）"
      : "已是最新版本 · " + ((healed && healed.title) || CURRENT_RELEASE.title);
  }
});

$("#page-dl-btn").addEventListener("click", () => {
  const btn = $("#page-dl-btn");
  /* v2.1.2 取消阶段：下载/连接/校验中点击 → 取消原生任务（断点保留）——
   * 「卡在下载中」的一键逃生通道；取消后按钮回到「重新下载」。 */
  if (btn.dataset.phase === "cancel") {
    if (!HAS_BRIDGE) { btn.dataset.phase = "download"; btn.textContent = "重新下载"; return; }
    try {
      const r = JSON.parse(AndroidApp.cancelUpdateDownload());
      if (r.ok) {
        toast("已取消下载（断点已保留）");
      } else {
        /* 没有在途任务（竞态：刚好自行结束）——下一拍轮询会给出 done/failed
         * 终态并复位按钮；这里先即时兜底一次。 */
        btn.textContent = "重新下载"; btn.disabled = false; btn.dataset.phase = "download";
      }
    } catch (e) { toast("取消失败，请稍候再试"); }
    return;
  }
  if (btn.dataset.phase === "install") {
    installDownloadedApk();
    return;
  }
  if (latestRelease) startPageDownload(latestRelease);
});

/* v2.1.54 安装闸：安装前原生侧核对校验戳——无戳（如进程重启后遗留的已下载包）
 * 时原生转异步补校验，这里轮询并在校验通过后自动续装。 */
var pendingInstallAfterVerify = false;
function installDownloadedApk() {
  if (!HAS_BRIDGE) return;
  try {
    const r = JSON.parse(AndroidApp.installUpdate());
    if (r.ok) return;
    if (r.reason === "verifying") {
      pendingInstallAfterVerify = true;
      const vbtn = $("#page-dl-btn");
      if (vbtn) { vbtn.textContent = "校验中…"; vbtn.disabled = true; }
      startProgressPoll();
      return;
    }
    /* v8.2.4：授权引导闭环（#1227「无法弹出安装」）——缺「安装未知应用」
     * 授权时直达授权页，回来再点安装即弹系统安装器；不再只报错让用户
     * 自己猜。授权页一步返回，安装包还在、按钮还在，零重来。 */
    if (r.reason === "needPerm") {
      toast(r.error || "缺少安装授权，去授权后回来再点安装");
      const note = $("#page-progress-text");
      if (note) { note.style.whiteSpace = "pre-line"; note.textContent = "需要「安装未知应用」授权（系统安全设计）\n点「去授权」→ 允许来自本应用 → 返回再点「立即安装」"; }
      try {
        const p = JSON.parse(AndroidApp.openInstallPerm());
        if (p.ok) { toast("已打开授权页：允许后返回，再点「立即安装」"); return; }
      } catch (e2) {}
      toast("请到 系统设置→应用→开屏卫士→安装未知应用 中允许");
      return;
    }
    toast(r.error || "拉起安装失败");
  } catch (e) { toast("拉起安装失败"); }
}

/* ══════════ 引擎画像（日志上传正文 · v4.2.0 更具体） ══════════ */
function fmtTs(t) {
  try {
    const d = new Date(t);
    const p = (n) => String(n).padStart(2, "0");
    return p(d.getHours()) + ":" + p(d.getMinutes()) + ":" + p(d.getSeconds());
  } catch (e) { return "--:--:--"; }
}

/* ═══ v4.5.0 包名缩写（修「android」歧义）═══
 * 末段是通用词（android/app/main/ui/...）时取两段——否则 me.ele.android
 * （饿了么）等应用在日志/战绩里全部显示为「android」，误导排查方向。 */
const GENERIC_TAILS = new Set(["android", "app", "main", "ui", "mobile", "phone", "client", "core", "sdk", "online", "lite"]);
function shortPkgName(pkg) {
  if (!pkg || !String(pkg).includes(".")) return String(pkg || "");
  const parts = String(pkg).split(".");
  const last = parts[parts.length - 1];
  if (GENERIC_TAILS.has(last) && parts.length >= 3) return parts[parts.length - 2] + "." + last;
  return last;
}

/* v8.0.7 能耗画像数值统一出口：桥返回的 microWh 优先（Kotlin 按
 * events*0.22 + scans*0.72 系数估算），缺字段时 JS 同式兜底；
 * 取两位小数防浮点尾数。 */
function energyMicroWh(en) {
  const v = (en && en.microWh != null)
    ? Number(en.microWh)
    : ((en && en.events) || 0) * 0.22 + ((en && en.scans) || 0) * 0.72;
  return Math.round((isFinite(v) ? v : 0) * 100) / 100;
}

function engineProfile() {
  const st = getRealState();
  const s = st.stats || {};
  const appCount = s.byApp ? Object.keys(s.byApp).length : 0;
  const lines = [];
  lines.push("- 版本：v" + appVer() + " · 环境：" + (HAS_BRIDGE ? "Android APK" : "浏览器预览") + " · 手动上传");
  lines.push("- 真实引擎（GKD 内核）：秒跳 " + (s.auto || 0) + " · 弹窗关闭 " + (s.popup || 0) + " · 信息流关闭 " + (s.feed || 0)
    + " · 返回键 " + (s.back || 0) + " · 反馈面板收起 " + (s.feedback || 0) + " · 拦截应用 " + appCount + " 个");
  // Top5 应用战绩（秒跳/弹窗/手动）——v4.5.0：shortPkgName 修「android」歧义
  try {
    const byApp = s.byApp || {};
    const top = Object.keys(byApp).map(k => {
      const a = byApp[k] || {};
      return { k, score: (a.auto || 0) + (a.popup || 0) + (a.manual || 0), a };
    }).filter(x => x.score > 0).sort((x, y) => y.score - x.score).slice(0, 5);
    if (top.length) {
      lines.push("- 应用战绩 Top5：" + top.map(x => {
        return shortPkgName(x.k) + "(" + (x.a.auto || 0) + "/" + (x.a.popup || 0) + "/" + (x.a.manual || 0) + ")";
      }).join(" · "));
    }
  } catch (e) {}
  // 订阅命中（内置 + 远程）
  let subLine = "- 订阅：";
  try {
    const sub = JSON.parse(AndroidApp.subState());
    subLine += "内置 " + (sub.builtinApps || 0) + " 款/" + (sub.builtinRules || 0) + " 条（命中 " + (sub.builtinHits || 0) + "）";
    if (sub.remoteOk) subLine += " · 远程「" + (sub.remoteName || "") + "」" + (sub.remoteApps || 0) + " 款/" + (sub.remoteRules || 0) + " 条（命中 " + (sub.remoteHits || 0) + "）";
  } catch (e) { subLine += "内置"; }
  lines.push(subLine);
  // 能耗画像（v8.0.7 真实数据：events/scans = 进程本次启动以来真实计数；
  // microWh = events*0.22 + scans*0.72 系数估算；新引擎无探针/省电档案/
  // 位置学习机制——probes 恒 null、旧字段不再返回，不展示也不伪造 0）
  try {
    const en = JSON.parse(AndroidApp.energyStats());
    if (en && en.ok) {
      if (en.running === false) {
        lines.push("- 能耗画像：暂无数据（引擎未运行）");
      } else if (!(en.events || 0) && !(en.scans || 0)) {
        lines.push("- 能耗画像：暂无数据（进程本次启动以来无事件）");
      } else {
        lines.push("- 能耗画像（进程本次启动以来）：事件 " + (en.events || 0)
          + " · 扫描 " + (en.scans || 0)
          + " · 手势能耗估算 " + energyMicroWh(en) + "µWh（系数估算，非实测）");
      }
    }
  } catch (e) {}
  // 引擎日志：最近 16 条（带时间戳）
  const log = (st.log || []).slice(-16).map(l => "  - [" + fmtTs(l.t || 0) + "] " + (l.msg || ""));
  lines.push("- 引擎日志（最近 16 条）：");
  lines.push(log.length ? log.join("\n") : "  - （暂无）");
  // v8.0.6 详细通道（最近 30 条：服务/动作/失败/订阅/配置）
  try {
    const drows = JSON.parse(AndroidApp.engineLogDetailJson(30)) || [];
    if (drows.length) {
      lines.push("- 详细引擎日志（最近 30 条）：");
      lines.push(drows.map(r => "  - [" + fmtTs(r.t || 0) + "]"
        + (r.level === 2 ? "[错误]" : r.level === 1 ? "[警告]" : "")
        + " " + (r.msg || "")
        + (r.d ? " {" + r.d + "}" : "")).join("\n"));
    }
  } catch (e) {}
  return lines.join("\n");
}

/* ══════════ 我的：日志（v8.0.6 双通道：最新=简洁触发记录 / 详细=引擎全链路）════════ */
let logView = "latest"; // latest | detail

/* v2.1.20（#2309）：最新页每条带规则身份（app/subs/gt/gk/g——原生
 * buildStateJson 随行下发），误报的那条可直接「禁用」——一步直达
 * subsGroupSetAsync(action:"off")，与 GKD 官方教程「触发记录里找到
 * 误触 → 关闭对应规则组」同款模式（搜索学习实证）。用户原话：
 * 「用的订阅 但是误报了 这个我们可以在误报的日志上禁用吗，我不知道
 * 那条报的」——不需要知道是哪条规则：看时间找到误触那条，点「禁用」
 * 即精准停用该规则组（订阅组与本地自定义组同链路；恢复入口在
 * 功能 → 规则 → 按应用搜索，开关/恢复默认均在）。 */
function renderLog() {
  const box = $("#real-log");
  if (!box) return;
  if (logView === "detail") { renderLogDetail(box); return; }
  const st = getRealState();
  /* v2.1.21（用户指令「日志的触发记录，排序方式改一下，把最新的放在上面」）：
   * 原生日志本就 ORDER BY id DESC（最新在前），旧 H5 的 .reverse() 反而把
   * 最旧翻到顶上——去掉 reverse 即最新在上。 */
  const log = (st.log || []).slice();
  if (!log.length) {
    box.innerHTML = '<div class="empty">暂无日志</div>';
    return;
  }
  box.innerHTML = log.map(l => {
    const hasId = l && l.app && l.gk != null && l.subs != null;
    const t = '<span class="log-t">' + esc(fmtTs(l.t || 0)) + "</span>";
    const m = '<span class="log-m">' + esc(l.msg || "") + "</span>";
    const off = hasId
      ? '<button type="button" class="log-off" data-subs="' + l.subs + '" data-app="' + esc(l.app) + '"'
        + ' data-gt="' + (l.gt || 2) + '" data-gk="' + l.gk + '" data-g="' + esc(l.g || "") + '"'
        + ' aria-label="禁用规则组（' + esc(l.g || "触发规则") + '）">禁用</button>'
      : "";
    return '<div class="log-row">' + t + m + off + "</div>";
  }).join("");
}

/* v2.1.20（#2309）：日志条目「禁用」——subsGroupSetAsync off 覆写。
 * 成功后按钮就地变「已停用」（幂等；同组其余条目同步置灰），
 * 恢复入口：功能 → 规则 → 按应用搜索（或恢复作者默认）。 */
function logDisableGroup(btn) {
  if (!btn || btn.disabled) return;
  const payload = {
    subsId: +btn.dataset.subs,
    appId: btn.dataset.app,
    groupKey: +btn.dataset.gk,
    groupType: +btn.dataset.gt || 2,
    action: "off",
  };
  if (!payload.subsId || !payload.appId || !payload.groupKey) return;
  btn.disabled = true;
  btn.textContent = "停用中…";
  netCall("subsGroupSetAsync", JSON.stringify(payload)).then(r => {
    if (r && r.ok) {
      const g = btn.dataset.g || "该规则组";
      toast("已停用「" + g + "」——恢复入口：功能 → 规则 → 按应用搜索");
      /* 同组其余条目同步置灰（视觉一致，避免连环点） */
      $$("#real-log .log-off").forEach(b => {
        if (b.dataset.subs === btn.dataset.subs && b.dataset.gk === btn.dataset.gk && b.dataset.app === btn.dataset.app) {
          b.disabled = true; b.textContent = "已停用";
        }
      });
      btn.textContent = "已停用";
    } else {
      btn.disabled = false;
      btn.textContent = "禁用";
      toast((r && r.error) || "操作失败，稍后重试");
    }
  }).catch(() => {
    btn.disabled = false;
    btn.textContent = "禁用";
    toast("网络异常，稍后重试");
  });
}
(function () {
  const box = document.getElementById("real-log");
  if (box) {
    box.addEventListener("click", (ev) => {
      const btn = ev.target.closest && ev.target.closest(".log-off");
      if (btn) logDisableGroup(btn);
    });
  }
})();

/* v8.0.6 详细通道：服务生命周期/动作执行与失败/订阅状态/配置变更（引擎全链路） */
function renderLogDetail(box) {
  if (!HAS_BRIDGE) { box.innerHTML = '<div class="empty">仅 APK 内可用</div>'; return; }
  let rows = [];
  try { rows = JSON.parse(AndroidApp.engineLogDetailJson(200)) || []; } catch (e) {}
  if (!rows.length) {
    box.innerHTML = '<div class="empty">暂无详细日志<br><span style="font-size:11.5px;color:#9aa8a0">引擎连接/断开、规则执行、失败原因都会记录在这里</span></div>';
    return;
  }
  box.innerHTML = rows.map(r => {
    const cls = r.level === 2 ? "logd-err" : (r.level === 1 ? "logd-warn" : "logd-row");
    return '<div class="' + cls + '"><span class="logd-t">' + esc(fmtTs(r.t || 0)) + "</span>"
      + '<span class="logd-m">' + esc(r.msg || "") + "</span></div>"
      + (r.d ? '<div class="logd-d2">' + esc(r.d) + "</div>" : "");
  }).join("");
}

/* v8.0.6 通道切换 chips */
(function () {
  const latest = document.getElementById("log-chip-latest");
  const detail = document.getElementById("log-chip-detail");
  if (!latest || !detail) return;
  latest.addEventListener("click", () => {
    if (logView === "latest") return;
    logView = "latest";
    latest.classList.add("active"); detail.classList.remove("active");
    renderLog();
  });
  detail.addEventListener("click", () => {
    if (logView === "detail") return;
    logView = "detail";
    detail.classList.add("active"); latest.classList.remove("active");
    renderLog();
  });
})();

/* v5.8.0：日志刷新按钮——重读服务内存快照（最新）/详细通道重新拉取 */
$("#btn-refresh-log").addEventListener("click", () => {
  renderLog();
  toast("日志已刷新");
});

/* ══════════ v5.5.0 日志上传强反馈 ══════════
 * 三重成功反馈（避免用户不确定是否提交成功）：
 *  ① 全屏弹窗确认（含 Issue 编号 + 「上传成功，感谢反馈」+ 查看链接）
 *  ② 顶部醒目横幅（绿色，滑入动画，8s 自动收起 / 手动关闭）
 *  ③ 系统通知（AndroidApp.postNotify，独立 upload 通道）
 * 上传全程阶段化 loading（收集 → 脱敏 → 提交）；失败给明确原因 + 一键重试。
 * 日志四类内容：应用版本 / 设备信息 / 拦截日志 / 异常堆栈，提交前
 * maskText 正则脱敏（Java 侧 Net.maskSensitive 再脱敏一次，双端双层）。 */

/* 脱敏（第一层，与 Net.maskSensitive 同规则）：手机号 / 身份证 / 邮箱 / IP */
function maskText(s) {
  return String(s == null ? "" : s)
    .replace(/(?<![0-9])(1[3-9]\d)\d{4}(\d{4})(?![0-9])/g, "$1****$2")
    .replace(/(?<![0-9A-Za-z])(\d{3})\d{12}(\d{3}[\dXx])(?![0-9A-Za-z])/g, "$1************$2")
    .replace(/[A-Za-z0-9._%+-]+@([A-Za-z0-9.-]+\.[A-Za-z]{2,})/g, "***@$1")
    .replace(/(?<![0-9])(\d{1,3}\.\d{1,3})\.\d{1,3}\.\d{1,3}(?![0-9])/g, "$1.*.*");
}

/* 上传阶段化 loading：按钮转圈 + 阶段文案 */
function setUploadPhase(btn, phase) {
  const SPIN = '<span style="display:inline-block;width:12px;height:12px;border:2px solid rgba(255,255,255,.35);border-top-color:#fff;border-radius:50%;margin-right:6px;vertical-align:-1px;animation:adspin .8s linear infinite"></span>';
  btn.innerHTML = SPIN + esc(phase);
  btn.disabled = true;
}
function resetUploadBtn(btn) {
  btn.innerHTML = "上传日志";
  btn.disabled = false;
}

/* v5.8.0：顶部成功横幅已移除（用户实锤：上传成功后顶部不要再出弹窗——
 * 只要一个确认弹窗就够用了，防呆单一反馈通道）。 */

/* 三重反馈之一：全屏弹窗确认 */
/* v5.8.0 唯一确认弹窗：一个 ✓、一行结果、一个「好的」——零跳转零其他反馈 */
function showUploadDoneModal(number) {
  closeModal();
  const wrap = document.createElement("div");
  wrap.id = "upload-done-modal";
  wrap.style.cssText = "position:fixed;inset:0;z-index:130;background:rgba(4,12,8,.6);"
    + "display:flex;align-items:center;justify-content:center;padding:24px;";
  wrap.innerHTML =
    '<div role="dialog" aria-modal="true" aria-label="上传成功" style="background:#fff;border-radius:16px;'
    + 'max-width:320px;width:100%;padding:22px 20px 16px;text-align:center;box-shadow:0 18px 50px rgba(0,0,0,.28)">'
    + '<div style="width:56px;height:56px;margin:0 auto 12px;border-radius:50%;background:#10B981;'
    + 'display:flex;align-items:center;justify-content:center;font-size:28px;color:#fff;font-weight:700">✓</div>'
    + '<div style="font-size:17px;font-weight:700;color:#0c2015">上传成功，感谢反馈</div>'
    + '<div style="font-size:13px;color:#5b6b60;margin:8px 0 14px">日志已提交 GitHub Issue #' + esc(number) + '</div>'
    + '<button data-act="close" style="width:100%;border:0;border-radius:10px;background:#10B981;'
    + 'color:#fff;font-size:14px;font-weight:600;padding:11px 0">好的</button></div>';
  document.body.appendChild(wrap);
  h5BackSync(); /* v2.1.16 侧滑返回：直挂弹窗（不经 dlgOpen）到场即推旗标 */
  wrap.addEventListener("click", (ev) => {
    const act = ev.target.getAttribute && ev.target.getAttribute("data-act");
    if (act === "close" || ev.target === wrap) closeModal();
  });
}
function closeModal() {
  const m = $("#upload-done-modal");
  if (m) m.remove();
}

/* v5.8.0：系统通知仅保留失败路径（成功已有唯一确认弹窗——单一反馈通道防呆；
 * 失败通知在用户离开 App 时仍可召回，是罕见场景兜底） */
/* v7.15.6 冗余清理：仅剩失败路径（成功通知已随单一反馈通道移除），
 * ok/number 形参随之移除（唯一调用点只走失败分支）。 */
function notifyUploadResult() {
  if (!HAS_BRIDGE) return;
  try {
    AndroidApp.postNotify(
      "日志上传失败",
      "本次上传未完成，可回到「我的 → 引擎日志」重试",
      false);
  } catch (e) {}
}

/* 失败原因 → 人话提示 */
function humanizeUploadError(err) {
  const e = String(err || "");
  if (e.includes("401")) return "内置令牌无效（401）——请到 GitHub 仓库 Issues 手动反馈";
  if (e.includes("403")) return "触发 GitHub 限流（403）——请稍后重试";
  if (e.includes("网络")) return "网络异常——请检查网络后重试";
  if (e.includes("令牌")) return e;
  return e || "上传失败（未知原因）";
}

/* 失败提示（含重试按钮） */
function showUploadFail(box, err) {
  box.className = "fb-result err";
  box.innerHTML = esc(humanizeUploadError(err))
    + ' <button id="btn-upload-retry" style="border:0;border-radius:999px;background:#fff;color:#b91c1c;'
    + 'font-size:12px;font-weight:700;padding:4px 12px;margin-left:6px">重试</button>';
  const rb = $("#btn-upload-retry");
  if (rb) rb.addEventListener("click", () => doUploadLog());
}

/* 上传主流程：收集（四类内容）→ 脱敏 → 提交 → 三重反馈 */
async function doUploadLog() {
  const box = $("#upload-log-result");
  const btn = $("#btn-upload-log");
  if (!HAS_BRIDGE) { box.className = "fb-result err"; box.textContent = "仅 APK 内可上传（浏览器预览请用 Web 端学习中心）"; return; }

  closeModal();
  box.className = "fb-result";
  box.textContent = "";

  /* v8.0.7「无内容」门：引擎 stats 全 0 + 简洁日志空 + 详细日志空 → 不发起
   * 网络上传（空报告零排查价值，不白耗流量与 Issue 配额）。任一读桥失败按
   * 「有内容」放行——交给下方收集/脱敏/提交的既有 try/catch 流程兜底。 */
  let noContent = true;
  try {
    const st = getRealState();
    const s = st.stats || {};
    const statsAllZero = ["auto", "popup", "feed", "back", "feedback", "manual"]
      .every(k => !(s[k] || 0)) && !(s.byApp && Object.keys(s.byApp).length);
    if (!statsAllZero || (st.log || []).length) noContent = false;
  } catch (e) { noContent = false; }
  if (noContent) {
    try {
      const drows = JSON.parse(AndroidApp.engineLogDetailJson(30)) || [];
      if (drows.length) noContent = false;
    } catch (e) { noContent = false; }
  }
  if (noContent) {
    toast("暂无可上传内容（引擎尚无任何记录，开启无障碍产生记录后再上传）");
    return;
  }

  setUploadPhase(btn, "收集日志…");

  // ① 设备信息 / 崩溃堆栈（标题与统一构建兜底仍需 JS 侧数据）
  let dev = {}, crash = "";
  try { dev = JSON.parse(AndroidApp.deviceInfo()); } catch (e) {}
  try { crash = AndroidApp.crashDump() || ""; } catch (e) { crash = ""; }

  /* v8.0.8：统一完整报告——与自动上传/Compose 手动上传同一构建器（Kotlin
   * FeedbackReport.build）同一口径：基本环境/最新触发记录/详细执行记录/异常
   * 与失败/统计摘要/日志说明 六节。JS 只负责标题与提交，body 单一事实来源。 */
  const title = "[引擎日志][v" + appVer() + "] " + (dev.brand || "") + " " + (dev.model || "设备") + "（手动上传）";
  let body = "";
  try {
    body = AndroidApp.buildLogReport("手动上传") || "";
  } catch (e) {
    body = "";
  }
  if (!body) {
    // 兜底：统一构建桥不可用时回退旧拼装（不因报告构建失败而无法上传）
    const bodyLines = [
      "## 设备",
      "- " + (dev.brand || "") + " " + (dev.model || "") + " · " + (dev.os || "") + " · SDK " + (dev.sdk || "?"),
      "- 应用版本：v" + appVer() + "（build " + appCode() + "） · 环境：Android APK · 手动上传",
      "",
      "## 状态",
      engineProfile(),
    ];
    if (crash) {
      bodyLines.push("", "## 上次崩溃堆栈（自动附带，已读后即删）", "```", crash.trim(), "```");
    } else {
      bodyLines.push("", "## 上次崩溃堆栈", "（无——本次开机周期内进程未崩溃）");
    }
    body = bodyLines.join("\n");
  }
  // ② 本地脱敏（第一层；Java Net.postIssue 提交前还会再脱敏一次）
  body = maskText(body);

  setUploadPhase(btn, "提交中…");
  /* v7.15.0：异步桥（后台线程直发 GitHub Issue——卡死根治 + 超时快失败） */
  let res = null;
  try { res = await netCall("netPostIssueAsync", title, body); } catch (e) { res = { ok: false, error: "上传异常" }; }
  if (!res || typeof res !== "object") { try { res = JSON.parse(res); } catch (e) { res = { ok: false, error: "上传异常" }; } }
  resetUploadBtn(btn);

  if (res && res.ok) {
    box.className = "fb-result ok";
    box.textContent = "已上传 Issue #" + res.number;
    showUploadDoneModal(res.number);               // 唯一反馈：一个确认弹窗（v5.8.0）
  } else {
    showUploadFail(box, res && res.error);          // 明确原因 + 重试按钮
    notifyUploadResult();                          // 失败通知保留（罕见场景兜底）
  }
}

$("#btn-upload-log").addEventListener("click", () => { void doUploadLog(); });

/* ══════════ v7.1.0 卫士使用报告 · v7.2.0 饼图常驻 · v2.1.13 磁贴网格重构 ══════════
 * （用户指令「重新构造显示——不用展开切过来直接看数据，用矩形做成
 *  一块一块的显示」：五段折叠明细退役，全部数据常驻直接可见。借鉴仪表板
 *  磁贴网格通行形态（GKD 概览页 GkRuleStats 数据分组同思想）：
 *  大数字 + 小标签的矩形磁贴两列网格，分组标题分区——进入页面即看全部
 *  数据，零展开零切换。数据源与桥调用原样保留（零 Kotlin 改动）：
 *  饼图（分布一眼）→ 拦截战绩六磁贴 → 订阅命中两磁贴+小字 →
 *  应用 Top5 排行条 → 能耗与设备两磁贴+一行 → 生成时间尾注。 */
/* v2.1.13 磁贴：大数字 + 小标签的矩形块（两列网格用 .rp-tiles 容器） */
function reportTile(num, lbl, wide) {
  return '<div class="rp-tile' + (wide ? ' rp-tile-wide' : '') + '"><div class="rp-tile-num">' + num + '</div>' +
    '<div class="rp-tile-lbl">' + esc(lbl) + '</div></div>';
}

/* v2.1.13 刷新语义：每次全量重渲染（数据全常驻，无折叠态可回退）；
 * 函数内零 toast（提示一律由调用方决定）。 */
function renderReport() {
  const box = $("#report-body");
  if (!box) return;
  let st = { stats: {} };
  let en = null;
  if (HAS_BRIDGE) {
    try { st = getRealState(); } catch (e) {}
    try { en = JSON.parse(AndroidApp.energyStats()); } catch (e) {}
  } else {
    // 浏览器演示数据（无桥环境——面板与真实 APK 内数据结构完全一致）
    st = { stats: { auto: 128, feed: 23, popup: 36, back: 9, feedback: 14, manual: 21, byApp: {
      "com.ss.android.ugc.aweme": { auto: 41, popup: 12 },
      "com.xingin.xhs": { auto: 27 },
      "tv.danmaku.bili": { auto: 19, popup: 8 },
      "com.tencent.qqmusic": { auto: 15 },
      "com.zhihu.android": { auto: 11 },
      "com.tencent.mm": { feed: 12 },
    } } };
    en = { ok: true, events: 312, scans: 41, microWh: 98.16, running: true };
  }
  const s = st.stats || {};
  const auto = s.auto || 0, popup = s.popup || 0, feed = s.feed || 0,
    back = s.back || 0, feedback = s.feedback || 0;
  const total = auto + feed + popup + back + feedback;
  const appCount = s.byApp ? Object.keys(s.byApp).length : 0;
  const enOk = en && en.ok && en.running !== false && ((en.events || 0) > 0 || (en.scans || 0) > 0);
  /* v2.1.15 六磁贴（用户指令「由 5 个矩形改为 6 个矩形，新增一个矩形，
   * 对称一点更好看」）：新增「信息流跳过」，六块等宽 2×3 对称网格——
   * 累计拦截/开屏秒跳/弹窗关闭/信息流跳过/拦截应用/能耗估算 */
  box.innerHTML = '<div class="rp-tiles rp-tiles-6">'
    + reportTile(total, "累计拦截（次）")
    + reportTile(auto, "开屏秒跳（次）")
    + reportTile(popup, "弹窗关闭（次）")
    + reportTile(feed, "信息流跳过（次）")
    + reportTile(appCount, "拦截应用（个）")
    + reportTile(enOk ? (energyMicroWh(en) / 1000).toFixed(2) : "--", "能耗估算（mWh）")
    + '</div>';
  box.style.display = "";
}

if ($("#btn-report")) {
  $("#btn-report").addEventListener("click", () => { renderReport(); toast("报告已刷新"); });
}

/* ══════════ 我的：链接 ══════════ */
function openUrl(u) {
  if (HAS_BRIDGE) { try { AndroidApp.openUrl(u); return; } catch (e) {} }
  window.open(u, "_blank");
}
$("#link-repo").addEventListener("click", () => openUrl("https://github.com/xiaobaiba999/Skip-Ad"));
/* v2.1.33 关于品牌彩蛋卡（吉祥物戳一戳/静息漂浮/版本徽标）已按用户指令
 * 移除（2026-12-12）——仓库链接回归轻量链接卡，绑定保留： */
(function () {
  var gitee = document.getElementById("link-gitee");
  if (gitee) gitee.addEventListener("click", () => openUrl("https://gitee.com/zhao-zhao-lu123/skid-ad"));
})();

/* 原生功能入口（数据驱动，v8.2.6）：
 * 列表来自 AndroidApp.webEntries()，这里只负责渲染与事件委托——新增原生功能
 * 不必再改本文件与 index.html（这两个是上游高频改动区，少改一处就少一处冲突）。 */
(function renderAppEntries() {
  const box = $("#app-entries");
  if (!box) return;
  if (!HAS_BRIDGE || typeof AndroidApp.webEntries !== "function") {
    box.remove();
    return;
  }
  let list = [];
  try { list = JSON.parse(AndroidApp.webEntries()) || []; } catch (e) { list = []; }
  if (!Array.isArray(list) || !list.length) { box.remove(); return; }
  box.innerHTML = list.map((e) =>
    '<button class="link-row" type="button" data-entry="' + esc(e.id) + '">' +
      "<span>" + esc(e.title) +
        '<span style="display:block;font-size:12px;font-weight:400;color:var(--sub);margin-top:3px">' +
          esc(e.desc || "") + "</span></span>" +
      '<span class="arrow">›</span></button>'
  ).join("");
  box.addEventListener("click", (ev) => {
    const btn = ev.target.closest("[data-entry]");
    if (!btn) return;
    try {
      const r = JSON.parse(AndroidApp.openWebEntry(btn.getAttribute("data-entry")));
      if (!r || r.ok === false) toast("打开失败，请重试");
    } catch (e) { toast("打开失败，请重试"); }
  });
})();

/* v8.2.1：反馈入口已升底栏一级 Tab（首页/帮助/版本/反馈/我的）——
 * 我的页「意见反馈」行与反馈页「‹ 返回我的」返回键均已移除（一级页
 * 无需返回键；v8.1.2 的「收敛为我的二级页」历史方案废除）。 */

/* ══════════ Toast ══════════ */
let toastTimer = null;
let toastRemoveTimer = null;
function toast(msg) {
  /* v2.1.54 原生 Toast 桥：操作反馈优先走系统 Toast（由 system_server 进程
   * 渲染，不占 WebView 的 JS 线程与渲染管线——列表重渲染/大段 HTML 拼接
   * 阻塞时提示照样即时弹出）；无桥环境（浏览器预览/旧桥）回退页内实现。 */
  if (HAS_BRIDGE && AndroidApp.showToast) {
    try { AndroidApp.showToast(String(msg == null ? "" : msg)); return; } catch (e) {}
  }
  /* v2.1.33 命名冲突根治（E2E 实锤）：元素 id 曾用 "toast"——与全局函数
   * toast 同名，部分 Chromium 内核的 window 命名元素绑定会顶替函数
   * （自身可写不可配置的自有属性被换值成 detached div → 此后所有
   * toast(...) 调用抛「toast is not a function」，凡在 change 链里调
   * toast 的开关/按钮全部「点了没反应」——「字体页按钮无反应」等偶发
   * 反馈的潜在根源）。元素 id 改 app-toast，冲突面从根上消除。 */
  let t = $("#app-toast");
  if (!t) {
    t = document.createElement("div");
    t.id = "app-toast";
    /* v2.1.33 交互丝滑：toast 进场加轻微上滑（transform 过渡与 opacity
     * 同帧，合成层动画零重排）；底部 96px 与底栏安全距离不变。 */
    t.style.cssText = "position:fixed;left:50%;bottom:96px;transform:translateX(-50%) translateY(8px);background:#0f5c45;color:#fff;padding:9px 20px;border-radius:999px;font-size:13.5px;z-index:99;opacity:0;transition:opacity .2s, transform .26s cubic-bezier(.3,1.25,.5,1);pointer-events:none;max-width:80vw;box-shadow:0 4px 14px rgba(6,60,42,.28);";
    document.body.appendChild(t);
  }
  /* v8.0.9：新一轮 toast 复用节点前撤销上轮待执行的移除（防复用中被移除） */
  if (toastRemoveTimer) { clearTimeout(toastRemoveTimer); toastRemoveTimer = null; }
  t.textContent = msg;
  t.style.opacity = "1";
  t.style.transform = "translateX(-50%) translateY(0)";
  if (toastTimer) clearTimeout(toastTimer);
  toastTimer = setTimeout(() => {
    t.style.opacity = "0";
    t.style.transform = "translateX(-50%) translateY(6px)";
    /* v8.0.9：淡出动画（.2s transition）结束后移除节点——防 toast 节点
     * 永久滞留 DOM 叠加（旧悬浮层残影源之一）；260ms > 200ms 动画 + 调度余量 */
    toastRemoveTimer = setTimeout(() => {
      t.remove();
      toastRemoveTimer = null;
    }, 260);
  }, 2200);
}

/* ══════════ v8.2.0 新版本顶部通知（进入卫士静默检查 + 顶部横幅）══════════
 * 需求（用户指令）：扫描 GitHub 项目，若有新版本，进入卫士时在顶部提示。
 * v2.1.2 定案（用户指令「把弹窗的所有按钮全取消，只保留知道了，并且点击
 * 知道了之后默认不再推送」）：
 *  · 零阻塞：走既有异步桥 netGetUpdateAsync（Kotlin 多源链后台执行）——
 *    检查期间页面全程可点，绝不复现 v7.x 启动检查卡死；
 *  · 零重复打扰：只在「确有新版本」时出现；与开屏提示弹窗互斥（横幅
 *    在场时本次进入不再弹开屏提示——v7.0.0 双提示教训不重演）；手动
 *    「检查更新」路径完全不变；
 *  · 唯一按钮「知道了」（v2.1.2）：点击 → 处置钉持久化（本安装内同版本
 *    默认不再推送）→ 收起 + 指路（「版本」页手动更新）；不再有查看详情/
 *    立即下载/关闭角标——横幅与下载流程彻底解耦（历史病灶：跳转版本页
 *    与下载互抢、反复弹出打断下载）；
 *  · 自动弹出四闸（v8.2.8，用户实锤「检测下载过程中又出现，打断下载」）：
 *    下载/检测中 × 版本页前台 × 会话处置钉 × 安装级处置钉——任何一闸
 *    命中即不自动弹；用户手动检查更新永远不受限。 */
let entryUpdateChecked = false;
let updBannerActive = false;
let updBannerVer = "";
let updBannerData = null;        // v8.3.0：在弹横幅的完整清单（码优先换新比较用）
let updBannerActedVer = "";      // v8.2.6：用户已处置版本钉（本会话——同版本迟到检查绝不重弹）
let updBannerActedCode = 0;      // v8.3.0：处置钉改记 versionCode（重启后字符串钉在 8.x↔2.x 线两侧必误判）
let updRetryCount = 0;
let updLastOkAt = 0; // v2.1.1：上次成功检查时刻（周期回前台再检查基准）
let updDlActive = false; // v8.2.8：下载/检测进行中——自动弹窗与开屏提示一律让路
let updPendingAfterTip = null; // v2.1.23：开屏优先——排队待弹的版本弹窗数据（开屏关闭后立即弹）
let updPendingDl = null; // v2.1.38：下载中锯开的版本提醒（下载终态后补弹）

/* v2.1.38：下载终态（完成/失败/取消）时释放下载中排队的版本提醒——
 * 仅当排队版本比刚刚下载的版本（latestRelease）严格更新时才弹（同版/
 * 旧版不弹——用户已在处理该版本，重弹属打扰）；释放后重过四闸。 */
function updReleasePendingDl() {
  var pend = updPendingDl;
  updPendingDl = null;
  if (!pend) return;
  try {
    if (updBannerActive) return;
    if (!updNewerManifest(pend.d, latestRelease)) return;
    if (updAutoAllowed(pend.d)) showUpdateBanner(pend.d, pend.latest);
  } catch (e) {}
}

/* v2.1.1：回前台周期再检查间隔（30 分钟）——WebView 长期驻后台的会话，
 * 后台期间发布的新版本此前永远发现不了（检查仅在装载时跑一次），用户
 * 回到卫士看不到横幅。节流 30 分钟防滥发；四闸/处置钉照常执法。 */
const UPD_RECHECK_MS = 30 * 60 * 1000;

/* v8.2.8：当前底栏页名（tabbtn.active 的 data-page） */
function activePage() {
  const b = $(".tabbtn.active");
  return b ? b.dataset.page : "home";
}

/* v8.2.8 自动弹出四闸闸门（仅约束「自动」弹出一一静默检查/缓存直弹；
 * 手动检查更新、版本页按钮不受任何限制）：
 * ① updBannerActive 在场 → 不重复弹；
 * ② updDlActive 下载/检测中 → 绝不打断（用户实锤场景）；
 * ③ 版本页前台 → 用户已在处理更新，横幅无事可做；
 * ④ 会话钉 updBannerActedVer / 安装钉 kv[updActedVer] —— 本会话或本
 *    安装生命周期内已对同版本动过手（查看详情/关闭）→ 不两扰；
 *    仅发现严格更新版本（cmpVer < 0）才重新提示。 */
function updAutoAllowed(d) {
  if (updBannerActive) return false;
  if (updDlActive) return false;
  if (activePage() === "version") return false;
  if (d) {
    /* v8.3.0：钉比较改码优先（版本号重启后字符串钉必误判——8.2.10 钉 vs
     * 2.1.0 新版 cmpVer 判「已处置」永不再弹 = 断更新链）；无码清单（古旧
     * 兼容）沿用字符串钉语义。 */
    const code = updCodeOf(d);
    if (code > 0) {
      if (updBannerActedCode >= code) return false;
      const pinnedCode = +store.get("updActedCode", 0) || 0;
      if (pinnedCode >= code) return false;
    } else {
      const latest = String(d.tag || "").replace(/^v/, "");
      if (latest && cmpVer(updBannerActedVer, latest) >= 0) return false;
      const pinned = String(store.get("updActedVer", "") || "");
      if (pinned && cmpVer(pinned, latest) >= 0) return false;
    }
  }
  return true;
}

/* v8.2.8：处置钉持久化（查看详情/关闭横幅时调用）——看门狗 reload、
 * 退出重进后同版本不再自动弹（手动检查更新不受影响）。
 * v8.3.0：改传完整清单 d——码优先双写（新键 updActedCode + 兼容旧键
 * updActedVer），读侧码优先（updAutoAllowed）。 */
/* v2.1.23 开屏优先协调（用户指令「版本更新提示与开屏提示冲突：开屏优先，
 * 开屏关闭后立即弹版本提醒」）：
 *  · splashTipOccupying：开屏提示在场（#splash-tip-modal）或即将弹出
 *   （启动 800ms 定时器在途——tipDue 仍真且无让路闸）——与开屏触发条件
 *   完全同口径（唯一差异：updBannerActive 不参与——排队机制本身保证
 *   版本弹窗永不再压开屏）；
 *  · updShowOrDefer：版本弹窗统一入口——开屏在场/待弹时排队（新版本
 *   覆盖旧排队，与「静默换新」语义一致），否则照常弹出；
 *  · 排队数据在 closeSplashTip 收尾时立即弹（重过四闸）——绝不丢弃。 */
function splashTipOccupying() {
  if ($("#splash-tip-modal")) return true;
  /* v2.1.38（用户实锤「版本更新有时候不提示」搐浅根因）：「即将弹出」态
   * 只在本会话尚未弹出过开屏提示时才算占用。旧实现 tipDue() 在「知道了」
   * 关闭后仍为真（它只钉 tipPinVer 不钉 tipDismissUntil），弹窗排队等到
   * 1.6s 兜底时开屏已不在场但 tipDue 仍真 → splashTipOccupying() 恒真 →
   * 兜底直接 return 且不再排程——本会话版本弹窗永久搐浅（缓存要到下一
   * 次会话才补弹）。splashTipShown 会话旗标：showSplashTip 实弹过一次后
   * 「即将弹出」态不再视为占用，兜底定时器可正常放行排队的版本弹窗。 */
  if (splashTipShown) return false;
  return tipDue() && !updDlActive && activePage() !== "version";
}
/* 本会话开屏提示是否已实际弹出过（会话级——reload/重进重置） */
let splashTipShown = false;
/* v2.1.30 排队保底释放（用户实锤「版本通知经常性的不弹出提醒」结构性
 * 补丁）：旧 updShowOrDefer 只在 closeSplashTip 收尾时释放排队弹窗——
 * 并把任何「开屏将弹而未弹」的窗口（tipDue 真、800ms 定时器在途）也
 * 视为占用。若开屏提示最终被让路闸拦下（下载中/版本页前台）或因
 * reload/退出根本没弹，排队弹窗就悬死在内存里，本会话永不弹。
 * 现排队即挂 1.6s 保底定时器：到点开屏弹窗仍不在场（未弹/被拦）且
 * 不再占用 → 重过四闸立即弹出；开屏在场/仍将弹 → 继续等 closeSplashTip
 * （开屏优先语义不变）。 */
function updShowOrDefer(d, latest) {
  if (splashTipOccupying()) {
    updPendingAfterTip = { d: d, latest: latest };
    /* v2.1.38（用户实锤「版本更新有时候不提示」）：兜底定时器
     * 自重排（最多 3 轮，每轮 1.6s）——旧实现命中占用态即
     * return 且不再排程，若 closeSplashTip 释放链任一环未走到（例如
     * 开屏被让路闸拦下来）排队弹窗永久搐浅；释放路径统一改走
     * updNotifyFound（版本页前台就地渲染/下载中排队，绝不静默丢弃）。 */
    var deferTries = 0;
    var deferTick = function () {
      try {
        if (!updPendingAfterTip) return;
        if (document.getElementById("splash-tip-modal")) return; // 开屏在场：等它关
        if (splashTipOccupying()) { // 开屏仍将弹：继续等（自重排上限）
          if (++deferTries < 3) setTimeout(deferTick, 1600);
          return;
        }
        var p = updPendingAfterTip;
        updPendingAfterTip = null;
        updNotifyFound(p.d, p.latest);
      } catch (e) {}
    };
    setTimeout(deferTick, 1600);
    return;
  }
  showUpdateBanner(d, latest);
}

/* v2.1.38（用户实锤「版本更新有时候不提示」根治）：版本提醒统一入口——
 * 四闸允许时正常弹窗；闸命中时按闸分流，绝不静默丢弃（旧实现丢弃后本会话
 * 零提醒）：
 * · 版本页前台 → 就地渲染清单 + 下载按钮（页面自身承载通知，用户在版本页
 *   看得见“发现新版本”；离开版本页不再叠加弹窗）；
 * · 下载/检测中 → 排队 updPendingDl，下载终态（完成/失败）后若排队版本
 *   比刚下载的版本更新则补弹（同版/旧版不弹——用户已在处理该版本）；
 * · 处置钉（本会话/本安装已处置同版本）→ 按既有设计静默（用户已明确动过手）。 */
/* v2.1.54 版本行四态状态机：idle（检查更新）/ checking（检查中…）/
 * available（检测到新版本）/ downloading（正在下载 x%）——自动检查不弹窗
 * 的时刻，用户在版本行也能看到检查与下载的存在。kind 为空 = 回到 idle
 * 并隐藏徽标。 */
function setVerState(kind, text) {
  const el = $("#ver-state");
  if (!el) return;
  if (!kind) { el.hidden = true; el.textContent = ""; el.removeAttribute("data-kind"); return; }
  el.hidden = false;
  el.setAttribute("data-kind", kind);
  el.textContent = text || "";
}

function updNotifyFound(d, latest) {
  if (updBannerActive) return;
  if (updAutoAllowed(d)) { updShowOrDefer(d, latest); return; }
  if (activePage() === "version") { renderUpdateInVersionPage(d, latest); return; }
  if (updDlActive) { updPendingDl = { d: d, latest: latest }; return; }
}

/* v2.1.38：版本页就地渲染发现的新版本（与弹窗「立即更新」按钮同款渲染——
 * 清单 + 下载按钮 + 提示行；零新状态机，复用版本页既有下载链路）。 */
function renderUpdateInVersionPage(d, latest) {
  try {
    latestRelease = d;
    setVerState("available", "新版本 v" + latest);
    renderReleaseNotes(d);
    var dlBtn = $("#page-dl-btn");
    if (dlBtn) {
      dlBtn.textContent = "下载 v" + latest;
      dlBtn.dataset.phase = "download";
      dlBtn.disabled = false;
      dlBtn.style.display = "";
    }
    var note = $("#page-dl-note");
    if (note) {
      note.className = "fb-result";
      note.style.display = "";
      note.textContent = "发现新版本 v" + latest + "（功能描述如上，下载后覆盖安装即升级）";
    }
    var tip = $("#page-dl-tip");
    if (tip) tip.style.display = "";
  } catch (e) {}
}

function updPinActed(d) {
  const latest = String((d && d.tag) || "").replace(/^v/, "");
  const code = updCodeOf(d);
  updBannerActedVer = latest;
  updBannerActedCode = code;
  try {
    if (latest) store.set("updActedVer", latest);
    store.set("updActedCode", code > 0 ? String(code) : "");
  } catch (e) {}
}

/* v8.2.4 缓存优先秒弹（用户实锤「进 app 不弹或得好大一会才弹」）：
 * 旧版唯一路径 = 静默检查（1.4s 延迟 + 16 通道串行探测）→ 弱网下横幅
 * 迟到几十秒甚至全链失败永不出现；且失败后本会话不再重试。
 * 现在双层结构：
 *  · 零层（0ms）：上次会话发现的更新（桥侧已过 validated 闸的数据）本地
 *    直读立即弹——零网络零等待，进 app 横幅即刻在场；
 *  · 一层（600ms，后台）：网络检查照常跑——发现更新时刷新缓存；发现
 *    更新比在弹横幅更新时静默换新；结论「暂无更新」时清缓存（已装好）。
 *  · 失败重试：检查失败（网络抖动/解锁瞬间网络未就绪）不再永久放弃——
 *    回前台最多再试 3 次，一次成功即弹。 */
function updCacheRead() {
  try {
    const raw = store.get("updFound", "");
    if (!raw) return null;
    const d = (typeof raw === "string") ? JSON.parse(raw) : raw;
    const latest = String(d.tag || "").replace(/^v/, "");
    /* v8.3.0：码优先判新（字符串比较在重启线两侧误判「缓存更新」/
     * 「缓存过期」——2.1.0 装好后残留 8.x 缓存会被判「有更新」弹降级横幅） */
    if (!latest || !updNewerThanApp(d)) return null;
    return { d: d, latest: latest };
  } catch (e) { return null; }
}

function updCacheWrite(d) {
  try { store.set("updFound", d); } catch (e) {}
}

function updCacheClear() {
  try { store.set("updFound", ""); } catch (e) {}
}

/* 进入卫士首次静默检查（v8.2.4：1.4s→600ms——首帧由 refreshHome 同步
 * 渲染 + __appBootOk 即时亮哨兵保护，600ms 已让出首帧；缓存直弹由
 * init 零层路径承担，本检查只负责刷新/纠偏）。 */
async function silentUpdateCheck() {
  if (entryUpdateChecked || !HAS_BRIDGE) return;
  try {
    const d = await netCall("netGetUpdateAsync");
    if (!d || !d.ok || !d.hasRelease) { updRetryKick(); return; }
    entryUpdateChecked = true;
    updLastOkAt = Date.now(); // v2.1.1：周期回前台再检查基准
    const latest = String(d.tag || "").replace(/^v/, "");
    /* v8.3.0：码优先判新（cmpVer 在 8.x↔2.x 重启线两侧必误判） */
    if (!latest || !updNewerThanApp(d)) {
      updCacheClear(); // 结论「暂无更新」：上次发现已被安装，缓存退役
      return;
    }
    updCacheWrite(d);
    /* 在弹通知（v2.1.22 起为弹窗）已是同版本 → 不动（避免重动画打扰）；
     * 发现更新比它新的版本（缓存陈旧）→ 静默换新（v8.2.6 改严格更新才换
     * ——CDN 陈旧回低版本不再把在弹通知换旧；v8.3.0 改码优先
     * updNewerManifest）。
     * v8.2.6 acted 版本钉（用户实锤「点击下载和查看弹窗都还在」竞态根治）：
     * 通知不在场时，若用户本会话已对同版本动过手（立即更新/以后再说任一）
     * → 迟到的检查结果绝不重弹同版本（弱网下检查在途时用户已点击收起，
     * 返回即重弹 = 「弹窗还在」根因）；仅发现比 acted 更新的版本才重新
     * 提示。缓存照写（下会话零层秒弹用，§九.1 不变）。 */
    if (updBannerActive && updNewerManifest(d, updBannerData)) {
      dismissUpdateBanner(true);
      setTimeout(() => showUpdateBanner(d, latest), 500);
    } else {
      /* v2.1.38：统一走 updNotifyFound——四闸命中（版本页前台/下载中）
       * 按闸分流就地渲染/排队，绝不静默丢弃（用户实锤「版本更新有时候
       * 不提示」的主根因：旧实现 updAutoAllowed 为假时直接丢弃，本会话零提醒）。 */
      updNotifyFound(d, latest);
    }
  } catch (e) { updRetryKick(); }
}

/* 检查失败重试：双通道（v2.1.30 加固——用户实锤「版本通知经常性的不
 * 弹出提醒」的另一半根因：冷启动网络未就绪/弱网检查失败后，旧版只能
 * 等回前台才重试，用户常驻前台则本会话永久错过）。
 * ① 会话内退避重试：失败后 12s / 30s 再试（共两轮，不占前台重试配额）
 *   ——冷启动网络就绪窗口内自愈；
 * ② 回前台重试（原有）：≤5 次（旧 3 次），解锁瞬间网络未就绪等瞬态
 *   故障不再永久错过。 */
function updRetryKick() {
  if (entryUpdateChecked) return;
  if (updRetryCount >= 5) return;
  updRetryCount++;
  entryUpdateChecked = false; // 允许下次 silentUpdateCheck 再跑
  if (updRetryCount <= 2) {
    setTimeout(function () {
      try { if (!entryUpdateChecked) silentUpdateCheck(); } catch (e) {}
    }, updRetryCount === 1 ? 12000 : 30000);
  }
}

/* v2.1.2 横幅单按钮重设计（历史归档——v2.1.22 横幅形态整体退役为居中
 * 弹窗，见下方 v2.1.22 块；处置钉/四闸/缓存直弹控制流全部沿用）：
 *  · 处置钉语义（updPinActed——本安装生命周期内同版本不再自动弹出）
 *    在弹窗两按钮（立即更新/以后再说）上原样继承；
 *  · 入场动画轻量化原则（opacity/transform 合成器动画、零高度测量）
 *    由 .dlg-card 弹入动画体系继续承担。 */
/* v2.1.22 版本通知弹窗（用户指令「根据
 * https://github.com/MZCretin/AutoUpdateProject 实现我们开屏卫士的
 * 版本通知提醒」）——横幅形态退役，居中弹窗登场：
 *  · 结构：版本徽标 + 安装包大小 + 更新内容 ≤5 条（AutoUpdateProject
 *    同款带序号清单）+ [立即更新] [以后再说] 双按钮；
 *  · 立即更新（本指令即用户明令——§十七「新增直达下载类按钮前必须有
 *    用户明令」就此解锁）：处置钉 → 关弹窗 → 切版本页 → 就地渲染清单
 *    → 直接触发下载（复用版本页既有下载状态机：进度/取消/断点续传/
 *    安装引导全链路零新代码路径）；下载期间系统通知栏同步显示进度
 *    （原生 UpdateDownloadNotifier），完成通知点击即安装；
 *  · 以后再说：处置钉（本安装内同版本不再自动弹——§十一/§十七语义
 *    不变）→ 收起 + 指路；
 *  · 弹窗无遮罩点击关闭（防误触消点——误关即钉住同版本，代价过高）；
 *  · 全部闸门（四闸/处置钉/缓存 0ms 直弹/迟到不重弹）语义不变——
 *    本函数只换呈现形态，控制流沿用 v8.2.4~v2.1.2 全部铁律。 */
function showUpdateBanner(d, latest) {
  if ($("#upd-dialog")) return;
  updBannerActive = true;
  updBannerVer = latest; // v8.2.4：在弹版本标记（后台检查发现更新版本时静默换新）
  updBannerData = d;    // v8.3.0：完整清单留存（码优先换新比较用）
  const heads = notesToHeadlines(d, 5);
  const mask = document.createElement("div");
  mask.id = "upd-dialog";
  mask.className = "dlg-mask";
  mask.setAttribute("role", "dialog");
  mask.setAttribute("aria-label", "发现新版本 v" + latest);
  mask.innerHTML =
    '<div class="dlg-card upd-dlg-card">'
    + '<div class="dlg-head"><div class="ud-hero">'
    + '<div class="ud-badge">' + mascotImg(40, "on", true) + '</div>'
    + '<div class="ud-title">发现新版本 <span class="ud-ver">v' + esc(latest) + '</span>'
    + (d.apkMB ? '<span class="ud-size">' + esc(String(d.apkMB)) + ' MB</span>' : '')
    + '</div></div></div>'
    + '<div class="dlg-body">'
    + (heads.length
      ? '<div class="ud-notes"><div class="ud-notes-title">更新内容</div>'
        + heads.map((h, i) => '<div class="ud-note"><i>' + (i + 1) + '</i><span>' + esc(h) + '</span></div>').join("")
        + '</div>'
      : '<div class="ud-notes"><div class="ud-note"><span>优化与修复已就绪，覆盖安装即升级</span></div></div>')
    + '<div class="ud-tip">下载期间通知栏同步显示进度，完成后点通知即可安装</div>'
    + '</div>'
    + '<div class="dlg-foot">'
    + '<button class="btn btn-ghost" id="ud-later">以后再说</button>'
    + '<button class="btn btn-primary" id="ud-go">立即更新</button>'
    + '</div></div>';
  document.body.appendChild(mask);
  /* 以后再说：钉住本版本（本安装不再自动弹）→ 收起 → 指路（v2.1.2 语义） */
  $("#ud-later").addEventListener("click", () => {
    updPinActed(d);
    dismissUpdateBanner(true);
    toast("本版本不再提示——可随时到「版本」页检查更新");
  });
  /* 立即更新：钉 → 收起 → 版本页就地渲染清单并直接开始下载（复用版本页
   * 既有下载链路——进度/取消/续传/安装引导全套沿用，零新状态机）。 */
  $("#ud-go").addEventListener("click", () => {
    updPinActed(d);
    dismissUpdateBanner(true);
    showTab("version");
    latestRelease = d;
    renderReleaseNotes(d);
    const dlBtn = $("#page-dl-btn");
    if (dlBtn) {
      dlBtn.textContent = "下载 v" + latest;
      dlBtn.dataset.phase = "download";
      dlBtn.disabled = false;
      dlBtn.style.display = "";
    }
    const note = $("#page-dl-note");
    if (note) {
      note.className = "fb-result";
      note.style.display = "";
      note.textContent = "发现新版本 v" + latest + "（功能描述如上，下载后覆盖安装即升级）";
    }
    const tip = $("#page-dl-tip");
    if (tip) tip.style.display = "";
    startPageDownload(d);
  });
}

function dismissUpdateBanner(keepQuiet) {
  const el = $("#upd-dialog");
  if (!el) { updBannerActive = false; return; }
  updBannerActive = false;
  /* 弹窗淡出（.dlg-card 继承既有动画体系；150ms 后移除） */
  el.style.opacity = "0";
  el.style.transition = "opacity .15s ease";
  setTimeout(() => {
    el.remove();
    if (!keepQuiet) toast("稍后可在「版本」页手动检查更新");
  }, 150);
}

/* ═══ v8.2.7 [新版本通知] Issue 通道永久移除 ═══
 * v8.2.0 引入「发现新版本→建 Issue 邮件提醒维护者」：每台设备×每个版本各建一条，
 * v8.2.4~8.2.6 三连发期间 12h 实测 100 条垃圾 Issue（占当期 Issue 总量 35%）。
 * 维护者发布版本时本来就知道有新版本——该通道纯噪声，永久删除。
 * 铁律（CLAUDE.md §十二）：任何「通知类」信息绝不通过建 Issue 发达——
 * Issue 只承载日志与反馈两类记录；通知走 App 内 UI/通知栏。 */

/* ══════════════════════════════════════════════════════════════════
 * v8.1.1 意见反馈页（底栏第 5 页 + 开屏卫士提示旁小按钮共用）
 * 两处入口共用同一后端仓库（AndroidApp.submitFeedbackAsync →
 * UserFeedback → FeedbackUploader），草稿存 localStorage：
 * 提交失败草稿保留，下次进入自动恢复；诊断日志仅勾选才附带。
 * ══════════════════════════════════════════════════════════════════ */
/* v2.1.26 双 Tab 反馈页（用户指令「模拟这个功能页面，有两个选项页：1 遇到
 * 问题，2 使用建议，把添加图片或视频和手机号输入框去掉，其他全部保留实现」）
 * · 遇到问题：描述 + 问题类型（必选）+ 问题发生时间（必选）+ 相关应用 +
 *   上传问题日志开关（默认开）；
 * · 使用建议：描述 + 功能模块（必选）；
 * · 参考页的「添加图片或短视频」「手机号码/邮箱」按指令不实现；
 * · 提交链路不变（submitFeedbackAsync → UserFeedback → Issue），
 *   发生时间/功能模块并入描述正文（后端零改动）；
 * · 草稿 v2：双 Tab 各自内容独立保存恢复。 */
const FB_PROBLEM_TYPES = ["广告没跳过", "跳过太慢", "误触误跳", "更新下载问题", "界面问题", "其他"];
const FB_TIME_OPTS = ["刚刚", "1 小时内", "今天早些", "昨天", "更早"];
const FB_SUGGEST_MODULES = ["首页与守护", "订阅规则", "显示与字体", "提示与通知", "更新下载", "其他"];
const FB_TYPES = ["功能建议"].concat(FB_PROBLEM_TYPES); /* 后端兼容全集（旧草稿恢复用） */
/* v8.3.0：类型即提示——选中类型后就地给最对口引导（12h 反馈买证：误触类
 * #1542 用户在旧版只能等回复；咨询类 #1786 把「网页广告能拦吗」当反馈提）。
 * 提交前就能自助止损/自查，不等回复。 */
const FB_TYPE_HINTS = {
  "广告没跳过": "先确认该应用不在首页「应用白名单」里（白名单内卫士完全让路）；确认后提交，日志自动附带，我们转给规则源跟进",
  "跳过太慢": "写清大约几秒才跳（正常 1 秒内）；也可先到「版本」页检查更新（提速优化常随版本发布）",
  "误触误跳": "临时止损：①「我的 → 引擎日志 → 最新」找到误报那条点「禁用」直接停用该规则组（不需要知道是哪条规则）；②仍误触再把该应用加入首页「应用白名单」（规则修复后可移除）；仍请提交反馈帮我们定位规则",
  "更新下载问题": "写清失败提示原文（如「连接被重置」）；可到「版本」页重试——下载是多源并行竞速（全部通道同时探测，快源多干活，断点续传不重头），偶发失败直接重试即可，不需要手动挑通道",
  "界面问题": "写清哪个页面、点了什么、预期看到什么；截图描述比包名更有用",
  "功能建议": "建议越具体越好（在哪个页面、希望怎么用）；常见问题速答也在本页下方",
  "其他": "若是使用疑问，可先看本页下方「常见问题速答」；未解决再提交，我们会回复在 Issue 里",
};
const FB_DRAFT_KEY = "feedback_draft_v2";
/* v2.1.20：已提交反馈本地台账（反馈回复页本地合并源——刚提交的反馈
 * 在 GitHub 搜索索引延迟（≤1 分钟）内也能立即在回复页看到「已收到」）。
 * 仅存本机（store：APK 内走原生 KV，浏览器预览走 localStorage），上限 10 条。 */
const FB_SENT_LOG_KEY = "fb_sent_log_v1";
function fbSentLog() {
  try { return store.get(FB_SENT_LOG_KEY, []) || []; } catch (e) { return []; }
}
function fbRecordSent(number, title, type) {
  try {
    const list = fbSentLog().filter(x => x && x.n !== number);
    list.unshift({ n: number, t: title || "", ty: type || "", at: Date.now() });
    store.set(FB_SENT_LOG_KEY, list.slice(0, 10));
  } catch (e) {}
}
/* fbInited/fbSubmitting/fbAppListDone 已前置至文件头（v2.1.3 TDZ 根治） */

/* ═══ v2.1.26 双 Tab 底层 API（fbTab/fbSwitchTab/fbActiveChip/fbPickChip/
 * fbPickType——前会话中断补完：五个函数此前被引用而未定义）═══ */
function fbTab() {
  const t = document.querySelector(".fb-tab.active");
  return t ? (t.getAttribute("data-fb-tab") || "problem") : "problem";
}
function fbSwitchTab(tab) {
  const want = tab === "suggest" ? "suggest" : "problem";
  document.querySelectorAll(".fb-tab").forEach(b => {
    const on = b.getAttribute("data-fb-tab") === want;
    b.classList.toggle("active", on);
    b.setAttribute("aria-selected", on ? "true" : "false");
  });
  const pp = document.getElementById("fb-panel-problem");
  const ps = document.getElementById("fb-panel-suggest");
  if (pp) pp.hidden = want !== "problem";
  if (ps) ps.hidden = want !== "suggest";
  store.set("fbTabCur", want);
}
/* ═══ v2.1.27 反馈二级下钻（用户指令「问题反馈中的问题类型和问题发生
 * 时间以及功能模块可以增加个层级，然后可以进入后选择完成后再回此页面
 * 输入问题」）：chips 平铺退役 → 三行下钻入口（fb-dig：标签+当前值+›），
 * 点击进入通用选择页（#page-fb-picker）单选，选中后自动返回表单；
 * 数据层 fbPickState 三键（type/time/module）——fbActiveChip/fbPickChip
 * 旧 API 保留兼容（fbSaveDraft/submit/fbRestoreDraft 零改动）。 */
var fbPickState = { type: "", time: "", module: "" };
var FB_PICK_FIELDS = {
  type: { title: "选择问题类型", opts: "FB_PROBLEM_TYPES", dig: "fb-dig-type", val: "fb-val-type" },
  time: { title: "问题发生时间", opts: "FB_TIME_OPTS", dig: "fb-dig-time", val: "fb-val-time" },
  module: { title: "选择功能模块", opts: "FB_SUGGEST_MODULES", dig: "fb-dig-module", val: "fb-val-module" },
};
function fbPickOpts(field) {
  if (field === "type") return FB_PROBLEM_TYPES;
  if (field === "time") return FB_TIME_OPTS;
  return FB_SUGGEST_MODULES;
}
function fbDigRefresh() {
  var jobs = [["type", "fb-val-type", FB_PROBLEM_TYPES[0]], ["time", "fb-val-time", FB_TIME_OPTS[0]], ["module", "fb-val-module", FB_SUGGEST_MODULES[0]]];
  jobs.forEach(function (j) {
    var el = document.getElementById(j[1]);
    if (!el) return;
    var v = fbPickState[j[0]] || j[2];
    el.textContent = v;
    el.classList.remove("pending");
  });
}
function fbOpenPicker(field) {
  var cfg = FB_PICK_FIELDS[field];
  if (!cfg) return;
  var list = document.getElementById("fb-pick-list");
  var title = document.getElementById("fb-picker-title");
  if (title) title.textContent = cfg.title;
  var cur = fbPickState[field] || fbPickOpts(field)[0];
  if (list) {
    list.innerHTML = fbPickOpts(field).map(function (t) {
      return '<button type="button" class="fb-pick-item' + (t === cur ? " on" : "") + '" data-fb-opt="' + esc(t) + '">'
        + '<i class="fp-dot" aria-hidden="true"></i><span>' + esc(t) + "</span></button>";
    }).join("");
  }
  store.set("fbPickerField", field);
  navFeat("page-fb-picker");
}
function fbActiveChip(sel) {
  if (sel === "#fb-type-chips") return fbPickState.type;
  if (sel === "#fb-time-chips") return fbPickState.time;
  if (sel === "#fb-module-chips") return fbPickState.module;
  return "";
}
function fbPickChip(sel, text) {
  if (!text) return;
  if (sel === "#fb-type-chips") fbPickState.type = text;
  else if (sel === "#fb-time-chips") fbPickState.time = text;
  else if (sel === "#fb-module-chips") fbPickState.module = text;
  fbDigRefresh();
}
/* 类型即提示（v8.3.0 口径不变）：选中问题类型后就地亮最对口引导 */
function fbPickType(text) {
  const hint = document.getElementById("fb-type-hint");
  if (!hint) return;
  const h = FB_TYPE_HINTS[text];
  if (h) {
    hint.textContent = h;
    hint.style.display = "";
  } else {
    hint.style.display = "none";
  }
}
/* v2.1.27 选择页点击委托（静态 section——全局一次绑定）：选中 →
 * 写 fbPickState → 类型联动提示 → 存草稿 → 自动返回表单。 */
(function () {
  var list = document.getElementById("fb-pick-list");
  if (!list) return;
  list.addEventListener("click", function (ev) {
    var b = ev.target.closest ? ev.target.closest(".fb-pick-item") : null;
    if (!b) return;
    var v = b.getAttribute("data-fb-opt") || "";
    if (!v) return;
    var field = store.get("fbPickerField", "type");
    fbPickState[field] = v;
    fbDigRefresh();
    if (field === "type") fbPickType(v);
    fbSaveDraft();
    try { featBack(); } catch (e) { navFeat("page-feedback"); }
  });
})();

function fbDraft() {
  try { return store.get(FB_DRAFT_KEY, {}) || {}; } catch (e) { return {}; }
}

function fbSaveDraft() {
  /* v2.1.26 双 Tab 草稿：{tab, desc, descS, type, time, module, app}——
     任一内容即存；提交成功清空。 */
  const d = {
    tab: fbTab(),
    desc: $("#fb-desc").value,
    descS: $("#fb-desc-s") ? $("#fb-desc-s").value : "",
    type: fbActiveChip("#fb-type-chips") || FB_PROBLEM_TYPES[0],
    time: fbActiveChip("#fb-time-chips") || "",
    module: fbActiveChip("#fb-module-chips") || "",
    app: $("#fb-app").value.trim(),
  };
  if (d.desc || d.descS || d.app || d.time || d.module) store.set(FB_DRAFT_KEY, d);
  else store.set(FB_DRAFT_KEY, "");
}

function fbRestoreDraft() {
  const d = fbDraft();
  if (!d || !d.tab) return;
  if (d.desc) $("#fb-desc").value = d.desc;
  if (d.descS && $("#fb-desc-s")) $("#fb-desc-s").value = d.descS;
  if (d.app) $("#fb-app").value = d.app;
  fbSwitchTab(d.tab === "suggest" ? "suggest" : "problem");
  fbPickChip("#fb-type-chips", d.type || FB_PROBLEM_TYPES[0]);
  fbPickChip("#fb-time-chips", d.time || FB_TIME_OPTS[0]);
  fbPickChip("#fb-module-chips", d.module || FB_SUGGEST_MODULES[0]);
}

/* v8.3.0：应用选择器 datalist 填充——复用白名单已知应用全集（含系统
 * 应用，v8.3.0 起可见应用全量）。原生 <datalist> 自动补全：输入即搜、
 * 点选即填包名。12h 反馈 #1444 实锤「梦游社」误附百度网盘（自动预填了
 * 最近跳过应用）——现在用户可直接从已装列表选中目标应用纠正。 */
function fbFillAppList() {
  if (fbAppListDone || !HAS_BRIDGE) return;
  const dl = document.getElementById("fb-app-list");
  if (!dl) return;
  try {
    const d = JSON.parse(AndroidApp.whitelistJson());
    const known = (d && d.known) || [];
    if (!known.length) return; // 未就绪：下次进入反馈页再试（不置 done）
    fbAppListDone = true;
    /* option value = 包名（提交值），label = 应用名 + 包名（搜索命中范围更广） */
    dl.innerHTML = known.slice(0, 800).map(x =>
      '<option value="' + esc(x.pkg) + '" label="' + esc(x.label) + '">' + esc(x.label) + "</option>").join("");
  } catch (e) { /* 桥未就绪/解析失败——下次进入再试 */ }
}

function initFeedbackPage() {
  if (!fbInited) {
    fbInited = true;
    /* v2.1.27 三行下钻入口（fb-dig）：进入选择页 → 单选 → 返回表单；
     * 问题类型选中后就地亮最对口引导（v8.3.0 口径不变）。 */
    [["fb-dig-type", "type"], ["fb-dig-time", "time"], ["fb-dig-module", "module"]].forEach(([id, field]) => {
      const el = document.getElementById(id);
      if (el) el.addEventListener("click", () => fbOpenPicker(field));
    });
    /* 双 Tab 切换（草稿恢复可能先切 Tab——绑定先于恢复） */
    document.querySelectorAll(".fb-tab").forEach(b => {
      b.addEventListener("click", () => { fbSwitchTab(b.getAttribute("data-fb-tab")); fbSaveDraft(); });
    });
    /* 首帧：默认值亮牌 + 默认类型提示在场 */
    if (!fbPickState.type) fbPickState.type = FB_PROBLEM_TYPES[0];
    if (!fbPickState.time) fbPickState.time = FB_TIME_OPTS[0];
    if (!fbPickState.module) fbPickState.module = FB_SUGGEST_MODULES[0];
    fbDigRefresh();
    fbRestoreDraft();
    fbPickType(fbPickState.type);
    /* 输入即存草稿（双面板两描述 + 标题 + 应用） */
    ["#fb-title", "#fb-desc", "#fb-desc-s", "#fb-app"].forEach(sel => {
      const el = $(sel);
      if (el) el.addEventListener("input", fbSaveDraft);
    });
    fbRestoreDraft();
    /* v8.3.0：默认/草稿恢复类型的提示即时在场（不等用户再点一次） */
    fbPickType(fbActiveChip("#fb-type-chips") || FB_PROBLEM_TYPES[0]);
    $("#fb-submit").addEventListener("click", () => { void submitFeedback(); });
  }
  /* 每次进入：刷新环境上下文（最近跳过结果）+ 应用选择器选项（v8.3.0）
   * v2.1.3：将附带的版本/设备信息亮牌刷新（所见即所发） */
  fbFillAppList();
  renderFbEnv();
  void refreshFbContext();
}

async function refreshFbContext() {
  const box = $("#fb-context");
  if (!HAS_BRIDGE) { box.style.display = "none"; return; }
  try {
    const r = await netCall("feedbackContextAsync");
    if (r && r.ok && r.lastSkip) {
      box.textContent = "最近跳过：" + r.lastSkip;
      box.style.display = "";
    } else {
      box.style.display = "none";
    }
    /* v8.2.1：相关应用自动预填（最近跳过应用包名）——仅当用户
       没手填、草稿里也没有时才填，绝不覆盖已输入内容；
       「广告没跳过/跳过太慢」类反馈从此零手打包名。 */
    if (r && r.ok && r.lastSkipApp && !$("#fb-app").value.trim()) {
      $("#fb-app").value = r.lastSkipApp;
    }
  } catch (e) { box.style.display = "none"; }
}

async function submitFeedback() {
  if (fbSubmitting) return;
  /* v2.1.26 双 Tab 组装（后端零改动——type/title/description 字段不变）：
   * · 遇到问题：type=问题类型，发生时间并入描述正文；
   * · 使用建议：type=「功能建议」（后端 TYPES 兼容），模块并入描述。 */
  const tab = fbTab();
  let type, title, desc, app;
  if (tab === "suggest") {
    const module = fbActiveChip("#fb-module-chips") || FB_SUGGEST_MODULES[0];
    const descS = $("#fb-desc-s") ? $("#fb-desc-s").value.trim() : "";
    if (!descS) {
      const r0 = $("#fb-result");
      r0.style.display = "";
      r0.className = "fb-result err";
      r0.textContent = "写一句你的建议再提交（在哪个页面、希望怎么用）";
      return;
    }
    type = "功能建议";
    title = "";
    desc = "【模块】" + module + "\n" + descS;
    app = null;
  } else {
    type = fbActiveChip("#fb-type-chips") || "其他";
    const time = fbActiveChip("#fb-time-chips") || "";
    title = $("#fb-title").value.trim();
    desc = $("#fb-desc").value.trim();
    if (time) desc = (desc ? desc + "\n" : "") + "【发生时间】" + time;
    app = $("#fb-app").value.trim();
  }
  /* v8.2.1：标题可留空（原生侧自动生成「类型·应用」标题）——
     选个类型就能提交：应用自动预填、描述可选，最短两步。
     v8.2.10（用户指令）：诊断日志固定附带（includeLogs 恒 true，复选框
     退役）——原生侧默认值同步改 true，双保险不漏附。 */
  const result = $("#fb-result");
  result.style.display = "";
  if (!HAS_BRIDGE) {
    result.className = "fb-result err";
    result.textContent = "仅 APK 内可提交——可到 GitHub Issues 页留言";
    return;
  }
  fbSubmitting = true;
  const btn = $("#fb-submit");
  btn.disabled = true;
  btn.textContent = "提交中…";
  fbSaveDraft();
  try {
    const payload = JSON.stringify({ type: type, title: title, description: desc, appPackage: app || null, includeLogs: true });
    const r = await netCall("submitFeedbackAsync", payload);
    if (r && r.ok) {
      result.className = "fb-result ok";
      /* v8.2.10：成功文案升级——①明示日志已自动附带；②误触类反馈给即时
       * 止损引导（白名单立即不误点，规则修复后可移除）。 */
      let okMsg = "提交成功（Issue #" + r.number + "）——诊断日志已自动附带，感谢反馈；我们的回复会显示在「功能 → 反馈 → 反馈回复」";
      if (type === "误触误跳" && app) {
        okMsg += "；临时止损：把「" + shortPkgName(app) + "」加入首页「应用白名单」即不再误点（规则修复后可移除）";
      }
      result.textContent = okMsg;
      /* v2.1.20：已提交台账记一笔（反馈回复页本地合并——刚提交的反馈
       * 在 GitHub 搜索索引追平前即可在回复页看到「已收到」）。 */
      fbRecordSent(r.number, title || (type + (app ? " · " + shortPkgName(app) : "")), type);
      store.set(FB_DRAFT_KEY, "");
      if (tab === "suggest") {
        if ($("#fb-desc-s")) $("#fb-desc-s").value = "";
      } else {
        $("#fb-title").value = ""; $("#fb-desc").value = ""; $("#fb-app").value = "";
      }
      showUploadDoneModal(r.number);
    } else {
      result.className = "fb-result err";
      result.textContent = "提交失败：" + ((r && r.error) || "网络异常") + "。草稿已保留，稍后再试即可"
        + (r && r.fallbackUrl ? "；也可到 GitHub 页手动提交" : "");
    }
  } catch (e) {
    result.className = "fb-result err";
    result.textContent = "提交失败：网络异常。草稿已保留，稍后再试即可";
  }
  btn.disabled = false;
  btn.textContent = "提交反馈";
  fbSubmitting = false;
}

/* v8.1.2：开屏提示「反馈」直达深链已随开屏反馈入口一并移除——
 * 反馈页唯一入口收敛为应用内「我的 → 意见反馈」。 */

/* ══════════ v2.1.20 反馈回复页（用户指令：「对每个用户反馈的回复能不能
 * 让其在反馈模块中显示……让用户在卫士内就能看见我们对其的回复」）════════
 * 数据链：feedbackRepliesAsync（原生 network/FeedbackReplies：v2.1.21 起首选
 * Gitee/GitHub extras 分支按设备号分文件（replies/<device>.json——国内
 * 直连秒级，不受 GitHub 节点影响），GitHub Search 降为末级兜底）+ 本地
 * 已发台账合并（刚提交的即时可见）。
 * v2.1.21 三升级（用户指令「优化排版和显示速度，不要被国内外节点所影响」
 * 「用户没看过的回复，反馈模块会出现小红点」）：
 * · 显示速度：本地缓存（fbrCache）秒开渲染 + 后台刷新覆盖；
 * · 排版：官方回复徽标化 + 轻量 Markdown（粗体/链接/行内代码）+ 长回复
 *   六行折叠（点「展开」看全文）；
 * · 未读红点：回复时间戳 > 已读水位（fbrSeenAtMs）→ 功能页反馈行与
 *   反馈枢纽回复行亮红点；进回复页即消点。 */
var fbrBusy = false;
var fbrLastData = null;

function fbrTimeStr(at) {
  try {
    const d = new Date(at);
    if (isNaN(d.getTime())) return "";
    return (d.getMonth() + 1) + "-" + d.getDate() + " " + String(d.getHours()).padStart(2, "0") + ":" + String(d.getMinutes()).padStart(2, "0");
  } catch (e) { return ""; }
}

/* 轻量 Markdown（v2.1.21 排版优化）：先 HTML 转义再变换——注入面为零；
 * 仅支持官方回复实际使用的语法：**粗体** / `行内代码` / [文字](http 链接)
 * / 裸链接（属性内 URL 前引号非空白/尖括号——天然不重复加工）。 */
function fbrMdLite(text) {
  let s = esc(text);
  s = s.replace(/\*\*([^*\n]{1,120})\*\*/g, "<b>$1</b>");
  s = s.replace(/`([^`\n]{1,120})`/g, "<code>$1</code>");
  s = s.replace(/\[([^\]]{1,80})\]\((https?:\/\/[^\s)]{4,200})\)/g,
    '<a href="$2" target="_blank" rel="noopener">$1</a>');
  s = s.replace(/(^|[\s>])(https?:\/\/[^\s<]{4,200})/g,
    '$1<a href="$2" target="_blank" rel="noopener">$2</a>');
  return s;
}

function fbrReplyHtml(rp) {
  const raw = String(rp.body || "");
  const long = raw.length > 160;
  return '<div class="fbr-reply">'
    + '<div class="fbr-by"><span class="fbr-by-badge">官方回复</span>'
    + '<span class="fbr-at">' + esc(fbrTimeStr(rp.atMs || rp.at)) + "</span></div>"
    + '<div class="fbr-txt' + (long ? " fbr-clamp" : "") + '">' + fbrMdLite(raw) + "</div>"
    + (long ? '<button type="button" class="fbr-more">展开全文</button>' : "")
    + "</div>";
}

function fbrItemHtml(x) {
  const replies = (x.replies && x.replies.length) ? x.replies : [];
  const isLog = x.ty === "engine-log";
  const head =
    '<div class="fbr-head">'
    + '<span class="fbr-num">#' + esc(x.n) + "</span>"
    + '<span class="fbr-title">' + esc(x.t || "（无标题）") + "</span>"
    + '<span class="fbr-chip' + (isLog ? " fbr-chip-log" : "") + '">' + esc(isLog ? "日志" : (x.ty || "反馈")) + "</span>"
    + '<span class="fbr-time">' + esc(fbrTimeStr(x.atMs || x.at)) + "</span>"
    + "</div>";
  const body = replies.length ? replies.map(fbrReplyHtml).join("")
    : '<div class="fbr-state">已收到，暂无回复</div>';
  const link = x.url
    ? '<div class="fbr-link"><button type="button" data-fbr-url="' + esc(x.url) + '">查看 Issue 原文与完整讨论</button></div>'
    : "";
  return '<div class="fbr-item">' + head + body + link + "</div>";
}

function fbrRenderEmpty() {
  const body = $("#fbr-body");
  body.innerHTML =
    '<div class="empty">还没有反馈记录<br><span style="font-size:11.5px;color:#9aa8a0">提交一条反馈，我们会回复在这里</span>'
    + '<div class="fbr-empty-cta"><button type="button" class="btn btn-primary btn-sm" id="fbr-go-submit">去提交反馈</button></div>'
    + "</div>";
  const go = document.getElementById("fbr-go-submit");
  if (go) go.addEventListener("click", () => navFeat("page-feedback"));
}

function fbrRenderList(items) {
  const body = $("#fbr-body");
  if (!items.length) { fbrRenderEmpty(); return; }
  body.innerHTML = items.map(fbrItemHtml).join("");
  body.querySelectorAll("[data-fbr-url]").forEach(b => {
    b.addEventListener("click", () => openUrl(b.dataset.fbrUrl));
  });
  /* v2.1.21：长回复展开/收起（就地切换，不重渲染） */
  body.querySelectorAll(".fbr-more").forEach(b => {
    b.addEventListener("click", () => {
      const txt = b.parentElement.querySelector(".fbr-txt");
      if (!txt) return;
      CollapseGroup.toggleClamp(b, txt); // v2.1.54：统一折叠语义（含 aria-expanded）
    });
  });
}

/* 合并：服务端条目为准 + 本地台账补缺（服务端搜索索引延迟窗口内的刚提交
 * 反馈立即可见）；去重按 Issue 号，序 = 时间倒序。
 * 时间键归一：atMs（原生 epoch 毫秒）> 本地 at（Date.now）> ISO 字符串
 * Date.parse——三者统一成 atMs 再排序（旧版直接对 ISO 字符串做减法 = NaN）。 */
function fbrNormAt(x) {
  if (!x) return 0;
  if (x.atMs) return x.atMs;
  if (typeof x.at === "number") return x.at;
  const p = Date.parse(x.at);
  return isNaN(p) ? 0 : p;
}

function fbrMergeItems(serverItems, localLog) {
  const byN = new Map();
  (serverItems || []).forEach(x => {
    if (x && x.n) byN.set(+x.n, Object.assign({}, x, { atMs: fbrNormAt(x) }));
  });
  (localLog || []).forEach(x => {
    if (!x || !x.n || byN.has(+x.n)) return;
    byN.set(+x.n, {
      n: +x.n, t: x.t || "", ty: x.ty || "", at: x.at || 0, atMs: x.at || 0,
      url: "https://github.com/xiaobaiba999/Skip-Ad/issues/" + +x.n,
      replies: [], pending: true,
    });
  });
  return Array.from(byN.values()).sort((a, b) => (b.atMs || 0) - (a.atMs || 0)).slice(0, 8);
}

/* ── 未读红点（v2.1.21 用户指令「用户没看过的回复，反馈模块亮红点」）──
 * 水位语义：fbrSeenAtMs = 已看过的最新回复时间戳；任何回复 atMs 高于
 * 水位 → 功能页反馈行 + 反馈枢纽回复行亮红点；进回复页即抬水位消点。 */
function fbrMaxReplyAt(items) {
  let mx = 0;
  (items || []).forEach(x => {
    (x && x.replies || []).forEach(rp => {
      const a = fbrNormAt(rp);
      if (a > mx) mx = a;
    });
  });
  return mx;
}
/* ── 未读徽标（v2.1.21 红点 → v2.1.22 升格「未读 N」计数徽标，用户指令
 * 「把反馈通知的小红点改为未读，这个未读你自己设计一下达到通知的效果」）
 * ── 水位语义不变：fbrSeenAtMs = 已看过的最新回复时间戳。
 * N = 存在回复 atMs > 水位的反馈条数（未读回复的 Issue 数）；
 * 呈现两级通知动线：功能页反馈行 + 反馈枢纽回复行亮「未读 N」脉冲徽标，
 * 底栏功能 Tab 同步亮红点角标（不看进功能页也知道有回复在等）；进回复
 * 页抬水位即全部消点。 */
function fbrUnreadCount(items) {
  const seen = +store.get("fbrSeenAtMs", 0) || 0;
  let n = 0;
  (items || []).forEach(x => {
    if (!x) return;
    const hasNew = (x.replies || []).some(rp => fbrNormAt(rp) > seen);
    if (hasNew) n++;
  });
  return n;
}
function fbrDotApply(items) {
  const n = fbrUnreadCount(items);
  const show = n > 0;
  ["fbdot-feat", "fbdot-hub"].forEach(id => {
    const el = document.getElementById(id);
    if (el) {
      el.hidden = !show;
      el.textContent = show ? (n > 1 ? "未读 " + n : "未读") : "未读";
    }
  });
  const tab = document.getElementById("tabdot-features");
  if (tab) tab.hidden = !show;
}
function fbrMarkSeen(items) {
  const mx = fbrMaxReplyAt(items);
  const seen = +store.get("fbrSeenAtMs", 0) || 0;
  if (mx > seen) store.set("fbrSeenAtMs", mx);
  fbrDotApply(items);
}
/* 启动后台拉取（init 里 2.5s 后调用）：刷新缓存 + 计算红点；回复页开着
 * 就地重绘。native 侧 5 分钟 memo——进卫士不会高频打网。 */
function fbrBootCheck() {
  if (!HAS_BRIDGE || !AndroidApp.feedbackRepliesAsync) return;
  netCall("feedbackRepliesAsync", JSON.stringify({ force: false })).then(r => {
    if (r && r.ok) {
      fbrLastData = r;
      try { store.set("fbrCache", { at: Date.now(), device: r.device || "", items: r.items || [] }); } catch (e) {}
      fbrDotApply(r.items || []);
      const pg = document.getElementById("page-feedback-replies");
      if (pg && pg.classList.contains("active") && !fbrBusy) {
        fbrRenderList(fbrMergeItems(r.items || [], fbSentLog()));
      }
    }
  }).catch(() => {});
}

async function initFeedbackReplies(force) {
  const body = $("#fbr-body");
  const status = $("#fbr-status");
  if (!body) return;
  if (fbrBusy) return;
  fbrBusy = true;
  if (status) { status.style.display = "none"; }
  const rfr = $("#fbr-refresh");
  if (rfr) rfr.disabled = true;
  if (!HAS_BRIDGE || !AndroidApp.feedbackRepliesAsync) {
    /* 无桥/旧桥：只展示本地台账（浏览器预览兼容） */
    fbrRenderList(fbrMergeItems([], fbSentLog()));
    if (status) {
      status.className = "fb-result";
      status.textContent = "仅 APK 内可拉取回复——当前展示本机提交记录";
      status.style.display = "";
    }
    fbrBusy = false;
    if (rfr) rfr.disabled = false;
    return;
  }
  /* v2.1.21 秒开：本地缓存先行渲染（零网络等待），刷新结论到达后覆盖。
   * 缓存路径同样计已读（用户已经看到内容——红点即消）。 */
  let cached = null;
  try { cached = store.get("fbrCache", null); } catch (e) {}
  const cacheHit = !!(cached && cached.items && cached.items.length);
  if (cacheHit) {
    fbrRenderList(fbrMergeItems(cached.items, fbSentLog()));
    fbrMarkSeen(cached.items);
    const note = $("#fbr-device-note");
    if (note && cached.device) note.textContent = "你提交过的反馈及我们的答复（设备 " + cached.device + "）";
    if (status) {
      status.className = "fb-result";
      status.textContent = "已显示本机缓存——正在刷新最新回复…";
      status.style.display = "";
    }
  } else {
    body.innerHTML = '<div class="empty">正在拉取…</div>';
  }
  try {
    /* v2.1.31：netCall 为纯回调式 promise——原生侧异常不回调时永不 resolve，
     * fbrBusy 永久锁死（用户实锤「刷新按钮不能用」第二根因）。外层 20s
     * 超时兜底：到点按失败处理，按钮恢复可用，稍后可再点重试。 */
    const r = await Promise.race([
      netCall("feedbackRepliesAsync", JSON.stringify({ force: !!force })),
      new Promise(resolve => setTimeout(() => resolve({ ok: false, error: "拉取超时（20 秒）" }), 20000)),
    ]);
    if (r && r.ok) {
      fbrLastData = r;
      fbrRenderList(fbrMergeItems(r.items || [], fbSentLog()));
      fbrMarkSeen(r.items || []);
      try { store.set("fbrCache", { at: Date.now(), device: r.device || "", items: r.items || [] }); } catch (e) {}
      const note = $("#fbr-device-note");
      if (note && r.device) note.textContent = "你提交过的反馈及我们的答复（设备 " + r.device + "）";
      if (status && !force) status.style.display = "none";
    } else {
      /* 失败回落：缓存/本地台账 + 可读错误（不白屏） */
      if (!cacheHit) fbrRenderList(fbrMergeItems((fbrLastData && fbrLastData.items) || [], fbSentLog()));
      if (status) {
        status.className = "fb-result err";
        status.textContent = "拉取失败：" + ((r && r.error) || "网络异常") + "——稍后点「刷新」重试";
        status.style.display = "";
      }
    }
  } catch (e) {
    if (!cacheHit) fbrRenderList(fbrMergeItems((fbrLastData && fbrLastData.items) || [], fbSentLog()));
    if (status) {
      status.className = "fb-result err";
      status.textContent = "拉取失败：网络异常——稍后点「刷新」重试";
      status.style.display = "";
    }
  }
  fbrBusy = false;
  if (rfr) rfr.disabled = false;
}
(function () {
  const rfr = document.getElementById("fbr-refresh");
  if (rfr) rfr.addEventListener("click", () => { void initFeedbackReplies(true); });
})();

/* ══════════ v2.1.34 公开版 · 启动收敛两件套（总闸 normalize + 弹窗默认开）══════════ */
/* ① heroNormalizeOnce：首页总闸语义收敛（一次性/每启动至多一次）。
 * 历史（≤2.1.33 及手动测试版 96500）setMasterOn 只写 enableAutomator，
 * 引擎匹配管线只读 enableMatch——遗留态可能是「masterOn 关而 match 开」
 * （暂停了还照跳广告）或「match 关而 masterOn 开」（守护中却啥也不干）。
 * 公开版起两设置由首页按钮同写，本函数把 enableMatch := masterOn 拉齐，
 * 之后永远同拍。仅在错位时写（对齐态零写入零日志）。 */
var heroNormalizeDone = false;
function heroNormalizeOnce() {
  if (heroNormalizeDone || !HAS_BRIDGE) return;
  heroNormalizeDone = true;
  try {
    const masterOn = !!AndroidApp.isMasterOn();
    const st = getRealState();
    const matchOn = st ? st.popupShield !== false : true;
    if (matchOn !== masterOn) {
      AndroidApp.setMasterOn(masterOn); // 双写 + config_changed 日志
      setRealState((() => { const s = getRealState() || {}; s.popupShield = masterOn; return s; })());
      if (window.__srvStateCb) { try { window.__srvStateCb({ running: !!AndroidApp.isServiceRunning(), masterOn: masterOn }); } catch (e) {} }
    }
  } catch (e) {}
}

/* ② popupDefaultOnboard——v2.1.35 按用户指令移除（升级/新装不再替用户
 * 默认开弹窗类分类；想开弹窗防护去 规则 → 订阅规则分类 自行开启）。 */

/* ══════════ 启动 ══════════ */
(async function init() {
  // v8.2.0 启动顺序硬化：快桥渲染首屏 → 立即亮哨兵（看门狗解除）；
  // 重活（白名单/保活体检）让出首帧，延后 250ms 执行。
  refreshHome();
  /* v2.1.35：总闸错位态收敛保留（首帧 hero 即真实语义）；弹窗防护默认
   * 开启已随模块移除取消（按需订阅定案）。 */
  try { heroNormalizeOnce(); } catch (e) {}
  window.__appBootOk = true; // 核心首屏就绪（此前重活同執行会拖住哨兵——看门狗误判源）
  /* v8.2.0：Kotlin 启动看门狗心跳——桥线程卡死时 bootOk 永不抵达，Kotlin 侧
   * 8 秒后自动 reload 页面（「只能退出重进」由 App 代办）。 */
  try { if (HAS_BRIDGE && AndroidApp.bootOk) AndroidApp.bootOk(); } catch (e) {}
  setTimeout(() => {
    renderKeepAlive();
    /* v2.1.15：应用白名单已迁功能子页——冷启动/首页不再预载（进功能→
     * 应用白名单时 renderWhitelist(true) 按需加载，首帧更轻）。 */
  }, 250);
  /* v2.1.21：反馈回复后台检查（红点 + 缓存刷新）——让出首帧 2.5 秒，
   * native 侧 5 分钟 memo 保证低频打网；Gitee 国内源秒级返回。 */
  setTimeout(() => { try { fbrBootCheck(); } catch (e) {} }, 2500);
  // v4.4.0 零触摸自愈：打开 App 即发现服务掉线（设置仍登记）→ 自动深度拉活，
  // 用户连「一键恢复」都不用点（点按钮跳系统设置看 10 秒警告的历史遗留痛点
  // 从入口上消灭）。每次页面加载最多自动尝试一次，不循环打扰。
  setTimeout(() => {
    try {
      if (!AndroidApp.isServiceRunning() && AndroidApp.a11yEnabledInSettings()) {
        doRevive();
      }
    } catch (e) {}
  }, 600);
  // v5.2.0：从系统设置返回（开完开关/配完自启动）即刻刷新——
  // 用户回 App 的瞬间就能看到「守护中」，不用等 5s 轮询
  // v7.15.0：切回 App（进入）时也重新评估开屏提示弹窗（v2.1.23 起 24h 窗/版本钉）
  // v8.2.0：开屏提示与新版本横幅互斥（横幅在场时本次不弹开屏提示——双提示教训）
  /* v8.2.8：在途下载接续（看门狗 reload/退出重进后）——原生引擎仍在
   * 下载时恢复进度轮询 + updDlActive 标记（横幅/开屏提示让路，不打断）。
   * 顺序铁律：必须在零层缓存直弹之前执行——否则恢复尚未置位 updDlActive，
   * 0ms 直弹即过闸弹出，把「下载中不弹」闸整个架空（E2E T8 补验实锤）。 */
  try {
    if (HAS_BRIDGE && AndroidApp.updateProgress) {
      const p = JSON.parse(AndroidApp.updateProgress());
      if (p && (p.state === "connecting" || p.state === "running" || p.state === "verifying")) {
        updDlActive = true;
        const wrap = $("#page-progress-wrap");
        if (wrap) wrap.style.display = "";
        const dbtn = $("#page-dl-btn");
        /* v2.1.2：接续态按钮 = 「取消下载」（逃生通道统一）+ 进度文案即时
         * 就位（旧版首拍前恒显「准备中」——现在立即给出真实阶段文案）。 */
        if (dbtn && dbtn.dataset.phase !== "install") { dbtn.textContent = "取消下载"; dbtn.disabled = false; dbtn.dataset.phase = "cancel"; }
        const ptxt = $("#page-progress-text");
        if (ptxt) {
          ptxt.style.whiteSpace = "pre-line";
          ptxt.textContent = p.state === "connecting" ? "正在连接下载源…"
            : p.state === "verifying" ? "正在校验文件（大小 + SHA-256）…"
            : "下载进行中…";
        }
        startProgressPoll();
      }
    }
  } catch (e) {}
  /* v8.2.4 零层：缓存的新版本直弹（0ms——进 app 横幅即刻在场，不等网络）。
   * 数据来源 = 上次会话桥侧 validated 过的清单，下载仍过 SHA-256 完整性闸。
   * v8.2.8：过四闸闸门（updAutoAllowed）——本安装已处置过同版本（查看
   * 详情/关闭的持久化钉）、下载进行中、版本页前台时不再自动弹。 */
  try {
    const cached = updCacheRead();
    /* v2.1.54：上次会话已确认有新版（且本机仍未升级）→ 版本行即刻亮「新版本」态 */
    if (cached && updCodeOf(cached.d) > +appCode()) setVerState("available", "新版本 v" + cached.latest);
    if (cached && updAutoAllowed(cached.d)) updShowOrDefer(cached.d, cached.latest);
  } catch (e) {}
  document.addEventListener("visibilitychange", () => {
    if (document.visibilityState === "visible") {
      refreshHome();
      renderKeepAlive();
      /* v2.1.21（2026-12-12 v2.1.42 口径更新）：回前台即时重算深色模式
       * （后台期间 60s 节拍冻结，跨过跟随系统/自定义时段变化的会话回前台
       * 即刻收敛正确主题） */
      try { dfDarkTick(); } catch (e) {}
      /* v2.1.42：从原生特权连接页返回（或任何回前台）即刷功能页行状态 */
      try { if (typeof syncPrivilegeRow === "function") syncPrivilegeRow(); } catch (e) {}
      /* v2.1.18：自定义规则页服务警示横幅同步实况（回前台 = 最可能刚从
       * 系统开关页返回的时刻——开了服务横幅应即刻消失） */
      renderCrSvcBanner();
      /* v8.2.3：回前台即心跳（后台期 JS 定时器被 pauseTimers 冻结，心跳
       * 断流属预期——原生看门狗仅在 resumed 时执法，不会误判后台冻结）。 */
      try { if (HAS_BRIDGE && AndroidApp.bootOk) AndroidApp.bootOk(); } catch (e) {}
      /* v8.2.4：更新检查失败重试（回前台两秒后——让网络先就绪） */
      if (!entryUpdateChecked && updRetryCount > 0) {
        setTimeout(silentUpdateCheck, 2000);
      }
      /* v2.1.1：回前台周期再检查（≥30 分钟）——WebView 长期驻后台的会话，
       * 后台期间发布的新版本回卫士即刻可见（用户指令「优化提速版本更新后
       * 的版本弹窗」——此前仅冷装载检查一次，挂后台的会话新版本永远发现
       * 不了）。不占失败重试配额；四闸 updAutoAllowed + 处置钉照常执法
       * （不会重复打扰已处置版本）。 */
      if (entryUpdateChecked && Date.now() - updLastOkAt >= UPD_RECHECK_MS) {
        entryUpdateChecked = false;
        updRetryCount = 0;
        setTimeout(silentUpdateCheck, 2000);
      }
      /* v8.2.8：开屏提示三闸——下载中/版本页前台不弹（不打断用户正在
       * 进行的更新操作），横幅在场不弹（互斥不变）。 */
      if (tipDue() && !updBannerActive && !updDlActive && activePage() !== "version") showSplashTip();
    }
  });
  // 通知权限（Android 13+，保活提醒需要）
  // v7.0.0：启动静默更新检查已移除（顶部更新横幅整体取消——只有手动
  // 点击「检查更新」才查询/下载，启动零网络零提示）。
  // v8.2.0（用户指令）：进入卫士静默检查 GitHub——发现新版本在顶部弹窗提示
  // （仅确有新版本时出现；手动「检查更新」路径不变，双提示不重演）。
  // v8.2.4：1.4s→600ms（缓存直弹承担即时性，本检查负责刷新/纠偏）。
  // v8.2.7：600ms→300ms（用户指令「优化提速版本更新后的弹窗」——首帧由
  // refreshHome 同步渲染 + __appBootOk 即时亮哨兵保护，300ms 已让出首帧；
  // 缓存直弹零层不变，本检查只让「无缓存首见」场景的横幅再快一倍到場）。
  // v8.2.10：300ms→120ms（用户指令再提速）——检查全程异步（netGetUpdateAsync
  // 后台执行，零同步桥等待），bootOk 哨兵与首帧均已先行，120ms 仅让出
  // 首帧渲染提交窗口；无缓存首见横幅到场再快一倍。
  // v2.1.26：120ms→60ms（用户指令「优化新版本提醒弹窗显示速度」）——
  // bootOk 哨兵在首帧同步渲染后已亮，60ms 只让出渲染提交窗口；
  // 配合 .upd-dlg-card 专属加速入场（.34s→.22s），首见弹窗体感即时。
  setTimeout(silentUpdateCheck, 60);
  // 每 5s 刷新首页状态（首次进入最关心）
  // v8.0.7 性能守卫：后台期间暂停轮询（visibilitychange 回前台即刷新，无空转）
  // v8.2.3：轮询兼作存活性心跳（bootOk 持续续期——原生看门狗由「仅启动期
  // 一次性检查」升级为周期执法：JS 线程任何时候被同步桥调用卡死（如暂停
  // 防护瞬间 DB 争用），心跳断流 >25s 且前台在岗时 App 自动 reload 自愈，
  // 「点了暂停后整个界面动也不能动」由用户划掉重进改为 App 代办恢复）。
  setInterval(() => {
    try { if (HAS_BRIDGE && AndroidApp.bootOk) AndroidApp.bootOk(); } catch (e) {}
    if (document.hidden) return;
    if ($("#page-home").classList.contains("active")) {
      refreshHome();
      renderKeepAlive();
    }
  }, 5000);
  // v7.15.0：进入 App 即弹开屏提示（三按钮——v2.1.23 起 24 小时窗口 + 升级重新提醒）
  // v8.2.0：新版本横幅优先（更紧急）——横幅在场时本次进入不再弹开屏提示
  // v8.2.7：1600ms→800ms（提速——零层横幅在 0ms 已就位，互斥判定不再需要
  // 长等待；首屏重活均已让出，800ms 弹出体感「进 app 即弹」）
  // v8.2.8：下载中不弹（在途接续场景——reload 后首页不再叠加开屏提示）
  // v2.1.2：补版本页前台闸（与回前台路径同口径）——tab 记忆恢复到版本页的
  // 会话不再叠加开屏提示；首屏重活均已让出，同步恢复不拖哨兵。
  setTimeout(() => { if (tipDue() && !updBannerActive && !updDlActive && activePage() !== "version") showSplashTip(); }, 800);
  // v2.1.2 tab 记忆读侧：看门狗 reload / 退出重进后回到用户最后所在页
  // （「一直往首页跳」根治——下载中 reload 直接回到版本页+进度接续）。
  try { restoreLastPage(); } catch (e) {}
  // v2.1.57：快照学习拍后回流由原生 __openSnapshot 直达（LearningOverlay → MainActivity → WebUiPush），无需 H5 启动轮询
  // v2.1.16 侧边返回：初始旗标同步（tab 记忆恢复后即为终态——根页 false；
  // WebView 重建/看门狗 reload 后 init 重跑本行即恢复正确旗标）
  h5BackSync();
  // v7.0.0：初始化完成哨兵（index.html 内联保险丝在 5s 后检查——
  // app.js 早期崩溃时不再「检查中/加载中」永久占位，给出可操作指引）
  // v8.2.0：哨兵已提前至首屏渲染后（重活延后不拖哨兵）；Kotlin 侧启动看门狗
  // 与此哨兵双保险——JS 卡死时 App 自动 reload 页面（无需退出重进）。
  window.__appBootOk = true;
})();