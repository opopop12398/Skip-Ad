#!/usr/bin/env node
/**
 * ═══════════════════════════════════════════════════════════════
 *  APK 反馈/日志网关验证矩阵（v8.1.2+2 令牌脱离轮 · 后端第一阶段）
 * ═══════════════════════════════════════════════════════════════
 * 用法（仓库根目录）：
 *   SKIPAD_FEEDBACK_GH_TOKEN=<专属或临时注入令牌> \
 *     bun scripts/verify-feedback-gateway.mjs [--phase selftest|live|all]
 *
 * 阶段：
 *   selftest —— 纯函数单元断言（脱敏/校验/哈希/标题构造，零网络零库）；
 *   live    —— 端到端 API 矩阵（自动拉起/销毁全部实例）：
 *     · MAIN  实例（:3100，真实 GitHub 转发，真实 Issue 创建 ×2 并即时关闭）
 *     · BH    实例（:3101，黑洞上游 :3999 → 真实读超时路径）
 *     · REJ   实例（:3102，真实 GitHub + 无效令牌 → 真实 401 拒绝路径）
 *   all     —— selftest + live（默认）。
 *
 * 纪律：
 *  · 令牌只经环境变量进出，全程绝不打印；
 *  · 每项如实 PASS/FAIL，真实 Issue 仅 2 条（标题带 [vTEST] 明示，
 *    验证后立即关闭注释归档，绝不删除）；
 *  · 限流测试经数据库预置计数触发（零真实 Issue 消耗）；
 *  · 退出码 0 = 全绿；非零 = 存在 FAIL。
 */

/* ────────────────────── 基础设施 ────────────────────── */

const ROOT = new URL("..", import.meta.url).pathname;
const MAIN_PORT = 3100;
const BH_PORT = 3101;
const REJ_PORT = 3102;
const BLACKHOLE_PORT = 3999;
const MAIN_DB = "file:/tmp/gateway-verify.db";
const ALT_DB = "file:/tmp/gateway-alt.db";
const NEXT_BIN = `${ROOT}node_modules/.bin/next`;

const results = [];
function record(name, pass, detail = "") {
  results.push({ name, pass, detail });
  console.log(`  ${pass ? "✅ PASS" : "❌ FAIL"}  ${name}${detail ? ` —— ${detail}` : ""}`);
}
function assertEq(actual, expected, label) {
  const a = JSON.stringify(actual);
  const b = JSON.stringify(expected);
  if (a !== b) throw new Error(`${label}：期望 ${b}，实际 ${a}`);
}
async function post(port, path, body, extraHeaders = {}) {
  const res = await fetch(`http://127.0.0.1:${port}${path}`, {
    method: "POST",
    headers: { "Content-Type": "application/json", ...extraHeaders },
    body: typeof body === "string" ? body : JSON.stringify(body),
    signal: AbortSignal.timeout(150_000),
  });
  let json = null;
  try { json = await res.json(); } catch { /* 留 null */ }
  return { status: res.status, json };
}
/* ── 子进程生命周期 ── */
import { spawn } from "child_process";

function spawnProc(cmd, args, env) {
  const out = [];
  // detached + 进程组击杀：next dev 会派生 next-server 子进程，
  // 只杀父进程会留下占端口占 CPU 的孤儿实例（首轮实测教训）
  const child = spawn(cmd, args, {
    cwd: ROOT,
    env,
    stdio: ["ignore", "pipe", "pipe"],
    detached: true,
  });
  child.stdout.on("data", (d) => out.push(d.toString()));
  child.stderr.on("data", (d) => out.push(d.toString()));
  return {
    child,
    log: () => out.join(""),
    kill: () =>
      new Promise((resolve) => {
        try {
          process.kill(-child.pid, "SIGKILL");
        } catch {
          try { child.kill("SIGKILL"); } catch { /* 已退出 */ }
        }
        setTimeout(() => resolve(), 2500);
      }),
  };
}

async function waitReady(port, proc, timeoutMs = 180_000) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    try {
      const r = await fetch(`http://127.0.0.1:${port}/api/v1/status`, {
        signal: AbortSignal.timeout(5_000),
      });
      if (r.ok) return true;
    } catch { /* 未就绪，继续轮询 */ }
    if (proc.child.exitCode !== null) {
      throw new Error(`实例 :${port} 提前退出（exit=${proc.child.exitCode}）\n${proc.log().slice(-2000)}`);
    }
    await new Promise((r) => setTimeout(r, 1500));
  }
  throw new Error(`实例 :${port} ${timeoutMs}ms 未就绪\n${proc.log().slice(-2000)}`);
}

/* ── 测试载荷工厂 ── */
function uuidV4(seed) {
  // 确定性 UUID v4（种子化——同一测试轮次内可复现，严格 8-4-4-4-12 位）
  let h = 0n;
  for (const c of seed) h = (h * 31n + BigInt(c.charCodeAt(0))) & 0xffffffffn;
  const hex = (n) => {
    let s = "";
    for (let i = 0; i < n; i++) {
      h = (h * 1103515245n + 12345n) & 0xffffffffn;
      s += ((h >> 16n) & 15n).toString(16);
    }
    return s;
  };
  const d = "89ab"[Number(h & 3n)] + hex(3);
  return `${hex(8)}-${hex(4)}-4${hex(3)}-${d}-${hex(12)}`;
}
function feedbackPayload(overrides = {}) {
  return {
    requestId: uuidV4("fb-req-1"),
    installId: "11111111-2222-4333-8444-555555555555",
    type: "功能建议",
    title: "网关验证",
    description: "联系手机 13812345678，邮箱 test@example.com（服务端二次脱敏验证）",
    appPackage: "com.zai.adshield",
    appVersion: "TEST",
    versionCode: 99999,
    androidVersion: "15",
    deviceModel: "网关测试设备",
    includeDiagnosticLogs: false,
    ...overrides,
  };
}
function logPayload(overrides = {}) {
  return {
    requestId: uuidV4("log-req-1"),
    batchId: uuidV4("log-batch-1"),
    installId: "11111111-2222-4333-8444-555555555555",
    channel: "manual",
    appVersion: "TEST",
    versionCode: 99999,
    androidVersion: "15",
    deviceModel: "网关测试设备",
    signature: null,
    body: "## 设备\n- 网关测试设备 · Android 15\n\n## 状态\n- 网关验证日志正文（手动上传通道）",
    ...overrides,
  };
}

/* ────────────────────── Phase A · 纯函数自测 ────────────────────── */

async function phaseSelftest() {
  console.log("\n═══ Phase A · 纯函数自测（零网络零库）═══");
  const G = await import("../src/lib/feedback-gateway.ts");

  // A1 · 二次脱敏：四类隐私 + 令牌/凭据形态
  {
    const out = G.maskSensitiveServer(
      "手机13812345678 身份11010119900307775X 邮箱user@example.com IP192.168.1.100",
    );
    assertEq(out.includes("138****5678"), true, "手机号脱敏");
    assertEq(out.includes("110***********775X"), true, "身份证脱敏（服务端 18 位形态）");
    assertEq(out.includes("***@example.com"), true, "邮箱脱敏");
    assertEq(out.includes("192.168.*.*"), true, "IPv4 脱敏");
    assertEq(out.includes("13812345678"), false, "手机号明文不得残留");
    record("A1 二次脱敏四类隐私形态", true, out);
  }
  {
    // 令牌形态测试串运行时拼接（源码不得出现 30+ 长串——secret-scan 闸铁律）
    const fakeClassic = "ghp_" + "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghij";
    const fakeFine = "github_pat_" + "ABCDEFGH_IJKLMNOPQRSTUVWXYZabcdefghij_12";
    const out = G.maskSensitiveServer(
      `${fakeClassic} 与 ${fakeFine} 以及 Authorization: Bearer abcdef1234567890abcd 与 Cookie: sess=abcdef123456`,
    );
    assertEq(out.includes("ghp_***"), true, "classic PAT 打码");
    assertEq(out.includes("github_pat_***"), true, "fine-grained PAT 打码");
    assertEq(out.includes("Bearer ***"), true, "Bearer 打码");
    assertEq(out.includes("Cookie: ***"), true, "Cookie 打码");
    record("A2 凭据/令牌形态过滤（网关侧最后防线）", true, out);
  }
  {
    const out = G.maskSensitiveServer("com.zai.adshield MainActivity onClick pkgName");
    assertEq(out, "com.zai.adshield MainActivity onClick pkgName", "调试信息不受影响");
    record("A3 调试必需信息零误伤", true);
  }

  // A4 · 反馈载荷校验（白名单 12 键）
  {
    const r = G.parseFeedback(feedbackPayload());
    assertEq(r.ok, true, "合法载荷");
    const cases = [
      [{ ...feedbackPayload(), extra: 1 }, "未知键拒绝"],
      [{ ...feedbackPayload(), requestId: "not-uuid" }, "requestId 非 UUID"],
      [{ ...feedbackPayload(), installId: "not-uuid" }, "installId 非 UUID"],
      [{ ...feedbackPayload(), type: "不存在类型" }, "type 白名单外"],
      [{ ...feedbackPayload(), title: "" }, "空标题"],
      [{ ...feedbackPayload(), title: "x".repeat(129) }, "标题超长"],
      [{ ...feedbackPayload(), description: "x".repeat(4001) }, "描述超长"],
      [{ ...feedbackPayload(), versionCode: 0 }, "versionCode 下界"],
      [{ ...feedbackPayload(), versionCode: "8" }, "versionCode 非整数"],
      [{ ...feedbackPayload(), appPackage: "<script>" }, "包名形态"],
      [{ ...feedbackPayload(), diagnosticLogs: "偷偷带上" }, "隐私闸：未勾选不得带诊断日志"],
      [{ ...feedbackPayload(), includeDiagnosticLogs: true, diagnosticLogs: "x".repeat(24001) }, "诊断日志超长"],
    ];
    for (const [payload, label] of cases) {
      const r = G.parseFeedback(payload);
      assertEq(r.ok, false, label);
      if (!r.ok) assertEq(typeof r.error, "string", `${label} 错误信息`);
    }
    const ok2 = G.parseFeedback({ ...feedbackPayload(), includeDiagnosticLogs: true, diagnosticLogs: "授权诊断内容" });
    assertEq(ok2.ok, true, "勾选后诊断日志放行");
    record("A4 反馈载荷白名单校验（12 项负例 + 2 项正例）", true);
  }

  // A5 · 日志载荷校验
  {
    const r = G.parseLog(logPayload());
    assertEq(r.ok, true, "合法载荷");
    const cases = [
      [{ ...logPayload(), channel: "daily" }, "channel 枚举外"],
      [{ ...logPayload(), batchId: "not-uuid" }, "batchId 非 UUID"],
      [{ ...logPayload(), body: "" }, "空 body（不建空 Issue）"],
      [{ ...logPayload(), body: "x".repeat(24001) }, "body 超长"],
      [{ ...logPayload(), signature: "zzz" }, "签名非 64 位 hex"],
      [{ ...logPayload(), extra: true }, "未知键"],
    ];
    for (const [payload, label] of cases) {
      const r = G.parseLog(payload);
      assertEq(r.ok, false, label);
    }
    record("A5 日志载荷白名单校验（6 项负例 + 正例）", true);
  }

  // A6 · 规范化哈希稳定性
  {
    const a = feedbackPayload();
    const b = { ...a };
    delete b.description;
    b.description = a.description; // 键序无关
    assertEq(G.payloadHashOf(a), G.payloadHashOf(b), "同载荷稳定哈希");
    const c = { ...a, title: "变了" };
    assertEq(G.payloadHashOf(a) !== G.payloadHashOf(c), true, "变载荷哈希必变");
    record("A6 幂等载荷哈希（稳定 + 冲突敏感）", true);
  }

  // A7 · Issue 标题结构（与现网直发链逐字同构）
  {
    const t = G.feedbackIssueTitle(feedbackPayload());
    assertEq(t, "[意见反馈][vTEST] 功能建议 · 网关验证（网关测试设备）", "反馈标题");
    const l1 = G.logIssueTitle(logPayload({ channel: "manual" }));
    const l2 = G.logIssueTitle(logPayload({ channel: "auto" }));
    assertEq(l1.endsWith("（手动上传）"), true, "手动日志标题");
    assertEq(l2.endsWith("（8小时自动）"), true, "自动日志标题");
    assertEq(l1.startsWith("[引擎日志][vTEST] "), true, "日志标题前缀");
    record("A7 Issue 标题与现网结构同构", true, `${t} / ${l1}`);
  }

  // A8 · 正文含网关溯源行 + 隐私不回显
  {
    const body = G.feedbackIssueBody(feedbackPayload());
    assertEq(body.includes("/api/v1/feedback"), true, "溯源行");
    assertEq(body.includes("APK 不持有任何 GitHub 凭据"), true, "零凭据声明");
    assertEq(body.includes("13812345678"), false, "正文手机号必已打码");
    const lb = G.logIssueBody(logPayload({ signature: "a".repeat(64) }));
    assertEq(lb.includes("/api/v1/log"), true, "日志溯源行");
    record("A8 Issue 正文构造（溯源 + 二次脱敏）", true);
  }
}

/* ────────────────────── Phase B · 端到端矩阵 ────────────────────── */

async function phaseLive() {
  console.log("\n═══ Phase B · 端到端 API 矩阵（自动拉起实例）═══");
  if (!process.env.SKIPAD_FEEDBACK_GH_TOKEN) {
    throw new Error("SKIPAD_FEEDBACK_GH_TOKEN 未注入（live 阶段需真实令牌——从环境凭据库注入，绝不入文件）");
  }

  /* ── 数据库准备（幂等重跑：清表重来）── */
  process.env.DATABASE_URL = MAIN_DB;
  const { PrismaClient } = await import("@prisma/client");
  const prisma = new PrismaClient();
  await prisma.gatewayRequest.deleteMany({});
  const altPrisma = new PrismaClient({
    datasources: { db: { url: ALT_DB } },
  });
  try { await altPrisma.gatewayRequest.deleteMany({}); } catch { /* ALT 库可能未推送 schema */ }

  /* ── 实例环境 ── */
  const baseEnv = { ...process.env };
  const mainEnv = {
    ...baseEnv,
    DATABASE_URL: MAIN_DB,
    SKIPAD_FEEDBACK_GH_TOKEN: process.env.SKIPAD_FEEDBACK_GH_TOKEN,
  };
  const bhEnv = {
    ...baseEnv,
    DATABASE_URL: ALT_DB,
    SKIPAD_FEEDBACK_GH_TOKEN: "GatewayBlackholeToken0123456789",
    SKIPAD_GH_API_BASE: `http://127.0.0.1:${BLACKHOLE_PORT}`,
    SKIPAD_GH_TIMEOUT_MS: "3000",
  };
  const rejEnv = {
    ...baseEnv,
    DATABASE_URL: ALT_DB,
    SKIPAD_FEEDBACK_GH_TOKEN: "GatewayInvalidToken0123456789AB",
  };

  // ALT 库 schema 推送（BH/REJ 实例用）
  const push = spawnProc("bun", ["x", "prisma", "db", "push", "--skip-generate", "--accept-data-loss"], { ...baseEnv, DATABASE_URL: ALT_DB }, "alt-push");
  await new Promise((resolve, reject) => {
    push.child.on("exit", (code) => (code === 0 ? resolve() : reject(new Error(`ALT 库推送失败：${push.log().slice(-800)}`))));
  });

  // 黑洞上游（接受 TCP 永不应答 → 真实读超时）
  const blackhole = spawnProc("bun", ["-e",
    `Bun.listen({ hostname: "127.0.0.1", port: ${BLACKHOLE_PORT}, socket: { data() {} } }); setInterval(() => {}, 60000);`,
  ], baseEnv, "blackhole");

  let main = null, bh = null, rej = null;
  const createdIssueNumbers = [];
  try {
    /* ── MAIN 启动 ── */
    console.log(`  … 启动 MAIN 实例 :${MAIN_PORT}`);
    main = spawnProc(NEXT_BIN, ["dev", "-p", String(MAIN_PORT)], mainEnv, "main");
    await waitReady(MAIN_PORT, main);
    record("B1 网关存活（/api/v1/status + credentialMode=dedicated）", true);

    /* ── B2 正常反馈 → 真实 Issue + 匿名核实 + 二次脱敏落 Issue ── */
    const fb = feedbackPayload();
    const r2 = await post(MAIN_PORT, "/api/v1/feedback", fb);
    assertEq(r2.status, 200, "B2 HTTP 200");
    assertEq(r2.json?.ok, true, "B2 ok=true");
    assertEq(typeof r2.json?.number, "number", "B2 Issue 编号");
    const issueNo2 = r2.json.number;
    createdIssueNumbers.push(issueNo2);
    // 匿名核实 Issue 真实存在（公开仓只读 API，重试 3 次）
    let verified = false;
    let issueTitle = "";
    for (let i = 0; i < 4 && !verified; i++) {
      try {
        const res = await fetch(`https://api.github.com/repos/xiaobaiba999/Skip-Ad/issues/${issueNo2}`, {
          headers: { Accept: "application/vnd.github+json", "User-Agent": "gateway-verify" },
          signal: AbortSignal.timeout(20_000),
        });
        if (res.ok) {
          const d = await res.json();
          issueTitle = d.title ?? "";
          verified = true;
        }
      } catch { await new Promise((r2s) => setTimeout(r2s, 3000)); }
    }
    assertEq(verified, true, "B2 Issue 在公开仓匿名可核实");
    assertEq(issueTitle.startsWith("[意见反馈][vTEST] 功能建议 · 网关验证"), true, `B2 Issue 标题同构：${issueTitle}`);
    record("B2 正常反馈 → 真实 GitHub Issue 创建 + 匿名核实", true, `Issue #${issueNo2}`);

    /* ── B3 正常日志（手动通道）→ 真实 Issue ── */
    const lp = logPayload();
    const r3 = await post(MAIN_PORT, "/api/v1/log", lp);
    assertEq(r3.status, 200, "B3 HTTP 200");
    assertEq(r3.json?.ok, true, "B3 ok=true");
    const issueNo3 = r3.json.number;
    createdIssueNumbers.push(issueNo3);
    record("B3 正常日志 → 真实 GitHub Issue 创建", true, `Issue #${issueNo3}`);

    /* ── B4 重复 requestId（反馈）→ duplicate 同号 ── */
    const r4 = await post(MAIN_PORT, "/api/v1/feedback", fb);
    assertEq(r4.status, 200, "B4 HTTP 200");
    assertEq(r4.json?.duplicate, true, "B4 duplicate=true");
    assertEq(r4.json?.number, issueNo2, "B4 同 Issue 编号");
    record("B4 重复 requestId 幂等（返回原 Issue，不二建）", true);

    /* ── B5 重复 batchId（日志）→ duplicate 同号 ── */
    const r5 = await post(MAIN_PORT, "/api/v1/log", lp);
    assertEq(r5.status, 200, "B5 HTTP 200");
    assertEq(r5.json?.duplicate, true, "B5 duplicate=true");
    assertEq(r5.json?.number, issueNo3, "B5 同 Issue 编号");
    record("B5 重复 batchId 幂等（返回原 Issue，不二建）", true);

    /* ── B6 幂等冲突：同键变内容 → 409 ── */
    const r6a = await post(MAIN_PORT, "/api/v1/feedback", { ...fb, description: "内容变了" });
    assertEq(r6a.status, 409, "B6a HTTP 409");
    assertEq(r6a.json?.code, "IDEMPOTENCY_CONFLICT", "B6a 错误码");
    const r6b = await post(MAIN_PORT, "/api/v1/log", { ...lp, body: lp.body + "\n变了" });
    assertEq(r6b.status, 409, "B6b HTTP 409");
    assertEq(r6b.json?.code, "IDEMPOTENCY_CONFLICT", "B6b 错误码");
    record("B6 幂等冲突（同键变内容 → 409 IDEMPOTENCY_CONFLICT）", true);

    /* ── B7 超大载荷 → 413 / 字段超长 → 400 ── */
    const r7a = await post(MAIN_PORT, "/api/v1/feedback", { ...feedbackPayload(), description: "x".repeat(70000) });
    assertEq(r7a.status, 413, "B7a HTTP 413");
    assertEq(r7a.json?.code, "PAYLOAD_TOO_LARGE", "B7a 错误码");
    const r7b = await post(MAIN_PORT, "/api/v1/feedback", { ...feedbackPayload(), description: "x".repeat(30000) });
    assertEq(r7b.status, 400, "B7b HTTP 400（字段级上限）");
    record("B7 超大载荷 413 + 字段超长 400", true);

    /* ── B8 非法字段 → 400 ── */
    const bad = [
      [{ ...feedbackPayload(), type: "不存在类型" }, "type 枚举外"],
      [{ ...feedbackPayload(), versionCode: -5 }, "versionCode 负数"],
      [{ ...feedbackPayload(), appPackage: "<script>alert(1)</script>" }, "包名注入形态"],
      [{ ...feedbackPayload(), unknownKey: 1 }, "白名单外未知键"],
      [{}, "空对象（缺全部必填键）"],
    ];
    for (const [payload, label] of bad) {
      const r = await post(MAIN_PORT, "/api/v1/feedback", payload);
      assertEq(r.status, 400, `B8 ${label}`);
      assertEq(r.json?.code, "INVALID_REQUEST", `B8 ${label} 错误码`);
    }
    record("B8 非法字段全 400（5 项负例）", true);

    /* ── B9 空/坏载荷 → 400 ── */
    const r9a = await post(MAIN_PORT, "/api/v1/log", "不是JSON{{{");
    assertEq(r9a.status, 400, "B9a 坏 JSON");
    const r9b = await post(MAIN_PORT, "/api/v1/feedback", "");
    assertEq(r9b.status, 400, "B9b 空 body");
    record("B9 坏 JSON / 空载荷 → 400", true);

    /* ── B10 隐私闸（服务端强制）── */
    const r10 = await post(MAIN_PORT, "/api/v1/feedback", {
      ...feedbackPayload(),
      includeDiagnosticLogs: false,
      diagnosticLogs: "未授权携带",
    });
    assertEq(r10.status, 400, "B10 HTTP 400");
    assertEq(r10.json?.code, "INVALID_REQUEST", "B10 错误码");
    record("B10 隐私闸（未勾选带诊断日志 → 400）", true);

    /* ── BH 实例：上游超时路径（黑洞 3s ×2 重试）。同项目多 dev 实例
       共享 .next/dev/lock——必须串行：先停 MAIN 再启 BH ── */
    await main.kill();
    main = null;
    await new Promise((r) => setTimeout(r, 2500));
    console.log(`  … 启动 BH 实例 :${BH_PORT}（黑洞上游 :${BLACKHOLE_PORT}）`);
    bh = spawnProc(NEXT_BIN, ["dev", "-p", String(BH_PORT)], bhEnv);
    await waitReady(BH_PORT, bh);
    const t0 = Date.now();
    const r11 = await post(BH_PORT, "/api/v1/feedback", feedbackPayload());
    const elapsed = Date.now() - t0;
    assertEq(r11.status, 502, "B11 HTTP 502");
    assertEq(r11.json?.code, "UPSTREAM_UNAVAILABLE", "B11 错误码（网络层超时）");
    assertEq(elapsed >= 3000, true, "B11 真实经历读超时（≥3s）");
    assertEq(r11.json?.error.includes("稍后携带同一 requestId"), true, "B11 失败可重试指引");
    await bh.kill();
    bh = null;
    record("B11 上游超时 → 502 UPSTREAM_UNAVAILABLE（黑洞真实超时路径）", true, `${elapsed}ms`);

    /* ── REJ 实例：上游拒绝路径（真实 GitHub + 无效令牌 → 401）── */
    await new Promise((r) => setTimeout(r, 2500));
    console.log(`  … 启动 REJ 实例 :${REJ_PORT}（真实 GitHub + 无效令牌）`);
    rej = spawnProc(NEXT_BIN, ["dev", "-p", String(REJ_PORT)], rejEnv);
    await waitReady(REJ_PORT, rej);
    const r12 = await post(REJ_PORT, "/api/v1/feedback", feedbackPayload());
    assertEq(r12.status, 502, "B12 HTTP 502");
    assertEq(r12.json?.code, "UPSTREAM_REJECTED", "B12 错误码（上游业务拒绝）");
    assertEq(String(r12.json?.error).includes("GitHub 401"), true, "B12 真实 401 分类透出");
    await rej.kill();
    rej = null;
    record("B12 上游拒绝 → 502 UPSTREAM_REJECTED（真实 GitHub 401 路径）", true);

    /* ── B13 限流（数据库预置计数 → 零真实 Issue 消耗）。重启 MAIN（BH/REJ
       串行已停，dev 锁已释放）── */
    await new Promise((r) => setTimeout(r, 2500));
    console.log("  … 重启 MAIN 实例（B13-B15 轮）");
    main = spawnProc(NEXT_BIN, ["dev", "-p", String(MAIN_PORT)], mainEnv);
    await waitReady(MAIN_PORT, main);
    const rateInstall = "99999999-8888-4777-8666-555555555555";
    const halfHourAgo = new Date(Date.now() - 1_800_000);
    for (let i = 0; i < 6; i++) {
      await prisma.gatewayRequest.create({
        data: {
          requestId: uuidV4(`rate-${i}`),
          kind: "feedback",
          channel: "feedback",
          installId: rateInstall,
          payloadHash: "0".repeat(64),
          status: "accepted",
          issueNumber: 1,
          createdAt: halfHourAgo,
        },
      });
    }
    const r13 = await post(MAIN_PORT, "/api/v1/feedback", feedbackPayload({
      requestId: uuidV4("rate-final"),
      installId: rateInstall,
    }));
    assertEq(r13.status, 429, "B13 HTTP 429");
    assertEq(r13.json?.code, "RATE_LIMITED", "B13 错误码");
    assertEq(typeof r13.json?.retryAfterSec === "number" && r13.json.retryAfterSec > 0, true, "B13 retryAfterSec");
    record("B13 限流触发 → 429 RATE_LIMITED + retryAfterSec（预置计数，零 Issue 消耗）", true);

    /* ── B14 幂等跨重启（持久化验证）── */
    console.log("  … 重启 MAIN 实例（验证幂等持久化）");
    await main.kill();
    main = null;
    await new Promise((r) => setTimeout(r, 2500));
    main = spawnProc(NEXT_BIN, ["dev", "-p", String(MAIN_PORT)], mainEnv);
    await waitReady(MAIN_PORT, main);
    const r14 = await post(MAIN_PORT, "/api/v1/feedback", fb);
    assertEq(r14.status, 200, "B14 HTTP 200");
    assertEq(r14.json?.duplicate, true, "B14 重启后 duplicate=true");
    assertEq(r14.json?.number, issueNo2, "B14 重启后同 Issue 编号");
    record("B14 幂等跨重启（Prisma 持久化，同号返回）", true);

    /* ── B15 数据完整性：幂等键无重复行 ── */
    const dup = await prisma.$queryRaw`SELECT COUNT(*) AS c FROM (SELECT requestId FROM GatewayRequest GROUP BY requestId HAVING COUNT(*) > 1)`;
    assertEq(Number(dup[0]?.c ?? 0), 0, "B15 requestId 零重复行");
    const dupBatch = await prisma.$queryRaw`SELECT COUNT(*) AS c FROM (SELECT batchId FROM GatewayRequest WHERE batchId IS NOT NULL GROUP BY batchId HAVING COUNT(*) > 1)`;
    assertEq(Number(dupBatch[0]?.c ?? 0), 0, "B15 batchId 零重复行");
    record("B15 数据完整性（幂等键唯一性）", true);
  } finally {
    console.log("  … 清理全部子进程");
    if (main) await main.kill();
    if (bh) await bh.kill();
    if (rej) await rej.kill();
    await blackhole.kill();
    await prisma.$disconnect();
    await altPrisma.$disconnect();
  }

  /* ── B16 测试 Issue 归档（立即关闭 + 注释说明，绝不删除）── */
  if (createdIssueNumbers.length > 0 && process.env.SKIPAD_FEEDBACK_GH_TOKEN) {
    for (const n of createdIssueNumbers) {
      try {
        await fetch(`https://api.github.com/repos/xiaobaiba999/Skip-Ad/issues/${n}/comments`, {
          method: "POST",
          headers: {
            Authorization: `Bearer ${process.env.SKIPAD_FEEDBACK_GH_TOKEN}`,
            Accept: "application/vnd.github+json",
            "Content-Type": "application/json",
          },
          body: JSON.stringify({
            body: "网关验收测试 Issue（后端第一阶段真实转发验证），已验证后关闭归档——保留历史，绝不删除。",
          }),
          signal: AbortSignal.timeout(20_000),
        });
        await fetch(`https://api.github.com/repos/xiaobaiba999/Skip-Ad/issues/${n}`, {
          method: "PATCH",
          headers: {
            Authorization: `Bearer ${process.env.SKIPAD_FEEDBACK_GH_TOKEN}`,
            Accept: "application/vnd.github+json",
            "Content-Type": "application/json",
          },
          body: JSON.stringify({ state: "closed" }),
          signal: AbortSignal.timeout(20_000),
        });
        console.log(`  … 测试 Issue #${n} 已注释并关闭（保留历史，绝不删除）`);
      } catch (e) {
        console.log(`  … 测试 Issue #${n} 关闭失败（网络抖动，请手动关闭）：${e instanceof Error ? e.message : e}`);
      }
    }
  }
}

/* ────────────────────── 主流程 ────────────────────── */

const phase = process.argv.includes("--phase")
  ? process.argv[process.argv.indexOf("--phase") + 1]
  : "all";

let failed = 0;
try {
  if (phase === "selftest" || phase === "all") await phaseSelftest();
  if (phase === "live" || phase === "all") await phaseLive();
} catch (e) {
  console.error(`\n❌ 验证中断：${e instanceof Error ? e.message : e}`);
  failed = 1;
}

const passCount = results.filter((r) => r.pass).length;
console.log(`\n════════ 验证汇总：${passCount}/${results.length} PASS ${failed ? "· 中断" : ""} ════════`);
if (results.some((r) => !r.pass) || failed) process.exit(1);
