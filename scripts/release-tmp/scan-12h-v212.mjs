#!/usr/bin/env bun
/**
 * v2.1.2 前置扫描：最近 12h 日志/反馈 issues（2026-12-02T18:00:00Z 起）。
 * 输出 reports/issue-parse-v212/：issues.jsonl / body-N.md / analysis.md
 * 本轮专项：版本一致性画像（历史在用版本 × 信号交叉表——CLAUDE.md §二十二.3 铁律）
 */
import { getGhToken } from "../gh-token.mjs";
import { writeFileSync, mkdirSync } from "node:fs";
import { join } from "node:path";

const TOKEN = getGhToken();
const REPO = "xiaobaiba999/Skip-Ad";
const OUT = "/home/z/my-project/skip-ad-repo/reports/issue-parse-v212";
mkdirSync(OUT, { recursive: true });

const H = {
  "Authorization": `token ${TOKEN}`,
  "Accept": "application/vnd.github+json",
  "User-Agent": "skip-ad-v212-scan",
};

async function gh(path) {
  const r = await fetch(`https://api.github.com${path}`, { headers: H });
  if (!r.ok) { console.error(`✗ ${path} → ${r.status}`); return null; }
  return r.json();
}

const SINCE = "2026-12-02T18:00:00Z";
const all = [];
outer:
for (let page = 1; page <= 6; page++) {
  const batch = await gh(`/repos/${REPO}/issues?state=all&per_page=100&page=${page}&sort=created&direction=desc`);
  if (!batch || !batch.length) break;
  for (const i of batch) {
    if (i.pull_request) continue;
    if (i.created_at < SINCE) break outer;
    all.push(i);
  }
  if (batch.length < 100) break;
}
console.log(`窗口内新建 issue：${all.length} 个`);

const lines = [];
for (const i of [...all].reverse()) {
  writeFileSync(join(OUT, `body-${i.number}.md`), i.body || "");
  lines.push(JSON.stringify({
    number: i.number, title: i.title, created_at: i.created_at,
    state: i.state, body_len: (i.body || "").length,
  }));
}
writeFileSync(join(OUT, "issues.jsonl"), lines.join("\n"));

// ── 聚合 ──
const reTitle = /\[引擎日志\]\[v([0-9.]+)\]/;
const byVersion = {}, byChannel = {};
const matchMissApps = {}, triggerApps = {};
const engineErrs = {}, rulesErrs = {};
const feedbackBodies = [];
const versionSignal = {}; // 版本 × 信号交叉表（§二十二.3 铁律）
const nvnByClient = {}; // [新版本通知] 按真实客户端版本归因（§二十三）
let ownAppFalseClick = 0, subsFail = 0, updateBannerMention = 0;

const top = (obj, n = 14) =>
  Object.entries(obj).sort((a, b) => b[1] - a[1]).slice(0, n)
    .map(([k, v]) => `${v}\t${k}`).join("\n");

const bumpVS = (ver, sig) => {
  versionSignal[ver] = versionSignal[ver] || {};
  versionSignal[ver][sig] = (versionSignal[ver][sig] || 0) + 1;
};

for (const i of all) {
  const body = i.body || "";
  const t = i.title || "";
  const m = t.match(reTitle);
  const ver = m ? m[1] : "";
  if (m) {
    byVersion[m[1]] = (byVersion[m[1]] || 0) + 1;
    const ch = t.includes("8小时自动") ? "8小时自动" :
      t.includes("72小时自动") ? "72小时自动" :
        t.includes("手动") ? "手动上传" : "其他自动";
    byChannel[ch] = (byChannel[ch] || 0) + 1;
  } else if (t.includes("意见反馈")) {
    byChannel["意见反馈"] = (byChannel["意见反馈"] || 0) + 1;
    feedbackBodies.push(`## #${i.number} ${t}（${i.created_at}）\n\n${body.slice(0, 2500)}\n`);
  } else {
    byChannel["非日志类"] = (byChannel["非日志类"] || 0) + 1;
    if (t.startsWith("[新版本通知]")) {
      // §二十三铁律：标题方括号版本是「发现的新版本」，客户端真实版本在
      // 正文「发现版本：vX（当前 vY）」——归因错误会把通知单错算到新版用户头上
      const cm = body.match(/发现版本：v([\d.]+)（当前 v([\d.]+)）/);
      const clientVer = cm ? cm[2] : "未知";
      nvnByClient[clientVer] = (nvnByClient[clientVer] || 0) + 1;
    }
    if (/(更新|升级|版本)/.test(t + body.slice(0, 500))) updateBannerMention++;
  }

  // 引擎侧画像
  for (const mm of body.matchAll(/规则未命中（([\w.]+)）/g)) {
    matchMissApps[mm[1]] = (matchMissApps[mm[1]] || 0) + 1;
    if (ver) bumpVS(ver, "规则未命中");
  }
  for (const mm of body.matchAll(/扫描未执行（rules_not_alive）/g)) {
    if (ver) bumpVS(ver, "rules_not_alive");
  }
  for (const mm of body.matchAll(/⚠️[^·\n]{2,60}/g)) engineErrs[mm[0].trim()] = (engineErrs[mm[0].trim()] || 0) + 1;
  for (const mm of body.matchAll(/❌[^·\n]{2,60}/g)) rulesErrs[mm[0].trim()] = (rulesErrs[mm[0].trim()] || 0) + 1;
  for (const mm of body.matchAll(/- \[[\d-]+ [\d:]+\] ([\w]+)\(([\w.]+)\)/g)) {
    triggerApps[mm[2]] = (triggerApps[mm[2]] || 0) + 1;
    if (ver) bumpVS(ver, "命中触发");
  }
  if (/拦截了卫士自身|误触自身/.test(body)) ownAppFalseClick++;
  if (/订阅.*(失败|更新失败)/.test(body)) subsFail++;
}

const vsTable = Object.entries(versionSignal)
  .sort((a, b) => b[1]["规则未命中"] + b[1]["命中触发"] - a[1]["规则未命中"] - a[1]["命中触发"])
  .map(([v, sigs]) => `${v}\t` + Object.entries(sigs).map(([s, c]) => `${s}:${c}`).join(" · "))
  .join("\n");

const analysis = `# 12h 扫描（v2.1.2 前置）· ${new Date().toISOString()}

窗口：${SINCE} 起 · 新建 ${all.length} 个 issue

## 按通道
${top(byChannel)}

## 按版本
${top(byVersion)}

## 版本 × 信号交叉表（§二十二.3）
${vsTable || "（无引擎日志）"}

## 规则未命中 Top 应用
${top(matchMissApps)}

## 命中触发 Top 应用
${top(triggerApps)}

## 引擎 ⚠️ 信号
${top(engineErrs)}

## 规则 ❌ 信号
${top(rulesErrs)}

## 自身误触：${ownAppFalseClick} · 订阅失败提及：${subsFail} · 非日志类提更新/版本：${updateBannerMention}

## [新版本通知] 按真实客户端版本归因（§二十三：标题版本=发现版，正文=客户端版）
${Object.entries(nvnByClient).sort((a, b) => b[1] - a[1]).map(([k, v]) => `${v}\t${k}`).join("\n") || "（无）"}

## 意见反馈原文（${feedbackBodies.length} 条）
${feedbackBodies.join("\n---\n\n")}
`;
writeFileSync(join(OUT, "analysis.md"), analysis);
console.log(`→ ${OUT}/analysis.md`);
console.log(`通道分布：`, byChannel);
console.log(`版本分布：`, byVersion);
console.log(`反馈数：`, feedbackBodies.length, "· 自身误触：", ownAppFalseClick, "· 订阅失败：", subsFail, "· 非日志提更新：", updateBannerMention);
console.log(`[新版本通知] 按客户端版本：`, nvnByClient);
