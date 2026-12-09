#!/usr/bin/env node
/**
 * gen-replies-json.mjs — 反馈回复数据文件生成器（v2.1.21 反馈回复提速通道）
 * ══════════════════════════════════════════════════════════════════════════
 * 用户指令（2026-12-08）：「优化我们回复的反馈信息的排版和显示速度，不要
 * 被国内外节点所影响」——客户端反馈回复数据源从「GitHub Search 全库检索」
 * 迁移为「Gitee/GitHub extras 分支按设备号分文件」（replies/<device>.json，
 * 国内直连秒级）。本脚本从 GitHub Issue 全库提取每设备的官方回复，生成
 * per-device JSON 文件到 fonts-dist/extras/replies/（由 push-extras-branch.sh
 * 推送双远端）。
 *
 * 收录规则（与客户端 FeedbackReplies.filterIssues/pickOfficialReplies 同口径）：
 *   · type=feedback 全收（无回复也收——用户要看「已收到，暂无回复」状态）；
 *   · type=engine-log 仅收有官方回复的（author_association ∈
 *     OWNER/COLLABORATOR/MEMBER；社区评论不算——与客户端过滤一致）；
 *   · 每条 Issue 回录取最近 2 条（旧→新）；正文截 600（客户端同限）；
 *   · 展示类型 = 机器区 fbType（缺失回落「意见反馈」）。
 *
 * 输出形态（客户端 FeedbackReplies.parseDeviceReplies 契约）：
 *   { "v": 1, "updated": "<ISO>", "items": [
 *       { "n": <issue号>, "t": "<标题>", "ty": "<展示类型>",
 *         "at": "<created ISO>", "url": "<issue 链接>",
 *         "r": [ { "b": "<回复正文>", "a": "<回复 ISO>" } ] } ] }
 *
 * 发布铁律（§六.9 答复纪律联动）：每轮答复用户 Issue 之后必须重跑本脚本 +
 * push-extras-branch.sh——否则用户在卫士内看到的回复数据停留在上一轮。
 *
 * 用法：node scripts/gen-replies-json.mjs [--out fonts-dist/extras/replies]
 * 凭据：~/.config/skip-ad/gh-token（运维令牌）或 GITHUB_TOKEN 环境变量。
 */
import { writeFileSync, mkdirSync, rmSync, readdirSync, statSync } from "node:fs";
import { readFileSync } from "node:fs";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = join(dirname(fileURLToPath(import.meta.url)), "..");
const REPO = "xiaobaiba999/Skip-Ad";
const OUT_DIR = join(ROOT, process.argv.includes("--out")
  ? process.argv[process.argv.indexOf("--out") + 1]
  : "fonts-dist/extras/replies");

function token() {
  if (process.env.GITHUB_TOKEN) return process.env.GITHUB_TOKEN.trim();
  try { return readFileSync(join(process.env.HOME, ".config/skip-ad/gh-token"), "utf8").trim(); }
  catch { throw new Error("缺少 GitHub 凭据：GITHUB_TOKEN 或 ~/.config/skip-ad/gh-token"); }
}

const TOKEN = token();
async function api(path) {
  const res = await fetch(`https://api.github.com${path}`, {
    headers: {
      Authorization: `token ${TOKEN}`,
      Accept: "application/vnd.github+json",
      "User-Agent": "adshield-release-bot",
    },
  });
  const remaining = res.headers.get("x-ratelimit-remaining");
  if (!res.ok) throw new Error(`API ${res.status} ${path}（剩余配额 ${remaining}）`);
  return res.json();
}

/* 机器区解析（与 FeedbackReplies.markerType/markerField 同口径） */
function marker(body) {
  const start = body.indexOf("<!-- skip-ad-record:");
  if (start < 0) return null;
  const seg = body.slice(start, start + 300);
  const type = seg.includes('"type":"feedback"') ? "feedback"
    : seg.includes('"type":"engine-log"') ? "engine-log" : null;
  if (!type) return null;
  let device = null;
  const dm = /"device":"([0-9a-f]{8})"/.exec(seg);
  if (dm) device = dm[1];
  let fbType = null;
  const fm = /"fbType":"([^"]*)"/.exec(seg);
  if (fm && fm[1]) fbType = fm[1];
  return { type, device, fbType };
}

async function main() {
  console.log("▶ 拉取 Issue 全库（state=all，含已关闭——历史答复不丢）…");
  const issues = [];
  for (let page = 1; page <= 40; page++) {
    const batch = await api(`/repos/${REPO}/issues?state=all&per_page=100&page=${page}&sort=created&direction=desc`);
    if (!Array.isArray(batch) || batch.length === 0) break;
    issues.push(...batch);
    if (batch.length < 100) break;
    if (page % 5 === 0) console.log(`  …已拉 ${issues.length} 条`);
  }
  console.log(`  共 ${issues.length} 条（含 PR——稍后剔除）`);

  const devices = new Map(); // device -> items[]
  const OFFICIAL = new Set(["OWNER", "COLLABORATOR", "MEMBER"]);
  let repliedIssues = 0;

  for (const it of issues) {
    if (it.pull_request) continue; // PR 剔除（与客户端一致）
    if (!it.body) continue;
    const m = marker(it.body);
    if (!m || !m.device) continue;

    let officialReplies = [];
    if (it.comments > 0) {
      try {
        const comments = await api(`/repos/${REPO}/issues/${it.number}/comments?per_page=30`);
        officialReplies = comments
          .filter(c => OFFICIAL.has(c.author_association))
          .slice(-2) // 最近 2 条（旧→新——与客户端 takeLast 同口径）
          .map(c => ({
            b: String(c.body || "").slice(0, 600),
            a: c.created_at || "",
          }))
          .filter(r => r.b.trim().length > 0);
      } catch (e) {
        console.warn(`  ⚠ #${it.number} 评论拉取失败：${e.message}（该条跳过回复，保留条目）`);
      }
    }

    // 收录判定（与客户端 filterIssues 同口径；engine-log 进一步收紧为
    // 「有官方回复才收」——生成侧一次到位，客户端 404 语义即「无记录」）
    if (m.type === "engine-log" && officialReplies.length === 0) continue;
    if (m.type !== "feedback" && m.type !== "engine-log") continue;

    const item = {
      n: it.number,
      t: it.title || "",
      ty: m.type === "feedback" ? (m.fbType || "意见反馈") : m.type,
      at: it.created_at || "",
      url: it.html_url || `https://github.com/${REPO}/issues/${it.number}`,
      r: officialReplies,
    };
    if (!devices.has(m.device)) devices.set(m.device, []);
    devices.get(m.device).push(item);
    if (officialReplies.length > 0) repliedIssues++;
  }

  // 每设备：number 倒序 + 取最近 6 条（与客户端 MAX_ITEMS 一致）
  const updated = new Date().toISOString();
  rmSync(OUT_DIR, { recursive: true, force: true });
  mkdirSync(OUT_DIR, { recursive: true });
  let total = 0;
  for (const [device, items] of devices) {
    items.sort((a, b) => b.n - a.n);
    const payload = { v: 1, updated, items: items.slice(0, 6) };
    writeFileSync(join(OUT_DIR, `${device}.json`), JSON.stringify(payload));
    total++;
  }
  console.log(`✓ 生成 ${total} 个设备文件（含官方回复的 Issue：${repliedIssues} 条）→ ${OUT_DIR}`);

  // 自检：抽样验证 JSON 可解析 + v 字段
  const files = readdirSync(OUT_DIR);
  if (files.length > 0) {
    const probe = JSON.parse(readFileSync(join(OUT_DIR, files[0]), "utf8"));
    if (probe.v !== 1 || !Array.isArray(probe.items)) throw new Error("自检失败：输出形态不符");
    console.log(`✓ 自检通过（样本 ${files[0]}：${probe.items.length} 条目）`);
  }
}

main().catch(e => { console.error(`✗ ${e.message}`); process.exit(1); });
