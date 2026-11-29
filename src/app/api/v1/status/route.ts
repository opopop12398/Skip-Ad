/**
 * ═══════════════════════════════════════════════════════════════
 *  GET /api/v1/status —— 网关健康/观测端点（SERVER-ONLY · 无秘密）
 * ═══════════════════════════════════════════════════════════════
 * 供部署验收与运行观测：
 *  · ok / version：存活与协议版本；
 *  · credentialMode：dedicated（已注入专属凭据）/ unconfigured
 *    （未配置——生产部署前必须注入 SKIPAD_FEEDBACK_GH_TOKEN）；
 *  · 今日水位：acceptedIssueCount / globalIssuesPerDay；
 *  · 不回显任何令牌、账号、IP 明细。
 */
import { NextResponse } from "next/server";
import { db } from "@/lib/db";
import { GATEWAY_VERSION, RATE_LIMITS, getFeedbackGithubToken } from "@/lib/feedback-gateway";

export const dynamic = "force-dynamic";

export async function GET() {
  try {
    const dayAgo = new Date(Date.now() - 86_400_000);
    const [accepted, failed, pending] = await Promise.all([
      db.gatewayRequest.count({ where: { status: "accepted", createdAt: { gte: dayAgo } } }),
      db.gatewayRequest.count({ where: { status: "upstream_failed", createdAt: { gte: dayAgo } } }),
      db.gatewayRequest.count({ where: { status: "pending", createdAt: { gte: dayAgo } } }),
    ]);
    return NextResponse.json({
      ok: true,
      service: "skip-ad-feedback-gateway",
      version: GATEWAY_VERSION,
      routes: ["POST /api/v1/feedback", "POST /api/v1/log"],
      credentialMode: getFeedbackGithubToken() ? "dedicated" : "unconfigured",
      daily: {
        acceptedIssueCount: accepted,
        upstreamFailedCount: failed,
        pendingCount: pending,
        globalIssuesPerDay: RATE_LIMITS.globalIssuesPerDay,
      },
    });
  } catch {
    return NextResponse.json(
      { ok: false, service: "skip-ad-feedback-gateway", version: GATEWAY_VERSION, error: "状态查询失败" },
      { status: 500 },
    );
  }
}
