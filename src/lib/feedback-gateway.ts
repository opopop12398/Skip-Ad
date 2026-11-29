/**
 * ═══════════════════════════════════════════════════════════════
 *  APK 反馈/日志网关核心库（SERVER-ONLY · v8.1.2+2 令牌脱离轮）
 * ═══════════════════════════════════════════════════════════════
 * 架构（docs/FEEDBACK-GATEWAY.md）：
 *
 *   APK（零 GitHub 凭据）──HTTPS──► /api/v1/feedback · /api/v1/log
 *                                        │ 幂等 / 限流 / 校验 / 二次脱敏
 *                                        ▼ 服务端专属凭据（环境变量）
 *                                  GitHub Issues
 *
 * 本模块保持纯函数 + 无 Prisma / 无 Next 依赖（校验/脱敏/构造/分类
 * 可被 scripts/verify-feedback-gateway.mjs 直接 import 做 JVM 式
 * 纯函数回归），数据库编排住在各 route 文件里。
 *
 * 凭据红线（docs/SECURITY.md R1-2026-11-29）：
 *  · 本网关只读专属环境变量 SKIPAD_FEEDBACK_GH_TOKEN——与 GLM 维护
 *    凭据（~/.config/skip-ad/gh-token）完全分离；生产部署须注入
 *    「仅 issues:write 的细粒度 PAT」；
 *  · 令牌绝不进入：Git 仓库 / Android APK / 前端 JS / 日志 / 响应体。
 */

/** 网关协议版本（契约变更时递增，客户端按 version 对齐） */
export const GATEWAY_VERSION = 1;

/** 请求体原始字节上限（JSON 全量；超限 413） */
export const MAX_BODY_BYTES = 64 * 1024;

/* ───────── 幂等键（沿用 v7.9 中转服务契约：UUID v4） ───────── */

export const UUID_V4_RE =
  /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;

/* ───────── 字段白名单与上限 ───────── */

/** 反馈类型目录（与 v8 线 UserFeedback.TYPES 一字不差） */
export const FEEDBACK_TYPES = [
  "功能建议",
  "广告没跳过",
  "跳过太慢",
  "误触误跳",
  "更新下载问题",
  "界面问题",
  "其他",
] as const;
export type FeedbackType = (typeof FEEDBACK_TYPES)[number];

export const LIMITS = {
  title: 128,
  description: 4000,
  diagnosticLogs: 24000,
  logBody: 24000,
  appPackage: 120,
  appVersion: 32,
  androidVersion: 32,
  deviceModel: 64,
  signature: 64,
  versionCodeMax: 99_999_999,
} as const;

/** 反馈请求载荷（/api/v1/feedback 契约） */
export interface FeedbackPayload {
  requestId: string;
  installId: string;
  type: FeedbackType;
  title: string;
  description: string;
  appPackage: string | null;
  appVersion: string;
  versionCode: number;
  androidVersion: string | null;
  deviceModel: string | null;
  includeDiagnosticLogs: boolean;
  diagnosticLogs: string | null;
}

/** 日志请求载荷（/api/v1/log 契约） */
export interface LogPayload {
  requestId: string;
  batchId: string;
  installId: string;
  channel: "manual" | "auto";
  appVersion: string;
  versionCode: number;
  androidVersion: string | null;
  deviceModel: string | null;
  signature: string | null;
  body: string;
}

/** 校验失败 → 字段级中文原因（客户端可展示） */
export type ParseResult<T> = { ok: true; value: T } | { ok: false; error: string };

function str(v: unknown, max: number, field: string): ParseResult<string> {
  if (typeof v !== "string") return { ok: false, error: `${field} 必须为字符串` };
  if (v.length > max) return { ok: false, error: `${field} 超长（上限 ${max} 字符）` };
  return { ok: true, value: v };
}

function optStr(
  v: unknown,
  max: number,
  field: string,
): ParseResult<string | null> {
  if (v === undefined || v === null) return { ok: true, value: null };
  const r = str(v, max, field);
  return r.ok ? r : r;
}

const PACKAGE_RE = /^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)*$/;
const HEX64_RE = /^[0-9a-f]{64}$/;

/** 白名单键集合（未知键一律拒绝——契约从严，客户端升级走版本号） */
const FEEDBACK_KEYS = new Set([
  "requestId", "installId", "type", "title", "description", "appPackage",
  "appVersion", "versionCode", "androidVersion", "deviceModel",
  "includeDiagnosticLogs", "diagnosticLogs",
]);
const LOG_KEYS = new Set([
  "requestId", "batchId", "installId", "channel", "appVersion", "versionCode",
  "androidVersion", "deviceModel", "signature", "body",
]);

function rejectUnknownKeys(
  obj: Record<string, unknown>,
  allowed: Set<string>,
): string | null {
  for (const k of Object.keys(obj)) {
    if (!allowed.has(k)) return `未知字段：${k}（网关 v${GATEWAY_VERSION} 白名单外）`;
  }
  return null;
}

/** 解析并校验反馈载荷（纯函数）。 */
export function parseFeedback(raw: unknown): ParseResult<FeedbackPayload> {
  if (typeof raw !== "object" || raw === null) return { ok: false, error: "载荷必须为 JSON 对象" };
  const obj = raw as Record<string, unknown>;
  const unknown = rejectUnknownKeys(obj, FEEDBACK_KEYS);
  if (unknown) return { ok: false, error: unknown };

  const requestId = str(obj.requestId, 64, "requestId");
  if (!requestId.ok) return requestId;
  if (!UUID_V4_RE.test(requestId.value)) return { ok: false, error: "requestId 必须为 UUID v4" };

  const installId = str(obj.installId, 64, "installId");
  if (!installId.ok) return installId;
  if (!UUID_V4_RE.test(installId.value)) return { ok: false, error: "installId 必须为 UUID v4（客户端首次安装时生成的匿名标识，永不变更）" };

  const type = obj.type;
  if (typeof type !== "string" || !(FEEDBACK_TYPES as readonly string[]).includes(type)) {
    return { ok: false, error: `type 必须为 ${FEEDBACK_TYPES.join(" / ")} 之一` };
  }

  const title = str(obj.title, LIMITS.title, "title");
  if (!title.ok) return title;
  if (title.value.trim().length === 0) return { ok: false, error: "标题不能为空" };

  const description = str(obj.description ?? "", LIMITS.description, "description");
  if (!description.ok) return description;

  let appPackage: string | null = null;
  if (obj.appPackage !== undefined && obj.appPackage !== null && obj.appPackage !== "") {
    const p = str(obj.appPackage, LIMITS.appPackage, "appPackage");
    if (!p.ok) return p;
    if (!PACKAGE_RE.test(p.value)) return { ok: false, error: "appPackage 形态不合法（应为 Java 包名）" };
    appPackage = p.value;
  }

  const appVersion = str(obj.appVersion, LIMITS.appVersion, "appVersion");
  if (!appVersion.ok) return appVersion;
  if (appVersion.value.trim().length === 0) return { ok: false, error: "appVersion 不能为空" };

  if (typeof obj.versionCode !== "number" || !Number.isInteger(obj.versionCode)
    || obj.versionCode < 1 || obj.versionCode > LIMITS.versionCodeMax) {
    return { ok: false, error: `versionCode 必须为 1~${LIMITS.versionCodeMax} 的整数` };
  }

  const androidVersion = optStr(obj.androidVersion, LIMITS.androidVersion, "androidVersion");
  if (!androidVersion.ok) return androidVersion;
  const deviceModel = optStr(obj.deviceModel, LIMITS.deviceModel, "deviceModel");
  if (!deviceModel.ok) return deviceModel;

  const includeLogs = obj.includeDiagnosticLogs === true;
  if (obj.includeDiagnosticLogs !== undefined && typeof obj.includeDiagnosticLogs !== "boolean") {
    return { ok: false, error: "includeDiagnosticLogs 必须为布尔值" };
  }
  // 隐私闸：诊断日志仅在用户明确勾选时可携带（对齐 v8 UserFeedback 语义）
  if (!includeLogs && obj.diagnosticLogs !== undefined && obj.diagnosticLogs !== null && obj.diagnosticLogs !== "") {
    return { ok: false, error: "includeDiagnosticLogs=false 时不得携带 diagnosticLogs（隐私闸）" };
  }
  let diagnosticLogs: string | null = null;
  if (includeLogs) {
    const d = str(obj.diagnosticLogs ?? "", LIMITS.diagnosticLogs, "diagnosticLogs");
    if (!d.ok) return d;
    diagnosticLogs = d.value;
  }

  return {
    ok: true,
    value: {
      requestId: requestId.value, installId: installId.value, type,
      title: title.value, description: description.value, appPackage,
      appVersion: appVersion.value, versionCode: obj.versionCode as number,
      androidVersion: androidVersion.value, deviceModel: deviceModel.value,
      includeDiagnosticLogs: includeLogs, diagnosticLogs,
    },
  };
}

/** 解析并校验日志载荷（纯函数）。 */
export function parseLog(raw: unknown): ParseResult<LogPayload> {
  if (typeof raw !== "object" || raw === null) return { ok: false, error: "载荷必须为 JSON 对象" };
  const obj = raw as Record<string, unknown>;
  const unknown = rejectUnknownKeys(obj, LOG_KEYS);
  if (unknown) return { ok: false, error: unknown };

  const requestId = str(obj.requestId, 64, "requestId");
  if (!requestId.ok) return requestId;
  if (!UUID_V4_RE.test(requestId.value)) return { ok: false, error: "requestId 必须为 UUID v4" };

  const batchId = str(obj.batchId, 64, "batchId");
  if (!batchId.ok) return batchId;
  if (!UUID_V4_RE.test(batchId.value)) return { ok: false, error: "batchId 必须为 UUID v4（同一日志批次重试时保持不变——服务端幂等防重复 Issue）" };

  const installId = str(obj.installId, 64, "installId");
  if (!installId.ok) return installId;
  if (!UUID_V4_RE.test(installId.value)) return { ok: false, error: "installId 必须为 UUID v4" };

  const channel = obj.channel;
  if (channel !== "manual" && channel !== "auto") return { ok: false, error: "channel 必须为 manual / auto" };

  const appVersion = str(obj.appVersion, LIMITS.appVersion, "appVersion");
  if (!appVersion.ok) return appVersion;
  if (appVersion.value.trim().length === 0) return { ok: false, error: "appVersion 不能为空" };

  if (typeof obj.versionCode !== "number" || !Number.isInteger(obj.versionCode)
    || obj.versionCode < 1 || obj.versionCode > LIMITS.versionCodeMax) {
    return { ok: false, error: `versionCode 必须为 1~${LIMITS.versionCodeMax} 的整数` };
  }

  const androidVersion = optStr(obj.androidVersion, LIMITS.androidVersion, "androidVersion");
  if (!androidVersion.ok) return androidVersion;
  const deviceModel = optStr(obj.deviceModel, LIMITS.deviceModel, "deviceModel");
  if (!deviceModel.ok) return deviceModel;

  let signature: string | null = null;
  if (obj.signature !== undefined && obj.signature !== null && obj.signature !== "") {
    const s = str(obj.signature, LIMITS.signature, "signature");
    if (!s.ok) return s;
    if (!HEX64_RE.test(s.value)) return { ok: false, error: "signature 必须为 64 位十六进制（客户端报告内容签名）" };
    signature = s.value;
  }

  const body = str(obj.body, LIMITS.logBody, "body");
  if (!body.ok) return body;
  if (body.value.trim().length === 0) return { ok: false, error: "body 不能为空（无内容日志不建空 Issue）" };

  return {
    ok: true,
    value: {
      requestId: requestId.value, batchId: batchId.value, installId: installId.value,
      channel, appVersion: appVersion.value, versionCode: obj.versionCode as number,
      androidVersion: androidVersion.value, deviceModel: deviceModel.value,
      signature, body: body.value,
    },
  };
}

/* ───────── 规范化载荷哈希（幂等冲突检测：同键不同内容 = 409） ───────── */

import { createHash } from "crypto";

/** 规范化序列（键序固定 → 同一逻辑载荷任意两次提交哈希一致） */
export function canonicalPayload(value: FeedbackPayload | LogPayload): string {
  const keys = Object.keys(value).sort();
  const parts: string[] = [];
  for (const k of keys) {
    const v = (value as unknown as Record<string, unknown>)[k];
    parts.push(`${k}=${typeof v === "object" && v !== null ? JSON.stringify(v) : String(v)}`);
  }
  return parts.join("&");
}

export function payloadHashOf(value: FeedbackPayload | LogPayload): string {
  return createHash("sha256").update(canonicalPayload(value), "utf-8").digest("hex");
}

/* ───────── 服务端二次脱敏（纵深第二层；客户端已脱敏第一层） ─────────
 * 与 Android 端 Net.maskSensitive / FeedbackUploader.maskSensitive 四条
 * 规则逐字对齐（手机号/身份证/邮箱/IPv4），另加令牌与凭据头形态过滤
 * （网关侧最后防线——任何上游问题正文绝不携带可滥用凭据离开本服务）。 */

export function maskSensitiveServer(input: string): string {
  if (input == null || input.length === 0) return "";
  let out = String(input);
  // ① 手机号（1[3-9] 开头 11 位）：保留前 3 后 4
  out = out.replace(/(?<![0-9])(1[3-9][0-9])[0-9]{4}([0-9]{4})(?![0-9])/g, "$1****$2");
  // ② 身份证（18 位含校验位）：保留前 3 后 4。注意：Android 端
  //    （Net.java/FeedbackUploader.kt）历史正则为 3+12+4=19 位——差一位，
  //    真实 18 位身份证实际永不命中（下阶段 Android 修复项）；服务端
  //    第二层按真实 18 位（3+11+4）实现——只增强不削弱，双端不一致时
  //    服务端兜得住。
  out = out.replace(
    /(?<![0-9A-Za-z])([0-9]{3})[0-9]{11}([0-9]{3}[0-9Xx])(?![0-9A-Za-z])/g,
    "$1***********$2",
  );
  // ③ 邮箱：本地部分整体打码，保留 @域名
  out = out.replace(/[A-Za-z0-9._%+-]+@([A-Za-z0-9.-]+\.[A-Za-z]{2,})/g, "***@$1");
  // ④ IPv4：保留前两段
  out = out.replace(/(?<![0-9])(\d{1,3}\.\d{1,3})\.\d{1,3}\.\d{1,3}(?![0-9])/g, "$1.*.*");
  // ⑤ GitHub 令牌形态（classic / fine-grained）：全打码
  out = out.replace(/ghp_[A-Za-z0-9]{30,}/g, "ghp_***");
  out = out.replace(/github_pat_[A-Za-z0-9_]{22,}/g, "github_pat_***");
  // ⑥ 凭据头形态（Authorization / Bearer / Cookie / token=）
  out = out.replace(/Authorization\s*[:=]\s*[A-Za-z0-9._\-+/=]{8,}/gi, "Authorization: ***");
  out = out.replace(/Bearer\s+[A-Za-z0-9._\-+/=]{16,}/g, "Bearer ***");
  out = out.replace(/Cookie\s*[:=]\s*[^\s"']{8,}/gi, "Cookie: ***");
  return out;
}

/* ───────── Issue 标题/正文构造（与 v8 直发链结构逐字兼容） ─────────
 * 现网 Issue 检索格式（既有归档依赖）：
 *   [意见反馈][v8.1.2] 功能建议 · 标题（Xiaomi 15 Pro）
 *   [引擎日志][v8.1.2] Xiaomi 15 Pro（8小时自动 / 手动上传）
 * 网关转发版本保持同构，仅正文尾部加网关溯源行。 */

export function feedbackIssueTitle(p: FeedbackPayload): string {
  const device = (p.deviceModel ?? "").trim() || "未知设备";
  const title = p.title.length > 40 ? p.title.slice(0, 40) : p.title;
  return `[意见反馈][v${p.appVersion}] ${p.type} · ${title}（${device}）`;
}

export function feedbackIssueBody(p: FeedbackPayload): string {
  const b: string[] = [];
  b.push("## 用户反馈");
  b.push(`- 类型：${p.type}`);
  b.push(`- 标题：${p.title}`);
  b.push("");
  b.push("## 问题描述");
  b.push(p.description.trim() || "（未填写）");
  b.push("");
  b.push("## 环境上下文（自动附加）");
  if (p.appPackage) b.push(`- 相关应用：${p.appPackage}`);
  b.push(`- 开屏卫士版本：v${p.appVersion} (${p.versionCode})`);
  if (p.androidVersion) b.push(`- Android：${p.androidVersion}`);
  if (p.deviceModel) b.push(`- 设备：${p.deviceModel}`);
  if (p.includeDiagnosticLogs && p.diagnosticLogs) {
    b.push("");
    b.push("## 诊断日志（用户已明确授权附带）");
    b.push(p.diagnosticLogs);
  }
  b.push("");
  b.push("> 本 Issue 由 APK 反馈网关（/api/v1/feedback）转发创建——APK 不持有任何 GitHub 凭据。");
  return maskSensitiveServer(b.join("\n"));
}

export function logIssueTitle(p: LogPayload): string {
  const device = (p.deviceModel ?? "").trim() || "未知设备";
  const channel = p.channel === "auto" ? "8小时自动" : "手动上传";
  return `[引擎日志][v${p.appVersion}] ${device}（${channel}）`;
}

export function logIssueBody(p: LogPayload): string {
  const channel = p.channel === "auto" ? "8小时自动" : "手动上传";
  const b: string[] = [];
  b.push(maskSensitiveServer(p.body));
  b.push("");
  b.push("---");
  b.push(`> 本 Issue 由 APK 日志网关（/api/v1/log · ${channel}）转发创建——APK 不持有任何 GitHub 凭据。`);
  if (p.signature) b.push(`> 报告内容签名：${p.signature}`);
  return b.join("\n");
}

/* ───────── GitHub 转发（专属服务凭据 · 超时/重试/错误分类） ───────── */

/** 服务端专属凭据（仅环境变量；与维护凭据链完全分离） */
export function getFeedbackGithubToken(): string {
  const t = process.env.SKIPAD_FEEDBACK_GH_TOKEN ?? "";
  return /^[A-Za-z0-9_]{20,}$/.test(t) ? t : "";
}

/** API 基址覆盖（部署运维/联调；缺省官方端点） */
export const GH_API_BASE = process.env.SKIPAD_GH_API_BASE ?? "https://api.github.com";

/** GitHub 单次调用超时（默认 20s；可经 SKIPAD_GH_TIMEOUT_MS 调整，测试用） */
function ghTimeoutMs(): number {
  const v = Number(process.env.SKIPAD_GH_TIMEOUT_MS ?? "");
  return Number.isFinite(v) && v >= 1000 ? Math.floor(v) : 20_000;
}

/** 目标仓库（与 src/lib/version.ts 同源常量，此处独立声明避免环导） */
export const GATEWAY_REPO = "xiaobaiba999/Skip-Ad";

/** 网关错误码（稳定契约；客户端按 code 分类，不解析 message） */
export type GatewayErrorCode =
  | "INVALID_REQUEST"
  | "PAYLOAD_TOO_LARGE"
  | "IDEMPOTENCY_CONFLICT"
  | "REQUEST_IN_FLIGHT"
  | "RATE_LIMITED"
  | "UPSTREAM_UNAVAILABLE"
  | "UPSTREAM_REJECTED"
  | "INTERNAL";

export interface GatewayError {
  status: number;
  code: GatewayErrorCode;
  error: string;
  retryAfterSec?: number;
}

/** GitHub Issue 创建结果 */
export type IssueResult =
  | { ok: true; url: string; number: number }
  | { ok: false; code: "UPSTREAM_UNAVAILABLE" | "UPSTREAM_REJECTED"; error: string };

/**
 * 创建 GitHub Issue（瞬时网络故障重试 ×2、600ms 间隔、每次 20s 超时）。
 * HTTP 业务错误（401 凭据失效 / 403 限流 / 422 校验）不重试，如实分类。
 * （超时口径继承 v7.9.8 教训：Worker→GitHub 建 Issue 真实尾延迟可超 15s，
 *  客户端读超时须 ≥ 45s 才不会把「服务端实际成功」误判为失败。）
 */
export async function createIssueWithRetry(input: {
  title: string;
  body: string;
  labels?: string[];
}): Promise<IssueResult> {
  const token = getFeedbackGithubToken();
  if (!token) {
    return { ok: false, code: "UPSTREAM_REJECTED", error: "网关凭据未配置（SKIPAD_FEEDBACK_GH_TOKEN）" };
  }
  let lastNetworkError = "未知网络异常";
  for (let attempt = 1; attempt <= 2; attempt++) {
    try {
      const res = await fetch(`${GH_API_BASE}/repos/${GATEWAY_REPO}/issues`, {
        method: "POST",
        headers: {
          Authorization: `Bearer ${token}`,
          Accept: "application/vnd.github+json",
          "X-GitHub-Api-Version": "2022-11-28",
          "User-Agent": "skip-ad-feedback-gateway",
          "Content-Type": "application/json",
        },
        body: JSON.stringify(
          input.labels?.length
            ? { title: input.title, body: input.body, labels: input.labels }
            : { title: input.title, body: input.body },
        ),
        cache: "no-store",
        signal: AbortSignal.timeout(ghTimeoutMs()),
      });
      if (res.ok) {
        const data = (await res.json().catch(() => ({}))) as { html_url?: string; number?: number };
        if (typeof data.number === "number" && data.number > 0) {
          return { ok: true, url: data.html_url ?? "", number: data.number };
        }
        return { ok: false, code: "UPSTREAM_REJECTED", error: "GitHub 响应缺 Issue 编号" };
      }
      // 422：标签不可用 → 降级无标签重建（与既有 lib/github.createIssue 同策略）
      if (res.status === 422 && input.labels?.length) {
        input = { title: input.title, body: input.body };
        continue;
      }
      const msg = (await res.json().catch(() => ({}))) as { message?: string };
      return {
        ok: false,
        code: "UPSTREAM_REJECTED",
        error: `GitHub ${res.status}：${msg.message ?? "上游拒绝"}`,
      };
    } catch (e) {
      lastNetworkError = e instanceof Error ? `${e.name}: ${e.message}` : String(e);
      // AbortError/TimeoutError/网络层异常 → 瞬时，重试一次
      if (attempt === 1) await new Promise((r) => setTimeout(r, 600));
    }
  }
  return { ok: false, code: "UPSTREAM_UNAVAILABLE", error: `网络异常：${lastNetworkError}` };
}

/* ───────── 限流口径（纯常量 + 纯函数；计数由 route 查 GatewayRequest） ─────────
 * 语义对齐产品约束：
 *  · 自动日志「24h 最多 3 次成功」是【客户端】职责（成功才计时器）——
 *    网关限流只做防滥用兜底，宽于客户端额度，绝不反向收紧正常使用；
 *  · 失败重试不消耗额外额度：限流计数只数 accepted + upstream_failed
 *    的【行】（同一 requestId 重试复用原行，不新计）。
 *  · 全局日上限 = 反「垃圾 Issue 生成器」硬闸（超限 503 语义并入 429）。 */

export const RATE_LIMITS = {
  feedback: { installPerHour: 6, installPerDay: 15, ipPerHour: 20, ipPerDay: 60 },
  log: { installPer10Min: 4, installPerDay: 8, ipPerDay: 40 },
  globalIssuesPerDay: 500,
} as const;

export function retryAfterSec(now: number, windowStart: number, windowMs: number): number {
  return Math.max(1, Math.ceil((windowStart + windowMs - now) / 1000));
}
