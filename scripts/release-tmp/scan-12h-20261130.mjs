#!/usr/bin/env bun
/**
 * 拉取最近 12h 的日志/反馈 issues（含归并更新型 PATCH），存 reports/issue-parse-12h/。
 * 输出：issues.jsonl（编号/时间/标题/作者标签）、body-N.md（正文）、stats.md（摘要）
 */
import { getGhToken } from "../gh-token.mjs";
import { writeFileSync, mkdirSync } from "node:fs";
import { join } from "node:path";

const TOKEN = getGhToken();
const REPO = "xiaobaiba999/Skip-Ad";
const OUT = "/home/z/skip-ad-repo/reports/issue-parse-12h";
mkdirSync(OUT, { recursive: true });

const H = {
  "Authorization": `token ${TOKEN}`,
  "Accept": "application/vnd.github+json",
  "User-Agent": "skip-ad-12h-scan",
};

async function gh(path) {
  const r = await fetch(`https://api.github.com${path}`, { headers: H });
  if (!r.ok) { console.error(`✗ ${path} → ${r.status}`); return null; }
  return r.json();
}

// 12h 窗口：2026-11-29T17:44:00Z 起（分页取最近 200 条）
const SINCE = "2026-11-29T17:44:00Z";
const all = [];
for (let page = 1; page <= 3; page++) {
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

// 归并更新型（上一轮 #392 PATCH 归并机制验证）——看最近被更新的既有 issue
const recentlyUpdated = await gh(`/repos/${REPO}/issues?state=all&per_page=100&sort=updated&direction=desc`);
const patched = (recentlyUpdated || []).filter(i =>
  !i.pull_request && i.created_at < SINCE && i.updated_at >= SINCE);
console.log(`窗口外创建但窗口内被更新（归并更新迹象）：${patched.length} 个`);

const lines = [];
for (const i of [...all].reverse()) {
  const body = i.body || "";
  writeFileSync(join(OUT, `body-${i.number}.md`), body);
  lines.push(JSON.stringify({
    number: i.number, title: i.title, created_at: i.created_at,
    state: i.state, comments: i.comments, body_len: body.length,
  }));
}
writeFileSync(join(OUT, "issues.jsonl"), lines.join("\n"));

// 快速统计：来源类型 / 版本 / 设备 / 错误关键词
const kw = ["SubscriptionUpdateUrlRequestFailed", "action_failed", "MatchTimeout",
  "subscription_update_url_migrated", "auto", "手动", "意见反馈"];
const summary = { total: all.length, byKw: {}, patchedCount: patched.length, patchedNums: patched.map(p=>p.number).slice(0,20) };
for (const i of all) {
  const b = (i.body || "");
  for (const k of kw) if (b.includes(k)) summary.byKw[k] = (summary.byKw[k]||0)+1;
}
writeFileSync(join(OUT, "stats.md"),
  `# 12h 窗口统计 (${SINCE} → now)\n\n- 新建：${all.length}\n- 归并更新迹象（旧issue被更新）：${patched.length} → ${summary.patchedNums.join(", ")}\n- 关键词命中：\n${Object.entries(summary.byKw).map(([k,v])=>`  - ${k}: ${v}`).join("\n")}\n`);
console.log("stats.md 写入完成");
console.log(summary.byKw);
