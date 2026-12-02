#!/usr/bin/env node
/**
 * v8.2.10 merge-nvn-issues — [新版本通知] 存量合并进设备总日志 Issue
 *
 * 背景（用户指令 2026-12-02）：「把[新版本通知] 开屏卫士可更新（顶部横幅
 * 已提示）这个日志放到每个用户的总日志去」——通知信息归属该设备的引擎
 * 日志归并 Issue（总日志），不再作为独立 Issue 存在。v8.2.7 起客户端已
 * 不再新建（发现新版本改记引擎事件日志随总日志上传，WebUiBridge.
 * logUpdateFoundOnce）；本脚本清理存量（旧客户端 v8.2.6 及更早产生）：
 *   · 按 body「设备：MODEL · Android X」提取模型 → 匹配该模型最新 open
 *     引擎日志 Issue → 合并为一条评论（每条通知一行）→ 关闭独立通知 Issue；
 *   · 无匹配引擎日志 Issue（该设备从未上传过日志）→ 直接关闭带说明；
 *   · 幂等：仅处理 open；意见反馈/引擎日志/E2E 一律不碰。
 *
 * 用法：
 *   node scripts/merge-nvn-issues.mjs            # DRY-RUN（默认）
 *   node scripts/merge-nvn-issues.mjs --apply    # 实际执行
 */
import { getGhToken } from "./gh-token.mjs";

const REPO = "xiaobaiba999/Skip-Ad";
const APPLY = process.argv.includes("--apply");
const TOKEN = getGhToken();
if (!TOKEN) { console.error("NO TOKEN"); process.exit(1); }
const H = {
  Authorization: `token ${TOKEN}`,
  Accept: "application/vnd.github+json",
  "User-Agent": "skip-ad-nvn-merge",
};

async function gh(path, opts = {}) {
  const r = await fetch(`https://api.github.com/repos/${REPO}/${path}`, {
    ...opts, headers: { ...H, ...(opts.headers || {}) },
  });
  return r;
}

async function listIssues(label, maxPages = 10) {
  const out = [];
  for (let p = 1; p <= maxPages; p++) {
    const r = await gh(`issues?state=open&per_page=100&page=${p}`);
    if (!r.ok) break;
    const items = await r.json();
    if (!Array.isArray(items) || !items.length) break;
    out.push(...items.filter(i => !i.pull_request));
    if (items.length < 100) break;
  }
  return out;
}

function modelOf(body) {
  const m = String(body || "").match(/设备：(.+?) · Android/);
  return m ? m[1].trim() : null;
}

function verOf(title) {
  const m = String(title || "").match(/\[v([\d.]+)\]/);
  return m ? m[1] : "?";
}

(async () => {
  // 1. 全量 open issue（分页）
  const all = await listIssues();
  const nvn = all.filter(i => i.title.startsWith("[新版本通知]"));
  const engineLogs = all.filter(i => i.title.startsWith("[引擎日志]"));
  console.log(`open 总数 ${all.length} · [新版本通知] ${nvn.length} · [引擎日志] ${engineLogs.length}`);

  // 2. 按模型分组
  const byModel = new Map();
  const unmatched = [];
  for (const i of nvn) {
    const model = modelOf(i.body);
    if (!model) { unmatched.push(i); continue; }
    if (!byModel.has(model)) byModel.set(model, []);
    byModel.get(model).push(i);
  }

  // 3. 模型 → 最新 open 引擎日志 Issue
  const engineByModel = new Map();
  for (const e of engineLogs) {
    for (const [model] of byModel) {
      if (e.title.includes(model)) {
        const cur = engineByModel.get(model);
        if (!cur || new Date(e.created_at) > new Date(cur.created_at)) engineByModel.set(model, e);
      }
    }
  }

  let merged = 0, plainClosed = 0, failed = 0;

  // 4. 逐模型合并
  for (const [model, issues] of byModel) {
    const target = engineByModel.get(model);
    const lines = issues
      .sort((a, b) => a.number - b.number)
      .map(i => `- 发现 v${verOf(i.title)}（${i.created_at.slice(0, 16).replace("T", " ")} UTC）`)
      .join("\n");
    if (target) {
      const comment =
        `**[新版本通知] 归档合并（v8.2.10）**——该设备的历史版本发现记录：\n${lines}\n\n` +
        `> 通知信息自 v8.2.7 起随引擎日志一并记录（不再建独立 Issue）；本条为存量归并。`;
      console.log(`DRY merge #${target.number}（${model} × ${issues.length} 条）`);
      if (APPLY) {
        const c = await gh(`issues/${target.number}/comments`, {
          method: "POST", headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ body: comment }),
        });
        if (c.ok) merged += issues.length; else { failed += issues.length; console.error(`  评论失败 #${target.number}: HTTP ${c.status}`); continue; }
      } else merged += issues.length;
    } else {
      console.log(`DRY no-engine-log（${model} × ${issues.length} 条 → 直接关闭）`);
    }
    // 关闭独立通知（无论是否合并到总日志）
    for (const i of issues) {
      if (APPLY) {
        const reason = target
          ? `已合并至该设备的总日志 Issue #${target.number}（v8.2.10 存量归并）。`
          : `该通知通道已退役：新版本发现记录自 v8.2.7 起随引擎日志一并上传（不再建独立 Issue）。本 Issue 自动归档。`;
        // close comment + state closed 一次请求
        const c = await gh(`issues/${i.number}`, {
          method: "PATCH", headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ state: "closed" }),
        });
        if (c.ok) {
          plainClosed++;
          await gh(`issues/${i.number}/comments`, {
            method: "POST", headers: { "Content-Type": "application/json" },
            body: JSON.stringify({ body: reason }),
          }).catch(() => {});
        } else { failed++; console.error(`  关闭失败 #${i.number}: HTTP ${c.status}`); }
      } else plainClosed++;
    }
  }

  // 5. 无设备信息的孤儿通知
  for (const i of unmatched) {
    console.log(`DRY orphan close #${i.number}`);
    if (APPLY) {
      const c = await gh(`issues/${i.number}`, {
        method: "PATCH", headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ state: "closed" }),
      });
      if (c.ok) {
        plainClosed++;
        await gh(`issues/${i.number}/comments`, {
          method: "POST", headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ body: "该通知通道已退役（v8.2.7 起版本发现记录随引擎日志上传，不再建独立 Issue）。本 Issue 自动归档。" }),
        }).catch(() => {});
      } else { failed++; }
    } else plainClosed++;
  }

  console.log(`done: merged=${merged} closedTotal=${plainClosed} failed=${failed} ${APPLY ? "(APPLIED)" : "(DRY-RUN)"}`);
})();
