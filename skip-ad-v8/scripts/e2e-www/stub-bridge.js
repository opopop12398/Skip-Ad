/* E2E stub-bridge：复刻 WebUiBridge 的最小面（服务端注入——测试真实 www 资产）。
 * v2.1.1 固化（此前各轮会话 ad-hoc 重写——本文件入库后 E2E 一致复用）。
 * - KV 以 localStorage 持久化（复刻 SharedPreferences 跨 reload 语义）
 * - netGetUpdateAsync 经 __netCb 异步回清单（可注入版本/延迟/失败）
 * - Date.now 垫片：window.__timeOffsetMs 可推进时钟（30 分钟回前台再检查测试）
 * - window.__e2e 计数器：netGetUpdateAsync 调用次数等断言用
 */
"use strict";
(function () {
  // —— 时钟垫片（必须在 app.js 之前装好）——
  const RealDate = Date;
  const shimNow = () => RealDate.now() + (window.__timeOffsetMs || 0);
  function ShimDate(arg) {
    if (!(this instanceof ShimDate)) return new ShimDate(arg).toString();
    if (arg === undefined) arg = shimNow();
    return new RealDate(arg);
  }
  ShimDate.prototype = RealDate.prototype;
  ShimDate.now = shimNow;
  Object.setPrototypeOf(ShimDate, RealDate);
  window.Date = ShimDate;
  window.__timeOffsetMs = 0;

  const kv = {
    get(k) {
      const v = localStorage.getItem("stubkv_" + k);
      return v === null ? "" : v;
    },
    set(k, v) {
      localStorage.setItem("stubkv_" + k, String(v));
    },
  };

  // E2E 控制与断证面
  window.__e2e = {
    updateCalls: 0,          // netGetUpdateAsync 次数
    manifest: null,          // 当前应答清单（null = 沿默认）
    failUpdate: false,       // true = 全部源失败
    respondDelayMs: 0,       // 应答延迟
    progressOverride: null,  // v2.1.2：updateProgress 应答覆写（null = 默认 idle；localStorage 持久化跨 reload——在途接续测试用）
    cancelCalls: 0,          // v2.1.2：cancelUpdateDownload 调用计数
    startDownloadCalls: 0,   // v2.1.2：startUpdateDownload 调用计数
  };
  // v2.1.2：progressOverride 跨 reload 持久化（模拟原生单例的进程内状态）
  try {
    const persisted = localStorage.getItem("stubkv_progressOverride");
    if (persisted) window.__e2e.progressOverride = JSON.parse(persisted);
  } catch (e) {}
  window.__e2e.setProgress = (obj) => {
    window.__e2e.progressOverride = obj;
    try {
      if (obj) localStorage.setItem("stubkv_progressOverride", JSON.stringify(obj));
      else localStorage.removeItem("stubkv_progressOverride");
    } catch (e) {}
  };

  const DEFAULT_MANIFEST = {
    ok: true, hasRelease: true,
    tag: "v9.9.9", versionName: "9.9.9", versionCode: 99999,
    publishedAt: "2026-12-03T00:00:00Z",
    url: "https://github.com/xiaobaiba999/Skip-Ad/releases/tag/v9.9.9",
    notes: "# 开屏卫士 v9.9.9 · E2E 测试版\n## 更新内容\n- E2E 首见横幅测试\n- 回前台再检查测试",
    apkUrl: "https://github.com/xiaobaiba999/Skip-Ad/releases/download/v9.9.9/adshield-v9.9.9.apk",
    apkMirrors: ["https://ghfast.top/https://github.com/xiaobaiba999/Skip-Ad/releases/download/v9.9.9/adshield-v9.9.9.apk"],
    apkFileName: "adshield-v9.9.9.apk", apkMB: 3.5, apkSize: 3622599,
    apkDigest: "sha256:e2e0000000000000000000000000000000000000000000000000000000000000",
  };

  function respondAsync(cbName) {
    const delay = window.__e2e.respondDelayMs || 0;
    setTimeout(() => {
      const payload = window.__e2e.failUpdate
        ? { ok: false, error: "全部源失败（E2E 注入）" }
        : (window.__e2e.manifest || DEFAULT_MANIFEST);
      try { window.__netCb(cbName, payload); } catch (e) { /* 页面已翻篇 */ }
    }, delay);
  }

  window.AndroidApp = {
    // —— 基础身份 ——
    versionName: () => "2.1.2",
    versionCode: () => "89700",
    bootOk: () => { window.__e2e.bootOkCount = (window.__e2e.bootOkCount || 0) + 1; },

    // —— KV（localStorage 持久化）——
    kvGet: (k) => kv.get(k),
    kvSet: (k, v) => kv.set(k, v),

    // —— 服务/开关状态 ——
    isServiceRunning: () => true,
    a11yEnabledInSettings: () => true,
    isMasterOn: () => true,
    setMasterOn: () => true,
    setStateBool: (k, v) => {
      (window.__e2e.stateBoolCalls ||= []).push([k, v]);
      return true;
    },
    subState: () => window.__e2e.subStateOverride || '{"ok":true}',
    isBatteryWhitelisted: () => true,
    requestBatteryWhitelist: () => ({ ok: true }),
    notifPermGranted: () => true,
    postNotify: () => ({ ok: true }),
    openNotifSettings: () => ({ ok: true }),
    openUrl: () => ({ ok: true }),
    openKeepAliveTarget: () => ({ ok: true }),
    openInstallPerm: () => ({ ok: true }),
    installUpdate: () => ({ ok: true, reason: "" }),
    tryAutoRevive: () => ({ ok: true }),
    tryAutoReviveDeep: () => ({ ok: true }),
    autoRestoreHandled: () => true,

    // —— 数据面 ——
    whitelistJson: () => "[]",
    whitelistAdd: () => ({ ok: true }),
    whitelistRemove: () => ({ ok: true }),
    energyStats: () => '{"events":0,"scans":0}',
    deviceInfo: () => JSON.stringify({ brand: "E2E", model: "E2E-Device", os: "Android 16", sdk: 36, version: "v2.1.2", versionCode: 89700 }),
    appIconDataUrls: () => "{}",
    keepAliveItems: () => "[]",
    engineLogDetailJson: () => "null",
    buildLogReport: () => '{"ok":true,"sections":{}}',
    crashDump: () => "",
    updateProgress: () => JSON.stringify(
      window.__e2e.progressOverride || { state: "idle" },
    ),
    startUpdateDownload: () => {
      window.__e2e.startDownloadCalls++;
      return JSON.stringify({ ok: true });
    },
    // v2.1.2：取消通道（断言面：cancelCalls 计数；取消后自动落到 failed(已取消) 态）
    cancelUpdateDownload: () => {
      window.__e2e.cancelCalls++;
      window.__e2e.setProgress({
        state: "failed",
        err: "已取消下载（断点已保留，再点「重新下载」从断点继续）",
      });
      return JSON.stringify({ ok: true });
    },

    // —— 异步网面（netCb 协议）——
    netGetUpdateAsync: (cbName) => {
      window.__e2e.updateCalls++;
      respondAsync(cbName);
    },
    feedbackContextAsync: (cbName) => {
      setTimeout(() => window.__netCb(cbName, { ok: true, apps: [], recent: [] }), 0);
    },
    submitFeedbackAsync: (payload, cbName) => {
      try { window.__e2e.lastFeedback = JSON.parse(payload); } catch (e) {}
      setTimeout(() => window.__netCb(cbName, { ok: true, number: 9999, url: "https://example.com/9999" }), 0);
    },
    netPostIssueAsync: (payload, cbName) => {
      setTimeout(() => window.__netCb(cbName, { ok: true, number: 9998 }), 0);
    },

    // —— v2.1.3 自定义规则（localStorage 持久化——复刻本地订阅跨 reload 语义）——
    // E2E 断言面：__e2e.customRuleCalls（add/remove/toggle 计数）+ customRulesJson 快照
    customRulesJson: () => {
      let rules = [];
      try { rules = JSON.parse(localStorage.getItem("stubkv_customRules") || "[]"); } catch (e) {}
      return JSON.stringify({ ok: true, localEnabled: true, rules: rules });
    },
    customRuleAddAsync: (payload, cbName) => {
      window.__e2e.customRuleCalls = (window.__e2e.customRuleCalls || 0) + 1;
      let spec = null;
      try { spec = JSON.parse(payload); } catch (e) {}
      if (!spec || !spec.buttonText || !String(spec.buttonText).trim()) {
        setTimeout(() => window.__netCb(cbName, { ok: false, error: "按钮文字不能为空" }), 0);
        return;
      }
      let rules = [];
      try { rules = JSON.parse(localStorage.getItem("stubkv_customRules") || "[]"); } catch (e) {}
      const key = rules.reduce((m, r) => Math.max(m, r.groupKey), 0) + 1;
      rules.push({
        scope: spec.appId ? "app" : "global",
        appId: spec.appId || "",
        appLabel: spec.appId ? "应用" + spec.appId : "",
        groupKey: key,
        groupName: "自定义·" + (spec.remark || spec.buttonText),
        remark: spec.remark || "",
        preText: spec.preText || "",
        buttonText: spec.buttonText,
        exactMatch: spec.exactMatch !== false,
        enabled: true,
        invalid: false,
      });
      localStorage.setItem("stubkv_customRules", JSON.stringify(rules));
      window.__e2e.lastCustomRule = spec;
      setTimeout(() => window.__netCb(cbName, { ok: true, name: "自定义·" + (spec.remark || spec.buttonText) }), 0);
    },
    customRuleRemoveAsync: (target, cbName) => {
      window.__e2e.customRuleCalls = (window.__e2e.customRuleCalls || 0) + 1;
      let t = null;
      try { t = JSON.parse(target); } catch (e) {}
      let rules = [];
      try { rules = JSON.parse(localStorage.getItem("stubkv_customRules") || "[]"); } catch (e) {}
      const next = rules.filter((r) => !(r.scope === t.scope && r.appId === (t.appId || "") && r.groupKey === t.groupKey));
      localStorage.setItem("stubkv_customRules", JSON.stringify(next));
      setTimeout(() => window.__netCb(cbName, { ok: true, removed: rules.length - next.length }), 0);
    },
    customRuleToggleAsync: (target, cbName) => {
      window.__e2e.customRuleCalls = (window.__e2e.customRuleCalls || 0) + 1;
      let t = null;
      try { t = JSON.parse(target); } catch (e) {}
      let rules = [];
      try { rules = JSON.parse(localStorage.getItem("stubkv_customRules") || "[]"); } catch (e) {}
      rules.forEach((r) => {
        if (r.scope === t.scope && r.appId === (t.appId || "") && r.groupKey === t.groupKey) {
          r.enabled = !!t.enable;
        }
      });
      localStorage.setItem("stubkv_customRules", JSON.stringify(rules));
      setTimeout(() => window.__netCb(cbName, { ok: true }), 0);
    },
  };
})();
