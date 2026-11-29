/**
 * ═══════════════════════════════════════════════════════════════
 *  APK 反馈/日志网关服务端编排（SERVER-ONLY · 含 Prisma）
 * ═══════════════════════════════════════════════════════════════
 * 与 feedback-gateway.ts（纯函数层）的分工：本模块负责数据库三职
 * 编排——幂等（requestId/batchId）、限流计数（installId/IP 滑动窗，
 * 持久化跨重启）、审计留痕。路由文件保持薄壳。
 *
 * 幂等状态机（GatewayRequest.status）：
 *   pending ──GitHub 成功──► accepted（重复提交返回原 Issue，duplicate:true）
 *      │                        └─ 同键不同内容 → 409 IDEMPOTENCY_CONFLICT
 *      └──GitHub 失败──► upstream_failed（同键重试 → 复用原行再试，
 *                         不新建行 = 失败重试不消耗限流额度）
 *   pending 停留 >120s 视为陈旧（实例崩溃残留）→ 新请求接管重试。
 */
import { db } from "@/lib/db";
import { Prisma } from "@prisma/client";
import {
  GATEWAY_VERSION,
  RATE_LIMITS,
  retryAfterSec,
  type GatewayError,
} from "./feedback-gateway";

/** pending 行陈旧阈值（实例崩溃残留的接管线） */
const PENDING_STALE_MS = 120_000;

export interface GatewayOutcome {
  status: number; // HTTP 状态码
  body: Record<string, unknown>;
}

function okDuplicate(issueNumber: number, issueUrl: string): GatewayOutcome {
  return {
    status: 200,
    body: { ok: true, number: issueNumber, url: issueUrl, duplicate: true, version: GATEWAY_VERSION },
  };
}

function okFresh(issueNumber: number, issueUrl: string): GatewayOutcome {
  return {
    status: 200,
    body: { ok: true, number: issueNumber, url: issueUrl, version: GATEWAY_VERSION },
  };
}

function fail(e: GatewayError): GatewayOutcome {
  return {
    status: e.status,
    body: {
      ok: false,
      error: e.error,
      code: e.code,
      ...(e.retryAfterSec !== undefined ? { retryAfterSec: e.retryAfterSec } : {}),
      version: GATEWAY_VERSION,
    },
  };
}

/** 从请求头取客户端 IP（部署在反代之后由反代注入；直连时为 null） */
export function clientIpOf(req: Request): string | null {
  const xff = req.headers.get("x-forwarded-for");
  if (xff) {
    const first = xff.split(",")[0].trim();
    if (first) return first;
  }
  return req.headers.get("x-real-ip");
}

/** 限流计数（默认数 accepted + upstream_failed 行——同键重试复用原行不新计；
 *  where.status 已给定时按给定值数——全局日闸只数 accepted） */
async function countRows(where: Prisma.GatewayRequestWhereInput): Promise<number> {
  const status = where.status ?? { in: ["accepted", "upstream_failed"] };
  return db.gatewayRequest.count({ where: { ...where, status } });
}

/** 限流检查（顺序：install 短窗 → install 日窗 → IP 窗 → 全局日闸） */
async function enforceRateLimits(kind: "feedback" | "log", installId: string, ip: string | null, now: number): Promise<GatewayError | null> {
  if (kind === "feedback") {
    const L = RATE_LIMITS.feedback;
    if ((await countRows({ kind, installId, createdAt: { gte: new Date(now - 3_600_000) } })) >= L.installPerHour) {
      return { status: 429, code: "RATE_LIMITED", error: "提交过于频繁（每安装每小时上限），请稍后再试", retryAfterSec: retryAfterSec(now, now - 3_600_000, 3_600_000) };
    }
    if ((await countRows({ kind, installId, createdAt: { gte: new Date(now - 86_400_000) } })) >= L.installPerDay) {
      return { status: 429, code: "RATE_LIMITED", error: "今日反馈次数已达上限，请明天再试", retryAfterSec: retryAfterSec(now, now - 86_400_000, 86_400_000) };
    }
    if (ip) {
      if ((await countRows({ kind, ip, createdAt: { gte: new Date(now - 3_600_000) } })) >= L.ipPerHour) {
        return { status: 429, code: "RATE_LIMITED", error: "来源IP请求过于频繁，请稍后再试", retryAfterSec: retryAfterSec(now, now - 3_600_000, 3_600_000) };
      }
      if ((await countRows({ kind, ip, createdAt: { gte: new Date(now - 86_400_000) } })) >= L.ipPerDay) {
        return { status: 429, code: "RATE_LIMITED", error: "来源IP今日请求已达上限", retryAfterSec: retryAfterSec(now, now - 86_400_000, 86_400_000) };
      }
    }
  } else {
    const L = RATE_LIMITS.log;
    if ((await countRows({ kind, installId, createdAt: { gte: new Date(now - 600_000) } })) >= L.installPer10Min) {
      return { status: 429, code: "RATE_LIMITED", error: "日志提交过于频繁（10 分钟窗口上限）", retryAfterSec: retryAfterSec(now, now - 600_000, 600_000) };
    }
    if ((await countRows({ kind, installId, createdAt: { gte: new Date(now - 86_400_000) } })) >= L.installPerDay) {
      return { status: 429, code: "RATE_LIMITED", error: "今日日志上传次数已达上限（自动 8h/3 次额度在客户端，此处为防滥用兜底）", retryAfterSec: retryAfterSec(now, now - 86_400_000, 86_400_000) };
    }
    if (ip && (await countRows({ kind, ip, createdAt: { gte: new Date(now - 86_400_000) } })) >= L.ipPerDay) {
      return { status: 429, code: "RATE_LIMITED", error: "来源IP今日日志上传已达上限", retryAfterSec: retryAfterSec(now, now - 86_400_000, 86_400_000) };
    }
  }
  // 全局日闸：反「垃圾 Issue 生成器」硬上限（仅数 accepted——upstream_failed 已在上面维度计数）
  if ((await countRows({ status: "accepted", createdAt: { gte: new Date(now - 86_400_000) } })) >= RATE_LIMITS.globalIssuesPerDay) {
    return { status: 429, code: "RATE_LIMITED", error: "网关今日全局配额已满，请明天再试", retryAfterSec: retryAfterSec(now, now - 86_400_000, 86_400_000) };
  }
  return null;
}

/**
 * 统一处理管线：限流 → 幂等接管/冲突 → GitHub 转发 → 状态落定。
 * buildIssue 由调用方传入（纯函数层构造的 title/body/labels）。
 */
export async function processGatewayRequest(input: {
  kind: "feedback" | "log";
  channel: "feedback" | "manual" | "auto";
  requestId: string;
  batchId: string | null;
  installId: string;
  payloadHash: string;
  ip: string | null;
  buildIssue: () => { title: string; body: string; labels: string[] };
  createIssue: (issue: { title: string; body: string; labels: string[] }) => Promise<
    | { ok: true; url: string; number: number }
    | { ok: false; code: "UPSTREAM_UNAVAILABLE" | "UPSTREAM_REJECTED"; error: string }
  >;
}): Promise<GatewayOutcome> {
  const now = Date.now();

  /* ── ① 幂等命中先行（重复提交不耗限流额度、不碰 GitHub）── */
  const existing = await db.gatewayRequest.findFirst({
    where: input.batchId ? { OR: [{ requestId: input.requestId }, { batchId: input.batchId }] } : { requestId: input.requestId },
  });
  if (existing) {
    if (existing.payloadHash !== input.payloadHash) {
      return fail({ status: 409, code: "IDEMPOTENCY_CONFLICT", error: "幂等键与已有请求内容不一致（同 requestId/batchId 不得变更载荷）" });
    }
    if (existing.status === "accepted" && existing.issueNumber) {
      return okDuplicate(existing.issueNumber, existing.issueUrl ?? "");
    }
    if (existing.status === "pending" && now - existing.createdAt.getTime() < PENDING_STALE_MS) {
      return fail({ status: 409, code: "REQUEST_IN_FLIGHT", error: "同一请求正在处理中，请稍候重试", retryAfterSec: 5 });
    }
    // upstream_failed 或陈旧 pending → 接管重试（复用原行，不新计额度）
  }

  /* ── ② 限流（新请求或重试前统一检查）── */
  const limited = await enforceRateLimits(input.kind, input.installId, input.ip, now);
  if (limited) return fail(limited);

  /* ── ③ 落 pending 行（并发同键由唯一约束兜底 → 409 IN_FLIGHT）── */
  const rowInput = {
    requestId: input.requestId,
    batchId: input.batchId,
    kind: input.kind,
    channel: input.channel,
    installId: input.installId,
    payloadHash: input.payloadHash,
    status: "pending" as const,
    ip: input.ip,
  };
  let rowId: string;
  try {
    if (existing) {
      // 重试接管：复用原行（保 requestId 唯一语义，重置状态与时戳）
      await db.gatewayRequest.update({
        where: { id: existing.id },
        data: { status: "pending", errorCode: null, createdAt: new Date(now), ip: input.ip },
      });
      rowId = existing.id;
    } else {
      const created = await db.gatewayRequest.create({ data: rowInput });
      rowId = created.id;
    }
  } catch (e) {
    if (e instanceof Prisma.PrismaClientKnownRequestError && e.code === "P2002") {
      return fail({ status: 409, code: "REQUEST_IN_FLIGHT", error: "同一请求正在处理中，请稍候重试", retryAfterSec: 5 });
    }
    throw e;
  }

  /* ── ④ GitHub 转发 ── */
  const issue = input.buildIssue();
  const result = await input.createIssue(issue);

  /* ── ⑤ 状态落定 ── */
  if (result.ok) {
    await db.gatewayRequest.update({
      where: { id: rowId },
      data: { status: "accepted", issueNumber: result.number, issueUrl: result.url, errorCode: null },
    });
    return okFresh(result.number, result.url);
  }
  await db.gatewayRequest.update({
    where: { id: rowId },
    data: { status: "upstream_failed", errorCode: result.code },
  });
  return fail({
    status: 502,
    code: result.code,
    error: `${result.error}（日志/反馈已记录，稍后携带同一 requestId/batchId 重试即可，不会重复创建 Issue）`,
  });
}
