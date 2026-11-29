/**
 * ═══════════════════════════════════════════════════════════════
 *  POST /api/v1/feedback —— APK 意见反馈网关（SERVER-ONLY）
 * ═══════════════════════════════════════════════════════════════
 * 目标架构（docs/FEEDBACK-GATEWAY.md）：
 *   APK（零 GitHub 凭据）──HTTPS──► 本路由 ──服务端专属凭据──► GitHub Issues
 *
 * 契约（GATEWAY_VERSION=1）：
 *   请求体白名单 12 键（详见 src/lib/feedback-gateway.ts parseFeedback）；
 *   响应 {ok:true,number,url,version[,duplicate]} 或
 *        {ok:false,error,code,version[,retryAfterSec]}；
 *   错误码：INVALID_REQUEST / PAYLOAD_TOO_LARGE / IDEMPOTENCY_CONFLICT /
 *           REQUEST_IN_FLIGHT / RATE_LIMITED / UPSTREAM_UNAVAILABLE /
 *           UPSTREAM_REJECTED / INTERNAL。
 *
 * 幂等：requestId（UUID v4，客户端逻辑提交键——自动重试保持不变）；
 * 同键同内容重复提交返回原 Issue（duplicate:true），同键变内容 409。
 */
import { NextRequest, NextResponse } from "next/server";
import {
  createIssueWithRetry,
  feedbackIssueBody,
  feedbackIssueTitle,
  GATEWAY_VERSION,
  MAX_BODY_BYTES,
  parseFeedback,
  payloadHashOf,
} from "@/lib/feedback-gateway";
import { clientIpOf, processGatewayRequest } from "@/lib/feedback-gateway-db";

export const dynamic = "force-dynamic";

function invalid(error: string) {
  return NextResponse.json(
    { ok: false, error, code: "INVALID_REQUEST", version: GATEWAY_VERSION },
    { status: 400 },
  );
}

export async function POST(req: NextRequest) {
  try {
    /* ── 大小闸（Content-Length 先拒，读入后再复核）── */
    const declared = Number(req.headers.get("content-length") ?? "0");
    if (declared > MAX_BODY_BYTES) {
      return NextResponse.json(
        { ok: false, error: `请求体超过上限（${MAX_BODY_BYTES} 字节）`, code: "PAYLOAD_TOO_LARGE", version: GATEWAY_VERSION },
        { status: 413 },
      );
    }
    const rawText = await req.text();
    if (rawText.length > MAX_BODY_BYTES) {
      return NextResponse.json(
        { ok: false, error: `请求体超过上限（${MAX_BODY_BYTES} 字节）`, code: "PAYLOAD_TOO_LARGE", version: GATEWAY_VERSION },
        { status: 413 },
      );
    }
    let rawJson: unknown;
    try {
      rawJson = JSON.parse(rawText);
    } catch {
      return invalid("请求格式错误（需要 JSON 对象）");
    }

    /* ── 白名单字段校验（纯函数层）── */
    const parsed = parseFeedback(rawJson);
    if (!parsed.ok) return invalid(parsed.error);
    const p = parsed.value;

    /* ── 幂等 + 限流 + GitHub 转发（服务端编排层）── */
    const outcome = await processGatewayRequest({
      kind: "feedback",
      channel: "feedback",
      requestId: p.requestId,
      batchId: null,
      installId: p.installId,
      payloadHash: payloadHashOf(p),
      ip: clientIpOf(req),
      buildIssue: () => ({
        title: feedbackIssueTitle(p),
        body: feedbackIssueBody(p),
        labels: ["用户反馈", "APK网关"],
      }),
      createIssue: createIssueWithRetry,
    });
    return NextResponse.json(outcome.body, { status: outcome.status });
  } catch (e) {
    return NextResponse.json(
      {
        ok: false,
        error: `网关内部错误：${e instanceof Error ? e.message : "未知"}`,
        code: "INTERNAL",
        version: GATEWAY_VERSION,
      },
      { status: 500 },
    );
  }
}
