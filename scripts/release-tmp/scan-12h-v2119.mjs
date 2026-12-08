// 12h 扫描（2026-12-08 用户指令：扫描 12 小时反馈与日志，豆瓣跳不过修复）
// 匿名版：token 三级链全空（沙箱重置丢失，upload/ 暂存 token 均已 401 失效）
// —— 公开仓 Skip-Ad 匿名只读（60/h 限额，预算内），窗口：2026-12-07T13:54:00Z → now
import { writeFileSync, mkdirSync } from "node:fs";

const SINCE = process.argv[2] || "2026-12-07T13:54:00Z";
const OUT = "reports/issue-parse-12h-v2119";
mkdirSync(OUT, { recursive: true });
const H = { Accept: "application/vnd.github+json", "User-Agent": "skip-ad-scan-anon" };

async function page(p) {
  const u = `https://api.github.com/repos/xiaobaiba999/Skip-Ad/issues?state=all&per_page=100&page=${p}&sort=created&direction=desc`;
  const r = await fetch(u, { headers: H });
  if (r.status !== 200) { console.log("HTTP", r.status, "page", p); process.exit(1); }
  return r.json();
}

const picked = [];
let apiCalls = 1;
for (let p = 1; p <= 4; p++) {
  const arr = await page(p);
  if (p > 1) apiCalls++;
  if (!arr.length) break;
  let beyond = 0;
  for (const it of arr) {
    if ("pull_request" in it) continue;
    if (it.created_at < SINCE) { beyond++; continue; }
    picked.push(it);
  }
  if (beyond >= arr.length - 5) break;
}

picked.sort((a, b) => (a.created_at < b.created_at ? 1 : -1));
console.log(`窗口 ${SINCE} → 现在，共 ${picked.length} 条 issue（API 调用 ${apiCalls} 次）：\n`);
const stats = {};
for (const it of picked) {
  const t = it.title;
  const kind = t.includes("[引擎日志]") ? "自动日志"
    : t.includes("[手动上传]") ? "手动上传"
    : t.includes("[意见反馈]") ? "意见反馈"
    : t.includes("[新版本通知]") ? "新版本通知"
    : t.includes("E2E") ? "E2E"
    : "其他";
  stats[kind] = (stats[kind] || 0) + 1;
  console.log(`#${it.number} [${it.state}] ${it.created_at} ${kind} :: ${t.slice(0, 96)}`);
}
console.log("\n分类统计:", JSON.stringify(stats, null, 2));
writeFileSync(`${OUT}/issues.jsonl`, picked.map(i => JSON.stringify({ number: i.number, state: i.state, title: i.title, created_at: i.created_at, comments: i.comments, user: i.user?.login, body: i.body })).join("\n"));
console.log(`\n落盘 ${OUT}/issues.jsonl`);
