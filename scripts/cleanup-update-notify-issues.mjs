#!/usr/bin/env node
/**
 * v8.2.7 cleanup-update-notify-issues — [新版本通知] 垃圾 Issue 批量归档
 *
 * 背景（CLAUDE.md §十二）：v8.2.0~8.2.6 的 notifyUpdateByEmail 通道按
 * 「每设备×每版本」建 [新版本通知] Issue——12h 实测 100 条（占当期 35%）。
 * v8.2.7 已移除该通道（客户端不再产生）；本脚本清理存量：
 *   · 仅处理标题以「[新版本通知]」开头的 open Issue；
 *   · 关闭（非删除）+ 一行说明评论（指向 v8.2.7 变更）；
   · 幂等：已关闭的不再动；意见反馈/引擎日志/E2E 一律不碰。
 *
 * 用法：
 *   node scripts/cleanup-update-notify-issues.mjs            # DRY-RUN（默认）
 *   node scripts/cleanup-update-notify-issues.mjs --apply    # 实际执行
 */
import { getGhToken } from "./gh-token.mjs";

const REPO = "xiaobaiba999/Skip-Ad";
const APPLY = process.argv.includes("--apply");
const TOKEN = getGhToken();
if (!TOKEN) { console.error("NO TOKEN"); process.exit(1); }
const H = {
  Authorization: `token ${TOKEN}`,
  Accept: "application/vnd.github+json",
  "User-Agent": "skip-ad-cleanup",
};

const COMMENT =
  "该通知通道已于 v8.2.7 移除（[新版本通知] 按设备×版本各建一条，实测造成 Issue 洪水）——" +
  "新版本提醒由 App 内顶部横幅承担，Issue 流只保留引擎日志与用户反馈两类记录。本 Issue 自动归档。";

async function gh(path, init) {
  const r = await fetch(`https://api.github.com${path}`, { headers: H, ...init });
  if (!r.ok) {
    console.error(`✗ ${init?.method || "GET"} ${path} → ${r.status} ${(await r.text()).slice(0, 120)}`);
    return null;
  }
  return r.status === 204 ? true : r.json();
}

let closed = 0, skipped = 0, failed = 0;
for (let page = 1; page <= 15; page++) {
  const batch = await gh(`/repos/${REPO}/issues?state=open&per_page=100&page=${page}&sort=created&direction=desc`);
  if (!batch || !batch.length) break;
  const targets = batch.filter((i) => !i.pull_request && i.title.startsWith("[新版本通知]"));
  if (targets.length === 0 && batch.length < 100) break;
  for (const i of targets) {
    if (!APPLY) { console.log(`DRY #${i.number} ${i.title.slice(0, 60)}`); skipped++; continue; }
    const c = await gh(`/repos/${REPO}/issues/${i.number}/comments`, {
      method: "POST",
      body: JSON.stringify({ body: COMMENT }),
    });
    const cl = await gh(`/repos/${REPO}/issues/${i.number}`, {
      method: "PATCH",
      body: JSON.stringify({ state: "closed", state_reason: "not_planned" }),
    });
    if (c !== null && cl !== null) { closed++; if (closed % 20 === 0) console.log(`…closed ${closed}`); }
    else failed++;
  }
}
console.log(APPLY ? `done: closed=${closed} failed=${failed}` : `dry-run: would close=${skipped}`);
