package li.gkd.app.record

import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.serialization.json.Json
import li.gkd.app.appScope
import li.gkd.app.app.AppInfoRepository
import li.gkd.app.data.toAttrInfo
import li.gkd.app.logging.LogUtils
import li.gkd.app.logging.logText
import li.gkd.app.model.ActionResult
import li.gkd.app.rule.ResolvedRule
import li.gkd.app.rule.TopActivity
import li.gkd.app.util.launchLogged

/**
 * v8.0.6 动作日志入口。v2.1.45 日志详情优化：新增检出调度归因四参
 * （detectChannel/pageState/pageAgeMs/eventToActionMs，AndroidMatchHost
 * completed 回调传入）——随行上传，下一轮「为什么这次跳得慢/不跳」
 * 反馈直接可归因，不再靠理论推演。旧调用方不传则省略（兼容）。
 */
fun addActionLog(
    rule: ResolvedRule,
    topActivity: TopActivity,
    target: AccessibilityNodeInfo,
    actionResult: ActionResult,
    eventId: String? = null,
    detectChannel: String? = null,
    pageState: String? = null,
    pageAgeMs: Long? = null,
    eventToActionMs: Long? = null,
) {
    val input =
        ActionRecordInput(
            appId = topActivity.appId,
            activityId = topActivity.activityId,
            subsId = rule.subsItem.id,
            subsVersion = rule.rawSubs.version,
            groupKey = rule.g.group.key,
            groupType = rule.g.group.groupType,
            ruleIndex = rule.index,
            ruleKey = rule.key,
            time = System.currentTimeMillis(),
            // v8.0.6：详细引擎日志（与简洁条目同事务关联，actionLogId 回填）
            // v8.1.1：eventId 随行（同一次触发的结果确认行可精确串联）
            engineDetail =
                buildEngineDetail(
                    rule,
                    topActivity,
                    actionResult,
                    eventId,
                    detectChannel,
                    pageState,
                    pageAgeMs,
                    eventToActionMs,
                ),
        )
    appScope.launchLogged { RuntimeRecordRepository.recordAction(input) }
    // Logging must not turn a completed action into a failure.
    try {
        val attributes =
            target.toAttrInfo(0, 0).let {
                it.copy(
                    text = it.text?.let { text -> logText(text) },
                    desc = it.desc?.let { text -> logText(text) },
                )
            }
        LogUtils.i(rule.statusText(), attributes, actionResult)
    } catch (error: Exception) {
        LogUtils.w("Action node log unavailable", error)
    }
}

/**
 * v8.0.8：动作执行失败记录（修复 v8.0.7 及以前 failed 分支不可达的缺陷——
 * queryRules 仅在 result=true 时回调 completed，失败结果此前完全无日志）。
 * 只写详细通道（无 action_log 行，不污染触发统计语义），带组名/规则名/原因/耗时。
 *
 * v8.2.1 同因失败熔断（12h 日志实锤）：李跳跳/轻跃等同类跳过工具的悬浮窗节点
 * bounds 为 null → 一次触发连刷 3 条 coordinate_calculation_failed（快速查询/
 * 兜底查询/规则三路各败一条），窗口事件再触发又来一轮——单设备 12h 58 条同因
 * 失败。闸：同一 (appId, outcomeReason) 10s 内只落一条（首条带全量上下文，风暴
 * 重复行零诊断增量）；不同原因/不同 App 不互相影响，成功行（action_performed）
 * 不经过本闸。ETL 失败计数由「风暴 inflated」回归「真实事件数」。
 */
fun logActionFailure(
    rule: ResolvedRule,
    topActivity: TopActivity,
    actionResult: ActionResult,
    eventId: String? = null,
) {
    if (!EngineRateGate.tryAcquire(
            "action_failed:${topActivity.appId}:${actionResult.outcomeReason}",
            10_000L,
        )
    ) {
        return
    }
    val detail =
        buildEngineDetail(rule, topActivity, actionResult, eventId)
    EngineEventLogWriter.log(
        kind = detail.kind,
        message = detail.message,
        level = detail.level,
        appId = topActivity.appId,
        detail = runCatching {
            Json.encodeToString(EngineEventDetail.serializer(), detail)
        }.getOrNull(),
    )
}

/** v8.0.6 详细引擎日志：应用名优先（快照缓存），失败原因/动作类型随行；v8.0.8 补规则名与耗时；v8.1.0 补订阅来源与失败细分；v8.1.1 补 eventId；v2.1.45 补检出调度归因（成功行消息尾部 + 结构化字段） */
private fun buildEngineDetail(
    rule: ResolvedRule,
    topActivity: TopActivity,
    actionResult: ActionResult,
    eventId: String? = null,
    detectChannel: String? = null,
    pageState: String? = null,
    pageAgeMs: Long? = null,
    eventToActionMs: Long? = null,
): EngineEventDetail {
    val appName =
        AppInfoRepository.snapshot?.apps?.get(topActivity.appId)?.name
            ?: shortPkg(topActivity.appId)
    val groupName = rule.g.group.name
    val ruleName = rule.rule.name?.takeIf { it.isNotBlank() }
    val actionType = actionResult.action
    val ok = actionResult.result
    // v2.1.45：归因后缀（成功行专属，消息文本携带——上传日志对 detail JSON
    // 头部截断免疫；DB/H5 同源展示）。例："· 成功 · 检出:event/settled/52ms"。
    // 失败行不附（失败归因在 outcomeReason，通道不改变失败语义）。
    val attribution =
        if (ok) {
            buildString {
                detectChannel?.let { append("/").append(it) }
                pageState?.let { append("/").append(it) }
                eventToActionMs?.let { append("/").append(it).append("ms") }
                if (length > 0) insert(0, " · 检出:")
            }
        } else {
            ""
        }
    return EngineEventDetail(
        kind = if (ok) "action_performed" else "action_failed",
        level = if (ok) 0 else 2,
        message =
            if (ok) {
                "⚡ 执行动作（$appName · $groupName · ${ruleName ?: "规则"}）：$actionType · 成功$attribution"
            } else {
                "❌ 动作失败（$appName · $groupName · ${ruleName ?: "规则"}）：$actionType · ${actionResult.outcomeReason}"
            },
        actionType = actionType,
        result = ok,
        durationMs = actionResult.durationMs,
        reason = if (ok) null else actionResult.outcomeReason,
        detectChannel = if (ok) detectChannel else null,
        pageState = if (ok) pageState else null,
        pageAgeMs = if (ok) pageAgeMs else null,
        eventToActionMs = if (ok) eventToActionMs else null,
        // v8.1.0：订阅来源与版本（失败行与成功行对齐，服务端统计可直接按订阅分组）
        subsId = rule.subsItem.id,
        subsVersion = rule.rawSubs.version,
        // v8.1.1：事件关联 ID（可选——旧调用方不传则省略）
        eventId = eventId,
    )
}

/** 7.15.14 shortPkg 同语义：包名末段，通用词尾取两段（修「android」歧义） */
private fun shortPkg(pkg: String): String {
    if (!pkg.contains('.')) return pkg
    val parts = pkg.split('.')
    val last = parts.last()
    val generic =
        setOf(
            "android", "app", "main", "ui", "mobile", "phone",
            "client", "core", "sdk", "online", "lite",
        )
    return if (last in generic && parts.size >= 3) parts[parts.size - 2] + "." + last else last
}
