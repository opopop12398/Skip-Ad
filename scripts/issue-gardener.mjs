#!/usr/bin/env bun
/**
 * v8.1.8 issue-gardener：引擎日志 Issue 归并规整（用户指令「issue 大量涌入新日志，规整优化」）。
 *
 * 背景：v8.1.6 起自动日志已 72h 一次 + 同设备归并更新（PATCH），但存量旧版客户端
 * （≤v8.1.3）仍每 8 小时新建 [引擎日志] Issue（12h 窗口实测 114 个新建）。
 * 本脚本按设备签名分组归并：每组保留最新一条 open，其余关闭并留归并评论 + 升级引导。
 *
 * 设备签名（优先级）：
 *   1. 标题「· 设备 xxxxxxxx」（v8.1.4+）→ dev:xxx
 *   2. 正文「- 上传设备号: xxxxxxxx」（v8.1.4+）→ dev:xxx
 *   3. 标题机型（旧版无设备号）→ model:机型 —— 仅关闭超过 24h 的旧项（防同机型不同用户误伤）
 *
 * 安全边界：
 *   · 只处理标题含「[引擎日志]」的 open Issue（意见反馈/手动上传/E2E-TEST 一律不动）；
 *   · 关闭非删除：正文保留可查，评论指向保留项；
 *   · 幂等：重复运行无新增动作。
 *
 * 用法：
 *   bun run scripts/issue-gardener.mjs            # DRY-RUN（默认，仅打印计划）
 *   bun run scripts/issue-gardener.mjs --apply    # 实际执行关闭+评论
 *   GITHUB_TOKEN 环境变量优先（GitHub Actions 内置）；否则回落 scripts/gh-token.mjs。
 */
import { getGhToken } from "./gh-token.mjs";

const REPO = "xiaobaiba999/Skip-Ad";
const APPLY = process.argv.includes("--apply");
const TOKEN = process.env.GITHUB_TOKEN || getGhToken();
const H = {
  "Authorization": `token ${TOKEN}`,
  "Accept": "application/vnd.github+json",
  "User-Agent": "skip-ad-issue-gardener",
};

async function gh(path, init) {
  const r = await fetch(`https://api.github.com${path}`, { headers: H, ...init });
  if (!r.ok) {
    console.error(`✗ ${init?.method || "GET"} ${path} → ${r.status} ${(await r.text()).slice(0, 120)}`);
    return null;
  }
  return r.status === 204 ? true : r.json();
}

// ── 1. 拉取全部 open 的 [引擎日志] issue ──
const all = [];
for (let page = 1; page <= 20; page++) {
  const batch = await gh(`/repos/${REPO}/issues?state=open&per_page=100&page=${page}&sort=created&direction=desc`);
  if (!batch || !batch.length) break;
  for (const i of batch) {
    if (i.pull_request) continue;
    if (!i.title.includes("[引擎日志]")) continue;
    all.push(i);
  }
  if (batch.length < 100) break;
}
console.log(`open 的 [引擎日志] issue：${all.length} 个`);

// ── 2. 设备签名分组 ──
const groups = new Map(); // sig → [{number, created_at, title}]
for (const i of all) {
  const t = i.title;
  const body = i.body || "";
  let sig = null;
  const mTitle = t.match(/设备 ([0-9a-f]{8})/);
  const mBody = body.match(/- 上传设备号: ([0-9a-f]{8})/);
  if (mTitle) sig = `dev:${mTitle[1]}`;
  else if (mBody) sig = `dev:${mBody[1]}`;
  else {
    // 旧版：机型（[引擎日志][v8.1.3] Redmi 23117RK66C（8小时自动））
    const mModel = t.match(/^\[引擎日志\]\[v[\d.]+\]\s*(.+?)（/);
    if (mModel) sig = `model:${mModel[1].trim()}`;
    else sig = `raw:${t}`; // 异常标题：不合并，各自独立
  }
  if (!groups.has(sig)) groups.set(sig, []);
  groups.get(sig).push({ number: i.number, created_at: i.created_at, title: t });
}

// ── 3. 归并计划 ──
const now = Date.now();
const actions = []; // {number, keep, reason}
for (const [sig, list] of groups) {
  if (sig.startsWith("raw:")) continue;
  if (list.length < 2) continue;
  list.sort((a, b) => (a.created_at < b.created_at ? 1 : -1)); // 新→旧
  const keep = list[0];
  for (const item of list.slice(1)) {
    const ageH = (now - new Date(item.created_at).getTime()) / 3600_000;
    // 旧版机型签名：24h 内的新建不关（防同机型不同用户误伤——它们会在下一轮成为最新或被归并）
    if (sig.startsWith("model:") && ageH < 24) continue;
    actions.push({ number: item.number, keep: keep.number, sig, ageH: ageH.toFixed(1) });
  }
}

if (actions.length === 0) {
  console.log("无需归并（全部设备组均只有一条 open）。完成。");
  process.exit(0);
}
console.log(`归并计划：关闭 ${actions.length} 个（涉及 ${new Set(actions.map(a => a.sig)).size} 个设备/机型组）`);
for (const a of actions.slice(0, 20)) console.log(`  #${a.number} (${a.ageH}h) → 保留 #${a.keep} [${a.sig}]`);
if (actions.length > 20) console.log(`  …共 ${actions.length} 条`);

if (!APPLY) {
  console.log("\nDRY-RUN：未执行任何变更。加 --apply 实际执行。");
  process.exit(0);
}

// ── 4. 执行：评论 + 关闭 ──
let ok = 0, fail = 0;
for (const a of actions) {
  const comment =
    `🧹 **日志归并**：同一设备/机型的自动日志已归并至 #${a.keep}（保留最新一条，历史正文仍在彼处与本 Issue 评论区可见）。\n\n` +
    `本 Issue 由旧版客户端产生（每 8 小时新建一条）。v8.1.6 起已改为 **72 小时一次 + 同设备归并更新**（同一设备固定一条 Issue 持续更新），升级后不再堆积：\n` +
    `https://github.com/xiaobaiba999/Skip-Ad/releases/latest`;
  const commented = await gh(`/repos/${REPO}/issues/${a.number}/comments`, {
    method: "POST",
    body: JSON.stringify({ body: comment }),
  });
  const closed = commented
    ? await gh(`/repos/${REPO}/issues/${a.number}`, {
        method: "PATCH",
        body: JSON.stringify({ state: "closed", state_reason: "completed" }),
      })
    : null;
  if (closed) ok++;
  else fail++;
  await new Promise(r => setTimeout(r, 350)); // 温和限速
}
console.log(`\n完成：关闭 ${ok} 个，失败 ${fail} 个。`);
process.exit(fail > 0 ? 1 : 0);
