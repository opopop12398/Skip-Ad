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
    versionName: () => "2.1.7",
    versionCode: () => "90200",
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

    // —— v2.1.4/v2.1.5 自定义规则（localStorage 持久化——复刻本地订阅跨 reload 语义）——
    // E2E 断言面：__e2e.customRuleCalls（upsert/remove/toggle 计数）+ customRulesJson 快照 + lastUpsert 原始 payload
    customRulesJson: () => {
      let rules = [];
      try { rules = JSON.parse(localStorage.getItem("stubkv_customRules") || "[]"); } catch (e) {}
      return JSON.stringify({ ok: true, localEnabled: true, rules: rules });
    },
    customRuleUpsertAsync: (payload, cbName) => {
      window.__e2e.customRuleCalls = (window.__e2e.customRuleCalls || 0) + 1;
      let p = null;
      try { p = JSON.parse(payload); } catch (e) {}
      window.__e2e.lastUpsert = p;
      if (!p || !p.json5) {
        setTimeout(() => window.__netCb(cbName, { ok: false, error: "参数解析失败" }), 0);
        return;
      }
      let group = null;
      try { group = JSON.parse(p.json5); } catch (e) {}
      if (!group || !group.name || !Array.isArray(group.rules) || !group.rules.length) {
        setTimeout(() => window.__netCb(cbName, { ok: false, error: "规则校验失败（组名/规则缺失）" }), 0);
        return;
      }
      const scope = p.scope === "global" ? "global" : "app";
      const appId = scope === "app" ? (p.appId || "") : "";
      let rules = [];
      try { rules = JSON.parse(localStorage.getItem("stubkv_customRules") || "[]"); } catch (e) {}
      let entry = (p.groupKey >= 0)
        ? rules.find(r => r.scope === scope && r.appId === appId && r.groupKey === p.groupKey)
        : null;
      if (entry) {
        entry.groupName = "自定义·" + group.name;
        entry.actionCd = group.actionCd || 2000;
        entry.actionMaximum = group.actionMaximum || 6;
        entry.rules = group.rules.map((r, i) => ({ key: r.key != null ? r.key : i, name: r.name || "", action: r.action || "click", preKeys: r.preKeys || null, matches: r.matches || [], swipeArg: r.swipeArg || null }));
      } else {
        const key = rules.reduce((m, r) => Math.max(m, r.groupKey), 0) + 1;
        entry = {
          scope: scope,
          appId: appId,
          appLabel: appId ? "应用" + appId : "",
          groupKey: key,
          groupName: "自定义·" + group.name,
          remark: group.name,
          enabled: true,
          invalid: false,
          actionCd: group.actionCd || 2000,
          actionMaximum: group.actionMaximum || 6,
          rules: group.rules.map((r, i) => ({ key: r.key != null ? r.key : i, name: r.name || "", action: r.action || "click", preKeys: r.preKeys || null, matches: r.matches || [], swipeArg: r.swipeArg || null })),
        };
        if (scope === "global") entry.matchAnyApp = group.matchAnyApp === true;
        rules.push(entry);
      }
      localStorage.setItem("stubkv_customRules", JSON.stringify(rules));
      setTimeout(() => window.__netCb(cbName, { ok: true, name: "自定义·" + group.name }), 0);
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

    // —— v2.1.5 快照选点（GKD 快照建规则路线）——
    // E2E 断言面：__e2e.snapToggleCalls / lastSnapshotNodesReq / snapClearCalls
    // v2.1.19：快照面 localStorage 化（stubkv_snapshots）——列表/单删/清空三 API
    // 同源一致（单删/清空后列表实时反映，与原生 DB+文件同语义）。
    snapshotCaptureEnabled: () => localStorage.getItem("stubkv_snapCap") === "1",
    setSnapshotCaptureEnabled: (on) => {
      window.__e2e.snapToggleCalls = (window.__e2e.snapToggleCalls || 0) + 1;
      localStorage.setItem("stubkv_snapCap", on ? "1" : "0");
    },
    snapshotListAsync: (cbName) => {
      const now = Date.now();
      let items = [];
      try { items = JSON.parse(localStorage.getItem("stubkv_snapshots")); } catch (e) {}
      if (!items || !items.length) {
        items = [
          { id: now - 300000, appId: "com.demo.adapp", appLabel: "演示广告应用", activity: ".SplashAd" },
          { id: now - 900000, appId: "com.other.app", appLabel: "其他应用", activity: ".Main" },
        ];
        localStorage.setItem("stubkv_snapshots", JSON.stringify(items));
      }
      setTimeout(() => window.__netCb(cbName, { ok: true, items }), 0);
    },
    snapshotNodesAsync: (id, cbName) => {
      window.__e2e.lastSnapshotNodesReq = id;
      const nodes = [
        { text: "跳过 3", desc: false, clickable: true, w: 120, h: 48 },
        { text: "跳过", desc: false, clickable: true, w: 80, h: 40 },
        { text: "立即下载", desc: false, clickable: true, w: 220, h: 64 },
        { text: "广告", desc: true, clickable: false, w: 300, h: 90 },
      ];
      setTimeout(() => window.__netCb(cbName, { ok: true, appId: "com.demo.adapp", appLabel: "演示广告应用", captureAt: id, nodes }), 0);
    },
    // v2.1.19 单删与一键清空（与列表同源 stubkv_snapshots）
    snapshotDeleteAsync: (id, cbName) => {
      let items = [];
      try { items = JSON.parse(localStorage.getItem("stubkv_snapshots") || "[]"); } catch (e) {}
      const next = items.filter(x => x.id !== id);
      localStorage.setItem("stubkv_snapshots", JSON.stringify(next));
      setTimeout(() => window.__netCb(cbName, { ok: true }), 0);
    },
    snapshotClearAsync: (cbName) => {
      window.__e2e.snapClearCalls = (window.__e2e.snapClearCalls || 0) + 1;
      let count = 0;
      try { count = (JSON.parse(localStorage.getItem("stubkv_snapshots") || "[]") || []).length; } catch (e) {}
      localStorage.setItem("stubkv_snapshots", "[]");
      setTimeout(() => window.__netCb(cbName, { ok: true, count }), 0);
    },
  };
})();
