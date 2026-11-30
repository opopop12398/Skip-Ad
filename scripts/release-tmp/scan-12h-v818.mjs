#!/usr/bin/env bun
/**
 * v8.1.8 专项扫描：最近 12h 日志/反馈 issues（2026-11-29T19:45:00Z 起）。
 * 输出 reports/issue-parse-v818/：
 *   issues.jsonl / body-N.md / stats.md / feedback-only.md（意见反馈原文）/ analysis.md（深度分析）
 */
import { getGhToken } from "../gh-token.mjs";
import { writeFileSync, mkdirSync } from "node:fs";
import { join } from "node:path";

const TOKEN = getGhToken();
const REPO = "xiaobaiba999/Skip-Ad";
const OUT = "/home/z/skip-ad-repo/reports/issue-parse-v818";
mkdirSync(OUT, { recursive: true });

const H = {
  "Authorization": `token ${TOKEN}`,
  "Accept": "application/vnd.github+json",
  "User-Agent": "skip-ad-v818-scan",
};

async function gh(path) {
  const r = await fetch(`https://api.github.com${path}`, { headers: H });
  if (!r.ok) { console.error(`✗ ${path} → ${r.status}`); return null; }
  return r.json();
}

const SINCE = "2026-11-29T19:45:00Z";
const all = [];
for (let page = 1; page <= 4; page++) {
  const batch = await gh(`/repos/${REPO}/issues?state=all&per_page=100&page=${page}&sort=created&direction=desc`);
  if (!batch || !batch.length) break;
  for (const i of batch) {
    if (i.pull_request) continue;
    if (i.created_at < SINCE) { page = 99; break; }
    all.push(i);
  }
  if (batch.length < 100) break;
}
console.log(`窗口内新建 issue：${all.length} 个（#${all[all.length-1]?.number} – #${all[0]?.number}）`);

const lines = [];
for (const i of [...all].reverse()) {
  writeFileSync(join(OUT, `body-${i.number}.md`), i.body || "");
  lines.push(JSON.stringify({
    number: i.number, title: i.title, created_at: i.created_at,
    state: i.state, body_len: (i.body||"").length,
  }));
}
writeFileSync(join(OUT, "issues.jsonl"), lines.join("\n"));

// ── 深度分析 ──
const reTitle = /\[引擎日志\]\[v([0-9.]+)\]\s*(.+?)（(.+?)）?$/;
const byVersion = {}, byChannel = {}, matchTimeout = {}, noEffectApps = {};
const outcomeKinds = ["action_performed","action_failed","action_no_effect","splash_dismissed","result_unknown","match_miss"];
const kindTotal = {}; outcomeKinds.forEach(k => kindTotal[k]=0);
let subsFail = 0, subsFailV817 = 0;
const feedbackBodies = [];

for (const i of all) {
  const body = i.body || "";
  const t = i.title || "";
  const m = t.match(reTitle);
  if (m) {
    byVersion[m[1]] = (byVersion[m[1]]||0)+1;
    const ch = t.includes("8小时自动") ? "8小时自动(旧版)" :
      t.includes("72小时自动") ? "72小时自动(新版)" :
      t.includes("手动") ? "手动上传" : "其他自动";
    byChannel[ch] = (byChannel[ch]||0)+1;
  } else if (t.includes("意见反馈")) {
    byChannel["意见反馈"] = (byChannel["意见反馈"]||0)+1;
    feedbackBodies.push(`## #${i.number} ${t}（${i.created_at}）\n\n${body.slice(0, 3000)}\n`);
  } else {
    byChannel["非日志类"] = (byChannel["非日志类"]||0)+1;
  }
  // MatchTimeout 按应用
  for (const mm of body.matchAll(/MatchTimeout[^\n]*?([a-z][a-z0-9_]*(?:\.[a-z0-9_]+){2,})/g)) {
    matchTimeout[mm[1]] = (matchTimeout[mm[1]]||0)+1;
  }
  // action_no_effect 按应用
  for (const mm of body.matchAll(/点击后广告疑似仍在（([a-z][a-z0-9_]*(?:\.[a-z0-9_]+){2,})/g)) {
    noEffectApps[mm[1]] = (noEffectApps[mm[1]]||0)+1;
  }
  for (const k of outcomeKinds) {
    const c = (body.match(new RegExp(k, "g")) || []).length;
    kindTotal[k] += c;
  }
  if (body.includes("SubscriptionUpdateUrlRequestFailed")) {
    subsFail++;
    if (t.includes("8.1.7")) subsFailV817++;
  }
}

writeFileSync(join(OUT, "feedback-only.md"),
  feedbackBodies.length ? feedbackBodies.join("\n---\n\n") : "（窗口内无意见反馈）");

const top = (o, n=15) => Object.entries(o).sort((a,b)=>b[1]-a[1]).slice(0,n)
  .map(([k,v])=>`  - ${k}: ${v}`).join("\n");

writeFileSync(join(OUT, "analysis.md"),
`# v8.1.8 专项分析（${SINCE} → now，共 ${all.length} 个新 issue）

## 版本分布
${Object.entries(byVersion).sort().map(([k,v])=>`- v${k}: ${v}`).join("\n") || "-（无）"}

## 通道分布
${Object.entries(byChannel).map(([k,v])=>`- ${k}: ${v}`).join("\n") || "-（无）"}

## 引擎事件行计数（全部 issue 正文合计）
${Object.entries(kindTotal).map(([k,v])=>`- ${k}: ${v}`).join("\n")}

## MatchTimeout 按应用 Top
${top(matchTimeout) || "-（无）"}

## action_no_effect（点击后广告疑似仍在）按应用 Top —— 假跳过候选名单
${top(noEffectApps) || "-（无）"}

## 订阅更新失败
- 含 SubscriptionUpdateUrlRequestFailed 的 issue：${subsFail}（其中 v8.1.7：${subsFailV817}）
`);
console.log("分析完成 →", join(OUT, "analysis.md"));
console.log("版本:", byVersion, "通道:", byChannel);
console.log("MatchTimeout Top:", Object.entries(matchTimeout).sort((a,b)=>b[1]-a[1]).slice(0,8));
console.log("noEffect Top:", Object.entries(noEffectApps).sort((a,b)=>b[1]-a[1]).slice(0,8));
