// 5h 扫描（2026-12-07 用户指令：扫 5 小时反馈和日志）
// 窗口：2026-12-07T01:56:00Z → now（脚本运行时刻）
import { getGhToken } from "../gh-token.mjs";
import { writeFileSync, mkdirSync } from "node:fs";

const token = getGhToken();
if (!token) { console.log("NO TOKEN"); process.exit(1); }
const H = { Authorization: `Bearer ${token}`, Accept: "application/vnd.github+json", "User-Agent": "skip-ad-scan" };
const SINCE = process.argv[2] || "2026-12-07T01:56:00Z";
const OUT = "reports/issue-parse-5h-v218";
mkdirSync(OUT, { recursive: true });

async function page(repo, p) {
  const u = `https://api.github.com/repos/${repo}/issues?state=all&per_page=100&page=${p}&sort=created&direction=desc`;
  const r = await fetch(u, { headers: H });
  if (r.status !== 200) { console.log("HTTP", r.status, repo, p); process.exit(1); }
  return r.json();
}

// Skip-Ad-Logs = 自动日志 + 手动上传 + 反馈；Skip-Ad = 用户反馈主仓
const repos = ["xiaobaiba999/Skip-Ad"];
const picked = [];
for (const repo of repos) {
  for (let p = 1; p <= 4; p++) {
    const arr = await page(repo, p);
    if (!arr.length) break;
    let beyond = 0;
    for (const it of arr) {
      if ("pull_request" in it) continue;
      if (it.created_at < SINCE) { beyond++; continue; }
      picked.push({ repo: repo.split("/")[1], ...it });
    }
    if (beyond >= arr.length - 5) break; // 全页老于窗口，停
  }
}

picked.sort((a, b) => (a.created_at < b.created_at ? 1 : -1));
console.log(`窗口 ${SINCE} → 现在，共 ${picked.length} 条 issue：\n`);
const stats = {};
for (const it of picked) {
  const t = it.title;
  const kind = t.includes("[引擎日志]") ? "8h/72h自动日志"
    : t.includes("[手动上传]") ? "手动上传"
    : t.includes("[意见反馈]") ? "意见反馈"
    : t.includes("[新版本通知]") ? "新版本通知"
    : t.includes("E2E") ? "E2E"
    : "其他";
  stats[kind] = (stats[kind] || 0) + 1;
  console.log(`#${it.number} [${it.state}] ${it.created_at} ${it.repo} ${kind} :: ${t.slice(0, 90)}`);
}
console.log("\n分类统计:", JSON.stringify(stats, null, 2));
writeFileSync(`${OUT}/issues.jsonl`, picked.map(i => JSON.stringify({ repo: i.repo, number: i.number, state: i.state, title: i.title, created_at: i.created_at, comments: i.comments, user: i.user?.login, body: i.body })).join("\n"));
console.log(`\n落盘 ${OUT}/issues.jsonl`);
