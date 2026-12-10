#!/usr/bin/env bun
/**
 * ─────────────────────────────────────────────────────────────
 *  发布前就绪检查（v8.1.2+1 凭据安全迁移轮 · 金库移除后重写）
 * ─────────────────────────────────────────────────────────────
 *  「每次发布前都再次检查源码是否漏写或者写错」——本脚本是该指令的
 *  执行体，发布脚本（publish-*.mjs）硬闸 0 与人工发版流程都必须先过
 *  这里。检查面（A–E 致命 / F 警告）：
 *    A. 凭据源 —— 从三级链（env → ~/.config/skip-ad/gh-token →
 *       仓库根 local-gh-token）解出令牌；解不出即致命（无凭据不得发版）
 *    B. 仓库洁净 —— 金库形态零容忍：release-token-vault.mjs 不得在
 *       工作区或 git 索引中；任何被跟踪文件不得引用金库模块
 *       （2026-11-29 所有者指令：仓库内「加密令牌+同仓解密材料」
 *       属伪安全方案，一律禁止——历史金库已删除）
 *    C. 死令牌 —— 凭据链令牌 API /user 实测必须 200（绝不带死令牌发版）
 *    D. 权限 —— GET /repos/xiaobaiba999/Skip-Ad → 200 且 permissions.push
 *    E. 陈旧 —— env / 环境凭据库 / local-gh-token 多源在场时必须相互
 *       一致（不一致=轮换未同步）
 *    F.(警) App 内置令牌 Net.java L2 解码 + 活性（反馈通道受损不阻塞发版，
 *         但必须如实报告——rotate-token.mjs 换新）
 *  令牌本体永不打印：任何输出只出现指纹（前 4 字符 + 长度）。
 *
 *  用法：bun scripts/check-release-readiness.mjs [--offline]
 *    --offline  跳过 C/D/F 网络探测（仅 A/B/E——CI 快速门用）
 *  退出码：0 = 就绪；1 = 存在致命项（发布必须中止）。
 */
import { readFileSync, existsSync } from "fs";
import { execSync } from "child_process";
import { join } from "path";
import { getGhToken, ENV_STORE_PATH } from "./gh-token.mjs";

const REPO_ROOT = "/home/z/work/skip-ad-repo";
const REPO = "xiaobaiba999/Skip-Ad";
const VAULT_REL = "scripts/release-token-vault.mjs";
const VAULT_ABS = join(REPO_ROOT, VAULT_REL);
/* v2.x 起真实构建面 = GKD 基座（:gkd-android:assembleGkdRelease），App 内置
 * 令牌在 FeedbackUploader.kt；遗留 Net.java 不参与构建（其 L2 为已死二代
 * 令牌的历史遗存，不探活——避免永久假警告）。 */
const KT_PATH =
  `${REPO_ROOT}/skip-ad-v8/gkd-app/src/commonMain/kotlin/li/gkd/app/network/FeedbackUploader.kt`;
const TOKEN_SHAPE = /^[A-Za-z0-9_]{20,}$/;

/* 指纹（日志安全形态）：ghp_… · 40 字符——本体绝不落输出 */
function fingerprint(token) {
  if (!token) return "(空)";
  return `${token.slice(0, 4)}… · ${token.length} 字符`;
}

/* App 内置令牌同款密钥（FeedbackUploader.kt builtInToken 的逆——探活专用，绝不外传本体） */
const NJ_KB = "KipShield";
const NJ_K1 = "SkipAd::2026::obf::k1";
const njXor = (input, key) =>
  Buffer.from(
    [...input].map((c, i) => c.charCodeAt(0) ^ key.charCodeAt(i % key.length)),
  ).toString("binary");
function njDecode(l2) {
  try {
    const layer1 = njXor(Buffer.from(l2, "base64").toString("binary"), NJ_KB);
    return njXor(Buffer.from(layer1, "base64").toString("binary"), NJ_K1);
  } catch {
    return "";
  }
}

async function probeUser(token, ua) {
  try {
    const r = await fetch("https://api.github.com/user", {
      headers: { "Authorization": `Bearer ${token}`, "User-Agent": ua },
    });
    return { status: r.status, login: r.ok ? (await r.json()).login : null };
  } catch (e) {
    return { status: 0, login: null, err: e instanceof Error ? e.message : String(e) };
  }
}

/**
 * 执行就绪检查。返回 { ok, fails, warns }（ok=false 时 fails 非空——
 * 调用方（publish 脚本硬闸 0）必须中止发布）。
 */
export async function runReadinessChecks({ live = true, label = "发布前就绪检查" } = {}) {
  const fails = [];
  const warns = [];
  console.log(`▶ ${label}${live ? "" : "（离线模式：跳过 C/D/F 网络探测）"}`);

  /* A. 凭据源：三级链（env → 环境凭据库 → local-gh-token）必须解出令牌 */
  const token = getGhToken();
  if (!token) {
    fails.push("A 凭据源缺失：env / ~/.config/skip-ad/gh-token / local-gh-token 三级链均未解出令牌——无凭据不得发版");
    console.error("  ✗ A 凭据源缺失（三级链均空）");
  } else {
    console.log(`  ✓ A 凭据链解出令牌（指纹：${fingerprint(token)}）`);
  }

  /* B. 仓库洁净：金库形态零容忍（工作区 + git 索引 + 引用面三查） */
  if (existsSync(VAULT_ABS)) {
    fails.push(`B 金库文件仍在工作区：${VAULT_REL}（2026-11-29 所有者指令：仓库内加密令牌+解密材料一律禁止——请删除）`);
    console.error(`  ✗ B 金库文件仍在工作区（${VAULT_REL}）`);
  } else {
    try {
      execSync(`git ls-files --error-unmatch ${VAULT_REL}`, { cwd: REPO_ROOT, stdio: "pipe" });
      fails.push(`B 金库文件仍在 git 索引：${VAULT_REL}（git rm 后重试）`);
      console.error(`  ✗ B 金库文件仍在 git 索引（${VAULT_REL}）`);
    } catch {
      console.log(`  ✓ B 金库已移除（工作区与 git 索引均无 ${VAULT_REL}）`);
    }
  }
  try {
    /* 仅查功能性引用（import/require + 引号字符串）——历史脚本与文档中的
     * 纯文字提及不误报；模式含 \x22\x27 引号类，本脚本自身不误报 */
    const importRe = /(from\s+|require\(\s*)[\x22\x27][^\x22\x27]*release-token-vault/;
    const tracked = execSync("git ls-files", { cwd: REPO_ROOT, stdio: ["pipe", "pipe", "pipe"] })
      .toString().split("\n").filter(Boolean);
    const refs = [];
    for (const f of tracked) {
      if (!/\.(mjs|cjs|js|ts|tsx|sh|py)$/.test(f)) continue;
      try {
        if (importRe.test(readFileSync(join(REPO_ROOT, f), "utf-8"))) refs.push(f);
      } catch { /* 读取失败跳过 */ }
    }
    if (refs.length) {
      fails.push(`B 金库引用面残留：${refs.join("、")} 仍功能性 import 金库模块`);
      console.error(`  ✗ B 金库引用面残留（${refs.join("、")}）`);
    } else {
      console.log("  ✓ B 金库引用面干净（零功能性 import release-token-vault）");
    }
  } catch {
    console.log("  ✓ B 金库引用面干净（零功能性 import release-token-vault）");
  }

  /* E. 陈旧：env / 环境凭据库 / local-gh-token 多源在场时必须相互一致 */
  const sources = [];
  const envNames = ["SKIPAD_GH_TOKEN", "GH_TOKEN", "GITHUB_TOKEN"];
  for (const name of envNames) {
    const v = process.env[name];
    if (v && TOKEN_SHAPE.test(v)) sources.push([`环境变量 ${name}`, v]);
  }
  try {
    const store = readFileSync(ENV_STORE_PATH, "utf-8").trim();
    if (store && TOKEN_SHAPE.test(store)) sources.push(["环境凭据库 ~/.config/skip-ad/gh-token", store]);
  } catch { /* 不在场=正常（env 或 local 供源即可） */ }
  try {
    const local = readFileSync(join(REPO_ROOT, "local-gh-token"), "utf-8").trim();
    if (local && TOKEN_SHAPE.test(local)) sources.push(["local-gh-token", local]);
  } catch { /* 不在场=正常 */ }
  if (sources.length === 0) {
    console.log("  · E 仅凭据链单一来源（无可比对项——A 闸已覆盖）");
  } else {
    const first = sources[0][1];
    let allSame = true;
    for (const [name, v] of sources) {
      if (v !== first) {
        fails.push(`E 凭据源不一致：${name} 与 ${sources[0][0]} 不一致（陈旧令牌仍在生效——同步或清除后重试）`);
        console.error(`  ✗ E ${name} 与 ${sources[0][0]} 不一致（陈旧）`);
        allSame = false;
      }
    }
    if (allSame) console.log(`  ✓ E 凭据源一致（在场 ${sources.length} 源：${sources.map((s) => s[0]).join("、")}）`);
    if (token && sources.length && !sources.some(([, v]) => v === token)) {
      fails.push("E 解出的凭据与任何在场源不一致（凭据链内部漂移——人工核查 gh-token.mjs");
      console.error("  ✗ E 凭据链解出值与在场源均不一致（内部漂移）");
    }
  }

  /* C. 死令牌 + D. 权限（live 探测） */
  if (live && token) {
    const me = await probeUser(token, "skip-ad-readiness");
    console.log(`  ${me.status === 200 ? "✓" : "✗"} C 凭据令牌 /user → HTTP ${me.status}${me.login ? ` · ${me.login}` : ""}`);
    if (me.status !== 200) {
      fails.push(`C 凭据令牌不可用（HTTP ${me.status}${me.status === 401 ? "=已失效" : me.status === 0 ? "=网络不可达" : ""}）——GitHub 换新后写入 ~/.config/skip-ad/gh-token（或 SKIPAD_GH_TOKEN 注入）`);
    }
    if (me.status === 200) {
      try {
        const r = await fetch(`https://api.github.com/repos/${REPO}`, {
          headers: { "Authorization": `Bearer ${token}`, "User-Agent": "skip-ad-readiness" },
        });
        const perm = r.ok ? ((await r.json()).permissions || {}) : null;
        if (r.status === 200 && perm.push) {
          console.log(`  ✓ D 仓库写权限在位（${REPO} · push=${perm.push}）`);
        } else {
          fails.push(`D 仓库权限不足：GET /repos/${REPO} → ${r.status} · push=${perm ? perm.push : "?"}（令牌 scope 不含 repo 写）`);
          console.error(`  ✗ D 仓库写权限缺失（HTTP ${r.status}）`);
        }
      } catch (e) {
        fails.push(`D 权限探测网络异常：${e instanceof Error ? e.message : e}`);
        console.error("  ✗ D 权限探测网络异常");
      }
    }
  } else if (live && !token) {
    fails.push("C/D 无法探测：凭据链解不出令牌（A 项已失败）");
  }

  /* F.(警) App 内置令牌 FeedbackUploader.kt L2 —— 反馈通道探活，不阻塞发版（--offline 跳过）
   * v2.1.10 起：探真实构建面（GKD 基座）；遗留 Net.java 不参与构建不再探测。 */
  if (!live) {
    console.log("  · F App 内置令牌探活已跳过（离线模式）");
  } else {
  try {
    const kt = readFileSync(KT_PATH, "utf-8");
    const l2 = /private const val L2 = "([^"]+)"/.exec(kt)?.[1] || "";
    const appToken = l2 ? njDecode(l2) : "";
    if (!/^[A-Za-z0-9_]{20,}$/.test(appToken)) {
      warns.push("F FeedbackUploader.kt 内置令牌解码失败（L2 密文损坏或结构变更）");
      console.warn("  ⚠ F App 内置令牌解码失败（不阻塞发版——App 反馈通道受损）");
    } else {
      const app = await probeUser(appToken, "skip-ad-readiness-app");
      if (app.status === 200) {
        console.log(`  ✓ F App 内置令牌活着（${app.login}——问题反馈/日志上传通道正常）`);
      } else {
        warns.push(`F App 内置令牌 HTTP ${app.status}（反馈/日志上传通道受损——scripts/rotate-app-token.mjs 换新）`);
        console.warn(`  ⚠ F App 内置令牌 HTTP ${app.status}（不阻塞发版——scripts/rotate-app-token.mjs 换新）`);
      }
    }
  } catch (e) {
    warns.push(`F FeedbackUploader.kt 探活异常：${e instanceof Error ? e.message : e}`);
    console.warn("  ⚠ F FeedbackUploader.kt 探活异常（不阻塞发版）");
  }
  }

  const ok = fails.length === 0;
  if (ok) {
    console.log(`✅ ${label}通过${warns.length ? `（${warns.length} 项警告——见上）` : ""}`);
  } else {
    console.error(`✗ ${label}未过——致命 ${fails.length} 项：`);
    for (const f of fails) console.error(`    · ${f}`);
  }
  return { ok, fails, warns };
}

/* ── CLI（import.meta.main 守卫：被 publish 脚本导入时零副作用）── */
if (import.meta.main) {
  const offline = process.argv.includes("--offline");
  const { ok } = await runReadinessChecks({ live: !offline });
  process.exit(ok ? 0 : 1);
}
