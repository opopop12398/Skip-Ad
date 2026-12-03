#!/usr/bin/env bun
/**
 * v2.1.1 前置扫描：最近 12h 日志/反馈 issues（2026-12-02T16:32:00Z 起）。
 * 输出 reports/issue-parse-v211/：issues.jsonl / body-N.md / analysis.md
 */
import { getGhToken } from "../gh-token.mjs";
import { writeFileSync, mkdirSync } from "node:fs";
import { join } from "node:path";

const TOKEN = getGhToken();
const REPO = "xiaobaiba999/Skip-Ad";
const OUT = "/home/z/my-project/skip-ad-repo/reports/issue-parse-v211";
mkdirSync(OUT, { recursive: true });

const H = {
  "Authorization": `token ${TOKEN}`,
  "Accept": "application/vnd.github+json",
  "User-Agent": "skip-ad-v211-scan",
};

async function gh(path) {
  const r = await fetch(`https://api.github.com${path}`, { headers: H });
  if (!r.ok) { console.error(`✗ ${path} → ${r.status}`); return null; }
  return r.json();
}

const SINCE = "2026-12-02T16:32:00Z";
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
const matchMissApps = {}, notAliveApps = {}, noEffectApps = {}, failApps = {}, triggerApps = {};
const engineErrs = {}, rulesErrs = {};
const feedbackBodies = [];
let ownAppFalseClick = 0, subsFail = 0;

const top = (obj, n = 12) =>
  Object.entries(obj).sort((a, b) => b[1] - a[1]).slice(0, n)
    .map(([k, v]) => `${v}\t${k}`).join("\n");

for (const i of all) {
  const body = i.body || "";
  const t = i.title || "";
  const m = t.match(reTitle);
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
  }

  // 引擎侧画像
  for (const mm of body.matchAll(/规则未命中（([\w.]+)）/g)) matchMissApps[mm[1]] = (matchMissApps[mm[1]] || 0) + 1;
  for (const mm of body.matchAll(/扫描未执行（rules_not_alive）/g)) notAliveApps[mm[1]] = (notAliveApps[mm[1]] || 0) + 1;
  for (const mm of body.matchAll(/⚠️[^·\n]{2,60}/g)) engineErrs[mm[0].trim()] = (engineErrs[mm[0].trim()] || 0) + 1;
  for (const mm of body.matchAll(/❌[^·\n]{2,60}/g)) rulesErrs[mm[0].trim()] = (rulesErrs[mm[0].trim()] || 0) + 1;
  for (const mm of body.matchAll(/- \[[\d-]+ [\d:]+\] ([\w]+)\(([\w.]+)\)/g)) {
    triggerApps[mm[2]] = (triggerApps[mm[2]] || 0) + 1;
  }
  if (/拦截了卫士自身|误触自身/.test(body)) ownAppFalseClick++;
  if (/订阅.*(失败|更新失败)/.test(body)) subsFail++;
}

const analysis = `# 12h 扫描（v2.1.1 前置）· ${new Date().toISOString()}

窗口：${SINCE} 起 · 新建 ${all.length} 个 issue

## 按通道
${top(byChannel)}

## 按版本
${top(byVersion)}

## 规则未命中 Top 应用
${top(matchMissApps)}

## 命中触发 Top 应用
${top(triggerApps)}

## 引擎 ⚠️ 信号
${top(engineErrs)}

## 规则 ❌ 信号
${top(rulesErrs)}

## 自身误触：${ownAppFalseClick} · 订阅失败提及：${subsFail}

## 意见反馈原文（${feedbackBodies.length} 条）
${feedbackBodies.join("\n---\n\n")}
`;
writeFileSync(join(OUT, "analysis.md"), analysis);
console.log(`→ ${OUT}/analysis.md`);
console.log(`通道分布：`, byChannel);
console.log(`版本分布：`, byVersion);
console.log(`反馈数：`, feedbackBodies.length, "· 自身误触：", ownAppFalseClick, "· 订阅失败：", subsFail);
