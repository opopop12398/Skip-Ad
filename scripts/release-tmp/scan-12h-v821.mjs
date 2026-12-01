#!/usr/bin/env bun
/**
 * v8.2.1 专项扫描：最近 12h 日志/反馈 issues（2026-11-30T21:10:00Z 起）。
 * 输出 reports/issue-parse-v821/：
 *   issues.jsonl / body-N.md / analysis.md（聚合分析）
 */
import { getGhToken } from "../gh-token.mjs";
import { writeFileSync, mkdirSync } from "node:fs";
import { join } from "node:path";

const TOKEN = getGhToken();
const REPO = "xiaobaiba999/Skip-Ad";
const OUT = "/home/z/skip-ad-repo/reports/issue-parse-v821";
mkdirSync(OUT, { recursive: true });

const H = {
  "Authorization": `token ${TOKEN}`,
  "Accept": "application/vnd.github+json",
  "User-Agent": "skip-ad-v821-scan",
};

async function gh(path) {
  const r = await fetch(`https://api.github.com${path}`, { headers: H });
  if (!r.ok) { console.error(`✗ ${path} → ${r.status}`); return null; }
  return r.json();
}

const SINCE = "2026-11-30T21:10:00Z";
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
console.log(`窗口内新建 issue：${all.length} 个（#${all[all.length - 1]?.number} – #${all[0]?.number}）`);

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

  // match_miss 按应用（实际日志格式：`规则未命中（com.xxx）`——中文括号）
  for (const mm of body.matchAll(/规则未命中（([a-z][a-z0-9_.]{2,})）/g)) {
    matchMissApps[mm[1]] = (matchMissApps[mm[1]] || 0) + 1;
  }
  // rules_not_alive 按应用（v8.1.x 行无 appId；从上下文行「应用暂无规则（app）」与相邻行推断不了，单独计数）
  let notAliveEvents = 0;
  for (const mm of body.matchAll(/扫描未执行（rules_not_alive）/g)) notAliveEvents++;
  notAliveApps["__total__"] = (notAliveApps["__total__"] || 0) + notAliveEvents;
  // 规则未参与评估（已停用组）按应用
  for (const mm of body.matchAll(/规则未参与评估（([a-z][a-z0-9_.]{2,})）/g)) {
    notAliveApps[mm[1] + "（停用组）"] = (notAliveApps[mm[1] + "（停用组）"] || 0) + 1;
  }
  // 动作执行（成功/失败）按应用中文名 + 组名（格式：`执行动作（菜鸟 · 开屏广告-全局 · 规则）：clickNode · 成功`）
  for (const mm of body.matchAll(/执行动作（(.+?) · (.+?) ·[^）：]*）：(click\w+) · (成功|失败)/g)) {
    const key = `${mm[1]} · ${mm[2]} · ${mm[4]}`;
    noEffectApps[key] = (noEffectApps[key] || 0) + 1;
  }
  // 动作失败独立计数
  for (const mm of body.matchAll(/动作失败（(.+?) · (.+?) ·/g)) {
    const key = `${mm[1]} · ${mm[2]} · 失败`;
    failApps[key] = (failApps[key] || 0) + 1;
  }
  // 自身误触（v8.2.1 已修 ownAppId 全量闸——验证存量出现次数）
  for (const mm of body.matchAll(/com\.zai\.adshield/g)) {
    if (body.includes("误") || body.includes("no_effect")) ownAppFalseClick++;
  }
  // 引擎异常行
  for (const mm of body.matchAll(/^(?:\[?ERROR|E\/[^\n]+|.*(Exception|FATAL|崩溃)[^\n]*)$/gm)) {
    const key = mm[0].slice(0, 120);
    engineErrs[key] = (engineErrs[key] || 0) + 1;
  }
  // 触发记录按应用（最新触发记录节：`抖音精选(com.ss...)`）
  for (const mm of body.matchAll(/^[\-\s]*\[[\d\- :]+\] [^(（]*[（(]([a-zA-Z][a-zA-Z0-9_.]{2,})[)）]/gm)) {
    triggerApps[mm[1]] = (triggerApps[mm[1]] || 0) + 1;
  }
  if (body.includes("订阅更新失败") || body.includes("SubscriptionUpdate") && body.includes("fail")) subsFail++;
}

const analysis = `# v8.2.1 12h 窗口扫描（${SINCE} → 抓取时刻）

## 总量
- issues：${all.length}
- 版本分布：${JSON.stringify(byVersion)}
- 通道分布：${JSON.stringify(byChannel)}

## match_miss Top12（次数 / 应用）
${top(matchMissApps)}

## rules_not_alive Top12
${top(notAliveApps)}

## action_no_effect Top12
${top(noEffectApps)}

## action_failed Top12
${top(failApps)}

## 引擎异常行 Top10
${top(engineErrs, 10)}

## 其他
- 自身包名出现行数（误触佐证）：${ownAppFalseClick}
- 订阅更新失败相关 issue：${subsFail}

## 触发记录 Top15（应用）
${top(triggerApps, 15)}

## 意见反馈原文（${feedbackBodies.length} 条）
${feedbackBodies.join("\n---\n\n") || "（无）"}
`;
writeFileSync(join(OUT, "analysis.md"), analysis);
console.log(`✓ 聚合完成 → ${OUT}/analysis.md`);
console.log(`  match_miss distinct=${Object.keys(matchMissApps).length}, not_alive distinct=${Object.keys(notAliveApps).length}, 意见反馈=${feedbackBodies.length}`);
