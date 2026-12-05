#!/usr/bin/env bun
/**
 * App 内置令牌轮换工具（v2.1.10 起 · 真实构建面 = GKD 基座 FeedbackUploader.kt）。
 *
 * 背景：v2.x 起正式构建为 skip-ad-v8（:gkd-android:assembleGkdRelease），
 * 内置令牌消费方是 FeedbackUploader.kt 的 L2 常量（createIssue / updateIssue /
 * putDeviceLogFile 三通道共用）。遗留 Net.java（android-app/src/…）不参与
 * 构建——其 L2 轮换由 legacy rotate-token.mjs 管，与本工具无关。
 *
 * 令牌分离架构（v2.1.10 定案 · CLAUDE.md §三十四）：
 *   · App 提交令牌（本工具轮换的）——只用于设备端建 Issue/归并 PATCH/日志
 *     PUT。与运维令牌（~/.config/skip-ad/gh-token，push/Release 用）物理分离：
 *     设备日志洪水触发二级限流时，被封的只是提交令牌，运维通道不受牵连
 *     （12-03 事故教训：共享令牌被连坐封禁 ~24h，发版运维全断）。
 *
 * 输入：仓库根 local-app-token（gitignore local-* 管辖 · 建议 600）。
 * 硬闸：形态（ghp_/github_pat_）→ /user 200 + scope 含 repo → 原位替换
 * L2 行 → 磁盘回读解码互逆一致。令牌本体永不打印（只出现指纹）。
 *
 * 用法：bun scripts/rotate-app-token.mjs
 */
import { readFileSync, writeFileSync } from "fs";
import { join, dirname } from "path";
import { fileURLToPath } from "url";

const REPO_ROOT = join(dirname(fileURLToPath(import.meta.url)), "..");
const KT_PATH = join(
  REPO_ROOT,
  "skip-ad-v8/gkd-app/src/commonMain/kotlin/li/gkd/app/network/FeedbackUploader.kt",
);
const KB = "KipShield";
const K1 = "SkipAd::2026::obf::k1";

/* 与 FeedbackUploader.kt xorWith 同语义（按字符码异或） */
const xorWith = (input, key) =>
  Buffer.from(
    [...input].map((c, i) => c.charCodeAt(0) ^ key.charCodeAt(i % key.length)),
  ).toString("binary");

/* 编码（builtInToken 的逆）：token → xor K1 → base64 → xor KB → base64 = L2 */
function encodeL2(token) {
  const layer1 = Buffer.from(xorWith(token, K1), "binary").toString("base64");
  return Buffer.from(xorWith(layer1, KB), "binary").toString("base64");
}

/* 解码（与 builtInToken 严格同路径——回读校验用） */
function decodeL2(l2) {
  const layer1 = xorWith(Buffer.from(l2, "base64").toString("binary"), KB);
  return xorWith(Buffer.from(layer1, "base64").toString("binary"), K1);
}

/* ── 取令牌（local-app-token，本体不打印） ── */
let token = "";
try {
  token = readFileSync(join(REPO_ROOT, "local-app-token"), "utf-8").trim();
} catch {
  console.error("✗ 未取得令牌：仓库根 local-app-token 不存在（写入后重试）");
  process.exit(1);
}
if (!/^(ghp_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,})$/.test(token)) {
  console.error(`✗ 令牌形态不符（前缀 ${token.slice(0, 8)}…）——仅接受 ghp_ / github_pat_`);
  process.exit(1);
}
console.log(`[输入] local-app-token · ${token.slice(0, 4)}…（${token.length} 字符，本体不打印）`);

/* ── 硬闸 1：轮换前 API 实测必须活着 ── */
const probe = await fetch("https://api.github.com/user", {
  headers: { Authorization: `Bearer ${token}`, "User-Agent": "skip-ad-rotate-app" },
});
console.log(`[硬闸1] API /user → HTTP ${probe.status}`);
if (probe.status !== 200) {
  console.error("✗ 拒绝轮换：令牌不可用（绝不把死令牌轮进去）");
  process.exit(1);
}
const who = await probe.json();
console.log(`[硬闸1] 身份：${who.login}`);

/* ── 硬闸 1b：classic PAT 必须 repo scope（Issues 写/Contents 写/Refs 写） ── */
const scopes = probe.headers.get("x-oauth-scopes") || "";
console.log(`[硬闸1b] x-oauth-scopes: ${scopes || "（fine-grained：需仓库侧核权限）"}`);
if (scopes && !/(^|\s)repo(\s|$)/.test(scopes)) {
  console.error("✗ 拒绝轮换：classic PAT scope 不含 repo（三通道需要 Issues/Contents/Refs 写）");
  process.exit(1);
}

/* ── 硬闸 2：L2 行在场且唯一 ── */
const src = readFileSync(KT_PATH, "utf-8");
const lines = src.split("\n");
const hitCount = lines.filter((l) => /^\s*private const val L2 = "/.test(l)).length;
if (hitCount !== 1) {
  console.error(`✗ FeedbackUploader.kt 中 L2 声明 ${hitCount} 处（应恰 1 处）——结构变更？`);
  process.exit(1);
}
const idx = lines.findIndex((l) => /^\s*private const val L2 = "/.test(l));

/* ── 轮换：原位替换 L2 密文 ── */
const newL2 = encodeL2(token);
lines[idx] = lines[idx].replace(
  /private const val L2 = "[^"]*"/,
  `private const val L2 = "${newL2}"`,
);
writeFileSync(KT_PATH, lines.join("\n"));

/* ── 硬闸 3：回读互逆校验（从磁盘重读，防止写坏） ── */
const reread = readFileSync(KT_PATH, "utf-8");
const l2Now = /private const val L2 = "([^"]*)"/.exec(reread)?.[1] || "";
const decoded = decodeL2(l2Now);
if (decoded !== token) {
  console.error("✗ 回读解码与输入不一致（互逆性破坏）——立即人工核查 FeedbackUploader.kt");
  process.exit(1);
}
console.log(`[硬闸3] 磁盘回读互逆一致 ✓（L2 密文 ${l2Now.length} 字符）`);
console.log(`\n✅ 轮换完成——后续：release bump → tag -build → GKD_* 构建 → 发布预检 §5.3`);
console.log(`[提示] 发布前强制：bun scripts/check-release-readiness.mjs（F 闸即本令牌探活）`);
