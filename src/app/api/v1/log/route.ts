/**
 * ═══════════════════════════════════════════════════════════════
 *  POST /api/v1/log —— APK 引擎日志网关（手动 + 8 小时自动 · SERVER-ONLY）
 * ═══════════════════════════════════════════════════════════════
 * 与 /api/v1/feedback 同管线，差异点：
 *  · 双幂等键：requestId（逻辑提交键）+ batchId（日志批次键——客户端
 *    重试冻结批次复用同一 batchId，服务端绝不二建 Issue，v7.9 中转
 *    契约原样继承）；
 *  · channel：manual（手动上传）/ auto（8 小时自动）——Issue 标题
 *    「（手动上传）/（8小时自动）」与现网直发链结构逐字兼容；
 *  · 客户端产品语义【24h 最多 3 次成功自动上传】由 APK 侧
 *    「成功才计时器」保证（8h×3=24h 结构性成立）——本网关限流只是
 *    防滥用兜底（宽于客户端额度），且失败重试复用原行不消耗额度。
 */
import { NextRequest, NextResponse } from "next/server";
import {
  createIssueWithRetry,
  GATEWAY_VERSION,
  logIssueBody,
  logIssueTitle,
  MAX_BODY_BYTES,
  parseLog,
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

    const parsed = parseLog(rawJson);
    if (!parsed.ok) return invalid(parsed.error);
    const p = parsed.value;

    const outcome = await processGatewayRequest({
      kind: "log",
      channel: p.channel,
      requestId: p.requestId,
      batchId: p.batchId,
      installId: p.installId,
      payloadHash: payloadHashOf(p),
      ip: clientIpOf(req),
      buildIssue: () => ({
        title: logIssueTitle(p),
        body: logIssueBody(p),
        labels: ["引擎日志", "APK网关"],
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
